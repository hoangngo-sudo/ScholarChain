// ScholarChain - executable build policy.
//
// Owner: build-engineer (see docs/agents.md). This file defines structure only:
// language version, module graph, dependency scopes, formatting, test gating and
// packaging. It contains no application logic, no secrets, no cloud endpoint and
// no deployment procedure.
//
// Version values are NOT defined here. Every version string is read from
// project/Dependencies.scala, which is owned by dependency-updater. This file
// must keep compiling unchanged when a version value is bumped there.
//
// Module graph (one-way, acyclic; enforced at task time by
// `validateModuleGraph` and at load time by sbt's own cycle detection). The
// build is a CROSS-BUILD: `core` and `entityResolution` compile for both Scala
// 3.3.x and Scala 2.12.x, `sparkAnalytics` is Scala 2.12 only, everything else
// is Scala 3.3.x only.
//
//   project           -> may depend on                       -> Scala lines
//   core              -> (nothing inside ScholarChain)       -> 3.3.x, 2.12.x
//   hadoop            -> core                                -> 3.3.x
//   entityResolution  -> core                                -> 3.3.x, 2.12.x
//   sparkAnalytics    -> core, entityResolution              -> 2.12.x only
//   storage           -> core                                -> 3.3.x
//   rag               -> core, storage                       -> 3.3.x
//   services          -> core, rag, storage                  -> 3.3.x
//   tests             -> all production modules EXCEPT       -> 3.3.x
//                        sparkAnalytics, test scope only
//
// `root` aggregates the Scala 3 line only: `sparkAnalytics` is buildable just
// inside the 2.12 line, so it is compiled and tested by that block of `check`
// instead of by aggregation.
//
// ---------------------------------------------------------------------------
// CROSS-BUILD COMMAND REQUIREMENT -- READ BEFORE RUNNING A SPARK TASK
//
// A bare `sbt compile` / `sbt test` at the root is NOT a cross-build proof:
// root aggregation excludes `sparkAnalytics`, so those commands can be green
// while the Scala 2.12 line was never touched.
//
// A bare `sbt sparkAnalytics/...` in the default session fails too: the default
// session leaves `core`/`entityResolution` on Scala 3.3.x, so sbt tries to
// resolve the unpublished external artifact `scholarchain-core_2.12`. Switch
// the whole build first:
//
//   sbt "++2.12.21" "sparkAnalytics/Compile/compile"
//
// The version literal above is `Dependencies.scala212`; do not change it here.
// The repository gate already performs the switch:
//
//   sbt check
//
// `sparkAnalytics / update` installs an executable guard that fails with this
// instruction when a Spark task is attempted while the internal dependencies
// are on another line. The guard is implemented on `update`, the first task
// that would otherwise emit the confusing resolution error.
// ---------------------------------------------------------------------------
//
// An edge is legal only when the consumer's Scala line is also provided by the
// dependency (`validateModuleGraph` checks this from the live cross matrix).
// Spark publishes no Scala 3 artifacts, which is why the Spark jobs are Scala
// 2.12 and why `core`/`entityResolution` are cross-published.
//
// Environment input surface: none. The build reads no environment variable and
// no system property other than `java.home` (the JDK running sbt), which pins
// the forked test JVM to that same JDK. The `sbt` launcher wrapper supplied by
// the toolchain sets JAVA_HOME/PATH; that is a launcher concern, not a build
// input.

import java.time.Instant

import org.scalafmt.sbt.ScalafmtPlugin
import sbt.librarymanagement.UpdateReport

ThisBuild / organization := "dev.scholarchain"
ThisBuild / version := "0.1.0-SNAPSHOT"
ThisBuild / scalaVersion := Dependencies.scala3

// ---------------------------------------------------------------------------
// Cross-build policy.
//
// Status of amendment 02: the human decision is RECORDED as RATIFIED in
// docs/agent-runs/phase-02/human-gate-02.md, but that gate's verbatim
// statement, accepted commit hash and signature are still blank and the
// amendment text in docs/agent-runs/phase-02/proposed-amendment-02.diff has
// NOT yet been applied to CLAUDE.md/docs/agents.md. This build structure
// implements the decided policy as build policy; it does not assert that the
// constitutional amendment is in force.
//
// Spark 3.5.x publishes no Scala 3 artifacts, so the Spark jobs are written in
// Scala 2.12 and `core`/`entityResolution` compile for both lines. Every Scala
// version below is read from project/Dependencies.scala; this file writes no
// version literal of its own.
// ---------------------------------------------------------------------------

// `scalaVersion` is the default line; the other entries of
// `crossScalaVersions` are reachable only through `++<version>`.
lazy val crossBuiltSettings: Seq[Setting[_]] = Seq(
  scalaVersion := Dependencies.scala3,
  crossScalaVersions := Seq(Dependencies.scala3, Dependencies.scala212)
)

// A Scala 3-only project must never be switched to 2.12: declaring the single
// line here is what makes `++<scala212>` leave it untouched.
lazy val scala3OnlySettings: Seq[Setting[_]] = Seq(
  scalaVersion := Dependencies.scala3,
  crossScalaVersions := Seq(Dependencies.scala3)
)

lazy val scala212OnlySettings: Seq[Setting[_]] = Seq(
  scalaVersion := Dependencies.scala212,
  crossScalaVersions := Seq(Dependencies.scala212)
)

// Compiler options that BOTH compiler lines accept. Verified against scalac
// 2.12.21: `-encoding`, `-deprecation`, `-feature`, `-unchecked`, `-release`
// all exist there; `-Ywarn-value-discard` is the 2.12 spelling of the
// value-discard warning.
lazy val sharedScalacOptions: Seq[String] = Seq(
  "-encoding",
  "utf-8",
  "-deprecation",
  "-feature",
  "-unchecked",
  "-release",
  "17"
)

// The one option whose spelling differs per line. Scala 3 spells the
// value-discard warning `-Wvalue-discard`; Scala 2.12 calls it
// `-Ywarn-value-discard` and rejects the Scala 3 spelling as a bad option.
// Selecting per line keeps value-discard warnings ON under both compilers
// instead of silently dropping the flag from one of them.
def valueDiscardOption(scalaVersion: String): String =
  if (scalaVersion.startsWith("2.")) "-Ywarn-value-discard" else "-Wvalue-discard"

// Binary version of a full Scala version: 3.3.9 -> "3", 2.12.21 -> "2.12".
// Two artifacts are interchangeable only when these strings agree.
def binaryVersion(version: String): String =
  if (version.startsWith("3.")) "3"
  else version.split('.').take(2).mkString(".")

