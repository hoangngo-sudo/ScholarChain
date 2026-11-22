# Phase 13 agent report

STATUS: COMPLETE

OWNER: infra-engineer

Notes on roles: the orchestrator recorded the evidence, and every AWS-mutating step was run by the human.
`scripts/build/archive-evidence.sh` was written in this phase but committed with Phase 15 (`8c2fc31`).

WORK ORDER: `docs/agent-runs/phase-13/work-order.md` (approved by the human in session on 2026-11-20,
"Approve, start smoke").

FILES CREATED:
- `scripts/reproduce/run-local-pipeline.sh`
- `README.md`

FILES MODIFIED:
- `scripts/build/check.sh`
- `scripts/smoke/smoke-test.sh`

COMMANDS RUN:
- `bash scripts/build/check.sh` (repository gate, after every source change)
- `bash -n` on every new script
- `scripts/smoke/smoke-test.sh --base-url … --with-query` (local, then against the deployed service by the human)
- `scripts/reproduce/run-local-pipeline.sh` at three DBLP sizes (Phase 15 runs)
- `scripts/build/archive-evidence.sh`
- fresh clone of `8c2fc31` and `bash scripts/build/check.sh` inside it
- `bash scripts/deploy/deploy.sh --plan /tmp/none.tfplan --evidence /tmp/deploy-refusal.log` (human)

TEST RESULTS:
- Fresh-clone gate at `8c2fc31`: PASS, 1,978 tests, 0 failed, 23 skipped (`fresh-clone-gate-evidence.md`).
- Smoke test against the deployed service (`:5`): 8/8 PASS, 2026-11-22T07:49:37Z.

VALIDATION RESULTS: (README Phase 13 gate)
- A clean checkout runs all non-cloud validation through one script: met (`fresh-clone-gate-evidence.md`).
- Deployment cannot proceed without human approval: met, `DEPLOY_EXIT=2` (`deploy-refusal-evidence.md`).
- Smoke tests exercise a real bounded collaboration query: met on `runtime=aws`.
- Terraform plan checksum archived: not met; applies were manual targeted runs (deviation D-5).
- Same scripts used in the README reproduction and the final demo: Phase 17.

ASSUMPTIONS: the local pipeline runner is the declared substitute for EMR execution (deviation D-1).

RISKS: `run-experiment.sh` is deferred (D-3) until the Phase 15 elasticity experiment; no plan
checksums exist for the Phase 12/14 applies (D-5).

MANUAL ACTION REQUIRED: the human signs `human-gate.md`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 13 human gate (`human-gate.md`).
