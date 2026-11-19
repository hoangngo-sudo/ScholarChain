# X9 — project-scoped expansion of `scholarchain-deploy`

**Status: PROPOSAL. Not applied, not ratified.**
**Date:** 2026-11-19
**Decision it answers:** X9 — the deploy role currently cannot apply the parent root.
**Instruction followed:** "Prepare a reviewed, project-scoped expansion of `scholarchain-deploy`. Do not
use full-access credentials as the routine shortcut. Keep planning and deployment identities separate."

## 1. Why this is needed

Measured 2026-11-19 (`plan-recheck-2026-11-19.md` §3–§4): `AWSReservedSSO_ScholarChainDeploy` holds
`ReadOnlyAccess` plus one inline policy scoped to the bootstrap shape only — bucket operations, table
operations, `sts:GetCallerIdentity`. It has no KMS, compute, network, messaging, logging or analytics
permission at all. The parent root plans **108 resources** across 12 service families and cannot be
applied with it.

Two identities, two jobs, and they stay separate:

| Identity | Profile | Role | Job |
|---|---|---|---|
| Planning | `scholarchain-readonly` | `ScholarChainPlan` (`ReadOnlyAccess`) | `terraform plan`, cost checks, all verification. **Never** applies. |
| Deployment | `scholarchain-deploy` | `ScholarChainDeploy` | `terraform apply` only, under an explicit human gate. |

Neither becomes `AccountFullAccessRole`. The full-access principal exists and must not become the
routine path — that is the shortcut this proposal exists to avoid.

## 2. What the root actually creates (drives the policy)

Inventory of distinct resource types in `infra/terraform` (13 modules + root):

```
vpc, subnet, route_table, route_table_association, route, internet_gateway, vpc,
vpc_endpoint, security_group (x8), vpc_security_group_ingress_rule, vpc_security_group_egress_rule,
instance, ami(data), ec2_managed_prefix_list(data),
iam_role (x8), iam_role_policy, iam_role_policy_attachment, iam_instance_profile,
s3_bucket + versioning/encryption/public_access_block/ownership_controls/policy/lifecycle,
s3vectors_vector_bucket, s3vectors_vector_bucket_policy, s3vectors_index,
dynamodb_table, kms_key, kms_alias, neptune_cluster, neptune_cluster_instance, neptune_subnet_group,
emr_cluster, ecr_repository, ecs_cluster, ecs_task_definition, ecs_service,
sqs_queue, sqs_queue_redrive_policy, sqs_queue_redrive_allow_policy,
sns_topic, sns_topic_policy, sns_topic_subscription,
cloudwatch_log_group, cloudwatch_metric_alarm, budgets_budget
```

## 3. The proposed policy

