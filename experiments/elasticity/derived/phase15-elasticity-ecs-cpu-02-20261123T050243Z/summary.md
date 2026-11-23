# Elasticity run phase15-elasticity-ecs-cpu-02-20261123T050243Z

Derived by `experiments/elasticity/summarize.py` from `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/`.

- Commit: `504e3da15f5be60fc41f51651894ee73cdf388ea`
- UTC: 2026-11-23T05:02:43.940Z to 2026-11-23T05:42:53.448Z
- Requests sent: {"query": 664, "light": 8730} (caps {"query": 1500, "light": 400000})
- Clock offset, AWS minus this host (s): before {"median_seconds": -0.523, "min": -0.533, "max": -0.025, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}, after {"median_seconds": 0.926, "min": 0.441, "max": 1.416, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}

## Stages

| Stage | Kind | Clients | UTC start | UTC end | Requests | Expected status | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|---|---|---|
| baseline | query | 2 | 2026-11-23T05:02:43.942Z | 2026-11-23T05:05:45.995Z | 81 | 79 | 3301 | 8295 | 66734 |
| load | light | 30 | 2026-11-23T05:05:45.995Z | 2026-11-23T05:17:50.781Z | 8730 | 0 | 2177 | 5501 | 5737 |
| load | query | 2 | 2026-11-23T05:05:45.995Z | 2026-11-23T05:17:50.781Z | 369 | 369 | 4387 | 8320 | 9388 |
| cooldown | query | 2 | 2026-11-23T05:17:50.781Z | 2026-11-23T05:22:53.446Z | 214 | 214 | 3325 | 6840 | 7995 |
| idle | idle | 0 | 2026-11-23T05:22:53.446Z | 2026-11-23T05:42:53.447Z | 0 | 0 |  |  |  |

## Unexpected responses (not the kind's expected status)

- baseline / query: 0 × 2
- load / light: 0 × 33
- load / light: 502 × 8697

## Scaling activities (Application Auto Scaling)

- none recorded

## Alarm state changes

- 2026-11-22T23:08:39.822000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-c0c1235a-fb44-49af-a75f-893e4ef33954: Alarm updated from OK to ALARM
- 2026-11-22T23:09:39.822000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-c0c1235a-fb44-49af-a75f-893e4ef33954: Alarm updated from ALARM to OK
- 2026-11-22T23:25:39.819000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-c0c1235a-fb44-49af-a75f-893e4ef33954: Alarm updated from OK to ALARM

## Result

- Scale-out events: 0
- Scale-in events: 0
- Gate (at least one of each): NOT MET
