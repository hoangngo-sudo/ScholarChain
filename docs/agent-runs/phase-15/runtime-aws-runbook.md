# Phase 15 step C — switch the service to `SCHOLARCHAIN_RUNTIME=aws`: runbook

Prepared 2026-11-21. Every AWS write is the human's.

## What changed (uncommitted)

| Change | Why |
|---|---|
| `rag/runtime/graph/NeptuneBoundedGraph.scala` `workIdsField` splits evidence on `;` | Neptune stores the edge's `evidenceWorkIds` as one `;`-joined string (the openCypher load format has no arrays). Tests: two new cases in `NeptuneBoundedGraphSpec` **failed before** (`Failed 2`) and **pass after** (27/27) |
| `infra/terraform/runtime_aws.tf` | New ECS **task role** `scholarchain-dev-runner-task`: read `semantic-context/` in the RAG bucket; Put/Get/Query on `AuditRecord` only; Neptune read queries only; S3 Vectors query/get on `researcher-profile-v1` only; data-lake key. Plus the non-secret `SCHOLARCHAIN_*` settings and the two secret ARNs |
| `modules/ecs` | New optional inputs: `extra_environment` (validation rejects names containing KEY, TOKEN, SECRET or PASSWORD), `container_secrets` (ARNs only), `secrets_kms_key_arn`. The execution role gets `GetSecretValue` on exactly the two secrets, plus `kms:Decrypt` |

Settings the task receives (`runtime_aws.tf`): dataset `dblp-2026-11-19-slice10500`, run
`p15-dblp10500-002`, version `1` (the exact S3 upload, 72 objects, 65,382,159 bytes, verified);
the four buckets; the vector bucket; the Neptune endpoint and port; embedding model
`voyage-4-lite`; synthesis and verification model `deepseek-flash`. The DeepSeek id was verified
2026-11-21 against https://api-docs.deepseek.com/quick_start/pricing ("Use `deepseek-flash` as the
model name"; DeepSeek-V4.1-Flash-1017; `deepseek-v4-flash` is a retired alias).

Read-only plan (deploy login, placeholder token): `-target` the runner role, its policy and
`module.ecs`, with `service_runtime=aws` → **3 to add, 2 to change, 1 to destroy**. The destroy is
the ECS task-definition revision replacement (stateless). The execution-policy diff adds exactly
`ReadInjectedSecretsOnly` (the two secret ARNs) and `DecryptInjectedSecrets` (the data-lake key).

## Not in this step

- **No vectors yet.** `researcher-profile-v1` is empty. `ResearcherProfileIngestionRunner` exists but
  has no command-line entry point. Retrieval queries return no semantic context until ingestion runs.
  Graph, directory, metrics and communities use the loaded data.
- The API token is still a sensitive Terraform variable (existing debt). It can move to Secrets
  Manager the same way later.

## Step 1 — get the real API token into this shell

The apply must use the **existing** token, or the service gets a new one. From
`~/projects/ScholarChain`:

```bash
export SCHOLARCHAIN_API_TOKEN="$(terraform -chdir=infra/terraform state pull | python3 -c 'import sys,json; s=json.load(sys.stdin); td=[r for r in s["resources"] if r["type"]=="aws_ecs_task_definition" and r.get("module")=="module.ecs"][0]; c=json.loads(td["instances"][0]["attributes"]["container_definitions"]); print(next(e["value"] for e in c[0]["environment"] if e["name"]=="SCHOLARCHAIN_API_TOKEN"))')"; echo ${#SCHOLARCHAIN_API_TOKEN}
```

It should print `64`.

## Step 2 — apply, with demo ingress for your IP

