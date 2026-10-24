package dev.scholarchain.build

import java.nio.file.{Files, Path}

/** Contract assertions on the build policy itself.
  *
  * These are not application tests. They read the executable build policy (`build.sbt`) and assert
  * the properties that `sbt check` must preserve, plus the wiring property that makes the contract
  * suite real: this class must be loaded from the `contract-classes` output tree, never from
  * `test-classes`.
  *
  * The suite lives in `src/contract/scala` and is discovered by `Contract/definedTestNames`, so
  * `Contract/test` executes something and cannot silently become a no-op again.
  */
class BuildPolicyContractSpec extends munit.FunSuite {

  private def repositoryRoot(): Path = {
    var current = Path.of(sys.props("user.dir")).toAbsolutePath.normalize()
    while (current != null && !Files.isRegularFile(current.resolve("build.sbt"))) {
      current = current.getParent
    }
    assert(current != null, "build.sbt not found above the test working directory")
    current
  }

  private lazy val buildFile: Path = repositoryRoot().resolve("build.sbt")
  private lazy val buildText: String = Files.readString(buildFile)

  /** Body string of `addCommandAlias("<name>", "<body>")`. */
  private def aliasBody(name: String): String = {
    val nameLiteral = "\"" + name + "\","
    val start = buildText.indexOf(nameLiteral)
    assert(start >= 0, s"""addCommandAlias("$name", ...) not found in $buildFile""")
    val bodyStart = buildText.indexOf('"', start + nameLiteral.length)
    assert(bodyStart >= 0, s"alias $name has no quoted body")
    val bodyEnd = buildText.indexOf('"', bodyStart + 1)
    assert(bodyEnd >= 0, s"alias $name has an unterminated body")
    buildText.substring(bodyStart + 1, bodyEnd)
  }

  /** Text of the `markTestRun` task definition, up to the next task. */
  private def markTestRunBody(): String = taskBody("markTestRun", "dockerLocalInfo")

  /** Text of a named task definition, from `<task> := {` up to the next named task. */
  private def taskBody(name: String, nextTask: String): String = {
    val start = buildText.indexOf(name + " := {")
    assert(start >= 0, s"$name definition not found in build.sbt")
    val end = buildText.indexOf(nextTask + " := {", start)
    assert(end > start, s"could not delimit the $name body")
    buildText.substring(start, end)
  }

  private def isFloatingVersion(literal: String): Boolean = {
    val value = literal.trim
    val lower = value.toLowerCase
    lower == "latest" || lower.startsWith("latest.") ||
    value.contains("+") || lower.endsWith("-snapshot") ||
    value.startsWith("[") || value.startsWith("(") || value.contains(",")
  }

  test("contract tests are loaded from the contract output tree, not the unit-test tree") {
    val location = Option(getClass.getProtectionDomain)
      .flatMap(domain => Option(domain.getCodeSource))
      .map(_.getLocation)
      .map(url => Path.of(url.toURI).toString)
      .getOrElse(fail("the contract spec has no code source location"))

    val normalized = location.stripSuffix("/")
    assert(
      normalized.endsWith("contract-classes"),
      s"contract spec was loaded from $location, expected a contract-classes output directory"
    )
    assert(
      !normalized.endsWith("test-classes"),
      s"contract spec was loaded from the unit-test output tree: $location"
    )
  }

  test("check alias contains the mandated gates in order") {
    val body = aliasBody("check")
    val ordered = Seq(
      "validateModuleGraph",
      "validateVersionLedger",
      "validateContractConfiguration",
      "scalafmtSbtCheck",
      "scalafmtCheckAll",
      "Contract/scalafmtCheck",
      "verifyScala3Line",
      "Test/compile",
      "Contract/compile",
      "++${Dependencies.scala212}",
      "verifyScala212Line",
      "++${Dependencies.scala3}",
      "markTestRun"
    )
    val positions = ordered.map(token => token -> body.indexOf(token))
    val missing = positions.collect { case (token, index) if index < 0 => token }
    assertEquals(missing, Seq.empty[String], s"check alias is missing gate(s): $missing")

    val indices = positions.map(_._2)
    assertEquals(indices, indices.sorted, s"check alias gates are out of order: $body")
    assert(body.trim.endsWith("markTestRun"), s"check alias must end with markTestRun: $body")
  }

