# S0 — Spark forked-test JVM policy (build-engineer)

Order: `docs/agent-runs/phase-06/work-order.md`, "S0 detail (first order,
`build-engineer`)". Baseline HEAD `971be0e`, working tree clean except the
untracked work order.

## Status

**STATUS: DONE**

Scope was build structure only: `sparkAnalytics`'s forked-test JVM options plus
a build-policy assertion. No module graph, Scala line, version value, dependency
scope or `check` alias was changed, and no dependency was added.

**S0 does NOT prove Spark runs.** It proves only that the JVM options required
by a local Spark 3.5.8 on JDK 17 are declared once and applied to both forked
scopes of `sparkAnalytics`. The first executable proof is S1's `SparkSession`
test under `modules/spark/src/test/scala/**`.

## What changed

### 1. `build.sbt` — the option list, defined once

`lazy val sparkTestJvmOptions: Seq[String]` (build.sbt:420-439), preceded by a
comment block (build.sbt:380-418) that states, per option, why it exists
(JDK 17 module encapsulation; Spark/Netty/Kryo reflective access; heap and
metaspace bounds). The reason the list exists at all: `sparkAnalytics` forked
its test JVM already (`Test / fork := true` in `commonSettings`) but inherited
no `--add-opens` and no explicit heap.

### 2. `build.sbt` — applied to `sparkAnalytics` only, in both scopes

build.sbt:462-468, appended with `++=` so nothing is replaced:

```
Test / javaOptions ++= sparkTestJvmOptions,
Contract / javaOptions ++= sparkTestJvmOptions,
```

The `-Dscholarchain.scala.version=…` option added by `commonSettings` (Test) and
`contractSettings` (Contract) survives; the root project's `crossBuildFacts`
options are untouched; the `update` guard and `Test / fork := true` are
unchanged.

### 3. `build.sbt` — build facts that read the LIVE settings

`crossBuildFacts` was converted from `settingKey` to `taskKey`
(build.sbt:647-656) because `javaOptions` is a `TaskKey[Seq[String]]`, and sbt
rejects "a setting cannot depend on a task". Its only two consumers,
`Test / javaOptions` and `Contract / javaOptions` of the root project
(build.sbt:767-768), are task keys, so the conversion is behaviour-preserving
for every existing fact (`scholarchain.cross.matrix`, `scholarchain.tests.edges`,
`scholarchain.spark.deps`).

Three facts added (build.sbt:751-763), each read from the scoped setting itself
— so they report what sbt will actually pass, not a second copy of the list:

- `-Dscholarchain.spark.test.jvm=` from `sparkAnalytics / Test / javaOptions`
- `-Dscholarchain.spark.contract.jvm=` from `sparkAnalytics / Contract / javaOptions`
- `-Dscholarchain.tests.test.jvm=` from `tests / Test / javaOptions` (the
  Scala 3-only control sample for the leak assertion)

### 4. `src/test/scala/dev/scholarchain/build/BuildDefinitionSpec.scala`

Existing assertions were **not** modified; the spec grows from 8 to 10 tests.

- `requiredSparkJvmOptions` (lines 49-78): the required option set stated
  independently of `build.sbt`, so the expectation cannot drift with the
  implementation.
- `jvmOptionsFact` (lines 80-82): parses a comma-separated options fact.
- New test `"sparkAnalytics Test and Contract forked JVMs carry the Spark JVM
  policy"` (lines 237-263): every required token present in **both** facts, the
  heap token `-Xmx4g` present, and `-Dscholarchain.scala.version=` still present
  in both scopes (the `++=`-did-not-replace proof).
- New test `"the Spark forked-JVM policy does not leak into a Scala 3 project"`
  (lines 265-276): `tests / Test` carries none of the Spark options and keeps
  its Scala 3 scalaVersion option. The leak check was possible without
  contorting the build because `tests` is a normal project whose `Test /
  javaOptions` can be republished as one more fact.

## Exact option list as applied

Order in `Test / javaOptions` and `Contract / javaOptions` of
`sparkAnalytics` (identical in both scopes; see the `show` output below):

```
-Dscholarchain.scala.version=2.12.21     (from commonSettings/contractSettings, preserved)
-Xms512m
-Xmx4g
-XX:MaxMetaspaceSize=1g
-Dio.netty.tryReflectionSetAccessible=true
--add-opens=java.base/java.lang=ALL-UNNAMED
--add-opens=java.base/java.lang.invoke=ALL-UNNAMED
--add-opens=java.base/java.lang.reflect=ALL-UNNAMED
--add-opens=java.base/java.io=ALL-UNNAMED
--add-opens=java.base/java.net=ALL-UNNAMED
--add-opens=java.base/java.nio=ALL-UNNAMED
--add-opens=java.base/java.util=ALL-UNNAMED
--add-opens=java.base/java.util.concurrent=ALL-UNNAMED
--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED
--add-opens=java.base/sun.nio.ch=ALL-UNNAMED
--add-opens=java.base/sun.nio.cs=ALL-UNNAMED
--add-opens=java.base/sun.security.action=ALL-UNNAMED
--add-opens=java.base/sun.util.calendar=ALL-UNNAMED
```

## Verification

Raw command lines and output, including exit codes:
`docs/agent-runs/phase-06/raw/S0-command-output.txt`.

That file is verbatim sbt/wrapper output, selected from a 540,364-line /
70,231,266-byte capture: the removal is limited to slf4j `DEBUG` lines and test
stdout of modules this order did not change (the hadoop mini-cluster suites log
every Hadoop configuration key at DEBUG). The file states the filter, the counts
and the location of the unfiltered capture, which is kept at the git-ignored
`target/phase-06/S0-raw-full-unfiltered.txt`. The capture also contains one
earlier `check.sh` invocation that the tool harness cut off before it finished
(no `### exit=` line, no PASS). It is kept, labelled, and not the recorded
result.

