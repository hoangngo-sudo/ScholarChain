# Order 17-A — orchestrator verification (Claude Code session, 2026-11-25)

Independent check of the documentation-engineer output reported from VS Code Copilot. Read-only except
for this file. Same model family caveat does not apply here (the orchestrator is a different model),
but this is a spot check, not the 17-C review.

## Scope

`git status --short` at 2026-11-25T01:5xZ: ` M README.md`; new `docs/api.md`, `docs/architecture.md`,
`docs/data-lineage.md`, `docs/deliverables.md`, `docs/demo-script.md`, `docs/runbook.md`,
`docs/service-limits.md`, `docs/threat-model.md`, `reports/final-report.md`. No forbidden or source
path changed. Student identity in README: Minh Ngo, mngo@uic.edu.

## Checks

| Check | Result |
|---|---|
| Relative links and anchors in the 10 files | 519 references checked; 0 broken links, 0 broken anchors; 3 hits are the deliberate placeholder `docs/agent-runs/phase-NN/...` |
| Test count cited (1,995 tests, 0 failed) | Matches the check log `/tmp/p17a-check.log` (14 sbt `Passed:` summaries summing to 1,995, 0 failed; 2 skipped) and marker `recorded_at=2026-11-25T00:39:41.904Z`. The log is in `/tmp` and is not durable; 17-B reruns the gate. |
| Prior fresh-clone figure (1,978 tests at `8c2fc31`) | Matches `docs/agent-runs/phase-13/fresh-clone-gate-evidence.md:13` |
| eval-003 figures (14/20, 66 of 68, 143/143, p50 6,306.5 ms, p95 14,935 ms, R@10 0.571) | Present in `docs/evaluation.md` and phase-16 evidence; docs say 66/68 (the Copilot summary's "68/66" was a typo in the summary only) |
| Graph and vector counts (3,021 / 5,687 / 3,074) | Present in phase-15/16 evidence |
| Costs (USD 5.27 AWS, ~0.75 DeepSeek, 0.021 Voyage, ~6.04 total, dated 2026-11-23) | Match `docs/agent-runs/phase-15/cost-record.md`; AWS has kept running since, so the final cost must be recorded after cleanup |
| Secrets, tokens, private keys, personal gmail, IP addresses | none found |
| Non-ASCII bytes | 0 in all 10 files |
| Not-implemented components (EMR, OpenSearch, SQS worker, community/topic indexes, query-type embeddings, vector-only retrieval) | stated in README limitations |

## Replayed commands (2026-11-25T01:56:08Z, this session)

| Command | Exit |
|---|---|
| `bash .claude/hooks/validate-agent-files.sh` | 0 |
| `.claude/hooks/guard-dangerous.sh < .../probe-03-01.json` | 2 (blocked, as documented) |
| `.claude/hooks/guard-dangerous.sh < .../probe-03-control.json` | 0 |
| `terraform -chdir=infra/terraform fmt -check -recursive` | 0 |
| `terraform -chdir=infra/terraform validate` | 0 |
| `bash scripts/reproduce/run-local-pipeline.sh --help` | 0; the cited 10.5k slice input exists |
| `scripts/cleanup/cleanup.sh` | **not executed** (script says NO AGENT MAY EXECUTE); read: without `--confirm` it prints `CLEANUP_STATUS=REFUSED` and exits 2 (line 182-183), matching the README |

Token-bearing and AWS-mutating commands were not replayed; they are marked human-run in the docs.

## Findings

1. **Nit (documentation-engineer):** `README.md:105` and `docs/runbook.md:45` say "171 suite
   summaries". The run has 14 sbt test summaries over 171 test suites (classes). Suggested wording:
   "14 sbt test summaries (171 suites), 1,995 tests". Non-blocking; can ride with any 17-C repair.
2. **Open item (orchestrator, later):** cost figures stop at 2026-11-23; record the final cost after
   cleanup in the Phase 17 report.

Verdict: Order 17-A output is consistent with the evidence checked; proceed to Order 17-B.