Scoping principle: **every statement that can be ARN-scoped is ARN-scoped** to this project's own
resources. Creation actions that AWS does not support at resource level (for example `ec2:CreateVpc`,
`kms:CreateKey`) are necessarily account-wide; that is a property of the API, not laziness, and it is
mitigated by the role being deploy-only, gated, and never used for interactive administration.

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "NetworkAndCompute",
      "Effect": "Allow",
      "Action": [
        "ec2:CreateVpc", "ec2:DeleteVpc", "ec2:DescribeVpcs",
        "ec2:CreateSubnet", "ec2:DeleteSubnet", "ec2:DescribeSubnets", "ec2:ModifySubnetAttribute",
        "ec2:CreateRouteTable", "ec2:DeleteRouteTable", "ec2:DescribeRouteTables",
        "ec2:CreateRoute", "ec2:DeleteRoute",
        "ec2:AssociateRouteTable", "ec2:DisassociateRouteTable",
        "ec2:CreateInternetGateway", "ec2:DeleteInternetGateway",
        "ec2:AttachInternetGateway", "ec2:DetachInternetGateway", "ec2:DescribeInternetGateways",
        "ec2:CreateSecurityGroup", "ec2:DeleteSecurityGroup", "ec2:DescribeSecurityGroups",
        "ec2:AuthorizeSecurityGroupIngress", "ec2:AuthorizeSecurityGroupEgress",
        "ec2:RevokeSecurityGroupIngress", "ec2:RevokeSecurityGroupEgress",
        "ec2:CreateVpcEndpoint", "ec2:DeleteVpcEndpoints", "ec2:DescribeVpcEndpoints",
        "ec2:DescribePrefixLists", "ec2:DescribeAvailabilityZones", "ec2:DescribeInstanceTypes",
        "ec2:TerminateInstances", "ec2:DescribeInstances",
        "ec2:CreateTags", "ec2:DeleteTags", "ec2:DescribeImages"
      ],
      "Resource": "*"
    },
    {
      "Sid": "RunInstancesScopedToThisVpcAndProjectTag",
      "Effect": "Allow",
      "Action": "ec2:RunInstances",
      "Resource": [
        "arn:aws:ec2:us-east-2:183691668206:subnet/*",
        "arn:aws:ec2:us-east-2:183691668206:security-group/*",
        "arn:aws:ec2:us-east-2:183691668206:network-interface/*",
        "arn:aws:ec2:us-east-2:183691668206:volume/*",
        "arn:aws:ec2:us-east-2:183691668206:instance/*",
        "arn:aws:ec2:us-east-2:183691668206:image/*"
      ],
      "Condition": {
        "StringEquals": { "aws:RequestTag/Project": "ScholarChain" }
      }
    },
    {
      "Sid": "IamForProjectRolesOnly",
      "Effect": "Allow",
      "Action": [
        "iam:CreateRole", "iam:DeleteRole", "iam:GetRole", "iam:TagRole", "iam:UntagRole",
        "iam:PutRolePolicy", "iam:DeleteRolePolicy", "iam:GetRolePolicy", "iam:ListRolePolicies",
        "iam:AttachRolePolicy", "iam:DetachRolePolicy", "iam:ListAttachedRolePolicies",
        "iam:CreateInstanceProfile", "iam:DeleteInstanceProfile", "iam:GetInstanceProfile",
        "iam:AddRoleToInstanceProfile", "iam:RemoveRoleFromInstanceProfile", "iam:ListInstanceProfilesForRole"
      ],
      "Resource": [
        "arn:aws:iam::183691668206:role/scholarchain-*",
        "arn:aws:iam::183691668206:role/scholarchain/*",
        "arn:aws:iam::183691668206:instance-profile/scholarchain-*"
      ]
    },
    {
      "Sid": "PassProjectRolesOnlyToTheServicesThatNeedThem",
      "Effect": "Allow",
      "Action": "iam:PassRole",
      "Resource": "arn:aws:iam::183691668206:role/scholarchain-*",
      "Condition": {
        "StringEquals": {
          "iam:PassedToService": [
            "ec2.amazonaws.com",
            "ec2.amazonaws.com.cn",
            "elasticmapreduce.amazonaws.com",
            "ecs-tasks.amazonaws.com",
            "ecs.amazonaws.com"
          ]
        }
      }
    },
    {
      "Sid": "ObjectStorageProjectBuckets",
      "Effect": "Allow",
      "Action": [
        "s3:CreateBucket", "s3:DeleteBucket",
        "s3:PutBucketVersioning", "s3:GetBucketVersioning",
        "s3:PutEncryptionConfiguration", "s3:GetEncryptionConfiguration",
        "s3:PutBucketPublicAccessBlock", "s3:GetBucketPublicAccessBlock",
        "s3:PutBucketOwnershipControls", "s3:GetBucketOwnershipControls",
        "s3:PutBucketTagging", "s3:GetBucketTagging",
        "s3:PutBucketPolicy", "s3:GetBucketPolicy", "s3:DeleteBucketPolicy",
        "s3:PutLifecycleConfiguration", "s3:GetLifecycleConfiguration",
        "s3:GetBucketLocation", "s3:ListBucket"
      ],
      "Resource": [
        "arn:aws:s3:::scholarchain-dev-raw-183691668206",
        "arn:aws:s3:::scholarchain-dev-curated-183691668206",
        "arn:aws:s3:::scholarchain-dev-graph-183691668206",
        "arn:aws:s3:::scholarchain-dev-rag-183691668206"
      ]
    },
    {
      "Sid": "KeyManagement",
      "Effect": "Allow",
      "Action": [
        "kms:CreateKey", "kms:CreateAlias", "kms:DeleteAlias", "kms:ListAliases",
        "kms:DescribeKey", "kms:GetKeyPolicy", "kms:PutKeyPolicy",
        "kms:EnableKeyRotation", "kms:GetKeyRotationStatus",
        "kms:TagResource", "kms:UntagResource", "kms:ListResourceTags",
        "kms:ScheduleKeyDeletion", "kms:EnableKey", "kms:DisableKey"
      ],
      "Resource": "*"
    },
    {
      "Sid": "TablesQueuesTopicsAndLogsForThisProject",
      "Effect": "Allow",
      "Action": [
        "dynamodb:CreateTable", "dynamodb:DeleteTable", "dynamodb:DescribeTable",
        "dynamodb:UpdateTable", "dynamodb:UpdateTimeToLive", "dynamodb:DescribeTimeToLive",
        "dynamodb:DescribeContinuousBackups", "dynamodb:TagResource", "dynamodb:UntagResource",
        "dynamodb:ListTagsOfResource",
        "sqs:CreateQueue", "sqs:DeleteQueue", "sqs:GetQueueAttributes", "sqs:SetQueueAttributes",
        "sqs:GetQueueUrl", "sqs:TagQueue", "sqs:UntagQueue", "sqs:ListQueueTags",
        "sns:CreateTopic", "sns:DeleteTopic", "sns:GetTopicAttributes", "sns:SetTopicAttributes",
        "sns:Subscribe", "sns:Unsubscribe", "sns:ListSubscriptionsByTopic",
        "sns:GetSubscriptionAttributes", "sns:TagResource", "sns:UntagResource",
        "logs:CreateLogGroup", "logs:DeleteLogGroup", "logs:DescribeLogGroups",
        "logs:PutRetentionPolicy", "logs:DeleteRetentionPolicy",
        "logs:TagResource", "logs:UntagResource", "logs:ListTagsForResource",
        "cloudwatch:PutMetricAlarm", "cloudwatch:DeleteAlarms", "cloudwatch:DescribeAlarms",
        "cloudwatch:TagResource", "cloudwatch:ListTagsForResource"
      ],
      "Resource": [
        "arn:aws:dynamodb:us-east-2:183691668206:table/scholarchain-dev-*",
        "arn:aws:sqs:us-east-2:183691668206:scholarchain-dev-*",
        "arn:aws:sns:us-east-2:183691668206:scholarchain-dev-*",
        "arn:aws:logs:us-east-2:183691668206:log-group:/scholarchain/dev/*",
        "arn:aws:cloudwatch:us-east-2:183691668206:alarm:scholarchain-dev-*"
      ]
    },
    {
      "Sid": "AnalyticsAndContainersForThisProject",
      "Effect": "Allow",
      "Action": [
        "rds:CreateDBCluster", "rds:DeleteDBCluster", "rds:DescribeDBClusters",
        "rds:ModifyDBCluster", "rds:AddTagsToResource", "rds:ListTagsForResource",
        "rds:CreateDBInstance", "rds:DeleteDBInstance", "rds:DescribeDBInstances",
        "rds:CreateDBSubnetGroup", "rds:DeleteDBSubnetGroup", "rds:DescribeDBSubnetGroups",
        "elasticmapreduce:RunJobFlow", "elasticmapreduce:TerminateJobFlows",
        "elasticmapreduce:DescribeCluster", "elasticmapreduce:ListClusters",
        "elasticmapreduce:AddTags",
        "ecr:CreateRepository", "ecr:DeleteRepository", "ecr:DescribeRepositories",
        "ecr:PutImageScanningConfiguration", "ecr:PutImageTagMutability",
        "ecr:PutLifecyclePolicy", "ecr:GetLifecyclePolicy", "ecr:TagResource", "ecr:ListTagsForResource",
        "ecs:CreateCluster", "ecs:DeleteCluster", "ecs:DescribeClusters",
        "ecs:RegisterTaskDefinition", "ecs:DeregisterTaskDefinition", "ecs:DescribeTaskDefinition",
        "ecs:CreateService", "ecs:UpdateService", "ecs:DeleteService", "ecs:DescribeServices",
        "ecs:TagResource", "ecs:ListTagsForResource",
        "s3vectors:CreateVectorBucket", "s3vectors:DeleteVectorBucket",
        "s3vectors:GetVectorBucket", "s3vectors:ListVectorBuckets",
        "s3vectors:CreateIndex", "s3vectors:DeleteIndex", "s3vectors:GetIndex", "s3vectors:ListIndexes",
        "s3vectors:PutVectorBucketPolicy", "s3vectors:GetVectorBucketPolicy",
        "s3vectors:DeleteVectorBucketPolicy", "s3vectors:TagResource", "s3vectors:ListTagsForResource"
      ],
      "Resource": "*"
    },
    {
      "Sid": "BudgetForThisProject",
      "Effect": "Allow",
      "Action": [
        "budgets:ModifyBudget", "budgets:ViewBudget",
        "budgets:TagResource", "budgets:UntagResource", "budgets:ListTagsForResource"
      ],
      "Resource": "arn:aws:budgets::183691668206:budget/scholarchain-dev-monthly"
    },
    {
      "Sid": "Identity",
      "Effect": "Allow",
      "Action": "sts:GetCallerIdentity",
      "Resource": "*"
    },
    {
      "Sid": "BootstrapStateResourcesNoDelete",
      "Effect": "Allow",
      "Action": [
        "s3:CreateBucket",
        "s3:PutBucketVersioning", "s3:GetBucketVersioning",
        "s3:PutEncryptionConfiguration", "s3:GetEncryptionConfiguration",
        "s3:PutBucketPublicAccessBlock", "s3:GetBucketPublicAccessBlock",
        "s3:PutBucketTagging", "s3:GetBucketTagging",
        "s3:GetBucketLocation", "s3:ListBucket",
        "dynamodb:CreateTable", "dynamodb:DescribeTable",
        "dynamodb:UpdateTable", "dynamodb:TagResource"
      ],
      "Resource": [
        "arn:aws:s3:::scholarchain-tfstate-183691668206",
        "arn:aws:dynamodb:us-east-2:183691668206:table/scholarchain-tfstate-lock"
      ]
    }
  ]
}
```

### 3.1 Why the bootstrap state resources needed their own statement

This is a correction to the first draft of this proposal, found before anyone applied it. The draft
scoped storage to the four `scholarchain-dev-*` data buckets and tables, which **excluded the Terraform
state bucket and lock table**. Replacing the existing inline policy with that draft would have silently
removed the permissions the bootstrap root already relies on, so the next bootstrap change would fail.

They are a *separate* statement rather than being added to the existing ones because the deploy role must
be able to **create and update** them but must **not** be able to delete them — the state bucket and lock
table are protected by `prevent_destroy`, and a policy that also granted deletion would undercut that.
Live names, verified 2026-11-19 with the read-only identity:

```
scholarchain-tfstate-183691668206     (state bucket)
scholarchain-tfstate-lock             (lock table, DynamoDB, us-east-2)
```

### 3.2 Correction 2 — four invalid service prefixes, found by the console

The first draft failed validation in the IAM Identity Center policy editor with 25 errors. They were
**real**, not a console quirk. Terraform's `validate` and `plan` cannot catch any of them: a wrong IAM
action name is invisible to Terraform and surfaces only when the policy is attached or a call is made.

| What I wrote | What is correct | Why |
|---|---|---|
| `ec2:DeleteVpcEndpoint` | `ec2:DeleteVpcEndpoints` | EC2 is inconsistent: `CreateVpcEndpoint` is singular but the delete and describe actions are plural. |
| `neptune:CreateDBCluster` and the other 11 control-plane actions | `rds:CreateDBCluster`, … | Neptune's **control plane is the RDS API**. There is no `neptune:` prefix. Verified: the service reference redirects `list_amazonneptune` to `list_neptunedata`, and that page declares *"Amazon Neptune (service prefix: `neptune-db`)"* — the data plane only. Cluster and subnet-group management are `rds:` actions. |
| `emr:RunJobFlow`, `emr:*` | `elasticmapreduce:RunJobFlow`, … | The EMR service prefix is `elasticmapreduce`, not `emr`. |
| `budgets:CreateBudget`, `budgets:DeleteBudget`, `budgets:DescribeBudget(s)` | `budgets:ModifyBudget`, `budgets:ViewBudget` | Budgets has **no** create/delete/describe actions of its own. The service reference maps the API operations onto them: `CreateBudget`, `DeleteBudget`, `UpdateBudget` and the notification/subscriber calls are all authorized by `ModifyBudget`; `DescribeBudget`/`DescribeBudgets` by `ViewBudget`. |

Verified against the programmatic service reference on the same date:
`servicereference.us-east-1.amazonaws.com/v1/budgets/budgets.json` and `…/v1/s3vectors/s3vectors.json`.
The `s3vectors:` prefix and every action used here were **checked and are valid** — no change needed.

`elasticmapreduce:ListReleaseLabels` was dropped rather than kept: Terraform does not call it (it was used
manually to confirm the release exists), and an unused action is a permission granted for nothing.

### 3.3 Correction 3 — `ec2:RunInstances` was granted twice, which defeated its own condition

Found on 2026-11-19 while verifying the applied policy, not by reading it. `ec2:RunInstances` appeared in
two statements:

- `NetworkAndCompute`, with `Resource: "*"` and no condition;
- `RunInstancesScopedToThisVpcAndProjectTag`, scoped to this VPC's resource ARNs with
  `aws:RequestTag/Project = ScholarChain`.

IAM is additive, so the unscoped grant won and the tag condition on the second statement **never had any
effect**. The policy looked layered and was in fact flat: instance launches anywhere in the account were
permitted. `ec2:RunInstances` is now removed from `NetworkAndCompute` and granted only by the scoped
statement, so the condition is real.

This is a general trap worth remembering: a permissive statement anywhere silently nullifies a tighter
statement for the same action in the same policy. Two statements for one action should be read as "the
union of them", never as "the stricter one applies".

**Consequence for the applied policy:** the version applied on 2026-11-19 still contains the duplicate. It
is not dangerous enough to require an immediate reprovision (an apply needs `iam:PassRole` and the SCP
still constrains the Region), but the next reprovision should use the corrected JSON.

## 4. Deliberate omissions (each is a real decision)

| Omitted | Why |
|---|---|
| `s3:PutObject` / `s3:DeleteObject` | Terraform does not write bucket objects for this stack. The EMR step jars are build artifacts published by CI, not by the deploy role. If that changes, it needs its own statement and its own review. |
| `iam:CreatePolicy` / `iam:CreatePolicyVersion` | The stack uses inline role policies and AWS-managed attachments. Allowing customer-managed policy creation would let the deploy role rewrite its own permissions. |
| `organizations:*`, `sso:*`, `iam:*` outside `scholarchain-*` | Nothing in the root manages accounts, permission sets or foreign roles. |
| `ec2:*` on foreign VPCs | Only creation is account-wide; destructive network actions stay account-wide but the role is gated and never used interactively. Tightening further needs `aws:RequestTag` conditions that EC2 does not support on all of these calls. |
| `ssm:StartSession` | Operator access to the proxy is a debugging action, not a deployment action. Grant it to a human-scoped role, not the deploy role. |
| `logs:*` outside `/scholarchain/dev/` | Log group ARNs are prefix-scoped. |

## 5. How to apply it (for the human)

Neither agent role can do this: `ScholarChainPlan` and `ScholarChainDeploy` are both denied `sso-admin`
(observed: `AccessDeniedException` on `sso:ListPermissionSets`). It needs an administrative identity —
in this environment the `default` profile (`AccountFullAccessRole`), whose **console session has
expired**, so the first step is `aws login`.

The role `AWSReservedSSO_ScholarChainDeploy_*` is **generated** from the permission set named
`ScholarChainDeploy`. Do not edit the role: it is overwritten on the next provisioning. Edit the
permission set.

### Path A — console (recommended, because the diff is reviewable)

1. `aws login` (or sign in as an administrator) and open **IAM Identity Center** in **us-east-1** —
   the identity store region, not the workload region.
2. **Permission sets → `ScholarChainDeploy` → Inline policy → Edit**.
3. Replace the body with the JSON from §3 (it is a superset of the current bootstrap-only policy, plus
   the `BootstrapStateResourcesNoDelete` statement that keeps bootstrap working).
4. **Save**, then **AWS accounts → select `183691668206` → Reprovision permission set** so the change
   reaches role sessions.
5. Sign out and back in so a **new** role session picks up the new policy. An existing session keeps
   its old permissions until it expires — this is the most common reason a permission change "does not
   work".

### Path B — CLI (`sso-admin`, run as the administrator identity)

```bash
REGION=us-east-1                      # identity store region
INSTANCE=arn:aws:sso:::instance/ssoins-722378629ee960f7
ACCOUNT=183691668206

