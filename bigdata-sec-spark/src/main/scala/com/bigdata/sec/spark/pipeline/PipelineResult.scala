package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row

case class PipelineResult(
  data: Option[Dataset[Row]],
  rowCount: Long,
  error: Option[String] = None,
  checkpointPath: Option[String] = None
)