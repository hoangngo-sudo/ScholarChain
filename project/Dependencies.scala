// ScholarChain dependency version ledger.
//
// Owner: dependency-updater for version VALUES (see docs/agents.md).
// This file is the single version ledger for the build. Every value is an
// exact coordinate: no floating ranges, no `latest`, no `+`, and no dynamic
// revisions. Which artifacts and scopes consume these values is build
// structure and belongs to build-engineer in build.sbt.
//
// Pairing rules encoded here:
//   - Scala 3.3.x is the LTS line; build.sbt asserts the `3.3.<patch>` shape.
//   - logback 1.5.x is built against slf4j-api 2.0.x; both values are pinned.
//   - Hadoop and Spark are Provided: the EMR runtime supplies them, so the pins
//     track the EMR 7.x runtime base versions.
//   - ONE AWS SDK v2 version governs s3, dynamodb, neptunedata and s3vectors.

object Dependencies {

  /** Scala 3 LTS line. Must match `3\.3\.\d+` (asserted by the build test). */
  val scala3: String = "3.3.9"

  /** Scala 2.12 line; exists because Spark publishes no Scala 3 artifacts. */
  val scala212: String = "2.12.21"

  /** SLF4J API, Compile scope. Paired with logback 1.5.x (slf4j 2.0.x line). */
  val slf4jApi: String = "2.0.20"

  /** Logback implementation, Runtime scope. Built against slf4j-api 2.0.17. */
  val logbackClassic: String = "1.5.38"

  /** MUnit, Test scope. Published for Scala 3 (`munit_3`) and Scala 2.12 (`munit_2.12`): the
    * cross-built modules need a 2.12 test framework.
    */
  val munit: String = "1.3.6"

  /** JUnit 4, Test scope only. A pure-Java helper (no Scala binary suffix) required because
    * `MiniYARNCluster` calls `GenericTestUtils`, which uses `org.junit.Assert`, and
    * `hadoop-minicluster` does not bring JUnit transitively. It is never a production dependency.
    * The value is an exact coordinate: no ranges.
    */
  val junit: String = "4.13.2"

  /** uPickle, Compile scope. The single JSON library repo-wide. */
  val upickle: String = "4.4.3"

  /** Typesafe Config, `com.typesafe:config`. The pure-Java HOCON parser consumed by `core`; its
    * artifact name carries no Scala binary suffix, so one value serves both the Scala 3.3.9 and
    * Scala 2.12.21 lines. The value is an exact coordinate: no ranges.
    */
  val typesafeConfig: String = "1.4.9"

  /** Hadoop, Provided, for hadoop-common and hadoop-mapreduce-client-core. */
  val hadoop: String = "3.4.2"

  /** Spark, Provided, for spark-core_2.12 and spark-sql_2.12. Spark 3.5.8 publishes only `_2.12`
    * and `_2.13`, never Scala 3, so the consuming `sparkAnalytics` module runs on the Scala 2.12
    * line.
    */
  val spark: String = "3.5.8"

  /** AWS SDK v2, Compile, for s3, dynamodb, neptunedata and s3vectors. */
  val awsSdk: String = "2.57.3"

  /** sbt-scalafmt plugin. Must equal the pin in project/plugins.sbt. */
  val sbtScalafmt: String = "2.6.2"
}
