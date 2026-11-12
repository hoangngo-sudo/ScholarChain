# Phase 11 defect and repair report

Assembled by the orchestrator, 2026-11-12.

## Summary

- **Production defects confirmed by the new Phase 11 tests: none found.** (This is "none *found by
  these tests*", not a global assurance: A4, A5, A7, A9, A11 and A12 have no new Phase-11 test and
  rely on pre-existing suites; A1 is an integration-level abstention check — see
  `adversarial-test-matrix.md` note N2.) All 16 new tests pass against the accepted Phase 10 code
  with **no production source change**.
- **Test-authoring defects found and fixed during development: 3** (in the new tests only; no
  production file was touched). Recorded so the process is auditable.
- **Observations: 1** (async `queryId` vs `auditQueryId` divergence — by design, documented, not a
  defect).

## Production code changes

None. Phase 11 P0 adds only test sources under `tests/**`. No accepted Phase 6–10 source file, build
definition, or version ledger entry is edited by the P0 workstream.

## Test-authoring defects (fixed before the run of record)

| # | Symptom | Root cause | Fix |
|---|---|---|---|
| T1 | `I1` reconciliation test did not throw | the "dishonest" `LoadResult` example was actually reconciled (3 = 3 + 0 + 0) | changed to attempted 3, written 2 (3 ≠ 2) |
| T2 | `I6` failed: `auditQueryId` (`q-…`) ≠ `job.queryId` (`job-…`) | async public id differs from internal audit id **by design**; the test asserted the wrong identity | assert `ExplainView.queryId == job.queryId` and `auditQueryId` non-empty; recorded as observation O1 |
| T3 | `I7` graph parameter test returned `404` not `400`/`422` | query string was embedded in the path, so the router saw an unknown route | pass parameters via the `HttpRequest.query` map |

## Observation O1 — async query identifier divergence

In async mode the public identifier is `job-…` (accepted response, job view, result, explain
`queryId`), while `ExplainView.auditQueryId` is the internal `q-…` workflow id. Both resolve; sync
mode makes them coincide. This is the Phase 10 wire contract working as designed (`ExplainView`
exposes both fields). No repair required; recorded so a future reader does not mistake it for an
inconsistency.

## Residual risk

- The new adversarial tests exercise integration-level behaviour; module-level negative paths (A4,
  A5, A7, A9, A11, A12) remain covered by pre-existing suites in the same gate, not by new tests.
- No AWS adapter is exercised (none exists yet); see `aws-readiness-matrix.md`.
