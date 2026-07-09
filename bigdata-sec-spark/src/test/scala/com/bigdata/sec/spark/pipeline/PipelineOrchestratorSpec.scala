package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row, SparkSession}
import org.apache.spark.sql.types.{StringType, StructField, StructType}
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class PipelineOrchestratorSpec extends AnyFlatSpec with Matchers {

  private val spark: SparkSession = SparkSession.builder()
    .master("local[1]")
    .appName("PipelineOrchestratorSpec")
    .config("spark.ui.enabled", "false")
    .getOrCreate()

  private val schema = StructType(Seq(
    StructField("value", StringType)
  ))

  private val testData = Seq(Row("a"), Row("b"), Row("c"))

  private val testDs = spark.createDataFrame(
    spark.sparkContext.parallelize(testData),
    schema
  )

  private val ctx = PipelineContext(
    spark = spark,
    taskId = 1L,
    indexType = "test",
    basePath = "/tmp/test_orchestrator",
    params = Map.empty
  )

  private def passStage(name: String): PipelineStage = new PipelineStage {
    override def name: String = name
    override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
      PipelineResult(data = Some(input), rowCount = input.count())
    }
    override def checkpointable: Boolean = false
  }

  private def emptyStage(name: String): PipelineStage = new PipelineStage {
    override def name: String = name
    override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
      val empty = spark.createDataFrame(
        spark.sparkContext.emptyRDD[Row],
        input.schema
      )
      PipelineResult(data = Some(empty), rowCount = 0)
    }
    override def checkpointable: Boolean = false
  }

  private def flakyStage(name: String, failCount: Int): PipelineStage = new PipelineStage {
    private val counter = new java.util.concurrent.atomic.AtomicInteger(0)
    override def name: String = name
    override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
      if (counter.getAndIncrement() < failCount) {
        throw new RuntimeException("Intentional failure")
      }
      PipelineResult(data = Some(input), rowCount = input.count())
    }
    override def maxRetries: Int = failCount + 1
    override def checkpointable: Boolean = false
  }

  private def failStage(name: String): PipelineStage = new PipelineStage {
    override def name: String = name
    override def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult = {
      throw new RuntimeException("Always fails")
    }
    override def maxRetries: Int = 2
    override def checkpointable: Boolean = false
  }

  "PipelineOrchestrator" should "execute stages serially" in {
    val orchestrator = new PipelineOrchestrator()
    val config = PipelineConfig(
      stages = List(passStage("s1"), passStage("s2"), passStage("s3"))
    )
    val results = orchestrator.execute(ctx, config)
    results should have size 3
    results.foreach(r => r.error shouldBe None)
    results.last.rowCount shouldBe 3
  }

  it should "abort on zero rows with AbortOnZeroRows" in {
    val orchestrator = new PipelineOrchestrator()
    val config = PipelineConfig(
      stages = List(passStage("s1"), emptyStage("s2"), passStage("s3")),
      onZeroRows = AbortOnZeroRows
    )
    val results = orchestrator.execute(ctx, config)
    results should have size 2
    results.last.error shouldBe defined
    results.last.error.get should include("produced 0 rows")
  }

  it should "warn on zero rows and continue with WarnOnZeroRows" in {
    val orchestrator = new PipelineOrchestrator()
    val config = PipelineConfig(
      stages = List(passStage("s1"), emptyStage("s2"), passStage("s3")),
      onZeroRows = WarnOnZeroRows
    )
    val results = orchestrator.execute(ctx, config)
    results should have size 3
    results.foreach(r => r.error shouldBe None)
  }

  it should "retry on failure and succeed on subsequent attempt" in {
    val orchestrator = new PipelineOrchestrator()
    val config = PipelineConfig(
      stages = List(flakyStage("s1", 1))
    )
    val results = orchestrator.execute(ctx, config)
    results should have size 1
    results.head.error shouldBe None
    results.head.rowCount shouldBe 3
  }

  it should "abort on failure with AbortOnFailure" in {
    val orchestrator = new PipelineOrchestrator()
    val config = PipelineConfig(
      stages = List(passStage("s1"), failStage("s2"), passStage("s3")),
      onFailure = AbortOnFailure
    )
    val results = orchestrator.execute(ctx, config)
    results should have size 2
    results.last.error shouldBe defined
    results.last.error.get should include("Always fails")
  }
}
