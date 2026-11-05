# E1-E2 — gate-evidence corrections (spark-engineer)

Order: Phase 6 review round 3, conditions **E1** (MAJOR-1), **E2** (MAJOR-2) and **E6**.
Scope: documentation and evidence only.

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 review round 3 — E1, E2, E6
```

---

## 1. Files changed

| File | Change | Where |
|---|---|---|
| `docs/agent-runs/phase-06/raw/S3-command-output.txt` | Replaced the single placeholder token with the verbatim gate lines, measured counts, absolute log path and exit status | §9 "Repository gate", lines 204-239 (placeholder was line 206) |
| `docs/agent-runs/phase-06/reports/S3-spark-engineer.md` | Prepended `## ERRATUM (review round 3, E1)` after the H1 title; body unchanged | line 3, before `Order:` |
| `docs/agent-runs/phase-06/reports/S4-spark-engineer.md` | Prepended `## ERRATUM (review round 3, E2)` after the H1 title; body unchanged (the false §11 line remains) | line 3, before `Order:` |
| `docs/agent-runs/phase-06/raw/S4-command-output.txt` | Appended gate section 6 with the captured run's metadata and decisive lines | line 143, after section 5 |
| `docs/agent-runs/phase-06/reports/E1-E2-spark-engineer.md` | This report | new file |

No `.scala`, `build.sbt`, `project/**`, module, test, or `target/**` file was changed.

---

## 2. E1 — S3 gate evidence

### 2.1 What was wrong

`raw/S3-command-output.txt` §9 held one placeholder token and no gate output. The S3 report §11
printed `recorded_at=...` and claimed the `PASS` line and the measured log size were recorded in
that raw file. They were not.

### 2.2 Facts, each verified by reading the file named

Source: `/home/mngo/projects/ScholarChain/target/phase-06-spark/s3-local-001/S3-check-output.log`

