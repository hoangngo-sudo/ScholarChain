# Run phase15-elasticity-ecs-cpu-01 (2026-11-23 02:47-03:29 UTC): no scaling event; gate NOT MET

Raw: `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/` (requests.csv, task-ips.csv,
run.json, cloudwatch.json, scaling-activities.json, alarms.json, service-events.json). Derived tables:
`summary.md`, `per-minute.csv` in this folder. Commit `f037dae`. Task definition `:6`, 1 vCPU / 2 GiB,
target tracking on average CPU at 40 %, min 1, max 3, rate limit 3,000/min per task.

## What happened

| Stage | Clients | Requests | 200 | 503 | 504 | p50 ms | p95 ms |
|---|---|---|---|---|---|---|---|
| baseline | 1 | 31 | 30 | 0 | 1 | 4,705 | 7,249 |
| ramp | 10 | 2,584 | 180 | 2,221 | 183 | 35 | 9,037 |
| peak | 25 | 3,385 | 0 | 3,385 | 0 | 56 | 75 |
| cooldown | 0 | 0 | | | | | |

- The query workflow takes about 4-5 s per request at one client; almost all of it is waiting on
  Neptune, S3 Vectors and two DeepSeek calls, not CPU.
- At 10 clients, requests began timing out (HTTP 504). The workflow's consecutive-failure circuit
  breaker (`services/core/Runtime.scala`, used by `QueryService`) then opened, and every later request
  was refused at once with HTTP 503 `the workflow circuit is open`.
- Average service CPU stayed between 0.1 % and 8.7 % per minute, with one 14.7 % minute while the fast
  503s ran at about 3,900 requests per minute. It never crossed the 40 % target, so the
  TargetTracking AlarmHigh never fired and Application Auto Scaling recorded **0 activities**.
- The fast 503s used up the 6,000-request cap 7 minutes into the run; the peak stage after that sent
  nothing, as the manifest requires.

## What it shows

The service protects itself by **shedding load** (timeouts, then an open circuit), not by saturating
CPU. For this workload CPU is the wrong scaling signal: by the time CPU could rise, the circuit has
already opened. Adding tasks would also not remove the downstream bottleneck (one DeepSeek account,
one Neptune instance). This is a measured result and is kept as run 01. It is **not** a scale-out or
scale-in event, so the Phase 15 elasticity gate is not met by this run.

## Not changed during the run

No configuration or code changed while the run was in progress. Any follow-up uses a new experiment id.
