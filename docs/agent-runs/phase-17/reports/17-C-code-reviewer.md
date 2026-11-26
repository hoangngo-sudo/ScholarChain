# Order 17-C report — code-reviewer, first review (as returned through VS Code Copilot)

Recorded by the Phase 17 orchestrator session on 2026-11-25 from the report the human pasted.

- STATUS: COMPLETE
- OWNER: code-reviewer (read-only; no files created or modified, no commands run)
- WORK ORDER: Order 17-C, `../order-17-C.md`
- VERDICT: **APPROVE-WITH-FINDINGS** (no blocker findings). The gate requires APPROVE, so a scoped
  re-review follows the repairs.
- Independence disclosure: separate session, role and context, but the same `deepseek-flash` family as
  the authors; not cross-model validation.
- VALIDATION RESULTS: 68 files inspected; 46 cited paths resolved, 0 broken; 131 numeric claims traced,
  2 contradicted (F1, F2) and 1 evidence statement contradicted (F3); 0 secret patterns.

| # | Severity | Finding | Owner | Orchestrator check |
|---|---|---|---|---|
| F1 | major | `README.md:105-106`, `docs/runbook.md:45-46`: "171 suite summaries ... (13 sbt task summaries)"; evidence shows 14 sbt summaries over 171 suites | documentation-engineer | confirmed |
| F2 | major | `docs/api.md:214,221`: neighbors `depth`; the AWS runtime pins `graphMaxDepth` to 1 (`ServiceConfig.scala:165`, local default 2 at `:80`) and rejects other depths with 400 `INVALID_PARAMETER`, which the doc omits | documentation-engineer | confirmed |
| F3 | major | `17-B-orchestrator-verification.md`: "2 skipped (in both runs)"; fresh clone has 23 | orchestrator | confirmed; correction appended |
| F4 | minor | "instructor-approved endpoint" wording without a recorded instructor approval (`docs/deliverables.md:67`) | documentation-engineer + human | open |
| F5 | minor | `docs/evaluation.md` called "complete" while the plots requirement is unmet | documentation-engineer | open |
| F6 | minor | 17-B limitations (run-scoped provenance; relative-path defect) missing from README/runbook known limitations | documentation-engineer | open |
| F7 | minor | no gate-by-gate mapping; plan checksum unrecorded | documentation-engineer (mapping); orchestrator (checksum in the release manifest) | open |
| F8 | nit | `README.md:46` says the test run is "pending"; `reports/final-report.md:4-6` cites `7ec4361` | documentation-engineer | confirmed |
| F9 | nit | three "replayed" claims (cleanup help, `package-image.sh`, ECS rollout) have no archived output | documentation-engineer | open |
| F10 | nit | no 17-A / 17-B report files | orchestrator | fixed: this directory |

- BLOCKED-ON OWNER / EVIDENCE: none
- NEXT GATE: repairs F1, F2, F4-F9 by documentation-engineer (Order 17-A-R1); scoped re-review
  (Order 17-C-R1) must return APPROVE.

## Re-review cycles (recorded 2026-11-25 from the summary the human pasted)

| Cycle | Order | Owner | Outcome |
|---|---|---|---|
| 2 | 17-A-R1 repairs F1, F2, F4-F9 | documentation-engineer | done. Deviation: the code returns 422 UNSUPPORTED_CONSTRAINT for an integer `depth` other than 1 (`GraphService.validateDepth`, `ErrorCode.scala:38`) and 400 only for a non-integer; the engineer documented the code, not the order's "400". The orchestrator confirmed this against source; the order was wrong. |
| 2 | 17-C-R1 | code-reviewer | APPROVE-WITH-FINDINGS: F1-F10 closed; new N1 (counter citation), N2 (ECS rollout attribution), nits |
| 3 | repairs N1-N7, N10 | documentation-engineer | done (counters cited to `target/phase-15-runs/p15-dblp2000-002/run-summary.txt:17-26`; ECS commands to `HANDOFF.md` section 3.2; `package-image.sh --help` archived under `target/phase-17-test/`) |
| 3 | re-review | code-reviewer | N1-N5, N7, N10 closed; new R1 (demo-video row line reference) and three nits |
| 4 | repairs R1 + nits, then re-review | documentation-engineer, code-reviewer | **APPROVE** on the diff against HEAD `0fab363` |

The Copilot orchestrator ran cycles 3 and 4 without a new order from this session, so that the gate
would see a literal APPROVE; disclosed by it and recorded here. The review cycles' working files are in
the git-ignored `target/phase-17-test/` (`17AR1-diff*.txt`, `17C-R1-checks.txt`).

Standing items after APPROVE: N8 (stale line in `17-B-orchestrator-verification.md`) marked
superseded by the orchestrator; N9 and the "DRAFT" heading of `instructor-approval.md` are the human's
(the file is signed); optional nit `docs/api.md` "Left(problems)" vs `ServiceConfig.scala:172`
"Left(found)" left open.