# 1. Find the permission set ARN (name -> arn).
aws sso-admin list-permission-sets --region $REGION --instance-arn $INSTANCE
aws sso-admin describe-permission-set --region $REGION --instance-arn $INSTANCE \
  --permission-set-arn <permission-set-arn>

# 2. See what is there now, before changing anything.
aws sso-admin get-inline-policy-for-permission-set --region $REGION \
  --instance-arn $INSTANCE --permission-set-arn <permission-set-arn>

# 3. Put the new policy (the §3 JSON saved to a file).
aws sso-admin put-inline-policy-for-permission-set --region $REGION \
  --instance-arn $INSTANCE --permission-set-arn <permission-set-arn> \
  --inline-policy file://deploy-policy.json

# 4. Push it to the account, then re-authenticate.
aws sso-admin provision-permission-set --region $REGION \
  --instance-arn $INSTANCE --permission-set-arn <permission-set-arn> \
  --target-id $ACCOUNT --target-type AWS_ACCOUNT
```

### Path C — smallest safe increment (if a full replacement feels too large)

Keep the existing bootstrap inline policy untouched and **attach a second** customer-managed policy
containing everything except `BootstrapStateResourcesNoDelete`. Two policies are additive, so nothing is
taken away by accident, and the blast radius of a mistake is a missing permission rather than a broken
bootstrap. This is the lowest-risk first attempt, at the cost of two places to read.

### Verify before trusting it

```bash
# Does the session see the new policy at all?
AWS_PROFILE=scholarchain-deploy aws sts get-caller-identity

