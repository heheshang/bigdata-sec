package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Row, SparkSession}
import org.apache.spark.sql.types.{StringType, StructField, StructType}
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class PipelineStageSpec extends AnyFlatSpec with Matchers {

  private val spark: SparkSession = SparkSession.builder()
    .master("local[1]")
    .appName("PipelineStageSpec")
    .config("spark.ui.enabled", "false")
    .getOrCreate()

  private val schema = StructType(Seq(
    StructField("timestamp", StringType),
    StructField("src_ip", StringType),
    StructField("dst_ip", StringType),
    StructField("risk_level", StringType),
    StructField("event_type", StringType)
  ))

  private val testData = Seq(
    Row("2024-01-01T10:00:00Z", "10.0.0.1", "10.0.0.2", "HIGH", "scan"),
    Row("2024-01-01T10:01:00Z", "10.0.0.3", "10.0.0.4", null, "login"),
    Row("2024-01-01T10:02:00Z", "10.0.0.5", "10.0.0.6", "MEDIUM", "exploit")
  )

  private val testDs = spark.createDataFrame(
    spark.sparkContext.parallelize(testData),
    schema
  )

  private val ctx = PipelineContext(
    spark = spark,
    taskId = 1L,
    indexType = "test",
    basePath = "/tmp/test",
    params = Map("sourcePath" -> "/tmp/test_source", "format" -> "parquet")
  )

  "FieldNormalizeStage" should "rename timestamp to @timestamp" in {
    val stage = new FieldNormalizeStage()
    val result = stage.run(ctx.copy(stageIndex = 0), testDs)
    result.error shouldBe None
    result.data shouldBe defined
    val df = result.data.get
    df.columns should contain("@timestamp")
    df.columns should contain("src_ip")
  }

  "FieldNormalizeStage" should "not fail when columns are missing" in {
    val emptyDs = spark.createDataFrame(
      spark.sparkContext.parallelize(Seq(Row("test"))),
      StructType(Seq(StructField("unrelated", StringType)))
    )
    val stage = new FieldNormalizeStage()
    val result = stage.run(ctx.copy(stageIndex = 0), emptyDs)
    result.error should be(None)
    result.data shouldBe defined
  }

  "RuleMatchStage" should "filter out rows with null risk_level" in {
    val stage = new RuleMatchStage()
    val result = stage.run(ctx.copy(stageIndex = 0), testDs)
    result.error shouldBe None
    result.rowCount should be(2)
    val rows = result.data.get.collect()
    rows.foreach { row =>
      row.getAs[String]("risk_level") should not be null
    }
  }

  "RuleMatchStage" should "return empty when all risk_level are null" in {
    val allNullDs = spark.createDataFrame(
      spark.sparkContext.parallelize(Seq(
        Row("2024-01-01T10:00:00", null)
      )),
      StructType(Seq(
        StructField("timestamp", StringType),
        StructField("risk_level", StringType)
      ))
    )
    val stage = new RuleMatchStage()
    val result = stage.run(ctx.copy(stageIndex = 0), allNullDs)
    result.rowCount should be(0)
  }

  "PipelineStage maxRetries" should "default to 3" in {
    val stage = new LogIngestStage()
    stage.maxRetries should be(3)
  }

  "PipelineStage checkpointable" should "default to true" in {
    val stage = new LogIngestStage()
    stage.checkpointable should be(true)
  }
}