// Asserts that every project sits on the Scala line the decided cross-build
// matrix expects and that its active version is one it declares. `expected` is
// expressed in terms of the ledger values, never literals.
def checkScalaLine(
    matrix: Map[String, (String, Seq[String])],
    expected: Map[String, String],
    log: Logger
): Unit = {
  matrix.toSeq.sortBy(_._1).foreach { case (name, (active, cross)) =>
    log.info(
      s"scalaLine: $name scalaVersion=$active crossScalaVersions=${cross.mkString(", ")}"
    )
  }
  // NOTE: build.sbt itself is compiled by sbt on Scala 2.12, so only the
  // Scala 2.12 standard library is available here (no `Option.when`).
  val problems: Seq[String] = expected.toSeq.sortBy(_._1).flatMap { case (name, want) =>
    matrix.get(name) match {
      case None => Seq(s"$name: unknown project")
      case Some((active, cross)) =>
        Seq(
          if (active != want) Some(s"$name: scalaVersion=$active, expected $want") else None,
          if (!cross.contains(active))
            Some(
              s"$name: scalaVersion=$active is not declared in crossScalaVersions=${cross.mkString(", ")}"
            )
          else None
        ).flatten
    }
  }
  if (problems.nonEmpty) sys.error("Scala line violation: " + problems.mkString("; "))
  log.info(
    "scalaLine: active compiler lines match the decided cross-build matrix " +
      "(amendment 02 decision recorded; amendment text pending application)."
  )
}

// Reports how much real Scala work a Scala 2.12 project contains. The `.scala`
// filter makes the reported number mean exactly "Scala sources"; `.gitkeep` and
// `.java` files never count. The failure this guard exists for is the future
// one: Spark code lands without a Spark test, so the 2.12 block looks green
// while proving less than it claims.
def scala212EvidenceLine(
    project: String,
    scalaVersion: String,
    compileSources: Seq[File],
    testSources: Seq[File],
    contractSources: Seq[File],
    unitTests: Seq[String],
    contractTests: Seq[String]
): (String, Option[String]) = {
  val compileScala = compileSources.filter(_.getName.endsWith(".scala"))
  val testScala = testSources.filter(_.getName.endsWith(".scala"))
  val contractScala = contractSources.filter(_.getName.endsWith(".scala"))
  val totalSources = compileScala.size + testScala.size + contractScala.size
  val line =
    s"scala212Evidence: $project scala=$scalaVersion " +
      s"sources=compile:${compileScala.size},test:${testScala.size},contract:${contractScala.size} " +
      s"tests=unit:${unitTests.size},contract:${contractTests.size}"
  val problem =
    if (totalSources == 0) None
    else if (unitTests.isEmpty && contractTests.isEmpty)
      Some(
        s"$project has $totalSources Scala source(s) but 0 discovered tests; " +
          "add a test under src/test/scala (or src/contract/scala) so the 2.12 gate proves behavior"
      )
    else if (testScala.nonEmpty && unitTests.isEmpty)
      Some(s"$project has ${testScala.size} Test Scala source(s) but 0 discovered Test tests")
    else if (contractScala.nonEmpty && contractTests.isEmpty)
      Some(
        s"$project has ${contractScala.size} Contract Scala source(s) but 0 discovered Contract tests"
      )
    else None
  (line, problem)
}

// Contract tests: deterministic tests that must not require AWS, network, or
// credentials. Separate from unit tests so `check` can gate on both.
//
// `Contract` extends Compile, NOT Test. Extending Test would put
// `Test / test-classes` on `Contract / dependencyClasspath`, so a contract run
// could silently load unit-test output; extending Compile keeps the contract
// configuration's only inherited input the production classes, plus libraries
// declared explicitly in `Contract` scope (munit below). The contract tree is
// compiled into its own output directory, so `Contract/compile` and
// `Contract/test` can never be satisfied by `Test`.
lazy val Contract = config("contract") extend Compile

lazy val commonSettings: Seq[Setting[_]] = Seq(
  // Version-neutral flags first, then the one flag that must be spelled
  // differently per compiler line. Both lines keep a value-discard warning.
  scalacOptions ++= sharedScalacOptions,
  scalacOptions += valueDiscardOption(scalaVersion.value),
  javacOptions ++= Seq("--release", "17"),
  libraryDependencies ++= Seq(
    // Logging API belongs in Compile; the implementation belongs in Runtime.
    "org.slf4j" % "slf4j-api" % Dependencies.slf4jApi,
    "ch.qos.logback" % "logback-classic" % Dependencies.logbackClassic % Runtime,
    // Single test framework repo-wide.
    "org.scalameta" %% "munit" % Dependencies.munit % Test,
    // The contract configuration does not extend Test (see `Contract`), so the
    // one framework is declared for it explicitly. Same coordinates, same
    // ledger value: this is scope structure, not a second framework.
    "org.scalameta" %% "munit" % Dependencies.munit % Contract
  ),
  // Forked test JVM pinned to the JDK that runs sbt, so no PATH/JAVA_HOME lookup
  // happens at test time.
  Test / fork := true,
  Test / javaHome := Some(file(sys.props("java.home"))),
  // The Scala 3 compiler version is not observable from inside a test:
  // `scala.util.Properties.versionNumberString` reports the Scala 2.13 standard
  // library that scala3-library is built against, not the Scala 3 compiler in
  // use. Inject this build's `scalaVersion` into the forked test JVM so the
  // build-definition spec asserts on the real build input and fails whenever
  // scalaVersion moves off the 3.3.x line.
  Test / javaOptions += s"-Dscholarchain.scala.version=${scalaVersion.value}",
  // Deterministic, non-interleaved test output. Distributed-module tests mutate
  // JVM-global state, so parallel execution is disabled repo-wide.
  Test / parallelExecution := false,
  publish / skip := true
)

// Applied after commonSettings in every project.
//
// Order matters and is deliberate. The contract source tree is declared FIRST,
// as a plain setting, so that every consuming setting below derives from it:
// `Defaults.sourceConfigPaths` computes `scalaSource`/`javaSource` from
// `sourceDirectory`, and `unmanagedSourceDirectories` from those. Declaring the
// tree before the `Defaults` chain means `Contract/compile` is fed
// `src/contract/**` by construction, and `validateContractConfiguration` then
// fails the build if that ever stops being true.
lazy val contractSettings: Seq[Setting[_]] =
  Seq(
    Contract / sourceDirectory := baseDirectory.value / "src" / "contract",
    Contract / scalaSource := (Contract / sourceDirectory).value / "scala",
    Contract / javaSource := (Contract / sourceDirectory).value / "java"
  ) ++
    // `configSettings` gives the custom configuration a real compile/products
    // pipeline. Without it there is no `Contract/compile` target of its own.
    inConfig(Contract)(Defaults.configSettings) ++
    // `testSettings` gives it its own `definedTests`/`definedTestNames`, so the
    // suite list is discovered from the contract output, not inherited.
    inConfig(Contract)(Defaults.testSettings) ++
    // sbt-scalafmt does not scope itself to custom configurations, so the
    // contract tree is wired explicitly. Without this, `Contract/scalafmtCheck`
    // resolves but silently inspects nothing.
    inConfig(Contract)(ScalafmtPlugin.scalafmtConfigSettings(Contract)) ++
    Seq(
      Contract / fork := true,
      Contract / javaHome := (Test / javaHome).value,
      Contract / parallelExecution := false,
      // Same injected compiler version as Test, so contract tests observe the
      // identical build input.
      Contract / javaOptions += s"-Dscholarchain.scala.version=${scalaVersion.value}"
    )

// `Contract / parallelExecution` is read by the contract test task, which sbt's
// static unused-setting lint cannot see, so it is excluded for that reason only.
// `Contract / unmanagedSourceDirectories` is deliberately NOT excluded: it is
// consumed by `Contract/compile`, and suppressing it is what let an empty
// contract tree look healthy.
Global / excludeLintKeys += Contract / parallelExecution

