package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row}
import org.apache.spark.sql.functions.col
import org.slf4j.LoggerFactory

class LogIngestStage extends PipelineStage {
  private val log = LoggerFactory.getLogger(getClass)

  override def name: String = "log-ingest"

  override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
    val sourcePath = ctx.params.getOrElse("sourcePath",
      throw new IllegalArgumentException("LogIngestStage requires 'sourcePath' param"))
    val format = ctx.params.getOrElse("format", detectFormat(sourcePath))

    log.info(s"LogIngestStage: sourcePath=$sourcePath format=$format taskId=${ctx.taskId}")

    val df = format match {
      case "json" => ctx.spark.read.json(sourcePath)
      case "parquet" => ctx.spark.read.parquet(sourcePath)
      case other => throw new IllegalArgumentException(s"Unsupported format: $other")
    }

    val rowCount = df.count()
    log.info(s"LogIngestStage completed: sourcePath=$sourcePath rows=$rowCount")
    PipelineResult(data = Some(df))
  }

  private def detectFormat(path: String): String = {
    if (path.endsWith(".json") || path.endsWith(".jsonl")) "json" else "parquet"
  }
}

class FieldNormalizeStage extends PipelineStage {
  override def name: String = "field-normalize"

  private val log = LoggerFactory.getLogger(getClass)

  private val mapping: Map[String, String] = Map(
    "timestamp" -> "@timestamp",
    "src_ip"    -> "src_ip",
    "dst_ip"    -> "dst_ip",
    "src_port"  -> "src_port",
    "dst_port"  -> "dst_port",
    "protocol"  -> "protocol",
    "risk_level" -> "risk_level",
    "event_type" -> "event_type",
    "raw_message" -> "raw_message"
  )

  override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
    val existingCols = input.columns.toSet
    val renames = mapping.filter { case (from, to) =>
      existingCols.contains(from) && from != to
    }

    val df = renames.foldLeft(input) { case (acc, (from, to)) =>
      acc.withColumnRenamed(from, to)
    }

    val rowCount = df.count()
    log.info(s"FieldNormalizeStage: renames=${renames.size} rows=$rowCount")
    PipelineResult(data = Some(df))
  }
}

class RuleMatchStage extends PipelineStage {
  override def name: String = "rule-match"

  private val log = LoggerFactory.getLogger(getClass)

  override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
    val beforeCount = input.count()
    val df = input.filter(col("risk_level").isNotNull)
    val afterCount = df.count()
    log.info(s"RuleMatchStage: before=$beforeCount after=$afterCount")
    PipelineResult(data = Some(df))
  }
}