  test("check compiles the Scala 2.12 line before restoring 3.3.x, and writes the marker last") {
    val body = aliasBody("check")
    val switch212 = "++${Dependencies.scala212}"
    val switch3 = "++${Dependencies.scala3}"
    val start = body.indexOf(switch212)
    assert(start >= 0, s"check must switch to the Scala 2.12 line via $switch212: $body")
    val end = body.indexOf(switch3, start)
    assert(
      end > start,
      s"check must restore the Scala 3 line via $switch3 after the 2.12 block: $body"
    )
    val block212 = body.substring(start, end)
    // Production, unit-test and contract trees of every 2.12-capable project
    // must compile on the 2.12 line; `sparkAnalytics` proves Spark `_2.12`
    // resolves, and the Test/Contract trees prove `munit_2.12` resolves.
    Seq(
      "core/Compile/compile",
      "entityResolution/Compile/compile",
      "sparkAnalytics/Compile/compile",
      "core/Test/compile",
      "entityResolution/Test/compile",
      "sparkAnalytics/Test/compile",
      "core/Contract/compile",
      "entityResolution/Contract/compile",
      "sparkAnalytics/Contract/compile"
    ).foreach { command =>
      assert(block212.contains(command), s"the 2.12 block of check must run $command: $block212")
    }
    // Execution of the Spark suites happens exactly once, inside
    // `verifyScala212Tests`: it runs both suites and only then records the
    // evidence `markTestRun` consumes, so a failing Spark suite aborts the
    // alias before any evidence exists.
    val runner = taskBody("verifyScala212Tests", "validateModuleGraph")
    Seq(
      "(sparkAnalytics / Test / test).value",
      "(sparkAnalytics / Contract / test).value"
    ).foreach { command =>
      assert(runner.contains(command), s"verifyScala212Tests must execute $command: $runner")
    }
    val evidenceWrite = runner.indexOf("IO.write(file, body)")
    assert(evidenceWrite >= 0, s"verifyScala212Tests must record evidence: $runner")
    assert(
      runner.indexOf("(sparkAnalytics / Test / test).value") < evidenceWrite &&
        runner.indexOf("(sparkAnalytics / Contract / test).value") < evidenceWrite,
      s"verifyScala212Tests must run both Spark suites before recording evidence: $runner"
    )
    assert(
      block212.contains("verifyScala212Line"),
      s"the 2.12 block must prove the switched matrix: $block212"
    )
    assert(
      body.indexOf("verifyScala3Line") < start,
      "the default Scala 3 line must be proven before the 2.12 switch"
    )
    assert(
      body.lastIndexOf("verifyScala3Line") > end,
      "the Scala 3 line must be re-proven after it is restored"
    )
    // Version values are single-sourced in project/Dependencies.scala; the
    // alias must interpolate them rather than repeat literals.
    assert(
      !body.contains("2.12.21"),
      s"check must not repeat the Scala 2.12 version literal: $body"
    )
    assert(!body.contains("3.3.9"), s"check must not repeat the Scala 3 version literal: $body")
  }

  test("scalac options are split per compiler line and keep value-discard on both") {
    // `-Wvalue-discard` does not exist on Scala 2.12 and `-Ywarn-value-discard`
    // does not exist on Scala 3. A single shared list would either break the
    // 2.12 compile or silently drop the warning from one line.
    def block(startMarker: String): String = {
      val start = buildText.indexOf(startMarker)
      assert(start >= 0, s"$startMarker not found in $buildFile")
      val end = buildText.indexOf("\n\n", start)
      assert(end > start, s"could not delimit the $startMarker block")
      buildText.substring(start, end)
    }

    val selection = block("def valueDiscardOption(scalaVersion: String): String =")
    assert(
      selection.contains("\"2.\""),
      s"value-discard selection must branch on the Scala 2 line: $selection"
    )
    assert(
      selection.contains("-Ywarn-value-discard"),
      s"Scala 2.12 must keep -Ywarn-value-discard: $selection"
    )
    assert(
      selection.contains("-Wvalue-discard"),
      s"Scala 3 must keep -Wvalue-discard: $selection"
    )

    val shared = block("lazy val sharedScalacOptions: Seq[String] =")
    Seq("-encoding", "-deprecation", "-feature", "-unchecked", "-release").foreach { flag =>
      assert(
        shared.contains(flag),
        s"version-neutral flag $flag missing from sharedScalacOptions: $shared"
      )
    }
    assert(
      !shared.contains("-Wvalue-discard") && !shared.contains("-Ywarn-value-discard"),
      s"the version-neutral option list must not carry a value-discard flag: $shared"
    )
  }

