# Phase 14 human gate

> Prepared by the orchestrator on 2026-11-22 from the committed evidence. **The decision, date and
> initials below are the human's to fill.** No agent may author them.

## Evidence

| README gate item | Evidence | Status |
|---|---|---|
| Services healthy and ready | `deployment-report.md`: `/healthz` 200, `/readyz` 200 on `:5` | met |
| Deployed image digests match the commit | image `0229f9e`, `sha256:e43c5b9c5a37a222135928e999f48ff8175bf92573d1b6604d59355a77fa70f2`, built from the clean commit `0229f9e` | met |
| Smoke query returns an evidence-backed response | 8/8 PASS on `:5`, 2026-11-22T07:49:37Z, `ev-16f7785fafe85a49` | met |
| No critical alarm active | both project alarms OK, 2026-11-21 | met |
| Deployment report archived | `deployment-report.md`; `scripts/build/archive-evidence.sh` | met |

Deviations (in `deployment-report.md`): targeted manual applies instead of `deploy.sh` over a saved
plan; applies 1-6 ran from uncommitted Terraform, committed afterwards in `8bf69e0`.

Open security finding: the `:3`/`:4` log streams hold temporary session tokens until about 2026-12-05.

Delivered commit: `0229f9e515ad99033830d230f5e7f04929e8c317` (the image running as `:5`), the same
commit as `commit.txt`.

## Decision (human fills)

- Decision (ACCEPTED or REJECTED): ACCEPTED
- Accepted commit hash: 0229f9e515ad99033830d230f5e7f04929e8c317
- Log streams with session tokens: delete now / let retention expire them: delete now
- Date: 11/22/26
- Initials: MN
