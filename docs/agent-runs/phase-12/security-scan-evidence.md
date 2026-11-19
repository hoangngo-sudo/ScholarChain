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

## 5. Triage

Every finding below is a **deviated-by-design** control with the rationale already recorded as a
comment at the cited location. None is an unexamined unknown. "Removal condition" is what would let
the finding be closed honestly rather than suppressed.

| # | Rule | Sev | Location | Triage | Rationale | Removal condition |
|---|---|---|---|---|---|---|
| 1 | AWS-0132 — S3 bucket not encrypted with a CMK | HIGH | `bootstrap/main.tf:46-54` | **Accepted** | D2 = **2b″**, ratified: the state bucket uses SSE-S3 (`AES256`). The CMK for the data lake lives in the parent root, and the bootstrap root deliberately holds no dependency on it — encrypting the bucket that stores the state of the key with that key would be circular against a `prevent_destroy` bucket. The bucket is private, versioned, and all four public-access blocks are confirmed `true` on the live bucket. | A CMK owned outside this Terraform, plus a decision to accept the bootstrap ordering constraint. |
| 2 | AWS-0095 — SNS topic not encrypted | HIGH | `modules/cost/main.tf:66-76` | **Accepted** | `modules/kms` authors a key policy that delegates only to the account root. Encrypting the topic with the data-lake key needs an SNS service-principal statement this slice does not author. The topic carries budget amounts and CloudWatch alarm names — no secret, no personal data. | A key-policy statement for `sns.amazonaws.com` added in `modules/kms`. This is a **fixable** follow-up, not a permanent exception. |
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

## 6. What this evidence does **not** claim

- **Not a clean scan.** Six findings were raised. Saying "security scan passed" would be false.
- **No remediation applied.** No Terraform was changed as a result of this scan.
- **No suppression committed.** There is no `.trivyignore` in `infra/terraform/`. Re-running the
  command in §4 will reproduce all six findings. Codifying the triage as a checked-in ignore file is
  recommended (§7) but was deliberately not done in this change, because it touches `infra/**` and
  would owe a full `scripts/build/check.sh` gate run.
- **No CI integration.** The scan is manual and on demand; it is not a pipeline step.
- **Checks bundle not pinned.** Trivy fetched its rule bundle at run time, so the rule set is
  whatever `latest` served on 2026-11-19. A re-run on a later date may report different rules. This
  is the weakest property of this evidence and is why the image digest is recorded above.
- **`tfsec` did not scan.** It did not produce a result at all; it is not a second opinion.
- **Only misconfiguration scanning.** No image scan (no image is built in Phase 12), no SBOM, no
  secret scan, no `sbt`/dependency CVE scan.

## 7. Recommended follow-ups (not done here)

1. Add `infra/terraform/.trivyignore.yaml` encoding §5's triage with the rationale and a removal
   condition per entry, so a re-run is triage-clean and a *new* finding is visible. Bundle this with
   the next `infra/**` change so one gate run covers both.
2. Fix #2 and #3 for real by adding an `sns.amazonaws.com` and a `neptune.amazonaws.com` key-policy
   statement in `modules/kms`. That removes two HIGH findings rather than suppressing them.
3. Fold the three egress rewrites into the D10 proxy work order.
4. Add the §4 command to the verification protocol as a repeatable step, and pin the checks bundle.
