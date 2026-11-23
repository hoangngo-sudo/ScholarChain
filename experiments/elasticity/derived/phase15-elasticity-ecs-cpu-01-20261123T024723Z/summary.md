# Elasticity run phase15-elasticity-ecs-cpu-01-20261123T024723Z

Derived by `experiments/elasticity/summarize.py` from `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/`.

- Commit: `f037dae419504aafd5ab26d5074bcb1d75a266ea`
- UTC: 2026-11-23T02:47:23.468Z to 2026-11-23T03:29:33.091Z
- Requests sent: 6000 (caps {"query": 6000})
- Clock offset, AWS minus this host (s): before "not measured", after "not measured"

## Stages

| Stage | Kind | Clients | UTC start | UTC end | Requests | Expected status | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|---|---|---|
| baseline | query | 1 | 2026-11-23T02:47:23.473Z | 2026-11-23T02:49:24.233Z | 31 | 30 | 4705 | 7249 | 10787 |
| ramp | query | 10 | 2026-11-23T02:49:24.233Z | 2026-11-23T02:54:31.063Z | 2584 | 180 | 35 | 9037 | 12368 |
| peak | query | 25 | 2026-11-23T02:54:31.063Z | 2026-11-23T03:04:31.066Z | 3385 | 0 | 56 | 75 | 1112 |
| cooldown | idle | 0 | 2026-11-23T03:04:31.066Z | 2026-11-23T03:29:33.090Z | 0 | 0 |  |  |  |

## Unexpected responses (not the kind's expected status)

- baseline / query: 504 × 1
- peak / query: 503 × 3385
- ramp / query: 503 × 2221
- ramp / query: 504 × 183

## Scaling activities (Application Auto Scaling)

- none recorded

## Alarm state changes


## Result

- Scale-out events: 0
- Scale-in events: 0
- Gate (at least one of each): NOT MET
