# Run phase15-elasticity-ecs-cpu-04 (2026-11-23 15:03-15:43 UTC): scale-out 1→2→3, scale-in 3→2→1; gate MET

Raw: `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/` (requests.csv,
task-ips.csv, run.json, cloudwatch.json, scaling-activities.json, alarms.json, service-events.json;
collected with `--pad-minutes 15`). Derived: `summary.md`, `per-minute.csv` here. Commit `3d3a8a1`,
task definition `:7` (image `0229f9e`), 1 vCPU / 2 GiB, ECS target tracking on average CPU at **5 %**,
min 1, max 3, rate limit 10,000/min per task. Same load as run 03; only the target changed (10 → 5).

## Timeline (UTC; AWS times converted from the CLI's -06:00)

| UTC | Event | Source |
|---|---|---|
| 15:06:12 | load stage starts: 30 light clients (`GET /v1/evidence/<unknown>`, expected 404) + 2 query clients | run.json |
| 15:06-15:11 | average CPU 7.2-10.3 % each minute, all above the 5 % target | per-minute.csv |
| 15:11:57 | AlarmHigh OK → ALARM; **"Setting desired count to 2"** | alarms.json, scaling-activities.json |
| 15:12:07 / 15:12:34 | task `b9fc767b…` started / service steady at 2 | service-events.json |
| 15:13:57 | **"Setting desired count to 3"** | scaling-activities.json |
| 15:14:01 / 15:14:29 | task `e565cfac…` started / service steady at 3 | service-events.json |
| 15:16-15:18 | average CPU 2.5-3.8 % with 3 tasks sharing the same load | per-minute.csv |
| 15:18:24 | load stage ends; 2 query clients continue to 15:23:28 | run.json |
| 15:19:57 | AlarmHigh ALARM → OK | alarms.json |
| 15:33:54 | AlarmLow OK → ALARM | alarms.json |
| 15:35:54 | **"Setting desired count to 2"**; task `4189dd4d…` stopped 15:36:05 | scaling-activities.json, service-events.json |
| 15:38:54 | **"Setting desired count to 1"**; task `e565cfac…` stopped 15:39:00 | scaling-activities.json, service-events.json |

All four activities ended `Successful`. The load generator saw the new task IPs within one 20 s refresh
(`task-ips.csv`: 2 IPs from 15:12, 3 from 15:14, 2 from 15:36, 1 from 15:39).

## Measured

| Measure | Value |
|---|---|
| Scale-out delay, load start → first scaling decision | 5 min 45 s (15:06:12 → 15:11:57) |
| Scaling decision → new task steady | 37 s and 32 s |
| Scale-in delay, end of all traffic → first scale-in | 12 min 26 s (15:23:28 → 15:35:54); about 15 min of low CPU in all, as the AlarmLow requires |
| Light requests | 147,741 sent; 145,791 got the expected 404; 1,392 got 429; 558 client errors (`0`) |
| 429 compared with run 03 (same load, 1 task) | 1,392 vs 40,398: the added tasks raised the total the per-task limiters admit |
| Queries during load (2 clients) | 383 sent, 363 × 200, 16 × 429, 4 client timeouts; p50 3.3 s, p95 7.1-9.3 s in every minute except 15:07 (18.4 s) |
| Queries in baseline / cooldown | 122/122 and 221/221 × 200; p95 7.3 s and 6.8 s |
| CPU maximum at 15:12 and 15:14 | 50.7 % and 79.3 %: the new task's JVM start-up, not request load |
| Clock offset, AWS minus host | +2.7 s before, +1.5 s after (HTTP `Date`, 1 s resolution); every join is at one-minute resolution |

## Interpretation (separate from the measurements above)

- The policy does what it states: three one-minute datapoints above 5 % added capacity, two steps up to
  the maximum of 3, and about 15 minutes below it removed capacity one step at a time.
- The 5 % target is low because the service limits itself: runs 01-03 showed the query path is bound by
  Neptune, S3 Vectors and DeepSeek, and the per-task rate limiter caps one task near 10-14 % CPU. CPU is
  therefore a weak signal for this service; an in-flight-request or request-count metric would be the
  better production signal (recorded as a recommendation, not implemented).
- The light load is synthetic (authenticated 404 lookups). The 2 query clients show that real queries
  kept working while the service scaled, with a few 429s because the rate limiter is shared by all routes.

## Cost of the four runs (estimate; billing figures are recorded separately)

At most 3 tasks × 1 vCPU / 2 GiB for under an hour per run, plus about 2,300 query requests in total
(each with two DeepSeek calls); well under $1. The actual figures come from the billing record.