# Cheap probes: one that should pass, and one destructive action that must be refused.
AWS_PROFILE=scholarchain-deploy aws ec2 describe-vpcs --region us-east-2 --max-items 1
AWS_PROFILE=scholarchain-deploy aws s3api delete-bucket --bucket scholarchain-tfstate-183691668206 2>&1 | head -2
```

The second command **must** be denied. If it succeeds, the policy is wrong and the state bucket is one
typo away from deletion — stop and fix the policy rather than continuing. (It is also protected by
`prevent_destroy` and versioning, which is defence in depth, not a substitute.)

Then, and only then, a plan under the deploy identity:

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform plan -input=false -no-color \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=3d9297625a1e'
```

A clean plan does not prove apply works. The first apply is the proof, and it stays behind the human gate.

## 6. What still needs a human

1. **Applying it.** The permission set is changed through IAM Identity Center, which the read-only role
   cannot touch (`sso:ListPermissionSets` is denied — observed). An admin must apply this via the SSO
   console or `sso-admin`.
2. **Ratifying the resource scopes.** The bucket, table, queue and log-group prefixes in §3 assume
   environment `dev`. A `staging`/`prod` apply needs the matching statements, or the scopes widened to
   `scholarchain-*` with a recorded reason.
3. **Deciding the KMS question** in practice: the `KeyManagement` statement gives the *deploy* role
   enough to create and administer the key. It does **not** by itself decide X6, which is about whether
   Neptune should use the CMK at all.