### `sbt "show sparkAnalytics/Test/javaOptions"` — exit 0

```
[info] * -Dscholarchain.scala.version=2.12.21
[info] * -Xms512m
[info] * -Xmx4g
[info] * -XX:MaxMetaspaceSize=1g
[info] * -Dio.netty.tryReflectionSetAccessible=true
[info] * --add-opens=java.base/java.lang=ALL-UNNAMED
[info] * --add-opens=java.base/java.lang.invoke=ALL-UNNAMED
[info] * --add-opens=java.base/java.lang.reflect=ALL-UNNAMED
[info] * --add-opens=java.base/java.io=ALL-UNNAMED
[info] * --add-opens=java.base/java.net=ALL-UNNAMED
[info] * --add-opens=java.base/java.nio=ALL-UNNAMED
[info] * --add-opens=java.base/java.util=ALL-UNNAMED
[info] * --add-opens=java.base/java.util.concurrent=ALL-UNNAMED
[info] * --add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED
[info] * --add-opens=java.base/sun.nio.ch=ALL-UNNAMED
[info] * --add-opens=java.base/sun.nio.cs=ALL-UNNAMED
[info] * --add-opens=java.base/sun.security.action=ALL-UNNAMED
[info] * --add-opens=java.base/sun.util.calendar=ALL-UNNAMED
[success] Total time: 0 s, completed Nov 1, 2026, 12:29:53 AM
```

### `sbt "show sparkAnalytics/Contract/javaOptions"` — exit 0

Identical to the `Test` list above: the same 18 entries, in the same order,
ending with `[success] Total time: 0 s, completed Nov 1, 2026, 12:29:58 AM`.
Both outputs are in the raw file; the run with both scopes in one command also
exited 0.

### `bash scripts/build/check.sh` — exit 0

Tail of the completed invocation:

```
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
[success] Total time: 201 s (0:03:21.0), completed Nov 1, 2026, 12:34:22 AM
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T05:34:23.345Z)
### exit=0
```

Both compiler lines were proved in the same run:

```
[info] scalaLine: sparkAnalytics scalaVersion=2.12.21 crossScalaVersions=2.12.21
[info] scala212Evidence: sparkAnalytics scala=2.12.21 sources=compile:0,test:0,contract:0 tests=unit:0,contract:0
[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=0,contract=0
```

`sparkAnalytics` still has zero Scala sources — S0 deliberately adds none; the
evidence line is the guard that will force S1's tests to exist once Spark code
lands. `BuildDefinitionSpec` ran inside the gate with **10** tests, 0 failed.

### Targeted pre-gate run

```
sbt "Test/testOnly dev.scholarchain.build.BuildDefinitionSpec"
Test run dev.scholarchain.build.BuildDefinitionSpec finished: 0 failed, 0 ignored, 10 total 0.12s
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] exit=0
```

## Commands run (exact)

```
sbt "show sparkAnalytics/Test/javaOptions" "show sparkAnalytics/Contract/javaOptions"
sbt "show sparkAnalytics/Test/javaOptions"
sbt "show sparkAnalytics/Contract/javaOptions"
sbt scalafmtSbt scalafmtAll
sbt "Test/testOnly dev.scholarchain.build.BuildDefinitionSpec"
bash scripts/build/check.sh
```

Toolchain, exported by the wrapper and by these manual runs:
`PATH="$HOME/.local/bin:$PATH"`, `JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"`.
`sbt -V`, `--version` and `-batch` were not used.

## Build-policy assertions extended

`BuildDefinitionSpec`, 8 -> 10 tests. Extended by addition only; the two new
tests are the `sparkAnalytics` per-scope assertion and the Scala 3 leak
assertion described above. `markTestRun` recorded `root/Test` with
`BuildDefinitionSpec` in the gate run, and the observed suite count is 10
(0 failed) both in `testOnly` and inside `check.sh`.

## Deviations from the specification

1. `crossBuildFacts` changed from `settingKey[Seq[String]]` to
   `taskKey[Seq[String]]`. The specification asked for the facts to "prove the
   settings are applied, not merely declared", which requires reading
   `sparkAnalytics / Test / javaOptions`; `javaOptions` is a task key, so a
   setting key cannot read it (`build.sbt:746: error: A setting cannot depend on
   a task`). The key's only consumers are two task keys, so no other behaviour
   changes. The first failed load is kept in the unfiltered capture
   (`target/phase-06/S0-raw-full-unfiltered.txt`); the filtered evidence file
   keeps its `[error]`/`[warn]` lines and its `### exit=1`.
2. One additional fact (`scholarchain.tests.test.jvm`) was added, to satisfy the
   optional leak assertion.

## What S0 does not do / not owned here

- S0 does not start a `SparkSession` and does not prove Spark works. S1 owns
  that proof (`spark-engineer`, `modules/spark/src/test/scala/**`).
- `modules/spark/**` was not touched. `project/Dependencies.scala`, the module
  graph, Scala lines, dependency scopes, the `check` alias and every other
  project's settings were not touched.
- No version value needed to change; `BLOCKED-ON dependency-updater` was not
  required.

## Residual-risk and M2 statement (RR1-RR9)

S0 changes no data, no identity decision and no metric, so RR1-RR9 and the M2
non-waiver are unaffected: this order produces no corpus, no coverage figure, no
matcher quality figure, and no graph or work counts. It makes no scale,
snapshot, EMR or performance claim. The only executed measurements are build
setting reads and test-suite results on the local toolchain (JDK 17.0.21, sbt
1.13.0).
