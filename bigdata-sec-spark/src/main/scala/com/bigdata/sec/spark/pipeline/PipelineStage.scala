package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row}

trait PipelineStage {
  def name: String
  def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult
  def maxRetries: Int = 3
  def checkpointable: Boolean = true
}