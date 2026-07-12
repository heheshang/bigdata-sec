package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row}
import org.slf4j.LoggerFactory

import scala.util.{Failure, Success, Try}

class PipelineOrchestrator {

  private val log = LoggerFactory.getLogger(getClass)
  private val defaultBackoffs = Seq(1, 5, 15)

  def execute(ctx: PipelineContext, config: PipelineConfig): List[PipelineResult] = {
    log.info(s"Pipeline execute: taskId=${ctx.taskId} indexType=${ctx.indexType} stages=${config.stages.map(_.name)}")
    val stages = config.stages.zipWithIndex
    stages.foldLeft(List.empty[PipelineResult]) { case (results, (stage, idx)) =>
      val lastData = results.lastOption.flatMap(_.data)
      val lastRowCount = results.lastOption.map(_.rowCount).getOrElse(0L)
      val updatedCtx = ctx.copy(stageIndex = idx)

      val result = attemptStage(stage, updatedCtx, lastData, lastRowCount)

      result.data.foreach { ds =>
        val count = ds.count()
        if (count == 0) {
          val msg = s"Stage '${stage.name}' produced 0 rows"
          config.onZeroRows match {
            case AbortOnZeroRows =>
              log.warn(s"Zero rows in stage '${stage.name}', aborting pipeline")
              return results :+ result.copy(rowCount = count, error = Some(msg))
            case WarnOnZeroRows =>
              log.warn(s"Zero rows in stage '${stage.name}', continuing")
            case SkipOnZeroRows =>
          }
        }
      }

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
        val backoff = if (attempt - 1 < defaultBackoffs.length) defaultBackoffs(attempt - 1) else 30
        log.info(s"Retry ${attempt + 1} for stage '${stage.name}': backoff=${backoff}s")
        Thread.sleep(backoff * 1000L)
      }
      Try {
        val start = System.currentTimeMillis()
        val result = stage.run(ctx, input.getOrElse(ctx.spark.emptyDataFrame))
        val elapsed = System.currentTimeMillis() - start
        (result, elapsed)
      } match {
        case Success((result, elapsed)) =>
          val rowCount = result.data.map(_.count()).getOrElse(0L)
          log.info(s"Stage '${stage.name}' completed: attempt=${attempt + 1} rows=$rowCount elapsed=${elapsed}ms")
          return PipelineResult(
            data = result.data,
            rowCount = rowCount,
            error = None,
            checkpointPath = if (stage.checkpointable) Some(ctx.stagePath(stage.name)) else None
          )
        case Failure(e) =>
          lastError = Some(e.getMessage)
          log.warn(s"Stage '${stage.name}' attempt ${attempt + 1} failed: ${e.getMessage}")
      }
    }
    log.error(s"Stage '${stage.name}' failed after ${stage.maxRetries} attempts: ${lastError.getOrElse("unknown")}")
    PipelineResult(data = None, rowCount = 0, error = lastError)
  }
}
