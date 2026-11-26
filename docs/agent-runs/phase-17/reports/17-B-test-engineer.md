# Order 17-B report — test-engineer (as returned through VS Code Copilot)

Recorded by the Phase 17 orchestrator session on 2026-11-25 from the report the human pasted. The
orchestrator's independent check and its later correction (skip counts) are in
`../17-B-orchestrator-verification.md`; small evidence extracts are in `../17-B-evidence/`.

- STATUS: COMPLETE
- OWNER: test-engineer for steps 1-3; the Copilot orchestrator launched step 4 and ran the comparison
  after the agent's turn ended twice on long waits (role deviation, recorded)
- WORK ORDER: Order 17-B, `../order-17-B.md`
- FILES CREATED: only under git-ignored `target/phase-17-test/`, `target/phase-17-runs/p17-dblp2000-001`
  (preserved partial run) and `target/phase-17-runs/p17-dblp2000-002` (run of record)
- FILES MODIFIED: none outside `target/`
- COMMANDS RUN:

| Step | Window (UTC) | Exit |
|---|---|---|
| `bash scripts/build/check.sh` | 03:05:02 to 03:40:04 | 0 |
| fresh clone `sbt "clean; check"` at `6878a13` | 04:15:02 to 04:42:09 | 0 |
| `terraform fmt -check -recursive` | 04:15:21 | 0 |
| `terraform validate` | 04:15:22 | 0 |
| pipeline attempt 1 (sha256 guard refused a mistyped constant) | 04:52:24 | 4 |
| pipeline attempt 2 (relative input path) | 04:53:01 to 04:53:23 | 1 |
| pipeline attempt 3, `run-local-pipeline.sh`, run id `p17-dblp2000-002` | 04:53:59 to 05:03:11 | 0 |

- TEST RESULTS: working tree 171 suites, 1,995 tests, 0 failed, 0 errors; fresh clone exit 0, 0 failed.
  (Skips: working tree 2, fresh clone 23; see the orchestrator correction.)
- VALIDATION RESULTS: stages hadoop 153 s, ER 43 s, spark 355 s, all rc 0; Hadoop counters and row
  counts identical to `p15-dblp2000-002` (er/decided-pairs 75,178; identity-cluster 289; export works
  506); 494 vs 494 files, 114 byte-identical, 380 differing only in run-scoped provenance fields or
  Parquet binaries
- DEFECTS OBSERVED: (1) run-scoped run id and timestamps prevent byte-identical reruns; (2) Spark stage
  slower than Phase 15 on one run; (3) `run-local-pipeline.sh` resolves relative paths against the
  module directory. Dispositions in `../17-B-orchestrator-verification.md`.
- DEVIATIONS: `run-local-pipeline.sh` instead of `run-bounded-pipeline.sh` (EMR path forbidden to
  agents); absolute paths after attempt 2; comparison against `p15-dblp2000-002` because
  `p15-dblp2000-001`'s Spark stage failed
- BLOCKED-ON OWNER / EVIDENCE: none
- NEXT GATE: Order 17-C
