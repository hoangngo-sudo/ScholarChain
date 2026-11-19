# Option A — ECS task egress deviation, and how to reverse it

**Status:** implemented in Terraform 2026-11-19; **human-approved**; **applied by the human only**.
**Supersedes nothing.** It is a time-boxed deviation from D10, recorded so it cannot be mistaken for the
approved design.

## 1. The blocker that forced it

`modules/ecs/main.tf` ran the task with `launch_type = "FARGATE"`, in **private subnets**, with
`assign_public_ip = false`. Every private route table in `modules/network` carries **no default route**
(that is how D10 prevents bypass).

Fargate pulls the container image, and (when used) fetches secrets, **as the platform agent**. That
traffic does not originate inside the container, so `HTTP_PROXY`/`HTTPS_PROXY` inside the container
cannot route it. The consequence, which no amount of application configuration fixes:

> A Fargate task in a subnet with no default route fails with `CannotPullContainerError` before the
> container ever starts.

This is a genuine gap in the approved D10 costed design. That design says "the proxy carries all egress
including ECR pulls", which is true for *container* egress and false for the *image pull*. Worth stating
plainly because it invalidates a claim the design document makes.

## 2. The decision

Two ways out, presented to the human on 2026-11-19:

| | A — public subnet | B — interface endpoints |
|---|---|---|
| Mechanism | Task placed in the proxy's public subnet, `assign_public_ip = true` | VPC interface endpoints for `ecr.api`, `ecr.dkr`, `logs`, one AZ; tasks pinned there |
| Controlled egress (D10) | **no** — direct internet | **yes** — no internet path |
| Cost over ~6 days | ≈$0.73 (one public IPv4) | ≈$6 |
| Time to a running service | ~1 hour | ~2–3 hours |

**The human chose A**, on the basis that proving the image, token, health check and deploy loop matters
more in the remaining six days than holding the egress invariant, and that B remains available on a
service already known to work.

## 3. What changed

| File | Change |
|---|---|
| `modules/ecs/main.tf` | container `environment` gains `SCHOLARCHAIN_RUNTIME` and `SCHOLARCHAIN_API_TOKEN`; `assign_public_ip = var.assign_public_ip` |
| `modules/ecs/variables.tf` | new `api_token` (sensitive, ≥16 chars), `service_runtime` (`local`/`aws`), `assign_public_ip` |
| `modules/network/main.tf` | new egress rule `runner_direct_https_option_a`: 443 → `0.0.0.0/0` for the runner group |
| `modules/network/outputs.tf` | new `public_subnet_ids` output |
| `infra/terraform/main.tf` | ECS task uses the public subnet, `assign_public_ip = true`, passes `api_token` and `service_runtime` |
| `infra/terraform/variables.tf` | new root variables `api_token` (sensitive) and `service_runtime` |
| `.trivyignore.yaml` | AVD-AWS-0104 suppressed for `modules/network/main.tf` with a short expiry |

The token is supplied as a **sensitive Terraform variable**, not a literal, and read with `read -rs` so
it stays out of shell history. It does still reach the task definition and local Terraform state. That
is recorded debt, not a design decision: the module's own comment says a key in a task definition is
readable through the ECS API.

## 4. How to apply (human, human-gated)

```bash
cd ~/projects/ScholarChain
read -rs SCHOLARCHAIN_API_TOKEN && export SCHOLARCHAIN_API_TOKEN   # >= 16 chars, e.g. openssl rand -hex 32

AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform apply -auto-approve -input=false -no-color \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=9993288' \
  -var 'ecs_desired_count=1' -var "api_token=$SCHOLARCHAIN_API_TOKEN"
```

Expected plan: **18 to add, 0 to change, 1 to destroy** where the single destroy is
`module.ecs.aws_ecs_task_definition.this` being *replaced* (task definitions are immutable revisions).
No stateful resource is destroyed — verified in the recorded plan.

## 5. How to verify (and what "green" means)

```bash
AWS_PROFILE=scholarchain-readonly aws ecs list-tasks --region us-east-2 \
  --cluster scholarchain-dev-cluster --desired-status RUNNING --query 'taskArns' --output text
```

One task ARN, then:

```bash
AWS_PROFILE=scholarchain-readonly aws ecs describe-tasks --region us-east-2 \
  --cluster scholarchain-dev-cluster --tasks <arn> \
  --query 'tasks[0].[lastStatus,healthStatus,attachments[0].details]' --output json
```

Grab the public IP from the ENI attachment, then:

```bash
curl -s http://<public-ip>:8080/healthz                                  # {"status":"ok",...}
curl -s -H "Authorization: Bearer $SCHOLARCHAIN_API_TOKEN" http://<public-ip>:8080/healthz
```

The image was already proven locally to boot and answer `/healthz` with 200, so a failure here points at
the deploy plumbing (image tag, token, IP assignment), not the application.

## 6. What this deviation costs, and what it does not achieve

- **Controlled egress is broken while it is in place.** The runner group can reach any internet address
  on 443. That is exactly the condition D10 was ratified to prevent.
- **It does not make the pipeline work.** `SCHOLARCHAIN_RUNTIME=local` boots the service with no graph
  store bindings. A green task proves deployment, not a working Graph-RAG query path.
- **Two other blockers are untouched:** the EMR step jars do not exist, and `image_tag` is pinned to a
  build from a dirty pre-deadline tree.

## 7. How to reverse it (option B)

1. Create VPC interface endpoints in **one** AZ: `ecr.api`, `ecr.dkr`, `logs`, and `secretsmanager` if
   the token moves to Secrets Manager. The S3 gateway endpoint already exists and is free.
2. Set `assign_public_ip = false` and point `subnet_ids` back at `private_subnet_ids`, pinning the task
   to the endpoint AZ.
3. Delete the `runner_direct_https_option_a` egress rule and its `.trivyignore` entry.
4. Move the token to Secrets Manager and drop the `SCHOLARCHAIN_API_TOKEN` environment entry.
5. Re-verify `/healthz` through the task's private address.

Steps 1–3 restore D10's bypass prevention. Step 4 removes the secret from the task definition and state.
