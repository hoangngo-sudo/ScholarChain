# Phase 12 — security scan evidence

**Status:** scan performed; findings triaged as accepted deviations; **no remediation applied**.
**Date:** 2026-11-19
**Owner of the artifact scanned:** `infra-engineer` (`infra/terraform/**`)
**Closes:** `docs/agents.md:298` Phase 12 DoD item "security scan", and the open question in this work
order §5 ("the security-scan tool selection ('selected by the team')").

## 1. Why this file exists

The Phase 12 definition of done reads:

> `| 12 | AWS infrastructure in Terraform | infra-engineer | fmt, validate, plan, security scan; no apply |`

`fmt`, `validate` and `plan` were already evidenced (see §2.3 and §5 of the work order). The
**security scan had never been run**, and no scanner was installed on the host. This file records the
scan that closes that gap, the exact command, and the triage of every finding it produced.

A scan whose findings are not triaged is not evidence of anything, so the triage table in §4 is the
substantive part of this record.

## 2. Tool selection

| Candidate | Outcome |
|---|---|
| `tflint` | not installed; not privileged-installable in this environment |
| `checkov` | not installed; `pip`/`pipx` unavailable (`python3 -m pip` → *No module named pip*) |
| `terrascan` | not installed |
| `tfsec` | installed **by container only**; **failed to scan** — see §3 |
| **`trivy config`** | **used** — ran to completion |

No `sudo` was used and nothing was installed on the host. The scanner ran from a container image via
`docker`, which is the only privilege-free path available here.

## 3. `tfsec` was attempted first and failed

```
docker run --rm -v "$PWD:/src" aquasec/tfsec:latest /src/infra/terraform --no-colour
→ Error: scan failed: src/infra/terraform/main.tf:224,1-6:
  Unsupported block type; Blocks of type "check" are not expected here.
```

`tfsec`'s bundled HCL parser predates the Terraform 1.5 `check` block used in `main.tf` for the
`state_bucket_matches_ratified_backend` assertion. **This is a tool limitation, not a defect in the
configuration** — `main.tf:224` is valid and `terraform validate` accepts it. `tfsec` also prints a
deprecation notice directing new work to Trivy, so Trivy was used instead of downgrading the
configuration to suit a retired tool.

## 4. The scan

**Tool:** Trivy `0.76.2`, image `aquasec/trivy:latest`,
digest `sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb`
**Host:** Linux, Docker `29.9.2`
**Checks bundle:** downloaded at run time (234.57 KiB), not pinned — see §6
**Command** (from the repository root):

```bash
docker run --rm -v "$PWD:/src" aquasec/trivy:latest \
  config --severity HIGH,CRITICAL /src/infra/terraform
```

**Coverage:** 12 Terraform config files detected and scanned — the parent root, the `bootstrap` root,
and all 13 module entrypoints.

**Result:** exit `0`, **6 findings: 4 HIGH, 2 CRITICAL**, in 6 of 12 files. The parent root, and the
`dynamodb`, `ecr`, `ecs`, `observability` and `storage` modules, were clean.

Two parser warnings are expected and do not invalidate the scan: variable values were not supplied to
the container (`account_id`, `image_tag`, `owner`, `state_bucket`, `state_lock_table`). Those values
are non-secret identifiers and are not required by any of the six rules that fired.

### 4.1 Fix round, 2026-11-19 (after the first scan)

The first scan above is history, not the current state. Three further runs of the same command
tracked the remediation:

