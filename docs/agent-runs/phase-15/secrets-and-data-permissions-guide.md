# Step-by-step: deploy permissions, then the Voyage and DeepSeek keys in Secrets Manager

Written 2026-11-20 for the human operator. Every AWS write below is yours to run; no agent runs them.

## Why things happen in this order

Checked against `phase-12/deploy-role-expansion-proposal.md` §3, the `ScholarChainDeploy` permission
set currently has:

- **no `secretsmanager:` action at all**, so Terraform cannot create the two secrets and you cannot
  store a value;
- **no KMS data-key action** (`kms:GenerateDataKey`/`kms:Decrypt`). Every data bucket and the two new
  secrets are encrypted with the data-lake key
  `arn:aws:kms:us-east-2:183691668206:key/a50ce97d-e89b-47ea-9f5c-c2edea63e553`, so writing an object
  or a secret value needs these actions;
- **`s3:PutObject` only on the Terraform state bucket**, so the Phase 15 upload to the RAG bucket and
  the Neptune CSVs in the graph bucket would be refused.

The key's own policy delegates to IAM (account root, `kms:*`), so **the permission set is the only
thing to change**. CLAUDE.md requires the secrets themselves to be created by Terraform, never in
the console. Only their **values** are entered by hand.

---

## Part 1 — add three statements to `ScholarChainDeploy` (console, about 10 min)

This is the same route used for X9 (`deploy-role-expansion-proposal.md` §5, Path A).

1. Sign in to the AWS console as your **administrator** identity, not `scholarchain-deploy`.
2. Switch the region selector to **us-east-1 (N. Virginia)**. IAM Identity Center lives there, not
   in us-east-2.
3. Open **IAM Identity Center → Permission sets → `ScholarChainDeploy` → Inline policy → Edit**.
4. **Add** these three objects inside the existing `"Statement": [ ... ]` array, separated by commas
   from the existing statements. Do not remove anything already there.

```json
{
  "Sid": "ManageProjectSecretsNoRead",
  "Effect": "Allow",
  "Action": [
    "secretsmanager:CreateSecret",
    "secretsmanager:DescribeSecret",
    "secretsmanager:GetResourcePolicy",
    "secretsmanager:PutSecretValue",
    "secretsmanager:UpdateSecret",
    "secretsmanager:TagResource",
    "secretsmanager:UntagResource",
    "secretsmanager:ListSecretVersionIds"
  ],
  "Resource": "arn:aws:secretsmanager:us-east-2:183691668206:secret:scholarchain-dev/*"
},
{
  "Sid": "UseDataLakeKeyForWrites",
  "Effect": "Allow",
  "Action": ["kms:GenerateDataKey", "kms:Decrypt", "kms:DescribeKey"],
  "Resource": "arn:aws:kms:us-east-2:183691668206:key/a50ce97d-e89b-47ea-9f5c-c2edea63e553"
},
{
  "Sid": "WriteProjectDataObjects",
  "Effect": "Allow",
  "Action": ["s3:PutObject", "s3:GetObject"],
  "Resource": [
    "arn:aws:s3:::scholarchain-dev-rag-183691668206/semantic-context/*",
    "arn:aws:s3:::scholarchain-dev-graph-183691668206/*"
  ]
}
```

These grants are deliberately narrow:

- there is **no `secretsmanager:GetSecretValue`**, so the deploy identity can write a key but never
  read it back;
- there is **no `DeleteSecret`**;
- secrets are limited to the `scholarchain-dev/` names;
- S3 writes are limited to the RAG bucket's `semantic-context/` prefix and the graph bucket.

5. **Save changes.** If the editor reports errors, stop and copy them to the agent; the X9 draft
   needed corrections the same way (§3.2 of that document).
6. **AWS accounts → select `183691668206` → Reprovision.** Without this the role does not change.
7. Back in WSL, clear the old session so the new permissions apply (this is the most common reason a
   permission change seems "not to work"):

```bash
aws sso logout; rm -rf ~/.aws/cli/cache ~/.aws/sso/cache; aws sso login --profile scholarchain-deploy
```

8. Check it took effect. This only reads metadata, and **should fail with ResourceNotFound, not
   AccessDenied**:

```bash
AWS_PROFILE=scholarchain-deploy aws secretsmanager describe-secret --region us-east-2 --secret-id scholarchain-dev/voyage-api-key
```

## Part 2 — create the two (empty) secrets with Terraform

