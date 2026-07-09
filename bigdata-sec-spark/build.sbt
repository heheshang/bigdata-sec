name := "bigdata-sec-spark"
version := "1.0.0-SNAPSHOT"
scalaVersion := "2.12.18"

libraryDependencies ++= Seq(
  "org.apache.spark" %% "spark-core" % "3.5.0" % "provided",
  "org.apache.spark" %% "spark-sql" % "3.5.0" % "provided",
  "org.scalatest" %% "scalatest" % "3.2.17" % "test"
)