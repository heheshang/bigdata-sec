package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.SparkSession
import com.bigdata.sec.spark.output.HdfsPathBuilder

case class PipelineContext(
  spark: SparkSession,
  taskId: Long,
  indexType: String,
  basePath: String,
  params: Map[String, String],
  stageIndex: Int = 0
) {
  def stagePath(stage: String): String =
    HdfsPathBuilder.intermediateOutput(basePath, taskId, stage)
}