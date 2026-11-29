# Phase 17 agent report

Assembled by the Phase 17 orchestrator (Claude Code session) on 2026-11-27 from the order reports in
`reports/` and the orchestrator verifications in this directory. Nothing here adds a result that
those records do not hold.

STATUS: COMPLETE for the agent work orders (17-A with repairs R1-R8, 17-B, 17-C with its re-review
cycles). The phase itself is not closed: the demo video, cleanup, release tag and final commit record
are human steps (MANUAL ACTION REQUIRED below).

OWNER: documentation-engineer (17-A, 17-A-R1, R2, R3, R4, R5, R6, R7, R8), test-engineer (17-B), code-reviewer (17-C,
17-C-R1). The orchestrator assembled `docs/agent-runs/phase-17/**`.

Notes on roles: the specialists ran in the VS Code Copilot runtime, where `deepseek-flash` resolves;
the Claude Code session was the orchestrator only (wrote the orders, verified each report against the
repository, assembled the records). Two role deviations are disclosed in the order reports and not
hidden here: the Copilot orchestrator launched 17-B step 4 after the test-engineer's turn ended on
long waits (`docs/agent-runs/phase-17/reports/17-B-test-engineer.md`), and it ran review cycles 3 and 4 without a new order
from this session (`docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`, "Re-review cycles"). Review used the same model
family as the authors; that is not cross-model validation.

WORK ORDER: `prompt.md` and `HANDOFF.md`; Orders `order-17-A.md`, `order-17-B.md`, `order-17-C.md`;
repairs `order-17-A-R1.md`, `order-17-C-R1.md`, `order-17-A-R2.md`, `order-17-A-R3.md`, `order-17-A-R4.md` (demo video link), `order-17-A-R5.md` (submission links and pre-cleanup accuracy pass), `order-17-A-R6.md` (post-cleanup status), `order-17-A-R7.md` (final costs), `order-17-A-R8.md` (cost source citations).

FILES CREATED:
- `docs/architecture.md`, `docs/data-lineage.md`, `docs/threat-model.md`, `docs/service-limits.md`,
  `docs/runbook.md`, `docs/demo-script.md`, `docs/api.md`, `docs/deliverables.md` (17-A)
