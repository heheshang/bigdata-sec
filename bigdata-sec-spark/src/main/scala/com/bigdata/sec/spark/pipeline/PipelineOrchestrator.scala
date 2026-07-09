package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row}

import scala.util.{Failure, Success, Try}

case class StageMetrics(
  stageName: String,
  inputRows: Long,
  outputRows: Long,
  durationMs: Long,
  error: Option[String]
)

class PipelineOrchestrator {

  def execute(ctx: PipelineContext, config: PipelineConfig): List[PipelineResult] = {
    val stages = config.stages.zipWithIndex
    stages.foldLeft(List.empty[PipelineResult]) { case (results, (stage, idx)) =>
      val lastData = results.lastOption.flatMap(_.data)
      val lastRowCount = results.lastOption.map(_.rowCount).getOrElse(0L)
      val updatedCtx = ctx.copy(stageIndex = idx)

      val result = attemptStage(stage, updatedCtx, lastData, lastRowCount)

      // D4: Zero-row detection
      result.data.foreach { ds =>
        val count = ds.count()
        if (count == 0) {
          val msg = s"Stage '${stage.name}' produced 0 rows"
          config.onZeroRows match {
            case AbortOnZeroRows =>
              return results :+ result.copy(error = Some(msg))
            case WarnOnZeroRows =>
              println(s"[WARN] $msg — continuing")
            case SkipOnZeroRows => // silent
          }
        }
      }

      // Checkpoint
      if (stage.checkpointable && result.data.isDefined && result.error.isEmpty) {
        val cpPath = ctx.stagePath(stage.name)
        result.data.get.write.mode("overwrite").parquet(cpPath)
      }

      result.error match {
        case Some(_) if config.onFailure == AbortOnFailure => return results :+ result
        case _ => results :+ result
      }
    }
  }

  private def attemptStage(
    stage: PipelineStage,
    ctx: PipelineContext,
    input: Option[Dataset[Row]],
    inputRowCount: Long
  ): PipelineResult = {
    var lastError: Option[String] = None
    for (attempt <- 0 until stage.maxRetries) {
      if (attempt > 0) {
        val backoff = Seq(1, 5, 15)(attempt - 1)
        Thread.sleep(backoff * 1000L)
      }
      Try {
        val start = System.currentTimeMillis()
        val result = stage.run(ctx, input.getOrElse(ctx.spark.emptyDataFrame))
        val elapsed = System.currentTimeMillis() - start
        (result, elapsed)
      } match {
        case Success((result, _)) =>
          return PipelineResult(
            data = result.data,
            rowCount = result.rowCount,
            error = None,
            checkpointPath = if (stage.checkpointable) Some(ctx.stagePath(stage.name)) else None
          )
        case Failure(e) =>
          lastError = Some(e.getMessage)
      }
    }
    PipelineResult(data = None, rowCount = 0, error = lastError)
  }
}
