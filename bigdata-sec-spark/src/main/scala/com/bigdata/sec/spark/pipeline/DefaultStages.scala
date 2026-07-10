package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row}
import org.apache.spark.sql.functions.col

class LogIngestStage extends PipelineStage {
  override def name: String = "log-ingest"

  override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
    val sourcePath = ctx.params.getOrElse("sourcePath",
      throw new IllegalArgumentException("LogIngestStage requires 'sourcePath' param"))
    val format = ctx.params.getOrElse("format", detectFormat(sourcePath))

    val df = format match {
      case "json" => ctx.spark.read.json(sourcePath)
      case "parquet" => ctx.spark.read.parquet(sourcePath)
      case other => throw new IllegalArgumentException(s"Unsupported format: $other")
    }

    PipelineResult(data = Some(df))
  }

  private def detectFormat(path: String): String = {
    if (path.endsWith(".json") || path.endsWith(".jsonl")) "json" else "parquet"
  }
}

class FieldNormalizeStage extends PipelineStage {
  override def name: String = "field-normalize"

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

    PipelineResult(data = Some(df))
  }
}

class RuleMatchStage extends PipelineStage {
  override def name: String = "rule-match"

  override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
    val df = input.filter(col("risk_level").isNotNull)
    PipelineResult(data = Some(df))
  }
}
