# Phase 14 — deployment report (apply and deploy through human approval)

Assembled 2026-11-21 from the run records of Phases 12 and 15, which this phase's work actually
happened inside. Every apply below was run by the **human** (`terraform apply` is denied to agents,
`CLAUDE.md`). Agents ran only read-only plans, read-only AWS inspection, the image build, and one
ECR push the human explicitly requested.

## Target

| Field | Value |
|---|---|
| Account / Region / environment | `183691668206` / `us-east-2` / `dev` |
| Deploy identity | IAM Identity Center permission set `ScholarChainDeploy`, expanded three times (permission statements in `phase-15/secrets-and-data-permissions-guide.md` and `phase-15/neptune-load-runbook.md`) |
| Cost bound | Budget `scholarchain-dev-monthly`, $25 gross of credits (D3); alerts at $10 and $20 |
| Terraform state | local (`infra/terraform/terraform.tfstate`); remote backend designed but not activated (Phase 12 deviation 5) |

## What was applied (all human-run, `-target`ed)

| # | Scope | Plan reviewed | Result | Record |
|---|---|---|---|---|
| 1 | State bootstrap, parent root, Option A, ECS log-stream fix | see Phase 12 gate §3 | applied | `phase-12/human-gate.md` |
| 2 | Two empty provider-key secrets | 2 / 0 / 0 | applied | `phase-15/secrets-and-data-permissions-guide.md` |
| 3 | Neptune S3-read role and attachment, loader verify permission, load task | 3 / 2 / 0 | **partial**, then the trust-policy fix → 1 / 2 / 0 applied | `phase-15/neptune-load-runbook.md` |
| 4 | Neptune egress to S3 | 1 / 0 / 0 | applied | same |
| 5 | Runner task role, `runtime=aws` settings, secrets by ARN, demo ingress (`:3`) | 3 / 2 / 1 (task-definition revision) | applied; **`:3` refused to start** (missing loader-role setting); circuit breaker rolled back to `:2` | `phase-15/runtime-aws-runbook.md` |
| 6 | Same, with `SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN` (`:4`) | new revision | applied; **`:4` running with `runtime=aws`** | same |
| 7 | Image `0229f9e` (INFO logging fix) | new revision (`:5`) | applied 2026-11-21; **`:5` running** | this file, §Results |

No plan showed an unexplained destroy or replacement of a stateful resource. Every destroy was an ECS
task-definition revision, which is stateless.

## Deviations from the README Phase 14 work order (recorded, not hidden)

1. **Applies were manual `terraform apply -target=…` runs, not `scripts/deploy/deploy.sh` over a
   saved plan file.** Plan checksums were therefore not recorded. Each plan was reviewed on screen by
   the human before typing `yes`. Same as Phase 13 deviation D-5.
2. **No dirty-tree refusal before applies 1–6.** Those applies ran from uncommitted Terraform. It was
   committed afterwards: `8bf69e0` holds everything applied in 2–6. From apply 7 on, the image is
   built by `scripts/build/package-image.sh`, which refuses uncommitted inputs.
3. **The deployment agent did not run the deployment.** The human did, which is stricter than the
   work order, not looser.
4. **Rollback** happened once, automatically: the ECS deployment circuit breaker rolled `:3` back to
   `:2`. No manual rollback or destructive repair was performed.

## Images

| Tag | Digest | Commit | State |
|---|---|---|---|
| `9993288` | `sha256:eb99f37af75d0bc0ceab7659d0ec339e0783aaada47b958a45f7ef938c694b7c` | `9993288` | ran on `:2`–`:4`; replaced by `:5`. **Logs at DEBUG and writes AWS request signing to CloudWatch** (see the security finding) |
| `0229f9e` | `sha256:e43c5b9c5a37a222135928e999f48ff8175bf92573d1b6604d59355a77fa70f2` | `0229f9e` (clean tree) | built by `package-image.sh`; local check: `/healthz` 200 and 0 DEBUG lines; pushed to ECR 2026-11-21T20:51:13Z; **running on `:5`** |

## Gate (README Phase 14)

