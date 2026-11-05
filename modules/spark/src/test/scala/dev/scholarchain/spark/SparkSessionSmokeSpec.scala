package dev.scholarchain.spark

import dev.scholarchain.spark.support.SparkSuite
import dev.scholarchain.spark.support.SparkTestSession

/** First executable proof that local Spark runs inside the forked test JVM.
  *
  * The suite does not only open a session: it runs a real transformation whose result is wrong if
  * only one partition executed, so a session that silently degrades to a single-partition
  * `local[1]` driver fails here instead of passing by accident.
  */
class SparkSessionSmokeSpec extends SparkSuite {

  test("a local SparkSession starts with the configured master and shuffle width") {
    val local = session
    assert(
      local.sparkContext.master.startsWith("local[2]"),
      "expected a local[2] master, found " + local.sparkContext.master
    )
    assert(
      local.version.startsWith("3.5."),
      "expected the Spark 3.5 line from the ledger, found " + local.version
    )
    assertEquals(local.conf.get("spark.sql.shuffle.partitions"), "4")
    assertEquals(local.conf.get("spark.ui.enabled"), "false")
    assertEquals(local.conf.get("spark.driver.bindAddress"), "127.0.0.1")
    println("S1 spark version=" + local.version + " master=" + local.sparkContext.master)
  }

  test("a DataFrame aggregation over four partitions runs as a distributed job") {
    val local = session
    val rows = local.range(0L, 10000L, 1L, SparkTestSession.ShufflePartitions)
    assertEquals(rows.rdd.getNumPartitions, SparkTestSession.ShufflePartitions)
    val perPartition = rows.rdd
      .mapPartitionsWithIndex((index, iterator) => Iterator.single((index, iterator.size)))
      .take(SparkTestSession.ShufflePartitions)
      .sortBy(entry => entry._1)
    assertEquals(perPartition.length, SparkTestSession.ShufflePartitions)
    assert(perPartition.forall(entry => entry._2 > 0), "every partition must carry rows")
    assertEquals(perPartition.map(entry => entry._2.toLong).sum, 10000L)
    val total = rows.selectExpr("sum(id)").take(1)(0).getLong(0)
    assertEquals(total, 10000L * 9999L / 2L)
  }

  test("an RDD reduction with a shuffled key aggregation returns the expected counts") {
    val local = session
    val numbers = local.sparkContext.parallelize(1 to 1000, SparkTestSession.ShufflePartitions)
    val sum = numbers.map(value => value.toLong * 2L).reduce((left, right) => left + right)
    assertEquals(sum, 1000L * 1001L)
    val byRemainder = numbers
      .map(value => (value % 5, 1L))
      .reduceByKey((left, right) => left + right)
      .take(5)
      .sortBy(entry => entry._1)
    assertEquals(byRemainder.map(entry => entry._1).toList, List(0, 1, 2, 3, 4))
    assertEquals(byRemainder.map(entry => entry._2).sum, 1000L)
  }
}