| Fact | Verbatim value | How verified |
|---|---|---|
| wrapper verdict (log line 390895) | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T23:53:07.725Z)` | `grep -n 'PASS'` |
| Scala 2.12 suite summary (log line 100) | `[info] Passed: Total 53, Failed 0, Errors 0, Passed 53` | `grep -n 'Passed: Total'` |
| Scala 2.12 test evidence (log line 101) | `[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=6,contract=0` | `grep -n 'verifyScala212Tests'` |
| Scala 2.12 source evidence (log line 55) | `[info] scala212Evidence: sparkAnalytics scala=2.12.21 sources=compile:33,test:9,contract:0 tests=unit:6,contract:0` | `grep -n 'scala212Evidence'` |
| measured line count | `390895` | `wc -l` |
| `^[error]` count | `0` | `grep -c '^\[error\]'` |

Source for exit status: `target/phase-06-spark/s3-local-001/S3-check-exit.txt` contains exactly
`CHECK_EXIT=0`.

Cross-check: the later `Passed:` lines in the same log (lines 390883-390889: 52, 10, 6, 88, 350,
332, 68) are the Scala 3.3.9 module suites of the same `sbt check`; line 100 is the Scala 2.12.21
`sparkAnalytics` suite. All are recorded in the raw file's new §9 so the reader is not misled by
the multiple totals.

### 2.3 What the erratum says

`reports/S3-spark-engineer.md` now opens with `## ERRATUM (review round 3, E1)`, which states: the
raw evidence previously carried a placeholder; the report's §11 line asserted evidence that file did
not contain; the gate did run; its full output is at
`target/phase-06-spark/s3-local-001/S3-check-output.log`; the decisive lines are now quoted in
`raw/S3-command-output.txt` §9; the real timestamp is **`2026-11-01T23:53:07.725Z`**; and the
original body below is unchanged. The body was not rewritten.

---

## 3. E2 — S4 gate evidence

### 3.1 What was wrong

The owning agent did not run `scripts/build/check.sh` for S4. `reports/S4-spark-engineer.md` §11
printed `recorded_at=...` and pointed at `raw/S4-command-output.txt`, which had no gate section.
`raw/S4-orchestrator-verification.txt` §2 records the same defect.

### 3.2 Facts, each verified by reading the file named

Source directory: `target/phase-06-spark/s4-gate-run-02/`

| Fact | Verbatim value | Source |
|---|---|---|
| exit code | `0` | `exit-code.txt` |
| line count | `392405` | `wc -l full-console.log` |
| `^[error]` count | `0` | `grep -c '^\[error\]' full-console.log`; `error-lines.txt` holds `0` |
| SHA-256 | `7e1d0a1342b7304e4697f399aaf50b8665e8f286d36b1d0276a2eaa2a8af7f9c` | `full-console.sha256`; re-computed with `sha256sum` (matches) |
| marker before | `status=PASS` / `recorded_at=2026-11-02T01:17:26.944Z` / `gate=sbt check EXIT 0 via scripts/build/check.sh` | `marker-before.txt` |
| marker after | `status=PASS` / `recorded_at=2026-11-02T01:27:22.251Z` / `gate=sbt check EXIT 0 via scripts/build/check.sh` | `marker-after.txt` |
| run start / end | `2026-11-02T01:20:50Z` / `2026-11-02T01:27:22Z` | `start-utc.txt`, `end-utc.txt` |
| Spark suite (log line 107) | `[info] Passed: Total 72, Failed 0, Errors 0, Passed 72` | `full-console.log` |
| Scala 2.12 test evidence (log line 108) | `[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=7,contract=0` | `full-console.log` |
| wrapper verdict (log line 392405) | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-02T01:27:22.251Z)` | `full-console.log` |

Attribution note: the `before` marker `01:17:26.944Z` is the state left by the **preceding** wrapper
run, not the start of run-02. `raw/S4-orchestrator-verification.txt` §7 places that run in
`s4-gate-run-01/full-console.log` line 389469, and places the earlier `01:08:22.800Z` run in
`s4-local-001/S4-check-output.log` line 392034. I did not independently re-verify those two
line-number attributions; they are carried from the orchestrator verification and are labelled as
such in the erratum and the raw gate section.

### 3.3 What was written

- `reports/S4-spark-engineer.md` now opens with `## ERRATUM (review round 3, E2)` stating plainly
  that the owning agent did not run the gate, that the ellipsis line asserts a result this order did
  not produce, that the orchestrator ran the gate afterwards, and that S4 is judged on
  `s4-gate-run-02` with the fields in §3.2. The original body, including the false §11 line, is
  unchanged.
- `raw/S4-command-output.txt` gained section 6, "Repository gate (added after this order closed; not
  run by spark-engineer)". It names `raw/S4-gate-run-02-command-output.txt` and
  `raw/S4-gate-run-02-markers.txt`, quotes lines 55, 107, 108 and 392405 of the captured log, and
  records the measured exit code, line count, error count, checksum, and start/end times.

---

## 4. E6 — the "edited after S3 closed out" claim

### 4.1 The claim

`reports/S4-spark-engineer.md` opening paragraph: "Several of those files were edited after S3
closed out; the implementation uses their current contents." "Those files" are
`graph/CanonicalTables.scala`, `graph/CoauthorshipGraph.scala`,
`graph/CoauthorshipGraphBuilder.scala`, `graph/CanonicalSchemas.scala`,
`model/IdentityStatus.scala`, `model/Researcher.scala`, `metrics/*` and "the S2/S3 suites".

### 4.2 Method

`modules/spark/**` is untracked, so there is no git baseline. Three independent sources were used:

1. `docs/agent-runs/phase-06/raw/S2-change-inventory.txt` — file-level sha256 + mtime snapshot
   taken 2026-11-01T22:14:36Z, plus a re-hash taken 2026-11-01T23:11:24Z.