  test("check runs each suite exactly once, inside markTestRun") {
    val body = aliasBody("check")
    // Exact command tokens: the aggregated Scala 3 suites must not run in the
    // alias, while the Spark suites run once on the 2.12 line (they cannot be
    // aggregated, see root's definition).
    val commands = body.split(';').map(_.trim).toSet
    assert(
      !commands.contains("Test/test"),
      s"check must not run the aggregated Test/test itself: $body"
    )
    assert(
      !commands.contains("Contract/test"),
      s"check must not run the aggregated Contract/test itself: $body"
    )
    assertEquals(
      commands.count(_ == "sparkAnalytics/Test/test"),
      0,
      s"Spark unit tests must run inside verifyScala212Tests only, not twice: $body"
    )
    assertEquals(
      commands.count(_ == "sparkAnalytics/Contract/test"),
      0,
      s"Spark contract tests must run inside verifyScala212Tests only, not twice: $body"
    )
    val runner = taskBody("verifyScala212Tests", "validateModuleGraph")
    assertEquals(
      runner.split('\n').count(_.trim == "(sparkAnalytics / Test / test).value"),
      1,
      s"verifyScala212Tests must run the Spark unit tests exactly once: $runner"
    )
    assertEquals(
      runner.split('\n').count(_.trim == "(sparkAnalytics / Contract / test).value"),
      1,
      s"verifyScala212Tests must run the Spark contract tests exactly once: $runner"
    )

    val marker = markTestRunBody()
    // The Scala 3 suites are executed through a `ScopeFilter` over the
    // aggregated projects, so the invocation carries `.all(...)`. `inAggregates`
    // is required: a bare single-project `(Test / test).value` would run only
    // the root project's tests (review finding B-4).
    val unitTests = marker.indexOf("(Test / test).all(")
    val contractTests = marker.indexOf("(Contract / test)")
    val writeMarker = marker.indexOf("IO.write(marker")
    assert(
      unitTests >= 0,
      "markTestRun must execute Test/test over the aggregated Scala 3 projects"
    )
    assert(
      contractTests >= 0,
      "markTestRun must execute Contract/test over the aggregated Scala 3 projects"
    )
    assert(
      marker.contains("ScopeFilter(inAggregates(ThisProject, includeRoot = true))"),
      s"markTestRun must aggregate the Scala 3 suites instead of running only root's: $marker"
    )
    assert(writeMarker >= 0, "markTestRun must write the marker")
    // Execution order between the two suites is not guaranteed. Only the real
    // invariant is asserted: both suites are wired before the marker is written.
    assert(
      unitTests < writeMarker && contractTests < writeMarker,
      "markTestRun must run both suites before writing the marker"
    )
  }

  test("build.sbt declares no floating dependency version") {
    // `"group" % "artifact" % <version>` where <version> is either a quoted
    // literal or an identifier such as Dependencies.upickle.
    val coordinate = """(?m)"([^"]+)"\s*(%%?)\s*"([^"]+)"\s*(%%?)\s*("([^"]*)"|([^\s,\)]+))""".r
    val coordinates = coordinate.findAllMatchIn(buildText).toList
    assert(coordinates.nonEmpty, "no dependency coordinates found in build.sbt")

    val violations = coordinates.flatMap { matched =>
      val artifact = matched.group(3)
      Option(matched.group(6)) match {
        case Some(literal) =>
          Option.when(isFloatingVersion(literal))(
            s"$artifact uses the floating version literal \"$literal\""
          )
        case None =>
          val token = matched.group(7)
          Option.when(!token.startsWith("Dependencies."))(
            s"$artifact takes version `$token` from outside the ledger"
          )
      }
    }

    assertEquals(violations, List.empty[String], violations.mkString("; "))
  }
}
