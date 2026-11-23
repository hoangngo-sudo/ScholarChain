# Elasticity run phase15-elasticity-ecs-cpu-04-20261123T150307Z

Derived by `experiments/elasticity/summarize.py` from `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/`.

- Commit: `3d3a8a1ce1251a775953bcaf49721c8456f99f74`
- UTC: 2026-11-23T15:03:07.241Z to 2026-11-23T15:43:28.432Z
- Requests sent: {"query": 726, "light": 147741} (caps {"query": 1500, "light": 400000})
- Clock offset, AWS minus this host (s): before {"median_seconds": 2.665, "min": 2.168, "max": 3.161, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}, after {"median_seconds": 1.462, "min": 1.434, "max": 1.955, "samples": 5, "resolution_seconds": 1.0, "source": "HTTP Date header of https://sts.us-east-2.amazonaws.com/"}

## Stages

| Stage | Kind | Clients | UTC start | UTC end | Requests | Expected status | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|---|---|---|
| baseline | query | 2 | 2026-11-23T15:03:07.247Z | 2026-11-23T15:06:12.381Z | 122 | 122 | 3338 | 7270 | 8843 |
| load | light | 30 | 2026-11-23T15:06:12.381Z | 2026-11-23T15:18:24.545Z | 147741 | 145791 | 61 | 79 | 1115 |
| load | query | 2 | 2026-11-23T15:06:12.381Z | 2026-11-23T15:18:24.545Z | 383 | 363 | 3263 | 8253 | 35482 |
| cooldown | query | 2 | 2026-11-23T15:18:24.545Z | 2026-11-23T15:23:28.424Z | 221 | 221 | 3233 | 6795 | 7823 |
| idle | idle | 0 | 2026-11-23T15:23:28.424Z | 2026-11-23T15:43:28.432Z | 0 | 0 |  |  |  |

## Unexpected responses (not the kind's expected status)

- load / light: 0 × 558
- load / light: 429 × 1392
- load / query: 0 × 4
- load / query: 429 × 16

## Scaling activities (Application Auto Scaling)

- 2026-11-23T09:11:57.963000-06:00 → 2026-11-23T09:12:29.947000-06:00: Setting desired count to 2. (Successful)
- 2026-11-23T09:13:57.922000-06:00 → 2026-11-23T09:14:28.730000-06:00: Setting desired count to 3. (Successful)
- 2026-11-23T09:35:54.903000-06:00 → 2026-11-23T09:36:28.775000-06:00: Setting desired count to 2. (Successful)
- 2026-11-23T09:38:54.894000-06:00 → 2026-11-23T09:39:30.686000-06:00: Setting desired count to 1. (Successful)

## Alarm state changes

- 2026-11-23T09:02:57.788000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmHigh-e23a443b-5592-4750-93f0-1a65356aeea7: Alarm updated from INSUFFICIENT_DATA to OK
- 2026-11-23T09:11:57.789000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmHigh-e23a443b-5592-4750-93f0-1a65356aeea7: Alarm updated from OK to ALARM
- 2026-11-23T09:19:57.788000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmHigh-e23a443b-5592-4750-93f0-1a65356aeea7: Alarm updated from ALARM to OK
- 2026-11-23T09:03:54.759000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-26a6da70-06aa-4bbd-bed4-e3a8eb1c21c3: Alarm updated from INSUFFICIENT_DATA to ALARM
- 2026-11-23T09:09:54.753000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-26a6da70-06aa-4bbd-bed4-e3a8eb1c21c3: Alarm updated from ALARM to OK
- 2026-11-23T09:33:54.753000-06:00 TargetTracking-service/scholarchain-dev-cluster/scholarchain-dev-runner-AlarmLow-26a6da70-06aa-4bbd-bed4-e3a8eb1c21c3: Alarm updated from OK to ALARM

## Result

- Scale-out events: 2
- Scale-in events: 2
- Gate (at least one of each): MET