4. **Re-running the plan with the deploy identity** after the change, to confirm the 108 resources are
   all covered. A plan that succeeds does not prove apply works; the first apply is the proof, and it
   stays behind the human gate.

## 7. Not claimed

- This policy has **not** been applied or tested.
- It has **not** been validated against the 108-resource plan call-by-call; it is derived from the
  resource-type inventory, and a first apply may surface an action gap. That is expected and is why it
  is a proposal rather than a claim of completeness.
- It is **not** minimal in the formal least-privilege sense: `ec2` creation actions and several
  `Describe*` calls are necessarily account-wide.
- It does **not** grant deployment approval. `terraform apply` remains a human-gated action.

## 8. Verification of the applied policy (2026-11-19)

The human applied the policy. It was then verified without executing anything, using
`iam:simulate-principal-policy` against the role ARN — no resource was created, changed or deleted.

**The inline policy is live on the role.** All eleven Sids are present:
`NetworkAndCompute`, `RunInstancesScopedToThisVpcAndProjectTag`, `IamForProjectRolesOnly`,
`PassProjectRolesOnlyToTheServicesThatNeedThem`, `ObjectStorageProjectBuckets`, `KeyManagement`,
`TablesQueuesTopicsAndLogsForThisProject`, `AnalyticsAndContainersForThisProject`,
`BudgetForThisProject`, `Identity`, `BootstrapStateResourcesNoDelete`.