lazy val core = project
  .in(file("modules/core"))
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(crossBuiltSettings)
  .settings(
    name := "scholarchain-core",
    // Cross-built because `sparkAnalytics` (Scala 2.12 only) depends on it.
    // Source here must satisfy the source-compatibility law in CLAUDE.md, and
    // every library here must publish for both binary versions (`%%`).
    //
    // Single JSON library repo-wide.
    libraryDependencies += "com.lihaoyi" %% "upickle" % Dependencies.upickle,
    // Single HOCON parser repo-wide, and `core` is its only owner: `core` owns
    // the configuration contracts, so the parser lives here and in no other
    // module. `com.typesafe:config` is a pure-Java artifact whose name carries
    // no Scala binary suffix, so this one coordinate resolves unchanged on both
    // the 3.3.9 and 2.12.21 lines -- hence `%`, not `%%`. Dependent modules
    // consume the configuration types and loader `core` exposes instead of
    // declaring the parser themselves.
    libraryDependencies += "com.typesafe" % "config" % Dependencies.typesafeConfig
  )

lazy val hadoop = project
  .in(file("modules/hadoop"))
  .dependsOn(core)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(
    name := "scholarchain-hadoop",
    // Hadoop's API is pure Java, so this module never needs the 2.12 line.
    // Provided: the EMR runtime supplies Hadoop. Java API only.
    libraryDependencies ++= Seq(
      "org.apache.hadoop" % "hadoop-common" % Dependencies.hadoop % Provided,
      "org.apache.hadoop" % "hadoop-mapreduce-client-core" % Dependencies.hadoop % Provided
    ),
    // Test-scope Hadoop runtime, mini-cluster, HDFS and JUnit. These are Test
    // scope ONLY: the EMR runtime supplies the Hadoop production classes, so
    // none of them is ever packaged or shipped. They exist so `hadoop` tests can
    // start a real mini YARN cluster locally instead of only exercising
    // `LocalJobRunner`. Versions come from the ledger; no literal appears here.
    libraryDependencies ++= Seq(
      "org.apache.hadoop" % "hadoop-minicluster" % Dependencies.hadoop % Test,
      "org.apache.hadoop" % "hadoop-mapreduce-client-jobclient" % Dependencies.hadoop % Test,
      "org.apache.hadoop" % "hadoop-hdfs" % Dependencies.hadoop % Test,
      // `hadoop-minicluster` does not bring JUnit transitively, and
      // `MiniYARNCluster` calls `GenericTestUtils`, which uses `org.junit.Assert`.
      "junit" % "junit" % Dependencies.junit % Test
    ),
    // Hadoop's mini YARN cluster reflects into JDK internals that JDK 17 no
    // longer opens by default, so the forked test JVM needs these four opens.
    // `++=` APPENDS to the `-Dscholarchain.scala.version` option that
    // `commonSettings` already added to `Test / javaOptions`; both survive.
    Test / javaOptions ++= Seq(
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.util=ALL-UNNAMED",
      "--add-opens=java.base/java.nio=ALL-UNNAMED",
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
    )
  )

lazy val entityResolution = project
  .in(file("modules/entity-resolution"))
  .dependsOn(core)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(crossBuiltSettings)
  .settings(
    name := "scholarchain-entity-resolution"
    // Cross-built because `sparkAnalytics` depends on it as well as on `core`.
  )

// ---------------------------------------------------------------------------
// Spark forked-test JVM policy (Phase 6, order S0).
//
// `sparkAnalytics` runs its suites in a FORKED JVM (`Test / fork := true` from
// `commonSettings`), and on JDK 17 the module graph is encapsulated by default.
// Spark 3.5.8, Netty and Kryo reach into `java.base` internals reflectively, so
// without `--add-opens` a local `SparkSession` cannot start at all: the access
// fails with `InaccessibleObjectException`/`IllegalAccessError` before the
// first query. The JVM default heap is also too small for a local driver plus
// executor in one process. This list is defined ONCE and appended (`++=`) to
// both forked scopes, so the `-Dscholarchain.scala.version` option added by
// `commonSettings` and by `contractSettings` is never replaced.
//
// Why each option exists:
//   -Xms512m, -Xmx4g                 fixed starter heap and a bounded ceiling:
//                                    reproducible local runs, no host starvation.
//   -XX:MaxMetaspaceSize=1g          Spark, Kryo and Netty generate many classes;
//                                    a cap fails fast instead of exhausting the box.
//   -Dio.netty.tryReflectionSetAccessible=true
//                                    Spark's Netty transport may only take the
//                                    fast reflective `ByteBuffer` path when this
//                                    flag is set (pairs with the java.nio open).
//   --add-opens=java.base/java.lang                 core-type reflection.
//   --add-opens=java.base/java.lang.invoke          LambdaMetafactory, Kryo.
//   --add-opens=java.base/java.lang.reflect         Kryo field lookups.
//   --add-opens=java.base/java.io                   serializer/ordinal internals.
//   --add-opens=java.base/java.net                  Spark transport addressing.
//   --add-opens=java.base/java.nio                  Netty direct buffers, Unsafe.
//   --add-opens=java.base/java.util                 Kryo collection handling.
//   --add-opens=java.base/java.util.concurrent      Spark thread pools.
//   --add-opens=java.base/java.util.concurrent.atomic  Netty/Spark counters.
//   --add-opens=java.base/sun.nio.ch                Netty NIO transport internals.
//   --add-opens=java.base/sun.nio.cs                charset internals.
//   --add-opens=java.base/sun.security.action       Kryo/Hadoop security shims.
//   --add-opens=java.base/sun.util.calendar         date/time conversion shims.
//
// `crossBuildFacts` republishes the LIVE `Test`/`Contract` options of
// `sparkAnalytics` so `BuildDefinitionSpec` asserts on what sbt actually
// applies, not on this declaration.
// ---------------------------------------------------------------------------
lazy val sparkTestJvmOptions: Seq[String] = Seq(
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

// No explicit type is needed: the `update` guard below reads the project's own
// scoped `scalaVersion.value`, never `sparkAnalytics` (a self-reference in this
// lazy val's initializer recursed forever and overflowed the stack at load).
lazy val sparkAnalytics = project
  .in(file("modules/spark"))
  .dependsOn(core, entityResolution)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala212OnlySettings)
  .settings(
    name := "scholarchain-spark-analytics",
    // Spark publishes no Scala 3 artifacts, so this module is Scala 2.12 only
    // and its jobs are written under `modules/spark/src/main/scala`. `%%`
    // derives the binary suffix from `scalaVersion`, i.e. `_2.12`; never spell
    // a suffix literal here, the ledger plus `%%` must decide. Still Provided:
    // the EMR runtime supplies Spark. Spark graph assertions live in
    // `modules/spark/src/test/scala` and run under the 2.12 line.
    libraryDependencies ++= Seq(
      "org.apache.spark" %% "spark-core" % Dependencies.spark % Provided,
      "org.apache.spark" %% "spark-sql" % Dependencies.spark % Provided
    ),
    // Phase 6 / S0 forked-test JVM policy. `++=` APPENDS to the options
    // `commonSettings` (Test) and `contractSettings` (Contract) already added,
    // so `-Dscholarchain.scala.version` and the root project's
    // `crossBuildFacts` options are untouched. Applied to this project only:
    // no other module's forked JVM gains `--add-opens` or a fixed heap.
    Test / javaOptions ++= sparkTestJvmOptions,
    Contract / javaOptions ++= sparkTestJvmOptions,
    // M-1 executable guard. `update` is the first task that fails for a bare
    // `sparkAnalytics/...` command in the default session, and it fails with
    // the confusing "scholarchain-core_2.12 not found" message. Fail first,
    // with the command to run instead. `Def.ifS` selects exactly one branch,
    // so the real update task is never started on the wrong line.
    // `Def.ifS` is curried: one argument list per branch. Passing all three
    // arguments in a single list does not type-check. Inside this project's
    // settings, an unqualified `scalaVersion.value` IS this project's line, so
    // the guard never self-references `sparkAnalytics`.
    update := Def
      .ifS[UpdateReport](Def.task {
        val sparkLine = scalaVersion.value
        (core / scalaVersion).value == sparkLine &&
        (entityResolution / scalaVersion).value == sparkLine
      })(sbt.Classpaths.updateTask)(Def.task[UpdateReport] {
        val sparkLine = scalaVersion.value
        val coreLine = (core / scalaVersion).value
        val entityLine = (entityResolution / scalaVersion).value
        // Plain concatenation: no escaped quotes and no `$` placeholder inside
        // this nested macro block (the interpolation lexer mangles `\"++$x\"`
        // here). The text is identical to the operator's intent.
        val hint = "sbt \"++" + sparkLine + "\" \"sparkAnalytics/Compile/compile\""
        sys.error(
          "sparkAnalytics requires the whole build on Scala " + sparkLine +
            ", but core=" + coreLine + " and entityResolution=" + entityLine + ". " +
            "A bare `sbt sparkAnalytics/...` in the default session cannot resolve " +
            "scholarchain-core_2.12. Run: " + hint + ", or run `sbt check`."
        )
      })
      .value
  )

