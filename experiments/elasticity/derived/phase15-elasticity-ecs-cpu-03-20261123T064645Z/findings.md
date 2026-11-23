# Run phase15-elasticity-ecs-cpu-03 (2026-11-23 06:46-07:27 UTC): no scaling event; gate NOT MET

Raw: `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/`. Derived: `summary.md`,
`per-minute.csv` here. Commit `d41e6f0`, task definition `:7`, CPU target 10 %, rate limit 10,000/min.

## What happened

| Stage | Kind | Clients | Requests | Expected status | 429 | p50 ms | p95 ms |
|---|---|---|---|---|---|---|---|
| baseline | query | 2 | 129 | 129 × 200 | 0 | 3,390 | 6,660 |
| load | light (`GET /v1/evidence/<unknown>`) | 30 | 167,496 | 126,662 × 404 | 40,398 | 66 | 99 |
| load | query | 2 | 513 | 366 × 200 | 144 | 105 | 7,332 |
| cooldown | query | 2 | 213 | 213 × 200 | 0 | 3,351 | 6,696 |

Per minute during the load (`per-minute.csv`, CloudWatch converted to UTC), requests and average CPU
alternate: about 17,000-19,600 requests with 11.9-14.0 % CPU, then about 8,500-10,600 with 4.7-8.7 %.

- **The service's per-task rate limiter bounds the work.** `SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE=10000`
  (the largest value `ServiceConfig` accepts) admitted about 10,500 light requests a minute; the rest got
  429. The limiter works in one-minute windows, so admitted work, and CPU, swing from minute to minute.
- With a 10 % target, CPU never stayed above it for the three consecutive one-minute datapoints the
  AlarmHigh needs; **0 scaling activities**. Every load minute was at or above 4.7 %.
- The limiter is shared by all routes, so 144 real queries were refused with 429 during the load; the
  queries that ran kept p95 6.6-8.0 s in most minutes (two minutes reached 13.8 s and 15.7 s).
- Clock offset to AWS before the run: median +1.6 s (HTTP `Date`, 1 s resolution).

## Defect found in the analysis script (fixed)

`summarize.py` cut CloudWatch timestamps as if they were UTC, but the AWS CLI returns them in the local
zone (`-06:00`), so CPU minutes were joined six hours off. It now converts every timestamp to UTC; the
derived tables of runs 01-03 were regenerated from their unchanged raw files. The findings above use the
corrected tables.

## What it shows

Under its own protections, one 1-vCPU task cannot be driven much above 10-14 % CPU: the rate limiter
sheds the excess first. A CPU target at or above that level cannot fire. Run 04 sets the target to 5 %,
below every load minute measured here and well above idle (0.1 %). Runs 01-03 stay as recorded.