### 8.1 A false alarm worth recording

The first simulation reported `explicitDeny` with `AllowedByOrganizations: False` for
`ec2:CreateVpc` and `elasticmapreduce:RunJobFlow`, which looked like the organization SCP blocking the
whole deployment. It was **not**. The region-restriction SCP denies when `aws:RequestedRegion` is
absent, and a simulation carries no region unless told to. Re-running with
`--context-entries ContextKeyName=aws:RequestedRegion,...,ContextKeyValues=us-east-2` returned
`allowed` / `AllowedByOrganizations: True` for the same actions.

The lesson: **a simulation without a region context is not evidence of an SCP denial**, and an apply
always carries a Region — so the `explicitDeny` had no bearing on real behaviour.

### 8.2 Results (all with `aws:RequestedRegion = us-east-2`)

| Group | Actions simulated | Result |
|---|---|---|
| Network | CreateVpc, CreateSubnet, CreateRouteTable, CreateRoute, AssociateRouteTable, CreateInternetGateway, AttachInternetGateway, CreateSecurityGroup, Authorize…Ingress, Authorize…Egress, CreateVpcEndpoint | **all allowed** |
| Compute | RunInstances, TerminateInstances | allowed |
| IAM | CreateRole, PutRolePolicy (role ARN), CreateInstanceProfile (instance-profile ARN), PassRole (`iam:PassedToService = elasticmapreduce.amazonaws.com`) | allowed |
| Keys | CreateKey | allowed |
| Graph and analytics | `rds:CreateDBCluster`, `rds:CreateDBInstance`, `rds:CreateDBSubnetGroup`, `elasticmapreduce:RunJobFlow` | allowed |
| Containers and vectors | `ecr:CreateRepository`, `ecs:RegisterTaskDefinition`, `s3vectors:CreateVectorBucket`, `s3vectors:CreateIndex` | allowed |
| Resource-scoped storage and messaging | `s3:CreateBucket` (data bucket), `dynamodb:CreateTable`, `sns:CreateTopic`, `sqs:CreateQueue`, `logs:CreateLogGroup`, `budgets:ModifyBudget` | allowed |