// ---------------------------------------------------------------------------
// Scala 2.12 compiler-option probe.
//
// `modules/spark/src/**` is empty in Phase 2, so the 2.12 compile tasks are
// satisfied without invoking scalac at all. This synthetic project generates a
// fixed scratch source under the root `target/` tree (never under `modules/**`,
// never tracked) and compiles it with EXACTLY the option list that
// `sparkAnalytics/Compile/scalacOptions` carries. `check` cleans it first, so
// the compile is unconditional and a rejected option fails the gate.
//
// It is deliberately NOT aggregated into `root`, NOT publishable, and NOT part
// of the module-policy matrix: it is a compiler probe, not a module.
// ---------------------------------------------------------------------------
lazy val scala212Probe = project
  .in(file("target/scala212-probe"))
  .settings(scala212OnlySettings)
  .settings(
    name := "scholarchain-scala212-probe",
    publish / skip := true,
    Compile / scalacOptions := (sparkAnalytics / Compile / scalacOptions).value,
    Compile / sourceGenerators += Def.task {
      val log = streams.value.log
      val dir = (Compile / sourceManaged).value / "dev" / "scholarchain" / "buildprobe"
      val source = dir / "ScalacFlagProbe.scala"
      IO.createDirectory(dir)
      IO.write(
        source,
        """package dev.scholarchain.buildprobe
          |
          |object ScalacFlagProbe {
          |  def add(a: Int, b: Int): Int = a + b
          |
          |  def main(args: Array[String]): Unit = {
          |    val sum = add(1, 2)
          |    if (sum < 0) sys.error("unreachable")
          |  }
          |}
          |""".stripMargin
      )
      val options = (Compile / scalacOptions).value
      log.info(
        s"scala212Probe: generated ${source.getPath} with scalacOptions=${options.mkString(" ")}"
      )
      Seq(source)
    }.taskValue
  )

lazy val storage = project
  .in(file("modules/storage"))
  .dependsOn(core)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(
    name := "scholarchain-storage",
    // AWS SDK is confined to this module and its dependents. `core` must never
    // gain an AWS SDK dependency.
    libraryDependencies ++= Seq(
      "software.amazon.awssdk" % "s3" % Dependencies.awsSdk,
      "software.amazon.awssdk" % "dynamodb" % Dependencies.awsSdk,
      "software.amazon.awssdk" % "neptunedata" % Dependencies.awsSdk,
      "software.amazon.awssdk" % "s3vectors" % Dependencies.awsSdk
    )
  )

lazy val rag = project
  .in(file("modules/rag"))
  .dependsOn(core, storage)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(name := "scholarchain-rag")

lazy val services = project
  .in(file("modules/services"))
  .dependsOn(core, rag, storage)
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(
    name := "scholarchain-services"
    // No HTTP framework is declared in Phase 2. The transport choice is a
    // Phase 10 decision and arrives as a build change plus a ledger version.
  )

lazy val tests = project
  .in(file("tests"))
  .dependsOn(
    core % "test->compile",
    hadoop % "test->compile",
    entityResolution % "test->compile",
    // `sparkAnalytics` is deliberately absent: it is Scala 2.12.21 only and
    // `tests` is Scala 3.3.9 only, and Scala 3 artifacts are binary
    // incompatible with Scala 2.12 artifacts, so the two cannot share one test
    // classpath. Spark graph assertions therefore live in
    // `modules/spark/src/test/scala/**` (owned by spark-engineer) and run under
    // the 2.12.21 line; cross-module Scala 3 assertions live here.
    storage % "test->compile",
    rag % "test->compile",
    services % "test->compile"
  )
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(name := "scholarchain-tests")

lazy val validateModuleGraph = taskKey[Unit](
  "Fail when a declared project dependency falls outside the one-way module policy."
)

lazy val validateVersionLedger = taskKey[Unit](
  "Fail when project/plugins.sbt repeats a plugin version that differs from project/Dependencies.scala."
)

// Active Scala line per project, read from the build's own settings. Used by
// `validateModuleGraph` (binary-version boundary) and by the two line proofs
// that bracket the `++` switches inside `check`.
lazy val scalaLineMatrix = settingKey[Map[String, (String, Seq[String])]](
  "Active scalaVersion and declared crossScalaVersions of every project in the cross-build."
)

lazy val verifyScala3Line = taskKey[Unit](
  "Fail unless the default Scala 3 line is active, with sparkAnalytics pinned to the Scala 2.12 line."
)

lazy val verifyScala212Line = taskKey[Unit](
  "Fail unless `++<scala212>` switched exactly the cross-built projects, and fail when a " +
    "Scala 2.12 project has Scala sources but no discovered tests."
)

lazy val suiteEvidenceFile = settingKey[File](
  "File where the Scala 2.12 run records which Spark suites executed and how many tests they contained."
)

lazy val clearTestEvidence = taskKey[Unit](
  "Delete stale Scala 2.12 suite evidence so a marker cannot be written from an earlier run."
)

lazy val verifyScala212Tests = taskKey[File](
  "Run the Spark unit/contract suites on the Scala 2.12 line and record the executed suites as evidence for markTestRun."
)