The agent adds `infra/terraform/secrets.tf`, which declares two secrets **with no value**:
`scholarchain-dev/voyage-api-key` and `scholarchain-dev/deepseek-api-key`, encrypted with the data-lake
key. It then runs the gate. You commit, then plan and apply **only those two resources**:

```bash
AWS_PROFILE=scholarchain-readonly terraform -chdir=infra/terraform plan -input=false -no-color -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=9993288' -var 'ecs_desired_count=1' -var "api_token=$SCHOLARCHAIN_API_TOKEN" -target=aws_secretsmanager_secret.voyage_api_key -target=aws_secretsmanager_secret.deepseek_api_key
```

Expect **2 to add, 0 to change, 0 to destroy**. Then run the same command with `apply` and
`AWS_PROFILE=scholarchain-deploy`. `SCHOLARCHAIN_API_TOKEN` must still be exported in that shell;
see the earlier recovery command if it is not.

## Part 3 — store each key's value (you, in your own terminal)

Copy the key from the provider's dashboard (Voyage AI: *API keys*; DeepSeek: *API keys*). Then run
these one at a time. `read -s` hides what you type, and nothing lands in shell history:

```bash
read -s -p "Paste Voyage key, then Enter: " K; echo; AWS_PROFILE=scholarchain-deploy aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/voyage-api-key --secret-string "$K" --query VersionId --output text; unset K
```

```bash
read -s -p "Paste DeepSeek key, then Enter: " K; echo; AWS_PROFILE=scholarchain-deploy aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/deepseek-api-key --secret-string "$K" --query VersionId --output text; unset K
```

Each prints only a version ID. If `read -s` appears to hang (`HANDOFF.md` notes this happened), it is
waiting for your paste and Enter. Press Ctrl+C and use the file form instead, deleting the file
immediately:

```bash
umask 077; nano /tmp/k.txt   # paste the key, save, exit
AWS_PROFILE=scholarchain-deploy aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/voyage-api-key --secret-string file:///tmp/k.txt --query VersionId --output text; shred -u /tmp/k.txt
```

## Part 4 — verify without revealing anything

```bash
AWS_PROFILE=scholarchain-deploy aws secretsmanager describe-secret --region us-east-2 --secret-id scholarchain-dev/voyage-api-key --query '{name:Name,kms:KmsKeyId,versions:VersionIdsToStages}'
```

You should see one version marked `AWSCURRENT`. Repeat for `deepseek-api-key`. Never paste a key, or
any `get-secret-value` output, into a chat or a file in the repository.

## Later (step C, done by the agent): how the running service gets the keys

The ECS task definition gains a `secrets` block. It stores only each secret's **ARN**, never the
value, and ECS injects them at start-up as `SCHOLARCHAIN_VOYAGE_API_KEY` and
`SCHOLARCHAIN_DEEPSEEK_API_KEY`, the names the code reads (`SecretRef.fromEnvironment`). The task
execution role gets `secretsmanager:GetSecretValue` on these two ARNs and `kms:Decrypt` on the
data-lake key. This is the route `phase-12/work-order.md` §4 specifies, and it removes the need for any
key in Terraform state. The existing `api_token` debt can move the same way.

---

## Record — what was done (2026-11-21)

| Step | Evidence |
|---|---|
| Part 1: permission set updated and reprovisioned (human) | `describe-secret` with `scholarchain-deploy` returned `ResourceNotFoundException`, not `AccessDenied`: the new Secrets Manager permission is in effect |
| Part 2: plan (agent; read-only, run with the deploy login because the read-only SSO cache had been cleared) | `-target` the two secrets → `Plan: 2 to add, 0 to change, 0 to destroy`; no `secret_string` in the plan |
| Part 2: apply (human) | Both secrets exist. A first `put-secret-value` attempt failed because the apply had not yet run; no value was stored by that attempt |
| Part 3: values stored (human) | `scholarchain-dev/voyage-api-key` version `6369497a-3da2-455d-aac7-4f3691d1f4bf` `AWSCURRENT`; `scholarchain-dev/deepseek-api-key` version `bc0ec217-fd33-4f5d-bb99-e4cc062c0588` `AWSCURRENT`; both `KmsKeyId` = data-lake CMK |
| Part 4: verification | Metadata only (`describe-secret`). No value was read by any agent; the deploy role holds no `GetSecretValue` |

`infra/terraform/secrets.tf` was applied before being committed. It must be committed so git matches AWS.
