# Phase 15 step B — load the 10.5k graph into Neptune: runbook

Prepared 2026-11-21. Every AWS write is the human's. Agents ran only read-only plans and local
conversion.

## What gets loaded, and why exactly this

The runtime graph adapter (`rag/runtime/graph/NeptuneBoundedGraph.scala`) only matches
`(:Researcher)` by `id()` and walks `[:COAUTHORED_WITH]`. It reads `weight`/`firstYear`/`lastYear`
as numbers and `supportingWorkIds` as text. So the load is those two kinds of element, with typed
headers in Neptune's **openCypher** CSV format.

| File | Rows | SHA-256 |
|---|---|---|
| `nodes-researcher.csv` (`:ID,:LABEL,identityStatus:String,clusterId:String,memberCount:Int,…`) | 3,021 | `0c8116c59be4f2d90d461f14cc916a3884015b59c9ddad7c3d469abe3e548d0c` |
| `rels-coauthored-with.csv` (`:ID,:START_ID,:END_ID,:TYPE,jointPublicationCount:Int,…`) | 5,687 | `3e534e66ae38f044bdc35eac26e05453b0b92c224d8c01a928fa199fbb13dc54` |

Produced locally by `scripts/deploy/export-to-neptune-csv.py` from
`target/phase-15-runs/p15-dblp10500-002/spark/export` into `…/neptune-csv/`. It validated every id as
`sch1:`+64 hex, required properties, no duplicate ids, and **no relationship whose endpoint is not a
loaded node**.

**Known limitation, to fix in step C:** the openCypher load format has no array type, and
relationship properties are single-valued. So `evidenceWorkIds` is stored as one `;`-joined string.
`Row.textList` turns that into a one-element list, so a pair with several joint papers would return
one joined id. `NeptuneBoundedGraph.workIdsField` must split on `;` (stable ids never contain `;`).

## Terraform (`infra/terraform/neptune_load.tf`, `modules/neptune`, `modules/iam`)

Targeted read-only plan (deploy login, 2026-11-21): **3 to add, 2 to change in place, 0 to destroy**.

| Resource | Change |
|---|---|
| `aws_iam_role.neptune_s3_read` (+ policy) | **new**. Assumed **by Neptune** (`rds.amazonaws.com`, `aws:SourceAccount` = this account). Reads only `graph/` in the graph bucket, plus KMS decrypt |
| `module.neptune.aws_neptune_cluster.this` | in place: `iam_roles [] -> [neptune_s3_read]`. **Only** that attribute changes; no replacement |
| `module.iam.aws_iam_role_policy.neptune_loader` | in place: adds `neptune-db:ReadDataViaQuery` (read-only), for the post-load counts |
| `aws_ecs_task_definition.neptune_load` | **new** one-off task. Official AWS CLI image `public.ecr.aws/aws-cli/aws-cli@sha256:71a65c33…` (2.22.35, pinned by digest); task role `neptune_loader`. Loads nodes, then relationships, polls each to completion, then prints counts |

## Step 1 — four more permissions on `ScholarChainDeploy` (console)

The same route as before: IAM Identity Center (us-east-1) → Permission sets → `ScholarChainDeploy`
→ Inline policy → Edit. Paste this inside `"Statement": [ … ]`, after the last statement. The leading
comma is included:

```json
,
{
  "Sid": "AttachNeptuneBulkLoadRole",
  "Effect": "Allow",
  "Action": ["rds:AddRoleToDBCluster", "rds:RemoveRoleFromDBCluster"],
  "Resource": "arn:aws:rds:us-east-2:183691668206:cluster:scholarchain-dev-neptune"
},
{
  "Sid": "PassNeptuneS3ReadRoleToNeptuneOnly",
  "Effect": "Allow",
  "Action": "iam:PassRole",
  "Resource": "arn:aws:iam::183691668206:role/scholarchain/scholarchain-dev-neptune-s3-read",
  "Condition": { "StringEquals": { "iam:PassedToService": "rds.amazonaws.com" } }
},
{
  "Sid": "RunOneOffNeptuneLoadTask",
  "Effect": "Allow",
  "Action": "ecs:RunTask",
  "Resource": "arn:aws:ecs:us-east-2:183691668206:task-definition/scholarchain-dev-neptune-load:*",
  "Condition": { "ArnEquals": { "ecs:cluster": "arn:aws:ecs:us-east-2:183691668206:cluster/scholarchain-dev-cluster" } }
},
{
  "Sid": "StopProjectTasks",
  "Effect": "Allow",
  "Action": "ecs:StopTask",
  "Resource": "arn:aws:ecs:us-east-2:183691668206:task/scholarchain-dev-cluster/*"
}
```

Then **Save**, **AWS accounts → 183691668206 → Reprovision**, and in WSL:

```bash
aws sso logout; rm -rf ~/.aws/cli/cache ~/.aws/sso/cache; aws sso login --profile scholarchain-deploy
```

## Step 2 — apply the five targeted resources