```bash
export MYIP="$(curl -s https://checkip.amazonaws.com)/32"; echo "$MYIP"
```

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform apply -input=false -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=9993288' -var 'ecs_desired_count=1' -var 'service_runtime=aws' -var "api_token=$SCHOLARCHAIN_API_TOKEN" -var "runner_ingress_cidrs=[\"$MYIP\"]" -target=aws_iam_role.runner_task -target=aws_iam_role_policy.runner_task -target=module.ecs -target=module.network.aws_vpc_security_group_ingress_rule.runner_demo_http
```

Expect **4 to add, 2 to change, 1 to destroy**: the three from the plan above, plus the one ingress
rule.

## Step 3 — watch the new task start

```bash
AWS_PROFILE=scholarchain-deploy aws logs tail scholarchain-dev-ecs_runner --region us-east-2 --since 10m --follow --log-stream-name-prefix runner
```

Success is `scholarchain-services role=all listening on http://0.0.0.0:8080` from the **new** task.
Under `runtime=aws`, start-up reads the NDJSON relations from S3 first. A configuration or
permission problem appears here as a typed error naming the key or relation.

## Step 4 — smoke test against real data (the agent does this once the task is up)

`scripts/smoke/smoke-test.sh --base-url http://<task-ip>:8080 --with-query --question "<question
about a real DBLP author in the 10.5k slice>"`.

## Results

### Apply 1 (human, 2026-11-21, state written 09:04:18Z) — OK

The role `scholarchain-dev-runner-task` exists; the runner security group allows 8080 from
`107.135.220.155/32` only; task definition `scholarchain-dev-runner:3` is registered.

### Task `7e61f2883e8b4bb299592f8109ae730b` (`:3`) — refused to start, exit 2

```
scholarchain-services: the aws runtime cannot start: 'neptune.loaderRoleArn' is unusable: no loader role ARN was supplied and a Neptune bulk load cannot run without one
scholarchain-services:   - owner: infra-engineer (role); domain-engineer (configuration key)
```

The composition root failed fast, as designed: `ServiceMain` also reads
`SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN` (`AwsRuntime.LoaderRoleEnvironmentVariable`), which the first
version of `runtime_aws.tf` did not set. Fix: set it to `aws_iam_role.neptune_s3_read.arn`, the role
Neptune assumes for bulk loads. It is an ARN, not a credential. The old `:2` task kept serving
throughout.

### Local start-up probe — abandoned, with a disclosure

To catch further configuration errors before another apply, the agent started `ServiceMain` locally
with `runtime=aws` and the same settings. Findings:

1. The service's classpath has no AWS SSO module, so it cannot use an SSO profile. That is
   irrelevant in ECS, which uses the task role.
2. With exported short-lived credentials, the AWS SDK's **DEBUG** logging printed request-signing
   details, **including an STS session token**, into the local probe log and the agent's tool
   output. The same output shows those credentials had **already expired**
   (`expiration is in the past (2026-11-21T09:08:52Z)`), and no secret access key was printed. The
   log was deleted immediately (`shred -u`). A CloudWatch search of the ECS runner log group for
   `x-amz-security-token` returned **0** events, so the deployed service does not log at that level.
3. The probe was stopped before start-up completed, so it does not show that start-up now succeeds.

### Deployment `:3` rolled back automatically

`describe-services` events: `deployment failed: tasks failed to start`, then `rolling back to
deployment ecs-svc/1916197472698847314`. The ECS deployment circuit breaker returned the service to
`:2`, which served throughout.

### Apply 2 (human; state written 18:05:43Z) — OK

Task definition `scholarchain-dev-runner:4` (adds `SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN`).

### Task `e631af6c8c4e4b149b69880b4bd74e85` (`:4`) — **RUNNING with `runtime=aws`**

- CloudWatch: `scholarchain-services role=all listening on http://0.0.0.0:8080`. No `cannot start`.
  Start-up read the NDJSON relations from S3.
- Deployment `:4` reached `COMPLETED` with `runningCount 1`.
- From the operator host, against public IP `3.148.144.10`: `GET /healthz` → **200**
  `{"status":"ok"}`; `GET /readyz` → **200**
  `{"status":"ready","checks":[configuration ok, workflow ok, workflow.circuit closed]}`.

### Security finding — credential material in CloudWatch logs (OPEN)

