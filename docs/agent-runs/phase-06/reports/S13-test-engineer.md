# S13 — artifact-level adversarial checks on the exported files (test-engineer)

Order: **S13**, `docs/agent-runs/phase-06/work-order.md` routing table
("Artifact-level adversarial checks on the exported Parquet/manifest **files**
from `tests/**`, without importing `sparkAnalytics`"), depending on **S12**.

**STATUS: implemented. 15/15 `ExportArtifactSpec` tests pass.**

---

## 1. The constraint, and why it is the point

`s13` must not import `sparkAnalytics`. That is not a style rule: the module is
Scala 2.12.21 only, `tests` is Scala 3.3.9 only, and the two artifacts are binary
incompatible, so they cannot share a classpath.

It is also what makes the check meaningful. If the reader were the writer, a bug
in the writer would satisfy both sides of every assertion. Here the only
interface is **the files on disk**, read with `java.nio` and nothing else.

## 2. What is checked, and against what

`tests/src/test/scala/dev/scholarchain/tests/phase06/ExportArtifactSpec.scala`,
run under the `tests` project. The run under test is `s12-local-005`, the S12
run whose export carries the four load manifests.

| # | Check | Why it can fail |
|---|---|---|
| 1 | the export is large enough to mean anything | ≥ 60 Parquet files and exactly 4 manifests; a wrong path or an aborted run fails this first |
| 2 | every scope has at least one Parquet file | a scope directory that is absent or empty |
| 3 | every Parquet file begins and ends with `PAR1` | a truncated or half-written file |
| 4 | every part file is named `part-*.parquet` | a stray temporary counted as output, or a broken rename |
| 5 | no zero-byte Parquet file | an empty write that still emitted a part file |
| 6 | the two scopes' directories are disjoint | one directory reachable as the other scope |
| 7 | resolved-only tables are non-empty | a scope that claims a population and wrote nothing |
| 8 | all four manifests exist | `neptune`, `dynamodb`, `s3`, `s3-vectors` |
| 9 | every manifest has a header and ≥ 1 data row | an empty or header-only manifest |
| 10 | **no manifest claims a load that happened** | every `loadState` must be `not-loaded` |
| 11 | every manifest row names a path that exists | a manifest pointing at a dead directory |
| 12 | every manifest row declares its policy version | an unversioned manifest |
| 13 | the run report states its environment | a report indistinguishable from a cluster run |
| 14 | the run report carries all 11 required sections | a silently incomplete report |
| 15 | the report does not present a fabricated precision or recall | M2: no `1.0/1.0` as a quality figure |

Check **10** is the one this phase most needs. The export builds manifests for
four AWS load targets that **nothing has loaded**. A manifest reading `loaded`
would be a fiction that a later deployment step could act on. Every row must say
`not-loaded` until a human gate authorises a load, and the check enforces it at
the file level.

Check **15** enforces the M2 non-waiver mechanically rather than by convention:
the Phase 5 gold file is non-compliant, so `1.0/1.0` must not appear as a quality
figure anywhere in a Phase 6 artifact.

## 3. What this suite found

Three real defects, none of which the producing layer's own tests had caught:

### 3.1 The manifests were never written to disk

S11 built the four load manifests as in-memory DataFrames and returned them in
`ExportResult.manifests`. They died with the JVM. S12's run wrote **65 Parquet
files and zero manifests** — so the load manifests the work order requires as
deliverables did not exist as artifacts at all.

**Fixed in S11** (`GraphExporter`): each manifest is now written as a
single-partition CSV with a header under `<exportRoot>/manifests/<target>/`, and
`ExportResult` carries `manifestPaths` naming the directory. Re-run as
`s12-local-005`; all four manifests now exist with measured row counts and
`loadState=not-loaded`.

The recorded path is the **directory**, not a guessed filename: Spark names its
part file unpredictably, and a guessed path would be a path that does not exist.

### 3.2 The suite skipped all fourteen tests and reported success

The first version resolved the run directory as
`Paths.get("target", …).toAbsolutePath`. sbt runs a subproject's tests with the
**module** directory as the working directory, so the path resolved to
`tests/target/…`, found nothing, and every check called `assume(...)` and
skipped. The output was `EXIT=0` — a green run that had checked nothing.

**Fixed** by resolving the repository root explicitly, walking up until
`build.sbt` is found, and failing loudly if it is not. This is the same trap
Phase 4 recorded for Hadoop relative paths; it is recorded again here because it
recurred in a different module.

### 3.3 The suite could still pass over an empty export

After fixing the path, a future run that produced fewer files would have made
every per-file check iterate over a smaller set and still pass. Check **1** now
asserts the input is the real S12 output (≥ 60 files, exactly 4 manifests).

## 4. What was deliberately *not* done

**`ParquetFileReader` was not used.** `parquet-hadoop` is not a declared
dependency of the `tests` module — it is present in the coursier cache only as a
transitive artifact of Spark. Adding it to `build.sbt` is a `build-engineer`
change, and this order does not own that file. The checks therefore read the
format's own magic bytes rather than parsing footers, which detects truncation
and empty writes (the realistic failure modes) without a new dependency.

**Reading columns was not attempted.** Without a Parquet reader, a content-level
assertion would need either a new dependency or a hand-rolled decoder. Neither is
justified when the producer's own suite (`ExportSpec`, 22 tests) already checks
row counts and schemas against the frames it wrote, and S12's report records them.

**This is stated as a limitation, not hidden.** If a future order adds
`parquet-hadoop` to `tests`, checks 3 and 4 should be strengthened to footer
parsing and column-level assertions.

## 5. What a passing run establishes

That the exported artifacts exist, are structurally intact, are separated by
scope, and that their manifests do not overstate what has been loaded; and that
the run report is complete and free of the one forbidden quality claim.

It does **not** establish that the *contents* of the Parquet files are correct.
That is the producer's suite plus S12's measured distributions.

## 6. RR compliance

All nine risk rules are stated. Review round S14 (MJ-4) found this table covered
only six of them, so an omission could be read as compliance.

| Risk | How S13 is affected |
|---|---|
| **RR1** | Every figure is from the local 41-file corpus. No scale claim. |
| **RR2** | The suite reads the S12 export, a derived artefact. It cannot verify that the export traces to `dblp-widened-2026-10-31.xml` (sha256 `fd93e58a…`) — that obligation belongs to S12's run manifest, where it is now cited. S13 neither repeats nor contradicts the claim. |
| **RR3** | No coverage figure is computed or quoted. |
| **RR4** | The suite checks the export's work table is declared absent; no work-merge number is computed. |
| **RR5** | No claim is made about data provenance beyond the paths it verifies exist. |
| **RR6** | The suite asserts no per-researcher metric; it reads counts only. |
| **RR7** | Neither `CONFLICT_RECORDS=26` nor `CONFLICT=673` appears in the suite or in the report it inspects. |
| **RR8** | No runtime or performance claim is made; elapsed times are printed for the reader, not asserted. |
| **RR9** | The synthetic DBLP fixture is never read here; only the S12 export is. |
| **M2** | Check 15 enforces the non-waiver at the file level. This is a text heuristic (a number plus the phrase "not computed" elsewhere would pass), so it is stated as a guard, not a proof. |

## 7. Evidence

- Focused: `target/phase-06-spark/s13-spec-01.log` (15/15).
- Gate: `s13-gate-run-01` — `raw/S13-gate-run-01-markers.md`.

**Not cross-model validation.** Same `deepseek-flash` family.
