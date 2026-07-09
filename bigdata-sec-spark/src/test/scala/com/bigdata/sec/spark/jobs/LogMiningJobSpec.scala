package com.bigdata.sec.spark.jobs

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class LogMiningJobSpec extends AnyFlatSpec with Matchers {

  "parseArgs" should "extract all CLI parameters" in {
    val args = Array(
      "--taskId", "42",
      "--indexType", "ids",
      "--sourcePath", "/data/input",
      "--basePath", "/data/custom",
      "--shufflePartitions", "128",
      "--master", "local[2]"
    )
    val config = LogMiningJob.parseArgs(args)
    config.taskId shouldBe 42L
    config.indexType shouldBe "ids"
    config.sourcePath shouldBe "/data/input"
    config.basePath shouldBe "/data/custom"
    config.shufflePartitions shouldBe 128
    config.master shouldBe "local[2]"
  }

  it should "return default config when args are empty" in {
    val config = LogMiningJob.parseArgs(Array.empty[String])
    config.taskId shouldBe 0L
    config.indexType shouldBe ""
    config.sourcePath shouldBe ""
    config.basePath shouldBe "/data/sec"
    config.shufflePartitions shouldBe 200
    config.master shouldBe "yarn"
  }

  it should "partial override with only taskId and indexType" in {
    val config = LogMiningJob.parseArgs(Array("--taskId", "99", "--indexType", "dns"))
    config.taskId shouldBe 99L
    config.indexType shouldBe "dns"
    config.sourcePath shouldBe ""
    config.basePath shouldBe "/data/sec"
    config.shufflePartitions shouldBe 200
    config.master shouldBe "yarn"
  }
}