The earlier statement that "the deployed service does not log at that level" was **wrong**. It held
only while `runtime=local` made no AWS calls. The image has no logback configuration, so logback's
default **DEBUG** level applies and the AWS SDK logs request signing. In this task's stream
(`runner/scholarchain-runner/e631af6c…`, 2,215 events at the time of checking):
**160 events contain `x-amz-security-token`** and **80 contain `Authorization`** headers.

Exposure: the task role's temporary session token and access-key id. The secret access key is never
part of signing logs, so the logged values cannot sign a request on their own, and the credentials
rotate automatically. It is still a credential leak into a log group, and it continues on every AWS
call until fixed.

### Smoke test 1 — real data, `runtime=aws` (`:4`), run by the human 2026-11-21T18:25:18Z

`scripts/smoke/smoke-test.sh --base-url http://3.148.144.10:8080 --with-query --question "Who are the coauthors of Tsung-Yi Ho?"`
→ **6 PASS, 2 FAIL**, `SMOKE_EXIT=1`:

| Check | Result |
|---|---|
| healthz, readyz, auth-required (401) | PASS |
| query-sync | **FAIL by the script's rule, but a correct answer:** HTTP 200, `"status":"completed"`, answer `"I cannot answer this question because the researcher identity is not established … Tsung-Yi Ho is ambiguous: candidates are sch1:522cd75f…"`. An abstention carries no `ev-*` id |
| idempotent replay | PASS (`Idempotency-Replayed: true`) |
| evidence | FAIL: nothing to fetch, because query-sync abstained |
| query-async, job-result | PASS (`job-d4532982607d496aa4fc`, result on attempt 2) |

**What this shows:** the full request path works on AWS with the real 10.5k data: auth, NDJSON
directory read from S3, workflow, answer, and idempotency store. The service **refused to guess**
between two identities rather than inventing an answer.

**Why the name is ambiguous (measured from the export):** entity resolution produced **two**
resolved identities with display name "Tsung-Yi Ho": `sch1:be8de5039d27a…` (36 mentions) and
`sch1:522cd75fdf9e9…` (2 mentions), an under-merge. Across the slice, **210 of 2,697 display names
map to more than one identity**. This is a Phase 16 data-quality finding. It is consistent with the
declared `--max-block-size 16` bound, which limits which mentions are compared. Next smoke question:
"Nan Guan" (42 coauthors, exactly one identity).

### Smoke test 2 — real data, `runtime=aws` (`:4`), run by the human 2026-11-21T21:44:30Z — **PASS 8/8**

`scripts/smoke/smoke-test.sh --base-url http://3.148.144.10:8080 --with-query --question "Who are the coauthors of Nan Guan?"`

| Check | Result |
|---|---|
| healthz / readyz | HTTP 200 / 200 |
| auth-required | HTTP 401 without token |
| query-sync | HTTP 200, evidence id **`ev-1eeceb4e3b27ceb3`** |
| idempotent replay | HTTP 200, `Idempotency-Replayed: true` |
| evidence | `GET /v1/evidence/ev-1eeceb4e3b27ceb3` → HTTP 200 |
| query-async / job-result | HTTP 202 `job-319458b5c7fa4b7abe20` / HTTP 200 (attempt 4) |

`SMOKE_CHECKS=8 SMOKE_FAILURES=0 SMOKE_STATUS=PASS SMOKE_EXIT=0`.

This is the first **evidence-backed answer to a real collaboration question on the live AWS
deployment**, over the 10.5k DBLP data in S3 and Neptune. It closes Phase 13 gate item 4 and the
Phase 14 smoke-query gate item.

What it does **not** show:

- the answer text was not captured, so whether the listed coauthors are correct is not checked here
  (Phase 16);
- semantic vector retrieval did not contribute, because `researcher-profile-v1` is still empty;
- it ran on image `9993288`, so this query's AWS calls also wrote signing data to CloudWatch until
  `0229f9e` is deployed.

Fix (pending): add a `logback.xml` to the services image with root level `INFO` (and the AWS SDK and
Apache HTTP loggers at `WARN`). Rebuild and push the image with an immutable SHA tag, and redeploy.
Then the human decides whether to delete the affected log streams. Deleting logs is destructive and
needs the human gate.