2. Current file mtimes (`stat`), rendered in UTC via epoch, compared against the S3 gate timestamp
   `2026-11-01T23:53:07.725Z` (S3's only recorded clock, and the moment its gate passed).
3. The file lists in `reports/R1a-spark-engineer.md` §2/§12, `reports/R1b-spark-engineer.md` §1 and
   `reports/C3-spark-engineer.md` §1.

### 4.3 Answer

**Only nine files under `modules/spark/src/**` were modified after S3 closed out
(`2026-11-01T23:53:07.725Z`), and all nine are S4's own files:**

| File | UTC mtime | Order |
|---|---|---|
| `.../spark/components/ComponentsConfig.scala` | 2026-11-02T00:43:57Z | S4 (new) |
| `.../spark/components/ConnectedComponents.scala` | 2026-11-02T00:44:28Z | S4 (new) |
| `.../spark/components/ComponentsCoverage.scala` | 2026-11-02T00:44:35Z | S4 (new) |
| `.../spark/components/ComponentCounters.scala` | 2026-11-02T00:57:36Z | S4 (new) |
| `.../spark/components/ComponentsInvariants.scala` | 2026-11-02T00:57:36Z | S4 (new) |
| `.../spark/components/ComponentsSchemas.scala` | 2026-11-02T00:57:36Z | S4 (new) |
| `.../spark/components/ConnectedComponentsBuilder.scala` | 2026-11-02T00:57:36Z | S4 (new) |
| `.../spark/ConnectedComponentsBuilderSpec.scala` | 2026-11-02T00:57:36Z | S4 (new test) |
| `.../spark/CoauthorshipFixture.scala` | 2026-11-02T00:57:36Z | S4 (edit of an S2/S3 suite file) |

**None of the graph/model/metrics files the S4 report names was edited after S3 closed out.** Their
last writes all precede it:

| File named by S4 | Last UTC mtime | Order that last wrote it |
|---|---|---|
| `graph/CanonicalTables.scala` | 2026-11-01T23:13:59Z | C3 (scaladoc claims, C3 §1 Fix 2; R1a created the counters earlier) |
| `graph/CoauthorshipGraph.scala` | 2026-11-01T23:14:25Z | C3 (§1 Fix 1, lines 56/67/79); R1b before that |
| `graph/CoauthorshipGraphBuilder.scala` | 2026-11-01T23:13:49Z | C3 (§1 Fix 1, line 360); R1b before that |
| `graph/CoauthorshipInvariants.scala` | 2026-11-01T23:18:35Z | C3 (§1 Fix 1, line 113); R1b before that |
| `graph/CoauthorshipSchemas.scala` | 2026-11-01T22:48:25Z | R1b (§1) |
| `graph/CanonicalSchemas.scala` | 2026-11-01T22:26:06Z | R1a (§2) |
| `model/IdentityStatus.scala` | 2026-11-01T22:26:06Z | R1a (new, §2) |
| `model/Researcher.scala` | 2026-11-01T22:26:06Z | R1a (§2) |
| `metrics/*` (9 files) | 2026-11-01T23:32:38Z and 2026-11-01T23:43:18Z | S3 itself |

C3's completion clock is `recorded_at=2026-11-01T23:23:45.981Z` (tail of
`raw/C3-command-output.txt`), which is after all four C3 mtimes and before S3 closed out.

