package com.bigdata.sec.spark.pipeline

sealed trait FailureStrategy
case object RetryOnFailure extends FailureStrategy
case object SkipOnFailure extends FailureStrategy
case object AbortOnFailure extends FailureStrategy

sealed trait ZeroRowStrategy
case object AbortOnZeroRows extends ZeroRowStrategy
case object WarnOnZeroRows extends ZeroRowStrategy
case object SkipOnZeroRows extends ZeroRowStrategy

case class PipelineConfig(
  stages: List[PipelineStage],
  parallelStages: List[List[PipelineStage]] = Nil,
  onFailure: FailureStrategy = RetryOnFailure,
  onZeroRows: ZeroRowStrategy = AbortOnZeroRows,
  checkpointDir: Option[String] = None
)
