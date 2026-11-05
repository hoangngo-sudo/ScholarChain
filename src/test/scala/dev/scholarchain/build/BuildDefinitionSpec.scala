package dev.scholarchain.build

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

/** Build-definition assertions.
  *
  * These tests exist so `sbt check` gates on a real, passing test suite before the repository is
  * declared healthy. They assert build policy only: no application behaviour, no network, no AWS,
  * no credentials.
  */
class BuildDefinitionSpec extends munit.FunSuite {

  private def repositoryRoot(): Path = {
    var current = Path.of(sys.props("user.dir")).toAbsolutePath.normalize()
    while (current != null && !Files.isRegularFile(current.resolve("build.sbt"))) {
      current = current.getParent
    }
    assert(current != null, "build.sbt not found above the test working directory")
    current
  }

  private val root = repositoryRoot()

  /** A build fact injected by build.sbt into this forked JVM. */
  private def buildFact(key: String): String =
    sys.props.getOrElse(
      key,
      fail(s"$key is not set on the forked test JVM; build.sbt must inject it")
    )

  /** `project -> (active scalaVersion, declared crossScalaVersions)`, parsed from
    * `-Dscholarchain.cross.matrix`, i.e. from the live build settings.
    */
  private def crossMatrix(): Map[String, (String, Seq[String])] =
    buildFact("scholarchain.cross.matrix")
      .split(';')
      .filter(_.nonEmpty)
      .map { entry =>
        val Array(name, rest) = entry.split("=", 2)
        val Array(active, declared) = rest.split("\\|", 2)
        name -> (active, declared.split("\\+").toSeq.filter(_.nonEmpty))
      }
      .toMap

  private val scala3Line = """3\.3\.\d+""".r
  private val scala212Line = """2\.12\.\d+""".r

  /** The Phase 6 Spark forked-JVM option set, stated independently of build.sbt.
    *
    * These are the options JDK 17 encapsulation, Spark/Netty/Kryo reflection and the heap policy
    * require (work order S0, `docs/agent-runs/phase-06/work-order.md`). A build that drops one of
    * them, or applies the policy to the wrong scope, fails here rather than later inside a
    * `SparkSession`.
    */
  private val requiredSparkJvmOptions = Seq(
    "-Xms512m",
    "-Xmx4g",
    "-XX:MaxMetaspaceSize=1g",
    "-Dio.netty.tryReflectionSetAccessible=true",
    "--add-opens=java.base/java.lang=ALL-UNNAMED",
    "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
    "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
    "--add-opens=java.base/java.io=ALL-UNNAMED",
    "--add-opens=java.base/java.net=ALL-UNNAMED",
    "--add-opens=java.base/java.nio=ALL-UNNAMED",
    "--add-opens=java.base/java.util=ALL-UNNAMED",
    "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
    "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
    "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
    "--add-opens=java.base/sun.nio.cs=ALL-UNNAMED",
    "--add-opens=java.base/sun.security.action=ALL-UNNAMED",
    "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED"
  )

  /** A build fact holding a comma-separated `javaOptions` list. */
  private def jvmOptionsFact(key: String): Seq[String] =
    buildFact(key).split(',').toSeq.filter(_.nonEmpty)

  test("authority module directories exist") {
    val directories = Seq(
      "modules/core",
      "modules/hadoop",
      "modules/entity-resolution",
      "modules/spark",
      "modules/storage",
      "modules/rag",
      "modules/services",
      "tests"
    )
    val missing = directories.filterNot(dir => Files.isDirectory(root.resolve(dir)))
    assertEquals(missing, Seq.empty[String], s"missing authority directories under $root")
  }

  test(".gitignore excludes the test-run marker and build outputs") {
    val ignored = Files.readAllLines(root.resolve(".gitignore")).asScala.map(_.trim).toSet
    val required = Set(
      "target/",
      "project/target/",
      "project/project/",
      ".bsp/",
      ".metals/",
      ".scala-build/",
      // Both control planes read their own marker path.
      ".github/.last-test-run",
      ".claude/.last-test-run"
    )
    assertEquals(required.diff(ignored), Set.empty[String], "missing .gitignore entries")
  }