// A TASK key, not a setting key: `javaOptions` is `TaskKey[Seq[String]]`, so a
// setting could not read `sparkAnalytics / Test / javaOptions` at all (sbt
// rejects "a setting cannot depend on a task"). Being a task is what lets the
// facts below report the LIVE forked-JVM options instead of a second copy of
// `sparkTestJvmOptions`. Its only consumers are `Test / javaOptions` and
// `Contract / javaOptions`, which are task keys too.
lazy val crossBuildFacts = taskKey[Seq[String]](
  "Build facts injected into the forked test JVMs so the build-policy specs assert real build inputs."
)

lazy val validateContractConfiguration = taskKey[Unit](
  "Fail when the Contract configuration is fed anything other than its own src/contract tree."
)

lazy val markTestRun = taskKey[File](
  "Record the test-gate marker. Writes .github/.last-test-run (active runtime) and " +
    ".claude/.last-test-run (mirror), only after the Scala 3 suites in every project that has " +
    "suites pass and the Scala 2.12 Spark evidence from the same `check` run is present."
)

lazy val dockerLocalInfo = taskKey[Unit](
  "Validate the local container composition without starting it."
)

lazy val root = project
  .in(file("."))
  .aggregate(
    core,
    hadoop,
    entityResolution,
    // `sparkAnalytics` is deliberately NOT aggregated. Aggregation runs one
    // task over every member in ONE session state, and in the default session
    // `sparkAnalytics` is on the 2.12 line while `core`/`entityResolution` are
    // on 3.3. sbt resolves a cross-line `dependsOn` as an external artefact
    // (`scholarchain-core_2.12`) that this build never publishes, so every
    // aggregated task would fail at `update`. Spark is therefore built and
    // tested inside the `++<scala212>` block of `check`, where all three
    // projects share one line. Nothing about ownership changes.
    storage,
    rag,
    services,
    tests
  )
  .configs(Contract)
  .settings(commonSettings)
  .settings(contractSettings)
  .settings(scala3OnlySettings)
  .settings(
    name := "scholarchain",
    // Active compiler line of every project, read from the projects' own
    // settings. `check` uses it to prove both lines; `validateModuleGraph` uses
    // it to judge an edge against the live cross matrix.
    scalaLineMatrix := Map(
      "core" -> ((core / scalaVersion).value, (core / crossScalaVersions).value),
      "hadoop" -> ((hadoop / scalaVersion).value, (hadoop / crossScalaVersions).value),
      "entityResolution" -> (
        (entityResolution / scalaVersion).value,
        (entityResolution / crossScalaVersions).value
      ),
      "sparkAnalytics" -> (
        (sparkAnalytics / scalaVersion).value,
        (sparkAnalytics / crossScalaVersions).value
      ),
      "storage" -> ((storage / scalaVersion).value, (storage / crossScalaVersions).value),
      "rag" -> ((rag / scalaVersion).value, (rag / crossScalaVersions).value),
      "services" -> ((services / scalaVersion).value, (services / crossScalaVersions).value),
      "tests" -> ((tests / scalaVersion).value, (tests / crossScalaVersions).value),
      "root" -> (scalaVersion.value, crossScalaVersions.value)
    ),
    crossBuildFacts := {
      val matrix = scalaLineMatrix.value
      // `name=<active>|<declared>+<declared>`, entries separated by `;`.
      val matrixFacts = matrix.toSeq
        .sortBy(_._1)
        .map { case (name, (active, cross)) => s"$name=$active|${cross.mkString("+")}" }
        .mkString(";")
      // Direct declared edges of the cross-module `tests` project only.
      // (`buildDependencies` is build-wide, so the edges are filtered by
      // source project.)
      val testsEdges = (tests / buildDependencies).value.classpath.toSeq
        .flatMap { case (from, deps) =>
          deps.map(dep => s"${from.project}->${dep.project.project}")
        }
        .filter(_.startsWith("tests->"))
        .sorted
        .mkString(",")
      // Spark coordinates exactly as declared. A `_2.13` (or `_2.12`) suffix
      // literal would appear here as part of the artifact name with
      // crossVersion `disabled`; `%%` shows `binary`.
      val sparkDeps = (sparkAnalytics / Compile / libraryDependencies).value
        .filter(_.organization == "org.apache.spark")
        .map { module =>
          val cross =
            if (module.crossVersion == CrossVersion.binary) "binary"
            else if (module.crossVersion == CrossVersion.disabled) "disabled"
            else module.crossVersion.toString
          s"${module.name}:$cross:${module.configurations.getOrElse("compile")}"
        }
        .sorted
        .mkString(",")
      // Live forked-JVM options of the two Spark test scopes, in declaration
      // order. Read from the projects' OWN settings, so the build-policy spec
      // asserts what sbt will actually pass to the forked JVM (including the
      // `-Dscholarchain.scala.version` option) instead of a second copy of the
      // list written in `sparkTestJvmOptions`.
      val sparkTestJvm = (sparkAnalytics / Test / javaOptions).value.mkString(",")
      val sparkContractJvm = (sparkAnalytics / Contract / javaOptions).value.mkString(",")
      // Same read for a Scala 3-only project, to prove the Spark JVM policy did
      // not leak outside `sparkAnalytics`.
      val testsTestJvm = (tests / Test / javaOptions).value.mkString(",")
      Seq(
        s"-Dscholarchain.cross.matrix=$matrixFacts",
        s"-Dscholarchain.tests.edges=$testsEdges",
        s"-Dscholarchain.spark.deps=$sparkDeps",
        s"-Dscholarchain.spark.test.jvm=$sparkTestJvm",
        s"-Dscholarchain.spark.contract.jvm=$sparkContractJvm",
        s"-Dscholarchain.tests.test.jvm=$testsTestJvm"
      )
    },
    // Only `src/test` and `src/contract` of the root project consume these.
    Test / javaOptions ++= crossBuildFacts.value,
    Contract / javaOptions ++= crossBuildFacts.value,
    verifyScala3Line := checkScalaLine(
      scalaLineMatrix.value,
      Map(
        "core" -> Dependencies.scala3,
        "hadoop" -> Dependencies.scala3,
        "entityResolution" -> Dependencies.scala3,
        "sparkAnalytics" -> Dependencies.scala212,
        "storage" -> Dependencies.scala3,
        "rag" -> Dependencies.scala3,
        "services" -> Dependencies.scala3,
        "tests" -> Dependencies.scala3,
        "root" -> Dependencies.scala3
      ),
      streams.value.log
    ),
    verifyScala212Line := {
      val log = streams.value.log
      checkScalaLine(
        scalaLineMatrix.value,
        Map(
          "core" -> Dependencies.scala212,
          "entityResolution" -> Dependencies.scala212,
          "sparkAnalytics" -> Dependencies.scala212,
          // Switching to 2.12 must not leak into a Scala 3-only project.
          "hadoop" -> Dependencies.scala3,
          "storage" -> Dependencies.scala3,
          "rag" -> Dependencies.scala3,
          "services" -> Dependencies.scala3,
          "tests" -> Dependencies.scala3,
          "root" -> Dependencies.scala3
        ),
        log
      )
      // Empty Phase 2 trees are legal and are reported as empty. The failure
      // this guard exists for is the future one: Spark code lands without a
      // Spark test, so the 2.12 block looks green while proving less than it
      // claims. Sources exist -> at least one discovered test must exist.
      val evidence = Seq(
        scala212EvidenceLine(
          "core",
          (core / scalaVersion).value,
          (core / Compile / unmanagedSources).value,
          (core / Test / unmanagedSources).value,
          (core / Contract / unmanagedSources).value,
          (core / Test / definedTestNames).value,
          (core / Contract / definedTestNames).value
        ),
        scala212EvidenceLine(
          "entityResolution",
          (entityResolution / scalaVersion).value,
          (entityResolution / Compile / unmanagedSources).value,
          (entityResolution / Test / unmanagedSources).value,
          (entityResolution / Contract / unmanagedSources).value,
          (entityResolution / Test / definedTestNames).value,
          (entityResolution / Contract / definedTestNames).value
        ),
        scala212EvidenceLine(
          "sparkAnalytics",
          (sparkAnalytics / scalaVersion).value,
          (sparkAnalytics / Compile / unmanagedSources).value,
          (sparkAnalytics / Test / unmanagedSources).value,
          (sparkAnalytics / Contract / unmanagedSources).value,
          (sparkAnalytics / Test / definedTestNames).value,
          (sparkAnalytics / Contract / definedTestNames).value
        )
      )
      evidence.foreach { case (line, _) => log.info(line) }
      val problems = evidence.flatMap(_._2)
      if (problems.nonEmpty)
        sys.error("Scala 2.12 source/test coverage violation: " + problems.mkString("; "))
      log.info(
        "verifyScala212Line: 2.12 compiler line, Scala source counts and discovered tests are consistent."
      )
    },
    suiteEvidenceFile := (ThisBuild / baseDirectory).value / "target" / "scala212-suite-evidence.txt",
    clearTestEvidence := {
      val file = suiteEvidenceFile.value
      IO.delete(file)
      streams.value.log.info(s"clearTestEvidence: removed any stale evidence at ${file.getPath}")
    },
    verifyScala212Tests := {
      val log = streams.value.log
      val scalaLine = (sparkAnalytics / scalaVersion).value
      val unitTests = (sparkAnalytics / Test / definedTestNames).value
      val contractTests = (sparkAnalytics / Contract / definedTestNames).value
      log.info(
        s"verifyScala212Tests: sparkAnalytics scala=$scalaLine " +
          s"unit=${unitTests.size},contract=${contractTests.size}"
      )
      // `.value` raises on failure, so the evidence below cannot be written by
      // a failing suite. `markTestRun` consumes this file and refuses to write
      // a marker without it.
      (sparkAnalytics / Test / test).value
      (sparkAnalytics / Contract / test).value
      def names(tests: Seq[String]): String =
        if (tests.isEmpty) "-" else tests.mkString(",")
      val body =
        s"""status=PASS
          |recorded_at=${Instant.now()}
          |suite=sparkAnalytics/Test scala=$scalaLine tests=${unitTests.size} names=${names(
            unitTests
          )}
          |suite=sparkAnalytics/Contract scala=$scalaLine tests=${contractTests.size} names=${names(
            contractTests
          )}
          |""".stripMargin
      val file = suiteEvidenceFile.value
      IO.write(file, body)
      log.info(s"verifyScala212Tests: recorded what ran in ${file.getPath}")
      file
    },
    validateModuleGraph := {
      // Edges declared via `.dependsOn` AND their configuration mapping are both
      // policy. Reducing a dependency to `dep.project.project` alone would make
      // `tests % "test->compile"` indistinguishable from
      // `tests % "compile->compile"`, i.e. every edge would silently pass.
      val allowed = Map[String, Set[String]](
        "core" -> Set.empty[String],
        "hadoop" -> Set("core"),
        "entityResolution" -> Set("core"),
        "sparkAnalytics" -> Set("core", "entityResolution"),
        "storage" -> Set("core"),
        "rag" -> Set("core", "storage"),
        "services" -> Set("core", "rag", "storage"),
        // `sparkAnalytics` is absent by design: it is Scala 2.12 only and
        // `tests` is Scala 3 only (see the `tests` project definition). The
        // binary-version check below independently rejects that edge.
        "tests" -> Set(
          "core",
          "hadoop",
          "entityResolution",
          "storage",
          "rag",
          "services"
        )
      )
      // The only two mappings this build permits. `None` means sbt's default,
      // which *is* `compile->compile`; anything else must match literally.
      val defaultMapping = "compile->compile"
      val testOnlyMapping = "test->compile"
      val testOnlyTarget = "tests"

      def normalize(mapping: Option[String]): String =
        mapping.map(_.replace(" ", "")).getOrElse(defaultMapping)

      // (from, to, mapping), keeping one entry per declared edge.
      val declared: Seq[(String, String, String)] =
        buildDependencies.value.classpath.toSeq.flatMap { case (from, targets) =>
          targets.map { dep: ClasspathDep[ProjectRef] =>
            (from.project, dep.project.project, normalize(dep.configuration))
          }
        }

      // Live cross matrix. An edge is judged against what each project
      // actually declares, not against a duplicated table, so a dependency
      // being cross-built is not itself a violation: it is legal exactly when
      // it covers every binary version its consumer compiles for.
      val matrix = scalaLineMatrix.value
      def binariesOf(projectName: String): Set[String] =
        matrix.get(projectName).map(_._2.map(binaryVersion).toSet).getOrElse(Set.empty)

      val violations: Seq[String] = declared.flatMap { case (from, to, mapping) =>
        val permitted: Set[String] = allowed.getOrElse(from, Set.empty[String])
        // The cross-module `tests` project consumes production modules through
        // its Test configuration only, so every edge it declares must be
        // `test->compile`; every production edge must keep the default
        // `compile->compile` mapping. (`ClasspathDep.configuration` is the
        // mapping on the dependency side, i.e. `tests % "test->compile"` shows
        // up on the edge *from* `tests`.)
        val required = if (from == testOnlyTarget) testOnlyMapping else defaultMapping
        val consumer = binariesOf(from)
        val provider = binariesOf(to)
        // e.g. a Scala 3-only consumer on a 2.12-only project: 3 is not
        // published by the dependency, so the edge is rejected here.
        val unsupported = (consumer -- provider).toSeq.sorted
        Seq(
          if (permitted.contains(to)) None else Some(s"$from -> $to (forbidden edge)"),
          if (mapping == required) None
          else Some(s"$from -> $to (mapping '$mapping', policy requires '$required')"),
          if (unsupported.isEmpty) None
          else
            Some(
              s"$from -> $to (binary-version boundary: $from compiles for " +
                s"${unsupported.mkString("/")}, $to provides only ${provider.toSeq.sorted.mkString("/")})"
            )
        ).flatten
      }.sorted
      val log = streams.value.log
      log.info(
        "validateModuleGraph: declared edges: " +
          declared.sorted
            .map { case (from, to, mapping) =>
              s"$from->$to[$mapping]"
            }
            .mkString(", ")
      )
      log.info(
        "validateModuleGraph: binary versions: " +
          matrix.toSeq
            .sortBy(_._1)
            .map { case (projectName, (_, cross)) =>
              s"$projectName=${cross.map(binaryVersion).distinct.sorted.mkString("/")}"
            }
            .mkString(", ")
      )
      if (violations.nonEmpty)
        sys.error(
          "Module dependency policy violation: " + violations.mkString(", ")
        )
      log.info(
        "validateModuleGraph: declared edges, mappings and binary versions conform to the one-way policy."
      )
    },
    validateContractConfiguration := {
      // Live proof that `Contract` is not silently delegating to `Test`: every
      // input of the contract pipeline must live under the contract tree, and
      // the contract output directory must be distinct from the unit-test one.
      val base = baseDirectory.value
      val expectedSource = base / "src" / "contract"
      val contractSource = (Contract / sourceDirectory).value
      val unitTestSource = (Test / sourceDirectory).value
      val contractClasses = (Contract / classDirectory).value
      val unitTestClasses = (Test / classDirectory).value
      val contractSourceDirs = (Contract / unmanagedSourceDirectories).value
      val contractTests = (Contract / definedTestNames).value

      def problem(condition: Boolean)(detail: => String): Option[String] =
        if (condition) Some(detail) else None

      val problems = Seq(
        problem(contractSource != expectedSource)(
          s"Contract/sourceDirectory is ${contractSource.getPath}, expected ${expectedSource.getPath}"
        ),
        problem(contractSource == unitTestSource)(
          "Contract/sourceDirectory resolves to the unit-test source tree"
        ),
        problem(contractClasses == unitTestClasses)(
          "Contract/classDirectory resolves to the unit-test output tree"
        ),
        problem(contractSourceDirs.exists(_.toPath.startsWith(unitTestSource.toPath)))(
          s"Contract/unmanagedSourceDirectories includes the unit-test tree: $contractSourceDirs"
        ),
        problem(contractTests.isEmpty)(
          "Contract/definedTestNames is empty: no contract test would execute in `sbt check`"
        )
      ).flatten

      if (problems.nonEmpty)
        sys.error("Contract configuration violation: " + problems.mkString("; "))

      streams.value.log.info(
        s"validateContractConfiguration: ${contractSource.getPath} -> ${contractClasses.getPath}, " +
          s"${contractTests.size} contract test(s) discovered: ${contractTests.mkString(", ")}"
      )
    },

    validateVersionLedger := {
      // sbt cannot read project/*.scala from project/plugins.sbt, so the plugin
      // version literal is duplicated there by necessity. This task keeps the
      // ledger single-sourced by failing when the two drift apart.
      val pluginsFile = (ThisBuild / baseDirectory).value / "project" / "plugins.sbt"
      val pattern = """(?m)^\s*val\s+sbtScalafmtVersion\s*=\s*"([^"]+)"\s*$""".r
      val found = pattern.findAllMatchIn(IO.read(pluginsFile)).map(_.group(1)).toList
      if (found.size != 1)
        sys.error(
          s"validateVersionLedger: expected exactly one sbtScalafmtVersion pin in $pluginsFile, found ${found.size}"
        )
      if (found.head != Dependencies.sbtScalafmt)
        sys.error(
          s"validateVersionLedger: project/plugins.sbt pins sbt-scalafmt ${found.head} but " +
            s"project/Dependencies.scala.sbtScalafmt is ${Dependencies.sbtScalafmt}"
        )
      streams.value.log.info("validateVersionLedger: plugin pin matches the ledger.")
    },
    markTestRun := {
      val log = streams.value.log

      // 1. Consume the Scala 2.12 evidence written by `verifyScala212Tests`.
      //    A marker may not claim Spark suites that did not run in THIS check.
      //    The file is deleted as soon as it has been validated, so a failed
      //    markTestRun cannot be retried against stale evidence.
      val evidenceFile = suiteEvidenceFile.value
      if (!evidenceFile.isFile)
        sys.error(
          s"markTestRun: no Scala 2.12 suite evidence at ${evidenceFile.getPath}. " +
            "Run `sbt check`: markTestRun cannot certify the Spark suites by itself."
        )
      val evidenceLines = IO.readLines(evidenceFile)
      if (!evidenceLines.contains("status=PASS"))
        sys.error(s"markTestRun: 2.12 evidence is not PASS: ${evidenceFile.getPath}")
      val sparkLine = (sparkAnalytics / scalaVersion).value
      val sparkSuites = evidenceLines.filter(_.startsWith("suite="))
      val expectedSparkSuites = Seq("sparkAnalytics/Test", "sparkAnalytics/Contract")
      val missingSpark = expectedSparkSuites.filterNot { project =>
        sparkSuites.exists(_.startsWith("suite=" + project + " "))
      }
      val wrongLine = sparkSuites.filterNot(_.contains(s"scala=$sparkLine"))
      if (missingSpark.nonEmpty || wrongLine.nonEmpty)
        sys.error(
          "markTestRun: 2.12 evidence is incomplete or from the wrong line: " +
            s"missing=${missingSpark.mkString(",")} wrongLine=${wrongLine.mkString(" | ")}"
        )
      val sparkRecordedAt = evidenceLines
        .find(_.startsWith("recorded_at="))
        .map(_.stripPrefix("recorded_at="))
        .getOrElse("unknown")
      IO.delete(evidenceFile)

      // 2. Discover the Scala 3 projects that actually declare suites. sbt
      //    aggregation applies to command-line tasks, not to task dependencies,
      //    so a bare `(Test / test).value` would run only root's tests; the
      //    aggregated run itself is step 3. Empty trees are not silently
      //    treated as tested: a project with no suite is absent from the marker
      //    because there was nothing to run.
      val candidates: Seq[(String, String, Seq[String], Seq[String])] =
        Seq(
          (
            "core",
            (core / scalaVersion).value,
            (core / Test / definedTestNames).value,
            (core / Contract / definedTestNames).value
          ),
          (
            "hadoop",
            (hadoop / scalaVersion).value,
            (hadoop / Test / definedTestNames).value,
            (hadoop / Contract / definedTestNames).value
          ),
          (
            "entityResolution",
            (entityResolution / scalaVersion).value,
            (entityResolution / Test / definedTestNames).value,
            (entityResolution / Contract / definedTestNames).value
          ),
          (
            "storage",
            (storage / scalaVersion).value,
            (storage / Test / definedTestNames).value,
            (storage / Contract / definedTestNames).value
          ),
          (
            "rag",
            (rag / scalaVersion).value,
            (rag / Test / definedTestNames).value,
            (rag / Contract / definedTestNames).value
          ),
          (
            "services",
            (services / scalaVersion).value,
            (services / Test / definedTestNames).value,
            (services / Contract / definedTestNames).value
          ),
          (
            "tests",
            (tests / scalaVersion).value,
            (tests / Test / definedTestNames).value,
            (tests / Contract / definedTestNames).value
          ),
          (
            "root",
            scalaVersion.value,
            (Test / definedTestNames).value,
            (Contract / definedTestNames).value
          )
        )
      val withSuites = candidates.filter { case (_, _, unit, contract) =>
        unit.nonEmpty || contract.nonEmpty
      }
      if (withSuites.isEmpty)
        sys.error(
          "markTestRun: no Scala 3 project declares a unit or contract test; refusing to write a marker"
        )

      // 3. The hard gate. `.all` raises when any suite fails, before the marker
      //    is touched.
      //
      //    The filter is `inAggregates(ThisProject, includeRoot = true)`: the
      //    root project aggregates exactly the Scala 3 line (core, hadoop,
      //    entityResolution, storage, rag, services, tests) and deliberately
      //    not `sparkAnalytics`, which is Scala 2.12 and runs in its own block.
      //    The filter is built inline and from a static reference on purpose.
      //    Passing a local `val` (a `Seq[ProjectReference]` or a ready-made
      //    `ScopeFilter`) into `.all(...)` fails at load time with sbt's
      //    "Could not find proxy for val ... (currentOwner=...)" because the
      //    `.value` macro re-owns the expression in a different anonfun.
      //    `inProjects` also requires `ProjectReference`s; `thisProject.value`
      //    is a `ResolvedProject` and does not conform.
      //
      //    Projects with no suites take part harmlessly (zero tests run) and
      //    are excluded from the marker below, which lists only projects that
      //    actually declare unit or contract suites.
      (Test / test).all(ScopeFilter(inAggregates(ThisProject, includeRoot = true))).value
      (Contract / test)
        .all(ScopeFilter(inAggregates(ThisProject, includeRoot = true)))
        .value

      // 4. State exactly what ran. Only projects with suites appear.
      val scala3Suites = withSuites.flatMap { case (name, version, unit, contract) =>
        Seq(
          if (unit.nonEmpty)
            Some(s"suite=$name/Test scala=$version tests=${unit.size} names=${unit.mkString(",")}")
          else None,
          if (contract.nonEmpty)
            Some(
              s"suite=$name/Contract scala=$version tests=${contract.size} names=${contract.mkString(",")}"
            )
          else None
        ).flatten
      }
      val scala3Projects = withSuites
        .map { case (name, version, _, _) => s"$name:$version" }
        .mkString(",")
      val body =
        s"""status=PASS
          |recorded_at=${Instant.now()}
          |sbt_version=${sbtVersion.value}
          |scala3_line=${(core / scalaVersion).value}
          |scala3_projects=$scala3Projects
          |scala212_line=$sparkLine
          |spark_evidence_recorded_at=$sparkRecordedAt
          |gate=Scala 3 suites listed below ran via ScopeFilter in markTestRun; Spark suites listed below ran in the Scala 2.12 block of the same `sbt check`
          |${scala3Suites.mkString("\n")}
          |${sparkSuites.mkString("\n")}
          |""".stripMargin

      // The active runtime is `.github/**` (VS Code Copilot) and its Stop and
      // SubagentStop hooks read `.github/.last-test-run`; `.claude/**` is the
      // assignment-faithful mirror and keeps `.claude/.last-test-run`. Both are
      // written in one task so the two control planes cannot disagree, and the
      // active-runtime marker is returned.
      val markers = Seq(
        baseDirectory.value / ".github" / ".last-test-run",
        baseDirectory.value / ".claude" / ".last-test-run"
      )
      markers.foreach { marker =>
        IO.createDirectory(marker.getParentFile)
        IO.write(marker, body)
        log.info(s"markTestRun: recorded $marker")
      }
      markers.head
    },
    dockerLocalInfo := {
      val log = streams.value.log
      val compose = baseDirectory.value / "docker-compose.local.yml"
      if (!compose.exists) {
        log.info(
          "dockerLocal: Phase 2 defines no container images and no docker-compose.local.yml; " +
            "nothing to start."
        )
      } else {
        val offending = IO
          .readLines(compose)
          .filter(line => line.matches(".*:latest(\\s|\"|').*") || line.trim.endsWith(":latest"))
        if (offending.nonEmpty)
          sys.error(
            "dockerLocal: mutable ':latest' image tag(s) in docker-compose.local.yml: " +
              offending.mkString(" | ")
          )
        log.info(
          "dockerLocal: docker-compose.local.yml passed the immutable-tag check. " +
            "Start it with 'docker compose -f docker-compose.local.yml up' outside sbt."
        )
      }
    }
  )

