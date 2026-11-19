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
        "ec2:CreateVpcEndpoint", "ec2:DeleteVpcEndpoint", "ec2:DescribeVpcEndpoints",
        "ec2:DescribePrefixLists", "ec2:DescribeAvailabilityZones", "ec2:DescribeInstanceTypes",
        "ec2:RunInstances", "ec2:TerminateInstances", "ec2:DescribeInstances",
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
        "neptune:CreateDBCluster", "neptune:DeleteDBCluster", "neptune:DescribeDBClusters",
        "neptune:ModifyDBCluster", "neptune:AddTagsToResource", "neptune:ListTagsForResource",
        "neptune:CreateDBInstance", "neptune:DeleteDBInstance", "neptune:DescribeDBInstances",
        "neptune:CreateDBSubnetGroup", "neptune:DeleteDBSubnetGroup", "neptune:DescribeDBSubnetGroups",
        "emr:RunJobFlow", "emr:TerminateJobFlows", "emr:DescribeCluster", "emr:ListClusters",
        "emr:AddTags", "emr:ListReleaseLabels",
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
        "budgets:CreateBudget", "budgets:ModifyBudget", "budgets:DeleteBudget",
        "budgets:DescribeBudget", "budgets:DescribeBudgets",
        "budgets:ViewBudget", "budgets:TagResource"
      ],
      "Resource": "arn:aws:budgets::183691668206:budget/scholarchain-dev-monthly"
    },
    {
      "Sid": "Identity",
      "Effect": "Allow",
      "Action": "sts:GetCallerIdentity",
      "Resource": "*"
    }
  ]
}
```

## 4. Deliberate omissions (each is a real decision)

| Omitted | Why |
|---|---|
| `s3:PutObject` / `s3:DeleteObject` | Terraform does not write bucket objects for this stack. The EMR step jars are build artifacts published by CI, not by the deploy role. If that changes, it needs its own statement and its own review. |
| `iam:CreatePolicy` / `iam:CreatePolicyVersion` | The stack uses inline role policies and AWS-managed attachments. Allowing customer-managed policy creation would let the deploy role rewrite its own permissions. |
| `organizations:*`, `sso:*`, `iam:*` outside `scholarchain-*` | Nothing in the root manages accounts, permission sets or foreign roles. |
| `ec2:*` on foreign VPCs | Only creation is account-wide; destructive network actions stay account-wide but the role is gated and never used interactively. Tightening further needs `aws:RequestTag` conditions that EC2 does not support on all of these calls. |
| `ssm:StartSession` | Operator access to the proxy is a debugging action, not a deployment action. Grant it to a human-scoped role, not the deploy role. |
| `logs:*` outside `/scholarchain/dev/` | Log group ARNs are prefix-scoped. |

## 5. What still needs a human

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

## 6. Not claimed

- This policy has **not** been applied or tested.
- It has **not** been validated against the 108-resource plan call-by-call; it is derived from the
  resource-type inventory, and a first apply may surface an action gap. That is expected and is why it
  is a proposal rather than a claim of completeness.
- It is **not** minimal in the formal least-privilege sense: `ec2` creation actions and several
  `Describe*` calls are necessarily account-wide.
- It does **not** grant deployment approval. `terraform apply` remains a human-gated action.
