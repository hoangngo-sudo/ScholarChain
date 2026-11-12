# Phase 11 independent review — round 01

Assembled by the orchestrator, 2026-11-12, from the read-only `code-reviewer` subagent report.

## Reviewer disclosures

- Ran **no tests** and **executed no gate**; static reading only (`read_file`, `grep_search`,
  `file_search`, `list_dir`). Made no edits, no delegation.
- **Same-model-family limitation:** every role binds `deepseek-flash`. This is **not cross-model
  validation**; reviewer and author may share blind spots.
- Could not run `git`; assessed the "no production change" claim conceptually.

## Verdict: REQUEST CHANGES

Primary reason: at review time `sbt check` had not completed, so the repository definition of done
was unmet (finding F1). The tests and AWS-readiness analysis were judged substantially sound and
non-overclaiming on the hard requirements.

## Findings and dispositions

| # | Severity | Summary | Disposition |
|---|---|---|---|
| F1 | BLOCKING | Full `sbt check` gate not completed at review time | **Being closed** by the full gate run recorded in `raw/` (exit, totals, marker). See `human-gate.md`. |
| F2 | MINOR | defect report said "15" tests, status says "16" | **Fixed**: corrected to 16. |
| F3 | MINOR | Phase 11 A1 test does not discriminate the injection guard (abstains via no-identity path) | **Fixed (wording)**: `adversarial-test-matrix.md` now states A1 is an integration-level abstention/no-leak check and defers guard coverage to `QueryPlannerSpec` (note N2). Test left unchanged to avoid re-gating. |
| F4 | MINOR | I2 matrix listed `InMemoryVectorStore` under "REAL" | **Fixed**: moved to FAKE (`storage/.../fake/` double). |
| F5 | MINOR | I1 marked PASS as integration but is a unit test of reconciliation types | **Fixed**: marked PARTIAL, gap G3 added. |
| F6 | MINOR | 10k-vector prep ownership envelope ambiguous | **Fixed**: work-order now assigns the local simulation to `test-engineer` (`tests/**`); `experiment-engineer` owns `experiments/**` for any live harness. |
| F7 | MINOR | `human-gate.md` and `reviews/` absent at review time | **Fixed**: this `reviews/` file and `human-gate.md` created. |
| F8 | MINOR | baseline-verification said "three" stale statements (table had four) and omitted the stale `origin/master` line | **Fixed**: now "four" and the `origin/master` row added. |
| F9 | NIT | `Phase11Kit` duplicates `ServiceTestKit` | **Accepted**: the two kits live in different modules (`modules/services` test scope vs `tests`), and the service kit is not on the `tests` classpath. Documented; no change. |
| F10 | NIT | focused "16 pass" evidence only in build output | **Fixed**: XML reports copied to `raw/focused-test-reports/`. |
| F11 | NIT | "no defects" could read as global assurance | **Fixed**: qualified to "none found by these tests" with A4/A5/A7/A9/A11/A12 and A1 caveats. |

## Notes

- All fixes F2–F11 are **documentation-only**; no test or production source changed after the tree was
  frozen for the gate. The buildable inputs (modules, tests, build definition) are identical to those
  the gate compiled.
- The reviewer's API spot-checks (SDK version, dependencies, `NeptuneSchema` lines, StorageConfig
  buckets/prefixes, `rankedTotal`, absence of `renderQueryPlan`) all confirmed accurate.
- A round-02 confirmation review of the fixes may be requested; per the same-family limitation it
  cannot provide cross-model validation.
