"""
Threat Hunt Pipeline DAG — Orchestrates parallel PySpark diff mining
across multiple ES indices and triggers a callback to the Java API.

Design (design.md §3.1):
    ParseConf → ParallelMining (mapped BashOperator per index)
             → AggregateCheck → CallbackJava

Trigger via Airflow REST API:
    POST /api/v1/dags/threat_hunt_pipeline/dagRuns
    {"conf": {"task_id":"...", "indices":["host","network",...], ...}}
"""

from __future__ import annotations

import json
import logging
import os
from datetime import datetime, timezone
from typing import Any, Dict, List

from airflow.decorators import dag, task
from airflow.operators.bash import BashOperator
from airflow.providers.http.operators.http import SimpleHttpOperator
from airflow.utils.trigger_rule import TriggerRule

logger = logging.getLogger(__name__)

DEFAULT_SCRIPT_BASE = "/opt/airflow/dags/../scripts"
DEFAULT_ES_HOSTS = "host.docker.internal:9200"
DEFAULT_BASE_PATH = "/data/sec"
DEFAULT_OUTPUT_DIR = "/data/bundles"
DEFAULT_SPARK_MASTER = "local[*]"

DEFAULT_FINGERPRINT_FIELDS: Dict[str, str] = {
    "host": "src_ip,event_type,host.name",
    "network": "src_ip,dst_ip,protocol",
    "app": "src_ip,event_type,app_name",
    "audit": "user_name,event_type,process_name",
    "auth": "source.ip,auth.action,auth.user",
}


@dag(
    dag_id="threat_hunt_pipeline",
    description="Parallel PySpark diff mining across ES indices → callback to Java API",
    schedule=None,
    start_date=datetime(2026, 7, 1, tzinfo=timezone.utc),
    catchup=False,
    tags=["security", "hunt", "mining"],
    default_args={
        "owner": "bigdata-sec",
        "depends_on_past": False,
        "email_on_failure": False,
        "retries": 0,
    },
    render_template_as_native_obj=True,
)
def threat_hunt_pipeline():
    @task(
        task_id="parse_conf",
        doc="Extract and validate DAG run conf with defaults",
    )
    def parse_conf(**context) -> Dict[str, Any]:
        conf = context["dag_run"].conf or {}

        required = [
            "task_id", "indices",
            "window_start", "window_end", "baseline_date",
        ]
        missing = [k for k in required if k not in conf]
        if missing:
            raise ValueError(f"Missing required DAG conf keys: {missing}")

        indices = conf["indices"]
        if not isinstance(indices, list) or not indices:
            raise ValueError("'indices' must be a non-empty list")

        task_id = conf["task_id"]

        return {
            "task_id": task_id,
            "indices": indices,
            "window_start": conf["window_start"],
            "window_end": conf["window_end"],
            "baseline_date": conf["baseline_date"],
            "fingerprint_fields": conf.get(
                "fingerprint_fields", DEFAULT_FINGERPRINT_FIELDS
            ),
            "es_hosts": conf.get("es_hosts", DEFAULT_ES_HOSTS),
            "base_path": conf.get("base_path", DEFAULT_BASE_PATH),
            "output_dir": conf.get(
                "output_dir", os.path.join(DEFAULT_OUTPUT_DIR, task_id)
            ),
            "script_base": conf.get("script_base", DEFAULT_SCRIPT_BASE),
            "spark_master": conf.get("spark_master", DEFAULT_SPARK_MASTER),
            "callback_url": conf.get("callback_url", ""),
        }

    @task(
        task_id="build_mining_commands",
        doc="Build spark-submit command strings for each index",
    )
    def build_mining_commands(cfg: Dict[str, Any]) -> List[str]:
        commands = []
        for idx in cfg["indices"]:
            fingerprint_fields = cfg["fingerprint_fields"].get(
                idx, "src_ip,event_type"
            )
            script_path = os.path.join(
                cfg["script_base"], "mining_historical_diff.py"
            )
            cmd = (
                f"spark-submit --master {cfg['spark_master']} "
                f"{script_path} "
                f"--index {idx} "
                f"--es-hosts {cfg['es_hosts']} "
                f"--window-start '{cfg['window_start']}' "
                f"--window-end '{cfg['window_end']}' "
                f"--baseline-date '{cfg['baseline_date']}' "
                f"--fingerprint-fields '{fingerprint_fields}' "
                f"--base-path {cfg['base_path']} "
                f"--output-dir {cfg['output_dir']} "
                f"--app-name 'MiningDiff-{idx}'"
            )
            commands.append(cmd)
        return commands

    @task(
        task_id="aggregate_check",
        trigger_rule=TriggerRule.ALL_DONE,
        doc="Verify each index produced at least one bundle file",
    )
    def aggregate_check(cfg: Dict[str, Any], **context) -> bool:
        import glob as glob_mod

        output_dir = cfg["output_dir"]
        indices = cfg["indices"]

        all_ok = True
        results = []
        for idx in indices:
            pattern = os.path.join(output_dir, idx, "bundles", "*.json")
            files = glob_mod.glob(pattern)
            count = len(files)
            logger.info("Index %s: %d bundle(s)", idx, count)
            results.append({
                "index": idx,
                "bundle_count": count,
                "status": "success" if files else "empty",
                "path": os.path.join(output_dir, idx, "bundles"),
            })
            if count == 0:
                logger.warning("Index %s produced zero bundles", idx)
                all_ok = False

        context["ti"].xcom_push(
            key="index_results", value=json.dumps(results)
        )
        return all_ok

    # ------------------------------------------------------------------
    # DAG Wiring
    # ------------------------------------------------------------------
    cfg_xcom = parse_conf()

    mining_commands = build_mining_commands(cfg_xcom)

    mining_tasks = BashOperator.partial(
        task_id="mine",
        trigger_rule=TriggerRule.ALL_DONE,
        retries=1,
    ).expand(
        bash_command=mining_commands,
    )

    check_task = aggregate_check(cfg_xcom)

    callback = SimpleHttpOperator(
        task_id="callback_java_api",
        http_conn_id="bigdata_sec_api",
        endpoint=(
            "/api/v1/hunt/tasks/"
            "{{ dag_run.conf['task_id'] }}"
            "/callback?status=mining_done"
        ),
        data=json.dumps({
            "status": "mining_done",
            "task_id": "{{ dag_run.conf['task_id'] }}",
            "index_results": (
                "{{ ti.xcom_pull(task_ids='aggregate_check', "
                "key='index_results') }}"
            ),
        }),
        headers={"Content-Type": "application/json"},
        log_response=True,
        trigger_rule=TriggerRule.ALL_DONE,
    )

    mining_tasks >> check_task >> callback


dag = threat_hunt_pipeline()
