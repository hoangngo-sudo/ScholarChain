# Phase 12 decision proposal — D2 to D6

> **STATUS: PROPOSED — NOT RATIFIED.**
> Assembled by the orchestrator, 2026-11-16. **No row in this document is DECIDED.**
> D2-D6 are human decisions (cost, state, capacity, encryption). The authority matrix reserves them
> to the human architect; an agent must not set them. This document exists so the human can ratify,
> amend or reject each one with the trade-offs in front of them, instead of the agent inventing a
> value and calling it a decision.
>
> Nothing here creates, changes or destroys an AWS resource. No `terraform plan` or `apply` was run.

## 0. The budget envelope that governs everything below

The approved ceiling is **`$25` total**, covering **AWS + Voyage AI + DeepSeek together**
(`phase-12-handoff.md` §9). Two consequences drive the recommendations:

1. **Any always-on compute is disqualifying.** A single continuously running Neptune instance is
   plausibly ~50 USD/month on its own — roughly double the entire ceiling. Approximate figures in
   this document are marked **VERIFY** and must be confirmed against current pricing before
   ratification; the qualitative conclusion does not depend on the exact number.
2. **A NAT gateway is also disqualifying.** AWS NAT gateways are charged hourly plus per GB, which
   over a month is comparable to the whole ceiling for a course-length project.

## 1. Cost model against the ceiling (approximate — VERIFY)

| Component | Option | Rough monthly cost | Fits `$25`? |
|---|---|---|---|
| Neptune | `db.t4g.medium`, always on | ~$50+ | **No** |
| Neptune | `db.t4g.medium`, 2-hour test window | < $1 | Yes |
| NAT gateway | one, always on | ~$30+ plus data | **No** |
| NAT instance | `t4g.nano` | ~$3-4 | Yes, with ops overhead |
| Public subnet + IGW, no inbound | — | $0 | Yes |
| S3 (four buckets, tiny objects) | — | < $1 | Yes |
| DynamoDB on-demand, six tables, idle | — | ~$0 | Yes |
| S3 Vectors, 10k vectors at 1024 dims | — | small | Yes |
| KMS customer-managed key | 1 key | ~$1 | Yes |
| KMS `alias/aws/s3` | — | $0 | Yes |
| Terraform state + lock table | — | ~$0 | Yes |
| Voyage embeddings (10k vectors, one-off) | — | small | Yes |
| DeepSeek synthesis | bounded queries | small | Yes |

## 2. D2 — Terraform remote state backend

**Question.** Remote state (S3 + DynamoDB lock) now, or local state for authoring?

**Options.**

| # | Option | Cost | Risk |
|---|---|---|---|
| 2a | Local state until the first shared plan; migrate later | $0 | State loss / no locking; a second planner can clobber state |
| 2b | S3 bucket + DynamoDB lock table, created **once by the human** with admin credentials | ~$0 | Needs one human-run, write-capable command — outside every agent's authority |
| 2c | Terraform Cloud / HCP free tier | $0 | External account and data residency; not in the approved stack |

**Recommendation: 2b, bootstrapped by you, then `plan` runs with the read-only profile.**
The authoring root already carries a commented backend example and local state, so nothing is
blocked today; the migration is a one-time `terraform init -migrate-state` once the bucket exists.

**Why it cannot be done by an agent:** creating the bucket and table is a write operation. The
`ScholarChainPlan` role is `ReadOnlyAccess` and would be denied; granting write access to plan-time
credentials would defeat the least-privilege decision in T4.

**Provider pin, same decision:** `hashicorp/aws` is already pinned to exactly **6.73.0** in
`infra/terraform/versions.tf`. Ratifying D2 should ratify that pin at the same time.

## 3. D3 — Budget thresholds and teardown windows

**Question.** What alert thresholds, and how quickly must resources be destroyed?

**Options.** A single account-level Budget at `$10` actual / `$20` forecasted (alerts only, no
automatic action), or a tighter `$5` / `$12` pair, or none.

**Recommendation:** AWS Budget with **actual `$10`** and **forecasted `$20`** alerts, plus
provider-side spend alerts at Voyage and DeepSeek. Add an explicit **teardown window**: any Neptune
cluster or EMR cluster created for a test must be destroyed in the same session, because the two
hourly-billed services are the only things that can exhaust `$25`.

**Human-only:** the numbers. The structure is Terraform's job once the numbers exist
(`budget_thresholds` variable, currently with no default).

### RULING 2026-11-16 (course supervisor) — supersedes part of the above

The supervisor has ruled that **the `$25` limit applies to the actual cost of cloud services and
external APIs used for the project, *including usage covered by AWS credits***. Credits offset what
is paid; they do **not** increase permitted consumption. Usage must be tracked **before credits are
applied**, as well as actual charges, including Voyage and DeepSeek spend.

Consequences for D3 and for every cost assumption in this document:

1. **Budget on gross, not net.** A `$0` balance covered by credits is not evidence of unspent
   budget. The Budget must alert on **pre-credit usage**.
2. **VERIFY the Budget setting.** AWS Budgets can be configured to include or exclude credits,
   refunds and RI/SP discounts. The correct configuration here is the one that **includes
   credit-covered usage**. This must be confirmed against current AWS documentation before
   ratification — do not assume the default does it.
