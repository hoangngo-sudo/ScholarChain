# Order 17-B — orchestrator verification (Claude Code session, 2026-11-25)

Independent check of the test-engineer report (VS Code Copilot). Full logs stay under the git-ignored
`target/phase-17-test/` and `target/phase-17-runs/`; small deterministic extracts are copied to
`docs/agent-runs/phase-17/17-B-evidence/` (copied by this session; 208 KB; secret scan clean).

## Verified

| Gate line | Evidence | Result |
|---|---|---|
| `sbt clean check` from a clean checkout | `17-B-evidence/17B-fresh-clone-head.txt`: clone of `6878a13aedde7d68c215a6a31b6d232519ffbc66`, porcelain empty; `sbt-summaries.txt`: 14 sbt summaries, 1,995 tests, 0 failed, `EXIT_CODE=0`; window 04:15:02Z-04:42:09Z | PASS |
| Working-tree gate `scripts/build/check.sh` | 14 summaries, 1,995 tests, 0 failed, `EXIT_CODE=0`; 03:05:02Z-03:40:04Z; marker `recorded_at=2026-11-25T03:40:04.278Z` | PASS |
| Terraform static checks | `17B-terraform-fmt.log`, `17B-terraform-validate.log`, exit 0 | PASS |
| Bounded pipeline rerun | `p17-dblp2000-002-run-summary.txt`: hadoop rc 0 (153 s), ER rc 0 (43 s), spark rc 0 (355 s), local WSL2, code revision `6878a13`, input sha256 `678e494e...0396ba` | PASS |
| Same data as Phase 15 | every `hadoop_JOB` counter line (minus output path) is identical to `target/phase-15-runs/p15-dblp2000-002/run-summary.txt` (diff empty, this session); `17B-compare-002.txt`: 494 vs 494 files, none missing or extra | PASS |

The Copilot report's step-4 attempts 1 (exit 4, sha256 guard refused a mistyped constant) and 2
(exit 1, relative input path) are preserved as `17B-local-pipeline-abort-01.log` and
`17B-local-pipeline-attempt-01.log`; attempt 3 is the run of record. The report records that the
Copilot orchestrator, not the test-engineer, launched step 4 after the agent's turn ended on long waits;
that is a role deviation recorded here and does not change the evidence.

## Discrepancies found by this check

1. The derived table `17B-worktree-derived-totals.txt` shows 0 skipped, but the sbt log shows one
   summary `Total 25, ... Passed 23, Skipped 2`. The sbt log is authoritative: **1,995 tests, 0 failed,
   2 skipped** (in both runs) [superseded: see the Correction section below]. The Phase 17 docs cite 0 failed and do not depend on the skip count.
2. The report's "171 suites" agrees with the derived table (171 suite classes over 14 sbt summaries),
   which confirms the 17-A wording nit ("171 suite summaries" should be "171 suites").

## Orchestrator disposition of the reported defects

| Item | Disposition |
|---|---|
| ER records embed a run-scoped `runId` hash, `pipelineRunId` and timestamps, so reruns are not byte-identical | **Not a defect; no repair.** Run-scoped provenance is required by `CLAUDE.md` ("every data transformation records its input snapshot ... transformation code"). Reproducibility is established at the level of counters, row counts and the 114 byte-identical files plus 294 identical after normalizing run id and timestamps (`17B-compare-002.txt`). To be stated as a known limitation in the release record. |
| Spark stage 355 s vs 251 s | Not a regression claim; single run each, host-load dependent. Recorded only. |
| `run-local-pipeline.sh` resolves relative paths against the module directory | Real usability defect, owner `infra-engineer`. Not repaired before the deadline; documented workaround is absolute paths (the README example already uses absolute paths). Recorded as a known limitation. |

Verdict: Order 17-B gate lines pass; proceed to Order 17-C.

## Correction (2026-11-25, after Order 17-C finding F3)

Discrepancy 1 above is wrong in one respect: the skip count is **not** the same in both runs.
`17-B-evidence/sbt-summaries.txt` shows the working tree with **2 skipped** (line 8) and the fresh
clone with **23 skipped** (lines 25, 27, 29: 2 + 2 + 19). The extra skips in the clone are tests whose
inputs are git-ignored local data absent from a fresh clone; Phase 13 recorded the same 23
(`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md:13`). Both runs: 1,995 tests, 0 failed,
0 errors. The original text above is kept unchanged as the record of what was first written.