// ---------------------------------------------------------------------------
// Aliases. `check` is the repository definition of done.
// ---------------------------------------------------------------------------

// Format in place (sbt definition, Compile/Test sources, contract sources).
addCommandAlias(
  "fmt",
  ";scalafmtSbt;scalafmtAll;Contract/scalafmt;sparkAnalytics/Compile/scalafmt;sparkAnalytics/Test/scalafmt;sparkAnalytics/Contract/scalafmt"
)

// Format check, module-graph policy, contract wiring policy, then BOTH compiler
// lines, then the test marker.
//
// Scala 3 block: `Test/compile` and `Contract/compile` are command-line tasks,
// so they aggregate over the Scala 3 projects. Root's own suites are listed in
// the marker by `markTestRun`.
//
// Scala 2.12 block: `++<scala212>` switches only the projects that declare that
// line. `verifyScala212Line` proves the switched matrix AND reports, per 2.12
// project, how many Scala sources and discovered tests exist; it fails when a
// project has sources but no tests. `scala212Probe` then performs a REAL,
// unconditional 2.12 scalac run with `sparkAnalytics`'s exact scalacOptions:
// without it, the empty `modules/spark` tree would satisfy the compile tasks
// without invoking scalac at all. The Spark compile/test/contract tasks follow;
// `verifyScala212Tests` runs the Spark suites and records what ran as evidence.
// `sparkAnalytics/Compile/packageBin` proves artifact naming/packaging.
//
// `verifyScala212Tests` is the only place the Spark suites run. `markTestRun`
// is the only place the Scala 3 suites run: it uses a ScopeFilter over the
// Scala 3 projects that actually declare tests, requires the 2.12 evidence from
// this same `check`, and writes the marker last. The alias deliberately does
// not contain a bare `Test/test` or `Contract/test`, and no suite runs twice.
// The marker text lists every project, its Scala line, and the suites/counts;
// it cannot be written when any listed suite fails or the Spark evidence is
// missing.
addCommandAlias(
  "check",
  s";clearTestEvidence;validateModuleGraph;validateVersionLedger;validateContractConfiguration;scalafmtSbtCheck;scalafmtCheckAll;Contract/scalafmtCheck;sparkAnalytics/Compile/scalafmtCheck;sparkAnalytics/Test/scalafmtCheck;sparkAnalytics/Contract/scalafmtCheck;verifyScala3Line;Test/compile;Contract/compile;++${Dependencies.scala212};verifyScala212Line;scala212Probe/clean;scala212Probe/Compile/compile;core/Compile/compile;entityResolution/Compile/compile;sparkAnalytics/Compile/compile;core/Test/compile;entityResolution/Test/compile;sparkAnalytics/Test/compile;core/Contract/compile;entityResolution/Contract/compile;sparkAnalytics/Contract/compile;verifyScala212Tests;sparkAnalytics/Compile/packageBin;++${Dependencies.scala3};verifyScala3Line;markTestRun"
)

// Thin job archives for EMR submission. Hadoop and Spark are Provided, so the
// runtime supplies them; no shading or assembly step is defined in Phase 2.
// The Spark archive is built on the 2.12 line, because that is the only line on
// which `sparkAnalytics` has a resolvable classpath.
addCommandAlias(
  "packageJobs",
  s";hadoop/Compile/packageBin;++${Dependencies.scala212};sparkAnalytics/Compile/packageBin;++${Dependencies.scala3}"
)

// Local container composition. Inert until a module owner adds images.
addCommandAlias("dockerLocal", "dockerLocalInfo")
