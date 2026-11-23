# Elasticity run phase15-elasticity-ecs-cpu-03-20261123T064645Z

Derived by `experiments/elasticity/summarize.py` from `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/`.

- Commit: `d41e6f09bfd780cacc96b09cd572c0c145dfcf1e`
- UTC: 2026-11-23T06:46:45.995Z to 2026-11-23T07:26:59.357Z
- Requests sent: {"query": 855, "light": 167496} (caps {"query": 1500, "light": 400000})
- Clock offset, AWS minus this host (s): before {"median_seconds": 0.476, "min": 0.406, "max": 0.967, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}, after {"median_seconds": 2.443, "min": 2.004, "max": 2.543, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}

## Stages

| Stage | Kind | Clients | UTC start | UTC end | Requests | Expected status | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|---|---|---|
| baseline | query | 2 | 2026-11-23T06:46:45.997Z | 2026-11-23T06:49:49.993Z | 129 | 129 | 3390 | 6660 | 8167 |
| load | light | 30 | 2026-11-23T06:49:49.993Z | 2026-11-23T07:01:59.026Z | 167496 | 126662 | 66 | 99 | 1098 |
| load | query | 2 | 2026-11-23T06:49:49.993Z | 2026-11-23T07:01:59.026Z | 513 | 366 | 105 | 7332 | 31778 |
| cooldown | query | 2 | 2026-11-23T07:01:59.026Z | 2026-11-23T07:06:59.352Z | 213 | 213 | 3351 | 6696 | 7466 |
| idle | idle | 0 | 2026-11-23T07:06:59.353Z | 2026-11-23T07:26:59.357Z | 0 | 0 |  |  |  |

## Unexpected responses (not the kind's expected status)

- load / light: 0 × 436
- load / light: 429 × 40398
- load / query: 0 × 3
- load / query: 429 × 144

## Scaling activities (Application Auto Scaling)

- none recorded

## Alarm state changes

- 2026-11-23T00:53:39.821000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-c0c1235a-fb44-49af-a75f-893e4ef33954: Alarm updated from ALARM to OK
- 2026-11-23T01:18:39.821000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-c0c1235a-fb44-49af-a75f-893e4ef33954: Alarm updated from OK to ALARM

## Result

- Scale-out events: 0
- Scale-in events: 0
- Gate (at least one of each): NOT MET
