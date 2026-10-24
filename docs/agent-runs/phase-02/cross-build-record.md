# Cross-build change — evidence and review record

Date: 2026-10-24
Trigger: project author ratified a cross-build design (Spark jobs in Scala 2.12,
`core` compiled for both). Human architect selected implementation option A with
Spark on Scala 2.12.21.

## Ratified target shape

| Project | Scala versions |
|---|---|
| `core` | 3.3.9 + 2.12.21 |
| `entityResolution` | 3.3.9 + 2.12.21 |
| `sparkAnalytics` | 2.12.21 only, Spark `_2.12` Provided |
| `hadoop`, `storage`, `rag`, `services`, `tests`, root | 3.3.9 only |
| `tests` | no dependency on `sparkAnalytics` |

## Evidence collected

Logs preserved beside this file:
- `raw-sbt-check-cross-build.log` — final green `sbt check` (EXIT 0, 0 errors).
- `raw-sbt-check-cross-build-failure.log` — the build-definition type error that
  briefly made `build.sbt` unloadable (`thisProject.value` passed where a
  `ProjectReference` was required). Preserved, not hidden.
- `raw-spark-classpath-2.12.log` — `++2.12.21` classpath: all Spark jars `_2.12`.
- `raw-spark-classpath-without-plusplus.log` — without `++`, resolution of
  `scholarchain-core_2.12` fails. This is the documented command trap.

### Version declarations (observed)

```
core             crossScalaVersions = 3.3.9, 2.12.21
entityResolution crossScalaVersions = 3.3.9, 2.12.21
sparkAnalytics   scalaVersion       = 2.12.21
tests            scalaVersion       = 3.3.9
```

### Spark binary line (observed under `++2.12.21`)

```
spark-core_2.12-3.5.8.jar
spark-sql_2.12-3.5.8.jar
spark-catalyst_2.12-3.5.8.jar   (transitive)
_2.13 artifacts on the classpath: 0
```

### Final gate output (observed)

```
[info] Setting Scala version to 2.12.21 on 4 projects.
[info] scala212Evidence: core scala=2.12.21 sources=compile:0,test:0,contract:0 tests=unit:0,contract:0
[info] scala212Evidence: entityResolution scala=2.12.21 sources=compile:0,test:0,contract:0 tests=unit:0,contract:0
[info] scala212Evidence: sparkAnalytics scala=2.12.21 sources=compile:0,test:0,contract:0 tests=unit:0,contract:0
[info] verifyScala212Line: 2.12 compiler line, Scala source counts and discovered tests are consistent.
[info] scala212Probe: ... ScalacFlagProbe.scala with scalacOptions=-encoding utf-8 -deprecation -feature -unchecked -release 17 -Ywarn-value-discard
[info] compiling 1 Scala source to .../target/scala212-probe/target/scala-2.12/classes ...
[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=0,contract=0
[info] Setting Scala version to 3.3.9 on 8 projects.
Test run dev.scholarchain.build.BuildPolicyContractSpec finished: 0 failed, 0 ignored, 6 total
Test run dev.scholarchain.build.BuildDefinitionSpec finished: 0 failed, 0 ignored, 8 total
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 8, Failed 0, Errors 0, Passed 8
[info] markTestRun: recorded .github/.last-test-run
[info] markTestRun: recorded .claude/.last-test-run
EXIT=0
```

### Marker text (observed, now explicit rather than aggregated)

```
status=PASS
recorded_at=2026-10-24T21:21:45.306521766Z
sbt_version=1.13.0
scala3_line=3.3.9
scala3_projects=root:3.3.9
scala212_line=2.12.21
spark_evidence_recorded_at=2026-10-24T21:21:43.000789916Z
suite=root/Test scala=3.3.9 tests=1 names=dev.scholarchain.build.BuildDefinitionSpec
suite=root/Contract scala=3.3.9 tests=1 names=dev.scholarchain.build.BuildPolicyContractSpec
suite=sparkAnalytics/Test scala=2.12.21 tests=0 names=-
suite=sparkAnalytics/Contract scala=2.12.21 tests=0 names=-
```