From `~/projects/ScholarChain`. Review that the plan Terraform shows is **3 to add, 2 to change, 0
to destroy**, then answer `yes`:

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform apply -input=false -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=9993288' -var 'ecs_desired_count=1' -var "api_token=$SCHOLARCHAIN_API_TOKEN" -target=aws_iam_role.neptune_s3_read -target=aws_iam_role_policy.neptune_s3_read -target=module.neptune.aws_neptune_cluster.this -target=module.iam.aws_iam_role_policy.neptune_loader -target=aws_ecs_task_definition.neptune_load
```

The ECS **service** is not targeted, so a placeholder `api_token` is safe here, as before. Attaching
the role to the cluster takes a minute or two after apply.

## Step 3 — upload the two CSVs to the graph bucket

```bash
B=s3://scholarchain-dev-graph-183691668206/graph/neptune/p15-dblp10500-002; D=target/phase-15-runs/p15-dblp10500-002/neptune-csv; AWS_PROFILE=scholarchain-deploy aws s3 cp $D/nodes-researcher.csv $B/nodes/nodes-researcher.csv --region us-east-2 && AWS_PROFILE=scholarchain-deploy aws s3 cp $D/rels-coauthored-with.csv $B/rels/rels-coauthored-with.csv --region us-east-2
```

## Step 4 — run the one-off load task

```bash
AWS_PROFILE=scholarchain-deploy aws ecs run-task --region us-east-2 --cluster scholarchain-dev-cluster --task-definition scholarchain-dev-neptune-load --launch-type FARGATE --network-configuration "awsvpcConfiguration={subnets=[subnet-0e41b65996b5ac7c3],securityGroups=[sg-0358b5e5be06e8bb1],assignPublicIp=ENABLED}" --query 'tasks[0].taskArn' --output text
```

It prints a task ARN. The task takes about 2–5 minutes. Follow its log (read-only):

```bash
AWS_PROFILE=scholarchain-deploy aws logs tail scholarchain-dev-ecs_runner --region us-east-2 --since 15m --follow --log-stream-name-prefix neptune-load
```

**Success** looks like this: two `LOAD_STATUS … status=LOAD_COMPLETED` lines, counts
`"researchers": 3021` and `"coauthoredWith": 5687`, then `NEPTUNE_LOAD_DONE`. Any other final status
prints the loader's `--details --errors` JSON. Copy that output to the agent.

## Results

### Apply 1 (human, 2026-11-21) — partial

Three of five changes applied. Neptune refused the role association: the CloudTrail event at
2026-11-21T04:55:22Z shows `InvalidParameterValueException: IAM role ARN value is invalid or does
not include the required permissions for: AWS_ROLE_INTEGRATION`. Cause: an `aws:SourceAccount`
condition on the role's trust policy. The fix removed it, matching Neptune's bulk-load documentation.
The re-plan was 1 add / 2 change / 0 destroy.

### Apply 2 (human, about 06:38Z) — OK

The cluster reports the role `scholarchain-dev-neptune-s3-read` with Status `ACTIVE`; the trust
condition is gone; task definition `scholarchain-dev-neptune-load:1` exists.

### CSV upload (human) — OK

`graph/neptune/p15-dblp10500-002/nodes/nodes-researcher.csv` (556,329 bytes) and
`…/rels/rels-coauthored-with.csv` (2,347,287 bytes), sizes equal to the local files.

### Load attempt 1 — FAILED

Task `114546415a894b269951573c051bcae7`, started 06:40:04Z, stopped 06:43:35Z, exit 255. Log:

```
NEPTUNE_LOAD_START source=s3://scholarchain-dev-graph-183691668206/graph/neptune/p15-dblp10500-002 endpoint=scholarchain-dev-neptune.cluster-crg0usaug8e3.us-east-2.neptune.amazonaws.com
Read timeout on endpoint URL: "https://scholarchain-dev-neptune.cluster-crg0usaug8e3.us-east-2.neptune.amazonaws.com:8182/loader"
```

A read timeout, not a connect timeout, so the task reached Neptune on 8182. Diagnosis (read-only):
the Neptune security group `sg-0bbb076649f9be80b` had **no egress rule at all**; it had only the two
8182 ingress rules. The bulk loader runs on the cluster and must reach S3. The S3 gateway endpoint is
on both Neptune route tables, and its policy allows principals in this account, so the missing egress
was the block.

Fix: `module.network.aws_vpc_security_group_egress_rule.neptune_to_s3`, TCP 443 to the S3 managed
prefix list only. Targeted plan: **1 to add, 0 to change, 0 to destroy**. The group's description
was deliberately not edited, because a description change forces replacement of a group attached to
the live cluster.

### Apply 3 (human) — OK

The Neptune security group now has exactly one egress rule (TCP 443 to the S3 prefix list).

### Load attempt 2 — **OK**

Task `310d2a49b0ba4cbd8159972e90a95e5d`, started 2026-11-21T07:30:36Z, stopped 07:31:56Z, **exit 0**.
Raw log: `raw/neptune-load-310d2a49.log` (80 lines).

| Job | Load id | Status | Loader time | `totalRecords` | Errors |
|---|---|---|---|---|---|
| nodes | `c9477ab2-7878-49a3-86db-b8f577a3c797` | `LOAD_COMPLETED` | 6 s | 21,147 | parsing 0 · datatype mismatch 0 · insert 0 |
| relationships | `93129c4d-8848-4af5-82a7-9578e424f1dd` | `LOAD_COMPLETED` | 10 s | 62,557 | parsing 0 · datatype mismatch 0 · insert 0 |

`totalRecords` counts property values as well as elements, so it is larger than the row count.

Read-only verification queries, run by the task after loading:

| Query | Result | Expected (CSV rows) |
|---|---|---|
| `MATCH (r:Researcher) RETURN count(r)` | **3,021** | 3,021 |
| `MATCH ()-[e:COAUTHORED_WITH]->() RETURN count(e)` | **5,687** | 5,687 |

**Neptune now holds the full 10.5k coauthorship graph.** It does not yet show that the service can
query it: that is step C (`runtime=aws`). The `;`-joined `evidenceWorkIds` limitation above still
applies.
