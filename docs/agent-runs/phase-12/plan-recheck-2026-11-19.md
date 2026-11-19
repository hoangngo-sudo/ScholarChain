# Plan re-check and deploy-role audit — 2026-11-19

**Closes:** review finding **B2** (`work-order.md` §5 item 5: "plan evidence predates the SNS change")
**Also answers:** **X6** (Neptune CMK prerequisite) and **X8** (EMR instance type), and raises **X9**.

Owner of the artifact under test: `infra-engineer` (`infra/terraform/**`). Read-only AWS inspection only; no
apply, no resource created or modified.

## 1. Why this run happened

The independent review rejected the plan claim because the only recorded plan
(`readonly-preflight-2026-11-18.md`: *107 to add, 0 to change, 0 to destroy*) was produced **before**
the alert-topic changes of 2026-11-19. A plan of a different configuration does not substantiate the
tree under review, even when the expected delta is one attribute. The AWS session had expired at the
time, so the re-run was deferred rather than faked.

The console session (`default`, `login_session`) is still expired. The three IAM Identity Center
profiles were re-tested and **all three still held valid tokens**, so the plan was run with the
read-only profile that `providers.tf` names as the intended credential source:

```
scholarchain-readonly -> arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainPlan_.../...
scholarchain-sso      -> same role
scholarchain-deploy   -> arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainDeploy_.../...
```

## 2. The plan

```
aws sso profile: scholarchain-readonly  (ScholarChainPlan, ReadOnlyAccess)
command:
  AWS_PROFILE=scholarchain-readonly terraform -chdir=infra/terraform plan \
    -input=false -no-color \
    -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=3d9297625a1e'

exit code: 0
Plan: 108 to add, 0 to change, 0 to destroy.
```

This is **one more resource than the 107 recorded previously**, and it is exactly the predicted
addition. Raw plan lines proving the fixes under review are in the plan:

```
138:  # module.cost.aws_sns_topic.alerts will be created
139:  + resource "aws_sns_topic" "alerts" {
146:      + kms_master_key_id           = "alias/aws/sns"
168:  # module.cost.aws_sns_topic_policy.alerts will be created
169:  + resource "aws_sns_topic_policy" "alerts" {
```

So the encryption attribute and the topic policy both resolve, and the plan still contains **0 to
change / 0 to destroy** — nothing stateful is replaced.

`plan` is read-only and the state backend is still inactive (local state, empty), so this run created
nothing and left no state behind.

## 3. X6 answered: the deploy role cannot grant a KMS key

X6 was deferred on the unverified condition "the creating principal must hold `kms:CreateGrant` and
`kms:ReEncrypt*`". That condition is now **measured**, not assumed:

```
role AWSReservedSSO_ScholarChainDeploy_f27d3902520885e8
attached managed policies: ReadOnlyAccess   (only)
inline policy:             AwsSSOInlinePolicy
  s3:CreateBucket, s3:PutBucketVersioning, s3:PutEncryptionConfiguration,
  s3:PutBucketPublicAccessBlock, s3:GetBucketLocation, s3:ListBucket,
  s3:GetBucketVersioning, s3:GetEncryptionConfiguration,
  s3:GetBucketPublicAccessBlock, s3:PutBucketTagging, s3:PutBucketOwnershipControls,
  dynamodb:CreateTable, dynamodb:DescribeTable, dynamodb:TagResource,
  dynamodb:DescribeContinuousBackups, dynamodb:UpdateTable,
  sts:GetCallerIdentity
```

There is **no `kms:` action of any kind**. So:

- Passing `kms_key_arn` to the Neptune cluster while deploying as `scholarchain-deploy` would fail at
  cluster creation. The X6 deferral was correct.
- The role is scoped to **exactly the bootstrap root** — an S3 bucket and a DynamoDB table. That is
  consistent with the only apply that has ever happened.

## 4. X9 (new): the deploy role cannot apply the parent root at all

The permission set above contains nothing for EC2, IAM, KMS, Neptune, EMR, ECR, ECS, CloudWatch Logs,
SNS, Budgets, S3 Vectors or OpenSearch. That is defensible least privilege, but it means:

> **The 108-resource parent root cannot be applied by `scholarchain-deploy`.** Every future apply of
> `infra/terraform` needs either a broader role or the full-access principal, and that choice is a
> human decision about blast radius, not an agent's.

This does not weaken Phase 12 (`no apply` is the requirement, and it now has a permissions reason as
well as a policy reason). It must be settled before Phase 14/15, and it is recorded as **X9**.

## 5. X8 partially verified: EMR instance type

```
aws emr list-release-labels --region us-east-2  -> emr-7.14.0 present
aws ec2 describe-instance-types --region us-east-2 --instance-types m7g.xlarge
  -> m7g.xlarge   4 vCPU   16384 MiB
```

