# Read-only pre-flight verification — 2026-11-18

**What this is:** evidence captured with the read-only `ScholarChainPlan` SSO session to replace
assumptions that no amount of local work could settle. **No mutating call was made.** No resource
was created, changed or deleted.

- Account: `183691668206`
- Identity: `arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainPlan_180b775a0b807104/mngo12332@gmail.com`
- Captured: **2026-11-18T06:43:58Z** (UTC), with follow-up queries to ~06:50Z
- Price List API called with `--region us-east-1` (global endpoint) and `location = "US East (Ohio)"` (= `us-east-2`)

---

## 1. D10 egress cost model — VERIFY cells now filled

| Line | Verified unit price | Monthly (730 h) |
|---|---|---|
| `t4g.nano` on-demand, `us-east-2` | **$0.0042/h** (`USE2-BoxUsage:t4g.nano`) | **$3.07** |
| Public IPv4, in use | **$0.005/h** (`USE2-PublicIPv4:InUseAddress`) | **$3.65** |
| gp3, 8 GB | **$0.08/GB-mo** (`USE2-EBS:VolumeUsage.gp3`) | **$0.64** |
| **Proxy total, running continuously** | | **≈ $7.36** |

Raw:

```
USE2-BoxUsage:t4g.nano        $0.0042 per On Demand Linux t4g.nano Instance Hour  -> 0.0042000000 USD per Hrs
USE2-EBS:VolumeUsage.gp3      $0.08 per GB-month of gp3 provisioned storage     -> 0.0800000000 USD per GB-Mo
USE2-PublicIPv4:InUseAddress  $0.005 per In-use public IPv4 address per hour    -> 0.0050000000 USD per Hrs
```

Two findings that were not in the design and matter:

- **`USE2-PublicIPv4:IdleAddress` is also $0.005/h.** An address that is allocated but unattached
  bills at the same rate, so teardown must **release** the address, not merely stop the instance.
- `USE2-PublicIPv4:ContiguousBlock` is $0.008/h and does not apply to this design.

**Still unverified:** data-transfer-out. Two queries with `productFamily = "Data Transfer"` in
`us-east-2` returned zero outbound rows, so the rate is unknown rather than assumed. Impact at this
workload is bounded to cents, but it must be settled before the proxy runs continuously.

## 2. D4 Neptune — real price, and it is worse than estimated

```
USE2-InstanceUsage:db.t4g.medium            $0.0930 per Hrs  -> 0.0930000000 USD per Hrs
USE2-InstanceUsageIOOptimized:db.t4g.medium $0.1250 per Hrs  -> 0.1250000000 USD per Hrs
```

**`db.t4g.medium` is $0.093/h = $67.89/month** for the instance alone, before storage and I/O.
I/O-optimised is $0.125/h = $91.25/month.

This closes the outstanding pre-flight item in the ratification packet §3 ("Confirmed current
Neptune pricing for `db.t4g.medium` in `us-east-2`"). The qualitative conclusion D4 relied on —
that always-on Neptune alone exceeds the `$25` ceiling — is **confirmed and understated**: the real
figure is ~2.7x the ceiling, against the packet's "~$50+/month" estimate. D4's per-test-window
lifetime is therefore not merely prudent; anything else is unaffordable.

## 3. D4 Neptune — the class is actually orderable

`aws neptune describe-orderable-db-instance-options --engine neptune --db-instance-class db.t4g.medium --region us-east-2`
returned **55 orderable options** with `AvailabilityZones` count = **3**. So the ratified class
exists in the ratified region with real AZ coverage. Availability is not a risk; cost is.

## 4. D9 EMR — the release label is genuinely offered in `us-east-2`

```
aws emr list-release-labels --region us-east-2   ->   emr-7.14.0
```

Confirms `emr-7.14.0` is offered in the region. It does **not** confirm the application runs on it:
the Scala `2.12.18` (EMR) vs `2.12.21` (`sparkAnalytics`) compatibility question still requires the
smoke test on a transient cluster.

## 5. The EMR service policy ARN is real

```
AmazonEMRServicePolicy_v2 | arn:aws:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2 | v6
```

The IaC work flagged this as documentation-derived and unverified. It exists, version `v6`. Its
*contents* were still not read, so the actions it grants remain unverified.

## 6. The ratified state bucket name is free

```
aws s3api head-bucket --bucket scholarchain-tfstate-183691668206 --region us-east-2
-> 404 Not Found
```

A `404` on `HeadBucket` means no bucket with that name is accessible to this identity. It does not
*prove* the name is unclaimed globally by a third party — S3 returns `404` rather than `403` in that
case too — so treat it as "no conflict observed", not "guaranteed available". If the bootstrap apply
later fails with `BucketAlreadyExists`, that is the reason, and the name would need to change and the
D2 backend identifiers with it.

---

## 7. `terraform plan` — run clean, and it found a real defect

Read-only `plan` with the same SSO session and three explicit variables (`owner`, `account_id`, and
`image_tag = 3d9297625a1e`, which is the current `HEAD` short SHA used **only** so the plan can run —
no image with that tag exists or is published):

```
terraform -chdir=infra/terraform plan -input=false -no-color \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=3d9297625a1e'

Plan: 107 to add, 0 to change, 0 to destroy.      (exit 0)
```

**The first run failed**, and that is the most valuable result here: `terraform validate` had been
passing, but the plan exposed a genuine type defect that validation cannot see.

```
Error: Invalid value for input variable
  on main.tf line 80, in module "iam":
  80:   vector_index_arns = module.s3vectors.index_arns
... : list of string required
```

`modules/s3vectors/outputs.tf` exports `index_arns` as a **map** (`name => ARN`), while
`modules/iam/variables.tf` declares `vector_index_arns` as `list(string)`. Validation never resolves
a cross-module value's type, so it passed; evaluation does, so the plan failed.

Fixed at the call site, keeping both the keyed output and the variable type:

```hcl
vector_index_arns = values(module.s3vectors.index_arns)
```

`values()` iterates a map in sorted key order, so the flattened list is deterministic. This is a
correction worth remembering: **`terraform validate` passing is not evidence a configuration
resolves.** A plan is.

One warning remains and is expected, not suppressed:

```
Warning: Check block assertion known after apply
  on modules/storage/main.tf line 15, in check "sse_kms_alignment"
```

`s3_kms_key_arn` is unknown until apply, so the condition cannot be evaluated at plan time. Removing
or weakening the check to silence it would be a control regression; it stays.

## What this does NOT establish

- Nothing was created, so no module is proven to apply. The plan proves the configuration resolves
  and the provider accepts every argument — not that `apply` succeeds.
- EMR compatibility remains uncertified; Neptune capacity for the bounded loader remains unmeasured
  (a Phase 14 measurement).
- Data-transfer-out pricing remains unknown (§1).
- `image_tag` was a placeholder. A real deployment needs a published image with a real Git SHA tag.