- `reports/final-report.md` (17-A)
- `docs/agent-runs/phase-17/`: `HANDOFF.md`, `prompt.md`, the seven order files above,
  `17-A-orchestrator-verification.md`, `17-B-orchestrator-verification.md`, `demo-evidence/` (the demo run's saved API responses, with README and checksums), `17-B-evidence/` (12 files,
  small deterministic extracts; full logs stay in git-ignored `target/phase-17-test/` and
  `target/phase-17-runs/`), `docs/agent-runs/phase-17/reports/17-A-documentation-engineer.md`,
  `docs/agent-runs/phase-17/reports/17-B-test-engineer.md`, `docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`, `release-manifest.json`,
  `human-gate.md` (decision fields are the human's), `instructor-approval.md` (human-signed), this file

FILES MODIFIED:
- `README.md` (17-A, then status and accuracy repairs in 17-A-R1 to R3; the demo video link in 17-A-R4; the submission links in 17-A-R5; post-cleanup status in 17-A-R6)
- `docs/api.md`, `docs/deliverables.md`, `docs/runbook.md`, `docs/service-limits.md`,
  `reports/final-report.md` (17-A-R1 to R3; `docs/deliverables.md` and `reports/final-report.md` again in 17-A-R4, `docs/deliverables.md` in 17-A-R5; `docs/deliverables.md`, `docs/runbook.md`, `docs/threat-model.md` and `reports/final-report.md` in 17-A-R6; `reports/final-report.md` and `docs/service-limits.md` in 17-A-R7 and R8)
- `17-B-orchestrator-verification.md` (a correction appended after finding F3; the original line is
  kept and marked superseded)

No production source, build definition, Terraform or control-plane file changed in Phase 17.

COMMITS (local, `master`; not pushed at the time of writing):

| Commit | Subject |
|---|---|
| `c6c677b` | phase-17 orchestrator: add Phase 17 handoff, work orders and Order 17-A |
| `238b8c3` | phase-17 documentation-engineer: complete README and Phase 17 documentation set (Order 17-A) |
| `6878a13` | phase-17 orchestrator: record the Order 17-A verification and add Order 17-B (the tested commit) |
| `0fab363` | phase-17 orchestrator: record the Order 17-B evidence and verification and add Order 17-C |
| `7873ac2` | phase-17 documentation-engineer: status and accuracy repairs from Orders 17-A-R1 to R3 |
| `9e6e883` | phase-17 orchestrator: record the 17-C review cycles, instructor approval, release manifest and human gate |

Every commit after `6878a13` changes only `README.md`, `docs/**` and `reports/**`.

COMMANDS RUN:
- `bash scripts/build/check.sh` (17-A, PASS at 2026-11-25T00:39:41Z; 17-B, 03:05:02Z to 03:40:04Z, exit 0)
- fresh clone of `6878a13`, `sbt "clean; check" < /dev/null` (17-B, 04:15:02Z to 04:42:09Z, exit 0)
- `terraform -chdir=infra/terraform fmt -check -recursive` and `terraform validate` (17-A and 17-B, exit 0)
- `bash scripts/reproduce/run-local-pipeline.sh`, run id `p17-dblp2000-002` (17-B, attempt 3 of 3; attempts 1 and 2 preserved)
- orchestrator replay of the read-only README commands at 2026-11-25T01:56:08Z
  (`17-A-orchestrator-verification.md`); the cleanup script was not executed beyond its refusal without `--confirm`
- read-only ECR and ECS reads by the orchestrator after the human's SSO login (image digest, task definition `:14`)
- `terraform show -json` on the human's saved plan `repair-02c.tfplan` (read-only), to match the plan to the deployed image
- reference, number and secret scans over the changed documents (orchestrator, each cycle)

TEST RESULTS:

| Run | Summaries | Suites | Tests | Failed | Errors | Skipped | Exit |
|---|---|---|---|---|---|---|---|
| working tree `check.sh` (17-B) | 14 | 171 | 1,995 | 0 | 0 | 2 | 0 |
| fresh clone `sbt "clean; check"` at `6878a13` (17-B) | 14 | not counted | 1,995 | 0 | 0 | 23 | 0 |

The 21 extra skips in the clone are tests whose inputs are git-ignored local data; Phase 13 recorded the
same 23 (`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md:13`). Source:
`17-B-evidence/sbt-summaries.txt`.

Bounded pipeline rerun `p17-dblp2000-002`: hadoop rc 0 (153 s), entity resolution rc 0 (43 s), spark rc 0
(355 s). Hadoop counters and row counts equal `p15-dblp2000-002`; 494 vs 494 files, none missing or extra;
114 byte-identical, the rest differing only in run-scoped provenance fields or Parquet binaries
(`17-B-evidence/p17-dblp2000-002-run-summary.txt`, `17-B-evidence/17B-compare-002.txt`).

Review: 17-C returned APPROVE-WITH-FINDINGS (F1-F10, no blockers); after repairs, the fourth cycle
returned APPROVE on the diff against `0fab363` (`docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`).

VALIDATION RESULTS (README Phase 17 final gate; detail in `human-gate.md`):
- `sbt clean check` from a clean checkout: met (fresh clone of `6878a13`, exit 0).
- Terraform validates and the archived plan matches the deployed environment: met with a limitation. The
  last applied saved plan `repair-02c.tfplan` (SHA-256 in `release-manifest.json`, `terraform_plan`)
  deploys image `373c522`, the image on task definition `:14`. Plan files stay on the human's machine
  because they embed the API token; the Phase 14 applies have no recorded plan checksums.
- README commands replayed: met for local, read-only commands; token-bearing and AWS-changing commands are
  human-run.
- Bounded pipeline can be rerun: met (`p17-dblp2000-002`).
- Final reviewer returns APPROVE: met (17-C-R1, fourth cycle).
- Release manifest complete: met (`release-manifest.json`; image digest
  `sha256:27e059a4efc8e1309d1e39528c66b0f21f8f48de0326c269262e8180c726a3f9`, equal to the running
  container's digest; 22 artifact checksums re-verified 2026-11-26).
- Query and evidence examples work: met by the human demo (https://youtu.be/5EVMVBh2nho, 2026-11-29; responses in `docs/agent-runs/phase-17/demo-evidence/`).
- Cleanup rehearsed in a safe environment: met by the human on 2026-11-29 (rehearsal exit 2, confirmed cleanup exit 0, egress proxy removed afterwards; `docs/agent-runs/phase-17/cleanup-record.md`, which also lists five gaps in the cleanup script).

DEVIATIONS:
- Order 17-A-R1 said an out-of-range graph `depth` returns 400; the code returns 422
  UNSUPPORTED_CONSTRAINT for any integer other than 1 (`GraphService.validateDepth`, `ErrorCode.scala:38`).
  The documentation follows the code; the order was the orchestrator's error.
- The orchestrator's first 17-B verification said "2 skipped in both runs"; the clone had 23 (finding F3).
  Corrected by an appended section, original text kept.
- The orchestrator committed `0fab363` before asking the human; disclosed at the time.
- 17-B used `run-local-pipeline.sh` instead of the EMR path, which agents may not run.

ASSUMPTIONS: one rerun of the bounded pipeline bounds no variance (the Spark stage took 355 s against
251 s in Phase 15 on the same host; recorded, not claimed as a regression).

RISKS:
- Reruns are not byte-identical because records carry run-scoped provenance, which `CLAUDE.md` requires;
  reproducibility is established at the level of counters, row counts and file sets.
- `scripts/reproduce/run-local-pipeline.sh` resolves relative paths against the module directory (owner
  `infra-engineer`; not repaired; use absolute paths). Listed in the README and runbook known limitations.
- Standing review items after APPROVE: the "DRAFT" heading of the signed `instructor-approval.md` (the
  human's), and an optional `docs/api.md` wording nit ("Left(problems)" against `ServiceConfig.scala:172`).
- Not implemented, as stated in the README and the final report: EMR runs, OpenSearch, the SQS embedding
  worker, community and topic vector indexes, query-type embeddings, vector-only retrieval.
- Costs read 2026-11-29 after cleanup: about USD 15.47 against the USD 25 ceiling (`docs/agent-runs/phase-17/cost-record.md`); billing lags, and Neptune does not appear in the AWS breakdown.

MANUAL ACTION REQUIRED (human):
1. Done 2026-11-27: the deadline change is recorded and signed in `instructor-approval.md`.
2. Done 2026-11-29: demo video recorded and uploaded (https://youtu.be/5EVMVBh2nho); README link added
   by Order 17-A-R4.
3. Done 2026-11-29: cleanup rehearsal, confirmed cleanup and egress-proxy removal (`cleanup-record.md`);
   the final cost is still to be read once billing has posted.
4. Fill the accepted commit hash in `human-gate.md`; the orchestrator writes `commit.txt`.
5. Push, tag `v1.0.0`, push the tag, rerun the course self-check.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 17 human gate (`human-gate.md`), after the demo video and cleanup records.