`m7g.xlarge` **is available in us-east-2**, which removes the specific failure the review named
("instance availability is subject to the Region"). What is **not** proven here: that EMR accepts it
for release `emr-7.14.0`. The AWS EMR "supported instance types by Region" table could not be read in
this session (the documentation search tool was disabled and the page's region table is truncated), and
there is no EMR API that answers it. X8 therefore moves from *unverified* to *partially verified*, and
the residual check happens at first cluster creation.

## 6. What this record does not claim

- **No apply.** Zero resources were created, changed or destroyed.
- **The 108 is a plan, not a deployment.** Nothing about it has been tested in AWS.
- **The plan used a placeholder `image_tag=3d9297625a1e`**, because no image has been built; it is the
  same placeholder the previous preflight used.
- **X8 is not closed** — EMR's own acceptance of `m7g.xlarge` is still unproven (§5).
- **X6 remains deferred.** It is now deferred for a *verified* reason, not a guessed one.
- **Permission sets are read via `iam:Get*`/`iam:List*` from a read-only role.** The permission-set
  definition was not inspected through `sso-admin` (that call is denied to this role), so the inline
  policy on the role is the authoritative view of what the role can do — which is what matters.

## 7. Second re-check, after D10/E4 and X7 (later the same day)

The human then commissioned D10, resolved X7 and X6, and asked for the X8 lookup. Those changes moved
the plan again, so it was re-run with the same read-only profile and the same `-var` set:

```
exit 0 — Plan: 122 to add, 0 to change, 0 to destroy.
terraform fmt -check -recursive -> 0
terraform validate            -> Success
```

**122 is observed.** The +14 against 108 decomposes exactly, which is the check that matters more than
the total:

| Delta | Count | What |
|---|---|---|
| Added | +11 | proxy IAM role, role-policy attachment, instance profile, internet gateway, public subnet, public route table, default route, route-table association, proxy security group, proxy egress rule, proxy instance |
| Added | +4 | rules pointing runner and S3 Vectors writer at the proxy group (2 egress, 2 ingress) |
| Removed | −3 | the former `0.0.0.0/0` egress rules (runner, S3 Vectors writer, EMR) |
| Added | +2 | EMR egress to the proxy group, and the matching ingress rule on that group |
| **Net** | **+14** | 108 → **122** |

### 7.1 Plan caught two defects that `validate` could not

Both are recorded because they repeat a lesson already in this file — `validate` is not evidence that a
configuration resolves:

1. **`Invalid count argument`.** `count = var.egress_proxy_security_group_id == null ? 0 : 1` in
   `modules/emr` cannot be evaluated at plan time, because the id is a resource attribute that is not
   known until apply. Fixed by driving the count from a boolean (`egress_proxy_enabled`) and passing the
   id as an argument, where an unknown value is fine.
2. **`Call to unknown function: cidrcontains`.** This Terraform build is v1.17.2 and does **not** provide
   `cidrcontains`, so the subnet-overlap guard was rewritten to compare `cidrhost(cidr, 0)` network
   addresses. That catches duplicate and same-start prefixes but **not** a partially overlapping pair of
   different-length prefixes; the limitation is stated in the code rather than hidden.

### 7.2 X8 answered from the EMR price list

The design's own advice — if a price query returns nothing, do not conclude the price is absent — was
applied in reverse here: presence in the catalogue is evidence of support.

```
AWS Pricing API, service ElasticMapReduce, location "US East (Ohio)" (= us-east-2),
  instanceType m7g.xlarge           -> 1 product
  usagetype                          USE2-BoxUsage:m7g.xlarge
  pricePerUnit                       $0.0408 / instance-hour   (EMR service charge)
AWS Pricing API, service AmazonEC2, same instance and Region
  pricePerUnit                       $0.1632 / instance-hour   (compute)
aws emr list-release-labels --region us-east-2 -> emr-7.14.0 present
aws ec2 describe-instance-types --region us-east-2 --instance-types m7g.xlarge
                                     -> m7g.xlarge, 4 vCPU, 16384 MiB
```

So: **$0.2040 per instance-hour all-in**, and the instance type is sold by EMR in the required Region.
X8 is closed for support. Note this is an *instance-hour* figure, not a window cost — a 3-instance
cluster is $0.612/hour, and D9's lifetime decision is what bounds the total.

### 7.3 What §7 does not claim

- **No apply.** 122 resources remain a plan.
- **The proxy is not validated.** T1–T7 are runtime tests (design §7) and remain unrun.
- **The EMR steps are not runnable yet.** Their jar URIs are placeholders pending the build output.
- **The step count is a prediction of EMR's behaviour**, not an observation: that a cluster with two
  steps and `keep_job_flow_alive_when_no_steps = false` terminates after the second step is documented
  EMR semantics, but it has not been observed here.

## 8. Plan under the DEPLOY identity (X9 closed)

After the human applied the expanded permission set and re-authenticated the deploy profile, the same
plan was run under `scholarchain-deploy` rather than the read-only profile:

```
AWS_PROFILE=scholarchain-deploy aws sts get-caller-identity
  -> arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainDeploy_f27d3902520885e8/...

exit 0 — Plan: 122 to add, 0 to change, 0 to destroy.
```

This closes X9: the deployment identity can read and plan the entire root, which it could not do before
(its permission set covered only the bootstrap shape).

**What this does not prove.** A plan exercises read permissions. Creating 122 resources needs the write
permissions, and no agent can run the apply that would prove them. The simulation in
`deploy-role-expansion-proposal.md` §8 is the closest available evidence and is explicitly weaker than a
real call.

**A stale-credentials note.** Before the human re-authenticated, an earlier run of this same command
failed with `No valid credential sources found` and `the SSO session has expired or is invalid`, while
still printing a resolved outputs block. That output block was a partial evaluation with **no resource
plan**, and it would be easy to mistake for a successful plan. A plan that prints outputs but no
`Plan:` line has not succeeded.
