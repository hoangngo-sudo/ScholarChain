# Phase 17 cleanup record

Assembled by the Phase 17 orchestrator (Claude Code session) on 2026-11-29. The cleanup was run by
the human in their own shell, as `scripts/cleanup/cleanup.sh` requires ("NO AGENT MAY EXECUTE THIS
SCRIPT"). The orchestrator made read-only AWS calls only, using the human's `scholarchain-deploy`
SSO session (account `183691668206`, role `ScholarChainDeploy`, us-east-2).

## What was run

| Step | Command (human) | Output (verbatim copy) | Result |
|---|---|---|---|
| Rehearsal | `bash scripts/cleanup/cleanup.sh --profile scholarchain-deploy` | `cleanup-rehearsal.txt` | inventory printed, `CLEANUP_STATUS=REFUSED (no --confirm; nothing was destroyed)`, exit 2, 2026-11-29T06:37:12Z |
| Confirmed cleanup | `bash scripts/cleanup/cleanup.sh --confirm --profile scholarchain-deploy` | `cleanup-confirmed.txt` | `Destroy complete! Resources: 6 destroyed.`, `CLEANUP_STATUS=COMPLETE`, exit 0, started 2026-11-29T06:38:21Z |

Preparation, also by the human:
- `AWS_PROFILE=scholarchain-deploy`, checked with `aws sts get-caller-identity`.
- `TF_VAR_owner`, `TF_VAR_account_id`, `TF_VAR_image_tag` and `TF_VAR_api_token` exported, because the
  script's `terraform destroy` passes no variables (gap 3 below).
- The three local untracked paths (`.claude/worktrees/`, `.vscode/tasks.json`,
  `docs/agent-runs/phase-12-prep/`) listed in `.git/info/exclude`. That is a local, uncommitted file;
  nothing was moved or deleted (gap 4).

## What was destroyed

The ECS service `scholarchain-dev-runner` was first scaled to 0 (`ECS_SCALED_TO_ZERO`). Then
`terraform destroy -target=module.neptune` destroyed 6 resources (`cleanup-confirmed.txt:368`,
`Plan: 0 to add, 0 to change, 6 to destroy`):

| Resource | Why it went |
|---|---|
| `module.neptune.aws_neptune_cluster_instance.this` (`scholarchain-dev-neptune-1`, db.t4g.medium) | listed in the inventory; took 9 min 2 s |
| `module.neptune.aws_neptune_cluster.this` (`scholarchain-dev-neptune`) | listed in the inventory |
| `module.neptune.aws_neptune_subnet_group.this` | listed in the inventory |
| `module.ecs.aws_ecs_service.runner` | not listed: depends on the runner task definition |
| `module.ecs.aws_ecs_task_definition.this` (`scholarchain-dev-runner:14`) | not listed: its environment holds the Neptune endpoint (`infra/terraform/runtime_aws.tf:81`) |
| `aws_ecs_task_definition.neptune_load` (`scholarchain-dev-neptune-load:1`) | not listed: its environment holds the Neptune endpoint (`infra/terraform/neptune_load.tf:134`) |

Neptune was created with `skip_final_snapshot = true`; no snapshot was taken. The graph can be
reloaded from `s3://scholarchain-dev-graph-183691668206/graph/neptune/p15-dblp10500-002`, which is
kept.

## After-state check (orchestrator, read-only, 2026-11-29T06:51Z)

| Check | Result |
|---|---|
| Neptune clusters and instances | none |
| ECS cluster `scholarchain-dev-cluster` | ACTIVE, 0 running tasks, 0 services (an empty cluster has no charge) |
| EMR active clusters | none (EMR was never run) |
| NAT gateways, Elastic IPs, load balancers | none |
| VPC endpoints | two **gateway** endpoints (S3, DynamoDB), which have no hourly charge |
| **EC2 instances** | **one running: `i-0e1402afec710735a`, `scholarchain-dev-egress-proxy`, t4g.nano, public IPv4, 8 GiB gp3, launched 2026-11-19** (gap 1); terminated at 07:11:44Z, see the next section |

## The egress proxy: left running by the script, terminated afterwards

**Outcome (verified 2026-11-29T07:13Z):** instance `i-0e1402afec710735a` is `terminated` (state
transition reason "User initiated (2026-11-29 07:11:44 GMT)"), its root volume
`vol-067e35ab408d6665f` no longer exists, no EC2 instance is pending, running or stopped in
us-east-2, and `module.network.aws_instance.egress_proxy[0]` is no longer in Terraform state.

How it was removed: the human ran
`terraform -chdir=infra/terraform destroy -target='module.network.aws_instance.egress_proxy[0]'`
(with `TF_VAR_api_token` set to a placeholder, because the runner task definition that held the
token was already destroyed). The saved output `cleanup-egress-proxy.txt` was written at 07:12:11Z
and reports "No changes. No objects need to be destroyed" and "Resources: 0 destroyed": by then the
instance was already terminated (27 s earlier) and the refresh dropped it from state. The
termination itself is therefore not in the saved output; CloudTrail had not yet delivered the event
at 07:13Z. The orchestrator does not state which call terminated the instance.

Before that, as found at 06:51Z: `module.network.aws_instance.egress_proxy[0]` was managed by
Terraform and still running after the cleanup. The cleanup script reports `INVENTORY_EGRESS_COMPUTE=none: modules/network provides no egress path`
(`scripts/cleanup/cleanup.sh:173`). That line is fixed text and is wrong:
`infra/terraform/modules/network/egress_proxy.tf:193` creates the instance when
`egress_proxy_enabled` is true, and it is in state. The proxy has no Terraform dependents (its routes
point at the internet gateway and its rules at its security group), so a destroy targeted at the
instance removes only the instance and its root volume. It was a human action (CLAUDE.md denies
`terraform destroy` to every agent). While running it cost roughly USD 0.22 a day (t4g.nano plus one
public IPv4 address, at us-east-2 on-demand list prices; not a billed figure), from 2026-11-19 to
2026-11-29. Its internet gateway, public subnet, route table and security groups remain; they have
no hourly charge.

## Kept, and why

| Kept | Why | Ongoing cost (list price, approximate) |
|---|---|---|
| Terraform state bucket `scholarchain-tfstate-183691668206` and lock table `scholarchain-tfstate-lock` | D2/D3: state is never destroyed as routine teardown | storage only |
| S3 buckets `scholarchain-dev-{raw,curated,graph,rag}-183691668206` | D6 evidence prefixes, no expiry; the graph load source | storage only |
| DynamoDB tables `ArtifactRegistry`, `AuditRecord`, `EntityLinkCache`, `EvidenceBundle`, `QuerySession`, `RunLedger` | audit and evidence records of the evaluated runs | on-demand storage only |
| S3 Vectors bucket `scholarchain-dev-vectors-183691668206` | researcher-profile index of the evaluated runs | storage only |
| ECR repository `scholarchain-dev-runner` (21 images, about 2.06 GB) | immutable images, including the released `373c522` | about USD 0.20 a month |
| Secrets `scholarchain-dev/deepseek-api-key`, `scholarchain-dev/voyage-api-key` | provider keys, never in the repository | about USD 0.80 a month |
| Customer KMS key `a50ce97d-…` (Phase 12 data-lake key) | encryption of kept data | about USD 1 a month |
| CloudWatch log groups `scholarchain-dev-ecs_runner` (14-day retention), `scholarchain-dev-service`; alarms, budget, SNS topic | the record of the session; cost nothing while idle | about nil |
| VPC, subnets, security groups, internet gateway, empty ECS cluster | no hourly charge | nil |
| Temporary demo ingress rule `sgr-0cd716bf63922a35e` on the runner security group (TCP 8080 from one approved /32 host) | not removed; the security group has no network interface attached after cleanup (checked 07:14Z), so nothing is reachable; removal is optional (`HANDOFF.md` section 3.4) | nil |

Billing data lags, so a zero balance after cleanup is not evidence that consumption stopped
(2026-11-16 supervisor ruling 4). The final cost is still to be read from Cost Explorer once the
cleanup days have posted; the recorded total is about USD 6.04 to 2026-11-23.

## Gaps found in the cleanup script (owner `infra-engineer`; not repaired)

1. **Egress proxy not inventoried and not removed.** Line 173 prints fixed text saying no egress
   compute exists; a running Terraform-managed t4g.nano proxy was left running.
2. **The inventory omits Terraform dependents.** `-target=module.neptune` also destroyed the ECS
   service and two task definitions, which the inventory does not list. The effect is the intended
   one (temporary compute removed, all recreatable by `terraform apply`), but the printed inventory
   is not "exactly what would be destroyed".
3. **Required variables not passed.** The root module has four variables without defaults
   (`owner`, `account_id`, `image_tag`, `api_token`); `terraform destroy -input=false` stops with
   "No value for required variable" unless `TF_VAR_*` values are set. Without them the ECS service
   would already be at 0 and Neptune would still be running.
4. **The dirty-tree check counts untracked local files.** Any untracked path, including the output
   file of `tee` inside the repository, makes the script exit 4 before printing its inventory.
5. **`$0` expands in the closing note.** Line 227 prints "a scripts/cleanup/cleanup.sh balance"
   instead of "a $0 balance" because `$0` is inside double quotes.