  test(".scalafmt.conf pins a formatter version and the Scala 3 dialect") {
    val config = Files.readAllLines(root.resolve(".scalafmt.conf")).asScala.mkString("\n")
    assert(
      config.linesIterator.exists(_.trim.matches("""version\s*=\s*"\d+\.\d+\.\d+"""")),
      "scalafmt version must be pinned to an exact x.y.z string"
    )
    assert(
      config.linesIterator.exists(_.trim == "runner.dialect = scala3"),
      "runner.dialect must be scala3"
    )
  }

  test("tests run on an exact Scala 3.3.x LTS compiler") {
    // `scala.util.Properties.versionNumberString` reports the Scala 2.13
    // standard library that scala3-library is built against, so it cannot
    // observe the Scala 3 compiler. The value below is injected by build.sbt as
    // `-Dscholarchain.scala.version=${scalaVersion.value}` into the forked test
    // JVM: it is the build's own input, not a literal in this file.
    val key = "scholarchain.scala.version"
    val version = sys.props.getOrElse(
      key,
      fail(s"$key is not set on the forked test JVM; build.sbt must inject scalaVersion.value")
    )
    assert(
      version.matches("""3\.3\.\d+"""),
      s"expected an exact Scala 3.3.x LTS compiler version from build.sbt, found $version"
    )
  }

  test("core and entityResolution are cross-built for both the 3.3.x and 2.12.x lines") {
    val matrix = crossMatrix()
    Seq("core", "entityResolution").foreach { name =>
      val (active, cross) = matrix.getOrElse(
        name,
        fail(s"$name is missing from -Dscholarchain.cross.matrix: $matrix")
      )
      assert(
        scala3Line.matches(active),
        s"$name must default to the Scala 3.3.x line, found $active"
      )
      assertEquals(
        cross.count(scala3Line.matches),
        1,
        s"$name must declare exactly one Scala 3.3.x line, found $cross"
      )
      assertEquals(
        cross.count(scala212Line.matches),
        1,
        s"$name must declare exactly one Scala 2.12.x line (sparkAnalytics depends on it), found $cross"
      )
    }
  }

  test("sparkAnalytics is 2.12-only and no Scala 3-only project claims a 2.12 line") {
    val matrix = crossMatrix()
    val (sparkActive, sparkCross) = matrix.getOrElse(
      "sparkAnalytics",
      fail(s"sparkAnalytics is missing from -Dscholarchain.cross.matrix: $matrix")
    )
    assert(
      scala212Line.matches(sparkActive),
      s"sparkAnalytics must run on the Scala 2.12 line, found $sparkActive"
    )
    assertEquals(
      sparkCross.count(scala212Line.matches),
      1,
      s"sparkAnalytics must declare exactly one Scala 2.12 line, found $sparkCross"
    )
    assert(
      !sparkCross.exists(_.startsWith("3.")),
      s"sparkAnalytics must not declare a Scala 3 line (Spark publishes none), found $sparkCross"
    )

    Seq("hadoop", "storage", "rag", "services", "tests", "root").foreach { name =>
      val (active, cross) = matrix.getOrElse(
        name,
        fail(s"$name is missing from -Dscholarchain.cross.matrix: $matrix")
      )
      assert(
        scala3Line.matches(active),
        s"$name must stay on the Scala 3.3.x line, found $active"
      )
      assert(
        cross.forall(version => !scala212Line.matches(version)),
        s"$name must not declare a Scala 2.12 line, found $cross"
      )
    }
  }

  test("Spark artefacts are resolved through `%%` and stay Provided") {
    // The build injects the coordinates exactly as declared in build.sbt. A
    // reverted `_2.13` (or `_2.12`) suffix literal shows up as part of the
    // artefact name with crossVersion `disabled`; a dropped scope shows as
    // `compile` instead of `provided`.
    val declared = buildFact("scholarchain.spark.deps")
      .split(',')
      .filter(_.nonEmpty)
      .toSeq
    assertEquals(
      declared,
      Seq("spark-core:binary:provided", "spark-sql:binary:provided"),
      s"sparkAnalytics must consume cross-published Spark artefacts as Provided: $declared"
    )
    assert(
      !declared.exists(_.contains("_2.13")),
      s"a hard-coded Scala suffix literal survived in build.sbt: $declared"
    )
  }

  test("the cross-module `tests` project does not depend on sparkAnalytics") {
    val edges = buildFact("scholarchain.tests.edges").split(',').filter(_.nonEmpty).toSet
    assertEquals(
      edges,
      Set(
        "tests->core",
        "tests->hadoop",
        "tests->entityResolution",
        "tests->storage",
        "tests->rag",
        "tests->services"
      ),
      "`tests` is Scala 3.3.x only; a Scala 2.12-only sparkAnalytics cannot share its classpath"
    )
  }

  test("sparkAnalytics Test and Contract forked JVMs carry the Spark JVM policy") {
    // The facts are read from the scoped settings themselves, so a policy that
    // is declared but applied to only one scope (or replaced instead of
    // appended) is caught here.
    Seq(
      "scholarchain.spark.test.jvm" -> "sparkAnalytics/Test",
      "scholarchain.spark.contract.jvm" -> "sparkAnalytics/Contract"
    ).foreach { case (key, scope) =>
      val applied = jvmOptionsFact(key)
      val missing = requiredSparkJvmOptions.filterNot(applied.contains)
      assertEquals(
        missing,
        Seq.empty[String],
        s"$scope must carry every required Spark JVM option; applied=$applied"
      )
      assert(
        applied.contains("-Xmx4g"),
        s"$scope must set an explicit max heap, found: $applied"
      )
      // `++=` must not have replaced the option added by commonSettings /
      // contractSettings: both scopes stay observable as this build's input.
      assert(
        applied.exists(_.startsWith("-Dscholarchain.scala.version=")),
        s"$scope lost the -Dscholarchain.scala.version option: $applied"
      )
    }
  }

  test("the Spark forked-JVM policy does not leak into a Scala 3 project") {
    // `tests` is Scala 3.3.x only. It must keep its normal forked JVM: the
    // Spark `--add-opens` set and fixed heap belong to `sparkAnalytics` alone.
    val applied = jvmOptionsFact("scholarchain.tests.test.jvm")
    val leaked = requiredSparkJvmOptions.filter(applied.contains)
    assertEquals(leaked, Seq.empty[String], s"tests/Test inherited Spark JVM options: $applied")
    assert(
      applied.exists(_.startsWith("-Dscholarchain.scala.version=3.")),
      s"tests/Test must keep its Scala 3 scalaVersion option: $applied"
    )
  }
}
