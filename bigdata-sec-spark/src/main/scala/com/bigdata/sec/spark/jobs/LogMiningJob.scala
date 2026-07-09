package com.bigdata.sec.spark.jobs

import com.bigdata.sec.spark.pipeline._
import org.apache.spark.sql.SparkSession

case class JobConfig(
  taskId: Long = 0,
  indexType: String = "",
  sourcePath: String = "",
  basePath: String = "/data/sec",
  shufflePartitions: Int = 200,
  master: String = "yarn"
)

object LogMiningJob {

  def main(args: Array[String]): Unit = {
    val config = parseArgs(args)
    if (config.taskId == 0) {
      System.err.println("Usage: LogMiningJob --taskId <id> --indexType <type> [--sourcePath <path>] [--basePath <path>]")
      System.exit(1)
    }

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
      val results = orchestrator.execute(ctx, pipeline)

      results.foreach { r =>
        println(s"[${if (r.error.isEmpty) "OK" else "FAIL"}] rows=${r.rowCount} ${r.error.getOrElse("")}")
      }

      val hasErrors = results.exists(_.error.isDefined)
      if (hasErrors) System.exit(2)
    } finally {
      if (spark != null) spark.stop()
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
