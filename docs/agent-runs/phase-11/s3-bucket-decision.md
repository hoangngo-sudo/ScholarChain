# S3 bucket architecture — decision proposal (Dependency E)

**STATUS: DECIDED — 2026-11-12 (human architect authorization).** The human architect approved the
hybrid: **four standard S3 buckets with the explicit six-prefix mapping**, with the S3 Vectors vector
bucket kept **separate** from the standard buckets. This is a decision record, not an implementation;
no bucket or Terraform was created. Prepared 2026-11-12. Evidence reuses
`phase-12-prep/aws-readiness-plan.md` §1.2.

## 1. The mismatch

Two models disagree in the repository today:

| Source | Model |
|---|---|
| `modules/core/src/main/resources/scholarchain-config.conf:78-81` | **Four** buckets: `raw`, `curated`, `graph`, `rag` (`SCHOLARCHAIN_*_BUCKET`) |
| `modules/storage/.../config/StorageConfig.scala:19-31` | **One** `bucket` + six prefixes (`raw`, `curated`, `graph`, `semantic-context`, `reports`, `logs`) + one `vectorBucket` |

No code joins the six prefixes to the four configured buckets. Phase 12 Terraform must not pick a
winner silently. This is the recorded DR-1 in `phase-12-prep/decision-register.md`.

## 2. Options compared

| Criterion | Option 1 — one bucket + 6 prefixes | Option 2 — four buckets by workload/security |
|---|---|---|
| Cost | Lowest; one bucket, one set of request charges | Slightly higher storage/request accounting overhead; no per-bucket charge on S3 itself |
| Access isolation | Prefix-level IAM only (prefix conditions on `s3:prefix`/object ARN wildcards); coarser blast radius | Strong: each workload role scoped to one bucket ARN; cleanest least privilege |
| IAM complexity | Lower (one ARN, prefix conditions); easy to over-grant by wildcard | Higher (more ARNs/policies) but each is simpler and auditable |
| Terraform complexity | Smallest | Moderate; four `aws_s3_bucket` + policies + lifecycle |
| Lifecycle | One lifecycle config with prefix filters; `graph/`/`logs/` expiry must be prefix-scoped | Per-bucket lifecycle natural (`graph` short retention, `reports` retained) |
| Compatibility with code | **Directly compatible** — `StorageConfig` already models one bucket + six prefixes | Requires deriving a per-prefix bucket, i.e. a `StorageConfig` change (storage-engineer) and config changes |
| Data-lifecycle clarity | Mixed retention within one bucket | Clean per-boundary retention |
| Blast radius of a misconfigured policy | Whole dataset | One workload's bucket |

## 3. Recommendation (advice only)

For a **bounded student project** prioritising least privilege and clean lifecycle with a small
implementation cost, the balanced recommendation is a **hybrid**: keep the **four-bucket deployment
unit** (matches the already-ratified `core` config contract and the four documented access
boundaries) and define an explicit **prefix→bucket map** (`raw`→raw; `curated`→curated;
`graph`→graph; `semantic-context`,`reports`,`logs`→rag), then make `StorageConfig` derive its bucket
per call instead of carrying one global bucket.

- **Why not pure Option 1:** it contradicts the ratified four-bucket config key set and gives weaker
  isolation for provenance (`raw`) vs derived (`graph`) data.
- **Why not pure Option 2 as "four fully independent stacks":** the six-prefix naming is already
  load-bearing in `StorageKeys`, so the mapping must exist regardless; the cheapest correct shape is
  four buckets that *host* the six prefixes.

If the human prefers the smallest possible infrastructure, pure Option 1 is viable and directly
compatible with current code; the trade is coarser isolation and prefix-scoped lifecycle.

## 4. What the human must decide

1. Option 1 (one bucket + prefixes), pure Option 2 (four independent buckets), or the hybrid above.
2. If Option 1 or hybrid: ratify the prefix→bucket mapping.
3. If pure Option 2: authorise the `StorageConfig` per-prefix bucket change (storage-engineer).

This decision was provided by the human architect on 2026-11-12 and is recorded as **DECIDED** in
`aws-readiness-matrix.md`. The `StorageConfig` per-prefix bucket mapping remains `storage-engineer`
work in Phase 12; no storage code was changed in Phase 11.