3. **Provider-side tracking is mandatory**, not advisory: Voyage and DeepSeek spend counts against
   the same ceiling and is invisible to AWS Cost Explorer.
4. **D4 and D10 are re-scored on gross cost.** An option that is "free after credits" is not free.

The threshold numbers themselves remain the human's to set; this ruling fixes what they measure.

## 4. D4 — Neptune capacity and lifetime

**Question.** Instance class, and does it run continuously across the milestone?

**Options.**

| # | Option | Cost shape | Consequence |
|---|---|---|---|
| 4a | `db.t4g.medium`, always on | ~$50+/mo | **Exceeds the ceiling alone** |
| 4b | `db.t4g.medium`, created per test window, destroyed after | cents per window | Requires teardown discipline; bulk load must complete inside the window |
| 4c | smallest class that passes T3, chosen by measurement | unknown until measured | The honest answer if 4b cannot sustain the load |

**Recommendation: 4b, with 4c as the fallback if the bounded loader cannot finish in a window.**
`phase-11/aws-readiness-matrix.md` already records "stop between test windows"; this proposal makes
that explicit and ties it to the budget.

**Unverified:** whether `db.t4g.medium` sustains the bounded loader and the bounded graph queries at
the planned data size. That is a measurement, not a preference — it belongs to Phase 14.

## 5. D5 — DynamoDB capacity and point-in-time recovery

**Question.** Capacity mode and PITR scope for the six tables.

**Options.** On-demand versus provisioned with autoscaling; PITR on none, on the two evidence tables,
or on all six.

**Recommendation: on-demand for all six; PITR on `RunLedger` and `ArtifactRegistry` only.**
Rationale: traffic is bounded and spiky with long idle periods, so provisioned capacity would bill
for idle; the two tables named hold durable provenance evidence, while the other four hold caches
and sessions that are reconstructible by design (`DynamoTables.scala`).

**Cost note:** with no data and no traffic, on-demand and PITR are effectively `$0`; this choice is
about not paying for idle capacity, not about a large saving.

## 6. D6 — S3 encryption and lifecycle

**Question.** Encryption mode, and retention numbers per prefix.

**Options.**

| # | Encryption | Cost | Note |
|---|---|---|---|
| 6a | SSE-KMS with the workload CMK (already declared in `modules/kms`) | ~$1/mo per key + negligible request cost | Key policy control; CMK rotation available |
| 6b | SSE-KMS with `alias/aws/s3` | $0 | AWS-managed key; no key policy control, no cross-account grant |
| 6c | SSE-S3 (`AES256`) | $0 | Simplest; no key separation from other S3 data |

**Recommendation: 6a.** The data includes provenance evidence, and a customer-managed key is the
only option that lets a future least-privilege policy name the exact key. `$1/month` is affordable
inside `$25`, and the key is already authored — 6b or 6c would mean deleting it.

**Lifecycle recommendation (human to ratify the numbers):**

| Prefix | Bucket | Current-object expiry | Reason |
|---|---|---|---|
| `graph/` | graph | 30 days | bulk-load input, disposable after a successful load |
| `logs/` | rag | 14 days | operational, not evidence |
| `raw/` | raw | retain | provenance snapshot |
| `curated/` | curated | retain | derived evidence |
| `semantic-context/` | rag | retain | vectors reference this text |
| `reports/` | rag | retain | run manifests are evidence |

Noncurrent versions and incomplete multipart uploads expire in all four buckets.

## 7. Not in D2-D6, but blocking a deployable VPC

**The egress gap.** The security groups allow HTTPS to `api.voyageai.com:443` and
`api.deepseek.com:443`, but slice 1 creates no NAT, no internet gateway and no proxy, so a task in a
private subnet cannot reach either provider.

| # | Option | Cost | Security shape |
|---|---|---|---|
| E1 | NAT gateway | ~$30+/mo | **Exceeds the ceiling** |
| E2 | NAT instance (`t4g.nano`) | ~$3-4/mo | Needs patching and monitoring; an agent-managed box |
| E3 | Public subnet, **no inbound** SG, egress via IGW | $0 | Tasks get public IPs; outbound is unfiltered by domain (SG cannot match DNS names) |
| E4 | Proxy with domain allow-listing on E2/E3 | adds cost | Closest to the handoff's "allow-listed endpoints" wording |

**Recommendation: E2 if the handoff's "controlled egress" wording must be honoured literally, E3 if
cost dominates and the assignment permits it.** This is a security-vs-cost decision for the human,
and the handoff §1 currently asks for the stricter shape. Whichever is chosen becomes a new
decision row (proposed `D10`) and is not resolved here.

## 8. What the human is being asked to do

1. Ratify, amend or reject **D2, D3, D4, D5, D6** — and, if you want, **D10**.
2. For D2, either create the state bucket and lock table yourself, or accept local state as the
   plan-time backend.
3. Ratify the provider pin `hashicorp/aws = 6.73.0`.
4. Confirm every approximate figure marked **VERIFY** against current pricing before the first plan.

Once ratified, the values become the defaults of the eight no-default variables in
`infra/terraform/variables.tf`, and a non-destructive `terraform plan` becomes possible.
