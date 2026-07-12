package com.bigdata.sec.spark.jobs

import com.bigdata.sec.spark.pipeline._
import org.apache.spark.sql.SparkSession
import org.slf4j.LoggerFactory

case class JobConfig(
  taskId: Long = 0,
  indexType: String = "",
  sourcePath: String = "",
  basePath: String = "/data/sec",
  shufflePartitions: Int = 200,
  master: String = "yarn"
)

object LogMiningJob {

  private val log = LoggerFactory.getLogger(getClass)

  def main(args: Array[String]): Unit = {
    val config = parseArgs(args)
    if (config.taskId == 0) {
      log.error("Usage: LogMiningJob --taskId <id> --indexType <type> [--sourcePath <path>] [--basePath <path>]")
      System.exit(1)
    }

    log.info(s"Spark job starting: taskId=${config.taskId} indexType=${config.indexType} sourcePath=${config.sourcePath} master=${config.master}")

    var spark: SparkSession = null
    try {
      spark = SparkSession.builder()
        .appName(s"LogMining-${config.taskId}")
        .master(config.master)
        .config("spark.sql.adaptive.enabled", "true")
        .config("spark.sql.adaptive.coalescePartitions.enabled", "true")
        .config("spark.sql.adaptive.skewJoin.enabled", "true")
        .config("spark.sql.shuffle.partitions", config.shufflePartitions)
        .config("spark.speculation", "false")
        .config("spark.sql.adaptive.advisoryPartitionSizeInBytes", "64m")
        .getOrCreate()

      val ctx = PipelineContext(
        spark = spark,
        taskId = config.taskId,
        indexType = config.indexType,
        basePath = config.basePath,
        params = Map("sourcePath" -> config.sourcePath)
      )

      val pipeline = PipelineConfig(
        stages = List(new LogIngestStage, new FieldNormalizeStage, new RuleMatchStage),
        onFailure = RetryOnFailure,
        onZeroRows = AbortOnZeroRows
      )

      val orchestrator = new PipelineOrchestrator()
      log.info(s"Pipeline execution start: ${pipeline.stages.size} stages")
      val results = orchestrator.execute(ctx, pipeline)

      results.foreach { r =>
        if (r.error.isEmpty) {
          log.info(s"Stage result OK: rows=${r.rowCount}")
        } else {
          log.warn(s"Stage result FAIL: rows=${r.rowCount} error=${r.error.getOrElse("")}")
        }
      }

      val hasErrors = results.exists(_.error.isDefined)
      log.info(s"Spark job finished: taskId=${config.taskId} hasErrors=$hasErrors")
      if (hasErrors) System.exit(2)
    } finally {
      if (spark != null) {
        log.info("Stopping Spark session")
        spark.stop()
      }
    }
  }

  private[jobs] def parseArgs(args: Array[String]): JobConfig = {
    var config = JobConfig()
    args.sliding(2, 2).foreach {
      case Array("--taskId", v)          => config = config.copy(taskId = v.toLong)
      case Array("--indexType", v)       => config = config.copy(indexType = v)
      case Array("--sourcePath", v)      => config = config.copy(sourcePath = v)
      case Array("--basePath", v)        => config = config.copy(basePath = v)
      case Array("--shufflePartitions", v) => config = config.copy(shufflePartitions = v.toInt)
      case Array("--master", v)          => config = config.copy(master = v)
      case _ =>
    }
    config
  }
}
