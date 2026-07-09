package com.bigdata.sec.spark

import org.apache.spark.sql.SparkSession

object SparkJobApp {
  def main(args: Array[String]): Unit = {
    val spark = SparkSession.builder()
      .appName("BigDataSecSparkJob")
      .getOrCreate()

    println("BigDataSec Spark Job started.")

    spark.stop()
  }
}