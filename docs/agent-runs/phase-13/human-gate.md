# Phase 13 human gate

> Prepared by the orchestrator on 2026-11-22 from the committed evidence. **The decision, date and
> initials below are the human's to fill.** No agent may author them.

## Evidence

| README gate item | Evidence | Status |
|---|---|---|
| A clean checkout runs all non-cloud validation through one script | `fresh-clone-gate-evidence.md`: fresh clone of `8c2fc31`, `check.sh` PASS, 1,978 tests, 0 failed | met |
| Terraform planning reproducible; plan checksum archived | Applies were manual and targeted; no plan files exist | **not met**, deviation D-5 |
| Deployment cannot proceed without human approval | `deploy-refusal-evidence.md`: `DEPLOY_EXIT=2` without `--approve` | met |
| Smoke tests exercise a real bounded collaboration query | `smoke-test-evidence.md`; 8/8 on the deployed `:5` service, 2026-11-22 | met |
| Same scripts used in the README reproduction and the final demo | README reproduction section; demo script in Phase 17 | open until Phase 17 |

Deviations D-1 to D-5 are in `work-order.md` §4.

Delivered commit: `32f6552e274c79c67c9c85a7611f58a83e2316b2` (`feat(phase-13): add HTTP query checks to
the smoke test, a Terraform and shell step to the gate, and a local pipeline runner`), the same commit as
`commit.txt`.

## Decision (human fills)

- Decision (ACCEPTED or REJECTED): ACCEPTED
- Accepted commit hash: 32f6552e274c79c67c9c85a7611f58a83e2316b2
- Deviations D-1 to D-5 acknowledged (yes/no): yes
- Date: 11/22/26
- Initials: MN