| Run | Change in the tree | Observed result |
|---|---|---|
| 1 | none (first scan) | **6 findings**: AWS-0132, AWS-0095, AWS-0128, AWS-0104 ×3 |
| 2 | `kms_master_key_id = "alias/aws/sns"` on the alert topic, plus `.trivyignore.yaml` | AWS-0095 **gone**; `modules/cost` still reported **1 HIGH, now `AWS-0136` ("Topic encryption does not use a customer managed key")** — a *different, stricter* rule that only appears once encryption is enabled. Trivy has both checks. |
| 3 | `AVD-AWS-0136` added to the triage file | **0 unsuppressed findings**; every other target `0` |
| 4 | `aws_sns_topic_policy` added (see below) | **0 unsuppressed findings**, `modules/cost/main.tf` = 0 |
| 5 | D10 implemented: proxy built, all three `0.0.0.0/0` egress rules replaced by proxy-group rules on 3128 | `modules/network/main.tf` = **0** (the three AVD-AWS-0104 findings are gone because the rules are gone); a new `modules/network/egress_proxy.tf` reports **2** — AVD-AWS-0104 (the proxy's own internet egress) and AVD-AWS-0164 (public IP on the proxy subnet), both required by the approved design |
| 6 | triage file retuned: the three obsolete egress entries **removed**, the two proxy entries added | **0 unsuppressed findings** |

Run 5 is worth reading carefully: the three egress findings were **removed from the configuration**, not
suppressed, and their suppression entries were then deleted. That is the difference between closing a
finding and hiding it, and it is why the triage file shrank rather than grew.

**A second real defect was found while fixing AWS-0095.** The alert topic had no
`aws_sns_topic_policy`. Per the AWS documentation page *Creating an Amazon SNS topic for budget
notifications*, AWS Budgets rejects a topic without a policy granting `budgets.amazonaws.com`
`SNS:Publish` — the error is *"Invalid SNS topic"* — and a CloudWatch alarm action likewise needs
`cloudwatch.amazonaws.com`. So the D3 cost guardrail could fire and reach **nobody**. The module now
authors both grants, the Budgets one with the documented `aws:SourceAccount` and
`aws:SourceArn arn:aws:budgets::<account>:*` conditions. The CloudWatch grant deliberately carries
**no** condition: a wrong condition key fails closed and silently, which is the exact failure being
removed, and the grant is already bounded to a single topic ARN. Phase 14 must prove delivery with a
live alarm before anyone calls this guardrail working.

Rule ids: Trivy's console labels the findings `AWS-xxxx`; the suppression file must use the canonical
`AVD-AWS-xxxx` form. This was verified empirically in run 3 — an entry that does not match silently
suppresses nothing, so the match is not assumed.

**Current state: `terraform fmt -check -recursive` exit 0 and `terraform validate` Success on both
roots after every change in this table.**

## 5. Triage

Every finding below is a **deviated-by-design** control with the rationale already recorded as a
comment at the cited location. None is an unexamined unknown. "Removal condition" is what would let
the finding be closed honestly rather than suppressed.

| # | Rule | Sev | Location | Triage | Rationale | Removal condition |
|---|---|---|---|---|---|---|
| 1 | AWS-0132 — S3 bucket not encrypted with a CMK | HIGH | `bootstrap/main.tf:46-54` | **Accepted** | D2 = **2b″**, ratified: the state bucket uses SSE-S3 (`AES256`). The CMK for the data lake lives in the parent root, and the bootstrap root deliberately holds no dependency on it — encrypting the bucket that stores the state of the key with that key would be circular against a `prevent_destroy` bucket. The bucket is private, versioned, and all four public-access blocks are confirmed `true` on the live bucket. | A CMK owned outside this Terraform, plus a decision to accept the bootstrap ordering constraint. |
| 2 | AWS-0095 — SNS topic not encrypted | HIGH | `modules/cost/main.tf:66-88` | **FIXED at the source** | Encryption at rest is now ON: `kms_master_key_id = "alias/aws/sns"`. The AWS-managed SNS key avoids the three publisher key-policy grants a CMK would need (SNS, CloudWatch, Budgets), one of which being wrong would silently stop the budget guardrail. The stricter companion rule AWS-0136 (not a CMK) now fires instead and is suppressed — see §4.1. | — |
| 3 | AWS-0128 — Neptune cluster not encrypted with a CMK | HIGH | `modules/neptune/main.tf:43-89` | **Accepted** | Documented at `main.tf:57-62`: the same key-policy limitation as #2. `storage_encrypted = true` is set, so data at rest is encrypted with an AWS-managed key; only the CMK upgrade is deferred. | Same as #2, plus `kms_key_arn` wiring in `modules/neptune`. |
| 4 | AWS-0104 — SG egress `0.0.0.0/0:443` | CRITICAL | `modules/emr/main.tf:96-103` | **Accepted — provably inert** | Verified: `grep -rn 'cidr_block *= *"0.0.0.0/0"' modules/` restricting to routes returns **none**. Every private route table (`modules/network/main.tf:80-97`) is created with **no routes at all**, so no path to any destination exists and the rule cannot carry a packet. The rule pre-declares the D10 egress path. | Replace with `referenced_security_group_id` pointing at the D10/E4 proxy group when that proxy is built. |
| 5 | AWS-0104 — SG egress `0.0.0.0/0:443` | CRITICAL | `modules/network/main.tf:273-280` | **Accepted — provably inert** | As #4. Intended for `api.voyageai.com` and `api.deepseek.com` through the unbuilt proxy. | As #4. |
| 6 | AWS-0104 — SG egress `0.0.0.0/0:443` | CRITICAL | `modules/network/main.tf:318-325` | **Accepted — provably inert** | As #4. S3 Vectors has no prefix list and no endpoint route yet. | As #4. |

### 5.1 The CRITICAL findings are structural, not live exposure

This is the point most worth being precise about, because "2 CRITICAL" reads worse than the reality.
A `0.0.0.0/0` **egress** rule is a statement of permission, not of reachability. Reachability comes
from the route table. Because no private route table contains a default route, the permission cannot
be exercised. The rules are nevertheless a **real design smell**: they are written as
"anywhere on 443" and they will become live the moment a NAT or default route is added. When D10 is
implemented, these three rules must be rewritten to reference the proxy security group, and the D10
work order should treat that rewrite as part of its scope rather than an afterthought.
### 5.2 Resolved 2026-11-19 — all three removed, none suppressed

That advice was followed. D10/E4 is now built (`modules/network/egress_proxy.tf`) and X5 rewrote all
three rules to `referenced_security_group_id` against the proxy group on 3128. The three
`AVD-AWS-0104` findings no longer exist, and their triage entries were **deleted** rather than left in
place: an entry that matches nothing suppresses nothing silently, which is the exact failure mode the
triage file is written to avoid.

The one remaining `0.0.0.0/0` egress rule in the configuration is the proxy's own, and it is required
by design §6.3 — filtering happens in Squid's ACLs, not at the network layer. The proxy subnet's
public IP (AVD-AWS-0164) is required for the same reason.

**What has not changed:** none of this proves the proxy filters anything. T1–T7 are runtime tests, no
agent may apply, and the proxy is BUILT, not VALIDATED.
## 6. What this evidence does **not** claim

Revising this section 2026-11-19 after the fix round in §4.1. The earlier text said no suppression was
committed and that re-running would reproduce all six findings; both became false once the fixes
landed, and an evidence file that misdescribes the tree it certifies is worse than no file.

- **The raw scan is not clean.** Six findings were raised on the first pass. "Security scan passed" is
  true only in the qualified form *"no unsuppressed HIGH or CRITICAL findings, with
  `--ignorefile infra/terraform/.trivyignore.yaml`"*. That qualification must travel with the claim.
- **One finding was fixed at the source; five are suppressed.** AWS-0095 is genuinely gone (encryption
  is on). AWS-0136, AWS-0132, AWS-0128 and the three AWS-0104 egress rules are recorded as accepted
  deviations in `infra/terraform/.trivyignore.yaml`, each with a reason and an `expired_at` date.
- **Suppression is now committed**, in `infra/terraform/.trivyignore.yaml` (follow-up X4, closed).
  Running the §4 command *without* `--ignorefile` still reports the accepted findings. That is
  deliberate: the raw count must not be quietly lost.
- **No CI integration.** The scan is manual and on demand; it is not a pipeline step.
- **Checks bundle not pinned.** Trivy fetched its rule bundle at run time, so the rule set is whatever
  `latest` served on 2026-11-19. A re-run on a later date may report different rules — the set gained
  AWS-0136 within this very session. This is the weakest property of this evidence, which is why the
  image digest is recorded above.
- **`tfsec` never produced a result.** It could not parse the tree; it is not a second opinion.
- **Only misconfiguration scanning.** No image scan (no image is built in Phase 12), no SBOM, no
  secret scan, no `sbt`/dependency CVE scan.
- **The topic policy fix is unproven at runtime.** The grants are correct by documentation, not by a
  delivered notification. No message has ever reached a subscriber.

## 7. Recommended follow-ups (not done here)

Status after the 2026-11-19 fix round: items 1 and 2 are **done** (X4 closed; the SNS side of X3 fixed
with the AWS-managed key, and the missing topic policy fixed as a defect in its own right). Item 3 is
tracked as X5, item 4 as an open verification step.

1. ~~Add `infra/terraform/.trivyignore.yaml`~~ — **done** (X4).
2. ~~Fix the SNS finding~~ — **done** for AWS-0095 by using `alias/aws/sns`. AWS-0136 (not a CMK) is
   suppressed and belongs to X6, which adopts the data-lake CMK for the topic only together with the
   three publisher grants so the change is made and verified once.
3. Fold the three egress rewrites into the D10 proxy work order (X5).
4. Add the §4 command to the verification protocol as a repeatable step and pin the checks bundle.
5. Prove budget and alarm delivery end to end with a live notification in Phase 14. Until then the
   guardrail is configured, not working.
