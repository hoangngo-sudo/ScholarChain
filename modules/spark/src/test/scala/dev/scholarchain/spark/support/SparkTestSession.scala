package dev.scholarchain.spark.support

import java.io.File

import org.apache.spark.sql.SparkSession

/** The one place a local [[SparkSession]] is configured for the Spark suites.
  *
  * Every setting here exists for a reason that is written down, because a test session that
  * silently differs from the production session proves less than it claims:
  *
  *   - `master=local[2]` - two local worker threads, so a test can observe more than one partition
  *     being executed. `local[1]` would let a partitioning bug pass as "it ran".
  *   - `spark.ui.enabled=false` - no Jetty UI thread, no port, no bind attempt inside CI.
  *   - `spark.driver.host` / `spark.driver.bindAddress` = `127.0.0.1` - the driver binds loopback
  *     only. Without both, Spark may try to resolve and bind a host name that the sandbox refuses,
  *     which fails at session start rather than in a test.
  *   - `spark.sql.shuffle.partitions=4` - a fixed, small shuffle width. The Spark default (200)
  *     would make every join in a five-row fixture start 200 tasks, which is neither fast nor
  *     reproducible in a report.
  *   - warehouse and embedded-metastore paths under `target/` - the session writes no state
  *     anywhere near version-controlled sources.
  *
  * `spark.stop()` is called from [[SparkSuite.afterAll]]; the session is never shut down by a test
  * body, and it is never reused across suites, so one suite cannot inherit another's catalog.
  */
object SparkTestSession {

  /** The fixed master string. Bounded, two threads, loopback only. */
  val Master: String = "local[2]"

  /** Fixed shuffle width shared by every suite. */
  val ShufflePartitions: Int = 4

  /** Directory under which the warehouse and the embedded metastore live.
    *
    * The forked test JVM starts in the project base directory (`modules/spark`), so this resolves
    * to `modules/spark/target/...`, which is git-ignored and safe to delete between runs.
    */
  def targetRoot: File =
    new File(new File(sys.props.getOrElse("user.dir", ".")), "target").getAbsoluteFile

  /** Start a local session. The caller owns it and must call `stop()`. */
  def create(appName: String): SparkSession = {
    val root = targetRoot
    val warehouse = new File(root, "spark-warehouse")
    val metastore = new File(root, "spark-metastore")
    warehouse.mkdirs()
    metastore.mkdirs()
    val session = SparkSession
      .builder()
      .appName(appName)
      .master(Master)
      .config("spark.ui.enabled", "false")
      .config("spark.driver.host", "127.0.0.1")
      .config("spark.driver.bindAddress", "127.0.0.1")
      .config("spark.sql.shuffle.partitions", ShufflePartitions.toString)
      .config("spark.sql.warehouse.dir", warehouse.getAbsolutePath)
      .config("javax.jdo.option.ConnectionURL", metastoreUrl(metastore))
      // Explicit, and spelled exactly as Spark's own config validates it
      // (`hive` or `in-memory`). A test session must not depend on the Spark
      // default of the day, and `hive` would start an embedded Derby that the
      // suites do not need.
      .config("spark.sql.catalogImplementation", "in-memory")
      .config("spark.sql.adaptive.enabled", "false")
      .config("spark.ui.showConsoleProgress", "false")
      .getOrCreate()
    session.sparkContext.setLogLevel("WARN")
    session
  }

  private def metastoreUrl(metastore: File): String =
    "jdbc:derby:;databaseName=" + new File(
      metastore,
      "metastore_db"
    ).getAbsolutePath + ";create=true"
}

/** Base trait for every Spark suite: one session per suite, stopped in teardown.
  *
  * `spark` is a `val` read from a `var` so a test body can `import spark.implicits._`; a `var`
  * identifier is not stable enough for an implicit import.
  */
trait SparkSuite extends munit.FunSuite {

  private var started: SparkSession = _

  /** The session of this suite. Throws if used before [[beforeAll]] ran. */
  protected def session: SparkSession = {
    if (started == null) {
      throw new IllegalStateException("the Spark session is not started yet")
    }
    started
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    started = SparkTestSession.create(getClass.getName)
  }

  override def afterAll(): Unit =
    try {
      if (started != null) {
        started.stop()
        started = null
      }
    } finally super.afterAll()
}