Content hashes corroborate: against the 23:11:24Z re-hash in `S2-change-inventory.txt`,
`graph/CanonicalTables.scala`, `graph/CoauthorshipGraph.scala`,
`graph/CoauthorshipGraphBuilder.scala` and `graph/CoauthorshipInvariants.scala` now differ
(consistent with C3's 23:13-23:18 writes), while `graph/CanonicalSchemas.scala`,
`model/IdentityStatus.scala` and `model/Researcher.scala` are byte-identical (no write since
23:11:24Z).

**Conclusion.** The sentence is not supported. The accurate statement is: those files were edited
after **S2** closed out — by R1a, R1b and C3 — and by S3 itself, all **before** S3 closed out. The
only S2/S3 suite file edited after S3 closed out is `CoauthorshipFixture.scala`, edited by **S4**
itself.

### 4.4 Files whose provenance is unknown

**None.** Every file under `modules/spark/src/**` has an mtime and a report that accounts for it,
with the caveat in §5.

---

## 5. What I could not verify

1. **Exact wall-clock span of the S3 order.** The only clock recorded for S3 is its gate timestamp.
   "After S3 closed out" is therefore operationalised as "after `2026-11-01T23:53:07.725Z`".
2. **mtime as sole evidence of post-S3 writes.** The tree is untracked and no post-S3 hash snapshot
   exists, so a write that preserved mtime (e.g. `touch -r`) would be invisible. Nothing suggests
   one; content hashes agree with mtimes for every file the S2 inventory covers, and the S4 gate's
   `scala212Evidence ... tests=unit:7` is consistent with the nine files above.
3. **The `s4-gate-run-01` and `s4-local-001` line-number attributions** in
   `S4-orchestrator-verification.txt` §7 (`389469`, `392034`). I did not read those two logs to
   confirm the line numbers; I quote them only as the orchestrator recorded them.
4. **The ordering of `s4-gate-run-01` versus the `01:17:26.944Z` run.** I confirmed the marker
   values in `s4-gate-run-02/marker-before.txt`; I did not confirm which directory holds which run
   beyond the orchestrator's §7 statement.

---

## 6. Commands run

```bash
wc -l  target/phase-06-spark/s3-local-001/S3-check-output.log
grep -n 'PASS'                                           <that log>
grep -n 'Passed: Total'                                  <that log>
grep -n 'verifyScala212Tests'                            <that log>
grep -n 'scala212Evidence'                               <that log>
grep -c '^\[error\]'                                     <that log>
cat    target/phase-06-spark/s3-local-001/S3-check-exit.txt

cat    target/phase-06-spark/s4-gate-run-02/exit-code.txt
cat    target/phase-06-spark/s4-gate-run-02/start-utc.txt
cat    target/phase-06-spark/s4-gate-run-02/end-utc.txt
cat    target/phase-06-spark/s4-gate-run-02/full-console.sha256
sha256sum target/phase-06-spark/s4-gate-run-02/full-console.log
wc -l  target/phase-06-spark/s4-gate-run-02/full-console.log
grep -c '^\[error\]' target/phase-06-spark/s4-gate-run-02/full-console.log
grep -n 'Passed: Total 72'   target/phase-06-spark/s4-gate-run-02/full-console.log
grep -n 'verifyScala212Tests' target/phase-06-spark/s4-gate-run-02/full-console.log
grep -n '^scripts/build/check.sh: PASS' target/phase-06-spark/s4-gate-run-02/full-console.log

find modules/spark/src -type f -newermt '@1793577187' -printf '%T@ %p\n'
stat -c %.9Y <each cited file>            # rendered with date -u -d "@<epoch>"
sha256sum <cited graph/model/test files>
git log -1 --oneline
git status --porcelain=v1
```

`git log -1` returns `971be0e (HEAD -> master) phase-06 evidence: record human gate commit hash` —
unchanged. `git status --porcelain=v1` shows the two pre-existing modifications (`build.sbt`,
`src/test/scala/dev/scholarchain/build/BuildDefinitionSpec.scala`) and untracked
`docs/agent-runs/phase-06/**` and `modules/spark/**`. Nothing was staged or committed.

---

## 7. Report contract

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 review round 3 — E1, E2, E6
FILES CREATED: docs/agent-runs/phase-06/reports/E1-E2-spark-engineer.md
FILES MODIFIED: docs/agent-runs/phase-06/raw/S3-command-output.txt (§9)
                docs/agent-runs/phase-06/reports/S3-spark-engineer.md (new erratum section)
                docs/agent-runs/phase-06/reports/S4-spark-engineer.md (new erratum section)
                docs/agent-runs/phase-06/raw/S4-command-output.txt (new section 6)
COMMANDS RUN: see §6
TEST RESULTS: not run — documentation-only order; tree already gated by s4-gate-run-02 (exit 0)
VALIDATION RESULTS: every quoted figure re-read from its source file; placeholder token absent
                    (grep over docs/agent-runs/phase-06/ returns none); no source file changed
ASSUMPTIONS: "after S3 closed out" means after 2026-11-01T23:53:07.725Z, the only S3 clock
RISKS: mtime is the only post-S3 clock (tree untracked); see §5
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: —
BLOCKED-ON EVIDENCE: —
NEXT GATE: reviewer acceptance of E1/E2; E6 wording in reports/S4-spark-engineer.md body is
           left uncorrected (erratum supersedes it) unless the reviewer asks for an in-body edit
```