Note that three actions only evaluated correctly once a **matching resource ARN** was supplied — the IAM
and storage statements are resource-scoped by design, so a simulation without an ARN returns
`implicitDeny` and tells you nothing. Reading those results as failures would have been wrong.

### 8.3 The protection that matters

| Simulated action | Target | Expected | Observed |
|---|---|---|---|
| `s3:DeleteBucket` | `scholarchain-tfstate-183691668206` | deny | **implicitDeny** |
| `dynamodb:DeleteTable` | `scholarchain-tfstate-lock` | deny | **implicitDeny** |
| `s3:DeleteBucket` | `scholarchain-dev-raw-183691668206` | allow | **allowed** |

The state bucket and lock table cannot be deleted by the deploy identity, while data buckets remain
destroyable so `cleanup.sh` can honour D3 teardown. That is the intended asymmetry.

### 8.4 What this verification does not prove

- **Simulation is not a call.** It evaluates policies; it does not prove the service accepts the
  request, that quotas allow it, or that resource-level conditions resolve the same way at runtime.
- **It was not run from the deploy session.** It evaluated the role ARN, so it does not prove a
  re-authenticated deploy session picks the permissions up. That is proven by the first real call.
- **The duplicate `ec2:RunInstances` grant is still present in the applied version** (§3.3).
- **A first apply will likely surface an action gap.** The policy was derived from a resource-type
  inventory, not from a call trace.