| Gate item | Status |
|---|---|
| Services healthy and ready | **Met on `:5`** (2026-11-21 and 2026-11-22, `/healthz` 200, `/readyz` 200); earlier **met on `:4`**: `/healthz` 200, `/readyz` 200 (configuration ok, workflow ok, circuit closed) from the operator host |
| Deployed image digests match the commit | **Met on `:5`**: image `0229f9e`, digest `sha256:e43c5b9c…`, built from the clean commit `0229f9e` |
| Smoke query returns an evidence-backed response | **Met on `:5`**, 2026-11-22T07:49:37Z: same question, **8/8 PASS**, `ev-16f7785fafe85a49` (`phase-15/vector-ingestion.md`). Earlier **met on `:4`**, 2026-11-21T21:44:30Z: "Who are the coauthors of Nan Guan?" → 200 with `ev-1eeceb4e3b27ceb3`, evidence fetch 200, **8/8 PASS** (`phase-15/runtime-aws-runbook.md`, smoke test 2). Smoke test 1 ("Tsung-Yi Ho") correctly abstained on an ambiguous identity |
| No critical alarm active | **Met** 2026-11-21: `scholarchain-dev-dlq-not-empty` OK, `scholarchain-dev-oldest-message-age` OK |
| Deployment report archived | This file, plus `scripts/build/archive-evidence.sh` (first archive `target/evidence/20261121T205208Z-0229f9e`, 85 files, manifest verified) |

## Open security finding

Image `9993288` logs at DEBUG under `runtime=aws`. Task `e631af6c8c4e4b149b69880b4bd74e85`'s
CloudWatch stream held 160 `x-amz-security-token` and 80 `Authorization` events: task-role
temporary session token and access-key id. The secret key is not logged. The fix is `0229f9e`.
Deleting the affected log streams is a destructive action and needs the human's decision.

## Results

### Apply 7 (human, 2026-11-21) — OK

`Apply complete! Resources: 1 added, 1 changed, 1 destroyed.` Outputs:
`ecs.image_reference = …/scholarchain-dev-runner:0229f9e`,
`ecs.task_definition_arn = …/scholarchain-dev-runner:5`.

### Task `35d44d98d3324e9d87f193d2fea68c9a` (`:5`, image `0229f9e`) — RUNNING, logging fixed

| Check (read-only, agent) | Result |
|---|---|
| Deployment | `:5` `COMPLETED`, running 1; the `:4` task replaced |
| Start-up | `scholarchain-services role=all listening on http://0.0.0.0:8080` |
| Log audit of the stream | **2 events in total; `x-amz-security-token` 0; `Authorization` 0; `DEBUG` 0** (the `:4` task's stream had 2,215 events, 160 and 80 respectively) |
| `GET /healthz` / `GET /readyz` from the operator host, `3.149.244.37` | 200 / 200 |

**The image digest matches the commit:** the running image is `0229f9e` =
`sha256:e43c5b9c5a37a222135928e999f48ff8175bf92573d1b6604d59355a77fa70f2`, built by
`package-image.sh` from the clean commit `0229f9e`.

### Restart for the new Voyage key (human, 2026-11-21)

`update-service --force-new-deployment` after the Voyage secret's new version
(`0c645ea1-…`). Agent check, read-only: deployment `COMPLETED`, task
`159b5a932c4b45208ebe772d250d50c4`, `3.142.194.179`, `/healthz` 200, `/readyz` 200, 0
`x-amz-security-token` lines.

### Smoke test on `:5` (human, 2026-11-22T07:49:37Z) — PASS 8/8

"Who are the coauthors of Nan Guan?" against `3.142.194.179`: all 8 checks pass, evidence
`ev-16f7785fafe85a49`, async job `job-b0d9c8a9ffa74a6e857e`. Raw output in
`phase-15/vector-ingestion.md`. This closes the earlier open item (the previous 8/8 was on `:4`).

### Token log stream deleted (human, 2026-11-23), as decided at the Phase 14 gate

- Before: of the six oldest runner streams, only `runner/scholarchain-runner/e631af6c8c4e4b149b69880b4bd74e85`
  (task definition `:4`, image `9993288`) held request-signing lines: **224** `x-amz-security-token` events.
  The `:3` and older streams held 0. Counts by the agent with `filter-log-events`, values never printed.
- The deletion with the `ScholarChainDeploy` role was refused (`AccessDeniedException … not authorized to
  perform: logs:DeleteLogStream`): the deploy role is intentionally not allowed to delete logs. The human
  deleted the stream with the full-access account login.
- After (agent, 2026-11-23T19:16Z): the stream no longer exists, and **0** `x-amz-security-token` events
  remain anywhere in `scholarchain-dev-ecs_runner`. The tokens were temporary task-role credentials that had
  long expired.

### Still open

- none for this phase. (The token log stream was deleted on 2026-11-23, above.)
