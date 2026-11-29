# Phase 17 cost record (supervisor ruling 2)

Recorded 2026-11-29 by the Phase 17 orchestrator from figures the human read from each provider's
console on 2026-11-29, after the cleanup, and from the human's screenshot of the AWS breakdown
(`cost-aws-breakdown-2026-11-29.png`). Ruling 2: the USD 25 ceiling is measured **gross of credits**,
and every provider's spend counts. This supersedes the totals in `../phase-15/cost-record.md`, which
stopped at 2026-11-23; that record is kept unchanged.

| Provider | Figure as reported | Period | Source |
|---|---|---|---|
| AWS | **USD 14.52** | November 2026, month to date on 2026-11-29 | AWS cost breakdown by service (screenshot) |
| DeepSeek (synthesis and verification) | **CNY 6.67** (about **USD 0.93** at roughly 7.2 CNY per USD, the same approximation as Phase 15) | to 2026-11-29 | DeepSeek platform usage page, as read by the human |
| Voyage `voyage-4-lite` embeddings, through OpenRouter | **USD 0.0214** | lifetime of the key | OpenRouter key page, as read by the human |
| **Total** | **about USD 15.47** | | under the USD 25 ceiling |

The DeepSeek conversion is approximate; the CNY figure is the one billed.

## AWS breakdown (screenshot, November 2026)

| Service | USD |
|---|---|
| Amazon Elastic Container Service | 10.65 |
| Amazon Virtual Private Cloud | 2.17 |
| Amazon Elastic Compute Cloud - Compute | 0.91 |
| AWS Key Management Service | 0.30 |
| AWS Secrets Manager | 0.21 |
| Others | 0.28 |
| **Sum** | **14.52** (equals the reported total) |

Change since 2026-11-23: AWS USD 5.27 to 14.52 (+9.25), DeepSeek CNY 5.36 to 6.67 (+1.31), Voyage
unchanged at about USD 0.021. The increase covers the Phase 16 evaluation runs, the Phase 17 test and
demo window, and the six days the Fargate service and the egress proxy kept running until the
cleanup on 2026-11-29 (`cleanup-record.md`).

## Open points (stated, not guessed)

- **Neptune still does not appear in the breakdown**, although a db.t4g.medium instance ran from
  2026-11-21 to 2026-11-29. The same gap was open on 2026-11-23. Possible reasons are billing-data
  lag, the charge sitting in "Others", or a free-trial allowance; the breakdown does not say which.
  Check: Bills, November, Amazon Neptune.
- **Lag:** billing data lags, so the cleanup day (2026-11-29) may not be fully included, and a later
  reading may be higher (2026-11-16 supervisor ruling 4).
- **Credits:** the breakdown does not say whether the figure is before or after credits.
- **After cleanup:** the kept resources cost roughly USD 2 a month at list prices (`cleanup-record.md`,
  "Kept, and why"); December charges are outside this record.
