package com.bigdata.sec.spark.output

import java.time.LocalDate
import java.time.format.DateTimeFormatter

object HdfsPathBuilder {

  private val dateFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd")

  def miningOutput(basePath: String, taskId: Long, indexType: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/mining/$date/task_$taskId/$indexType"
  }

  def evidenceBundle(basePath: String, taskId: Long, indexType: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/evidence/$date/task_$taskId/$indexType"
  }

  def intermediateOutput(basePath: String, taskId: Long, stage: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/intermediate/$date/task_$taskId/$stage"
  }
}