The `tests=0` entries are deliberate: Phase 2 has no module sources, and the
marker now reports that instead of implying suites ran.

## Review verdict

`code-reviewer` (separate session, read-only): **APPROVE WITH CONDITIONS**.

Findings and their disposition:

| ID | Severity | Finding | Disposition |
|---|---|---|---|
| B-1 | BLOCKER | Code asserted amendment 02 as ratified while the constitution was unamended | Build comment reworded to true status; amendment 02 still unapplied |
| B-2 | BLOCKER | Stop gate scans `project/`/`modules/` without pruning `target/`, so sbt output trips it | `proposed-amendment-03.diff` prepared; not applied |
| B-3 | BLOCKER | `check` claimed 2.12 compile/tests that never ran | Fixed: source/test counts reported, scalac-flag probe really compiles, guard fails if sources exist without tests |
| B-4 | MAJOR | `markTestRun` used root-scoped `(Test / test)`, not aggregation; marker overstated | Fixed: `ScopeFilter` over projects with suites; marker lists each suite explicitly |
| B-5 | BLOCKER | `human-gate-02.md` says SIGNED/RATIFIED with blank statement, commit hash, signature | **Open — human must complete the record** |
| M-1 | MAJOR | Bare `sbt compile`/`test` false-greens; bare Spark compile fails | Documented `++` requirement; guard added |
| M-2 | MINOR | 2.12 scalac options never exercised | Fixed by the generated 2.12 probe source |
| M-3 | MINOR | `validateModuleGraph` cannot see a wrong `_2.13` suffix | Documented as unenforced |
| M-4 | MINOR | Only root `Contract` tree validated | Documented as unenforced |
| NIT-1 | NIT | Stale MUnit/Spark comments in the ledger | Fixed by `dependency-updater` (Addendum 03) |
| NIT-2 | NIT | Packaging unproven | Fixed: `sparkAnalytics/Compile/packageBin` in the gate |

## What `sbt check` proves — and does not prove

Proves: the Scala 3 line compiles; the 2.12 line compiles with its own flags;
Spark resolves to `_2.12` and nothing `_2.13`; the module graph and ledger
validate; both build-policy suites pass; the artifact packages; the marker is
written only on success.

Does **not** prove: that Spark code compiles or that Spark tests pass — there is
no Spark source yet. That proof belongs to Phase 6, when `spark-engineer` adds
the first real 2.12 sources.

## Reproducibility warning

`sbt ++2.12.21` is required for any Spark work. A bare
`sbt sparkAnalytics/Compile/compile` fails resolving `scholarchain-core_2.12`,
and a bare root `sbt compile` silently excludes `sparkAnalytics`.

## Approved test wrapper (added 2026-10-24)

`sbt check` alone can never satisfy the Stop gate: `markTestRun` writes the
marker inside the task graph, then sbt flushes ~40 generated stream files under
`*/target/streams/**` **10–20 ms later**, during its own shutdown. The hook scans
those trees without pruning `target/`, so the marker is always stale by the time
sbt exits.

Measured, not inferred:

```
.github/.last-test-run                                 16:22:59.647
modules/core/target/streams/.../discoveredMainClasses/data   16:22:59.657
modules/core/target/streams/.../compileOutputs/previous      16:22:59.667
... 40 generated files newer than the marker
```

`sbt check` is therefore no longer the approved command. The approved command is:

```
bash scripts/build/check.sh
```

It runs `sbt check`, and only if that exits 0 does it re-stamp both markers after
the sbt process has exited. `markTestRun` is unchanged and still refuses to write
on failure, so the in-sbt gate is not weakened. Acceptance test after the
wrapper:

```
$ find build.sbt project modules tests datasets infra experiments src \
    -type f -newer .github/.last-test-run -print | wc -l
0
```

The permanent fix remains `proposed-amendment-03.diff` (prune generated state in
both hook path sets). The wrapper addresses marker ordering; the amendment
addresses the hook's scan scope. Both are wanted: the wrapper cannot protect
against a later tool that writes into a monitored path after it exits.
