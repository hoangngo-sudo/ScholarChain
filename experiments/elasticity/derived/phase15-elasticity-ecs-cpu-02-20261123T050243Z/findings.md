# Run phase15-elasticity-ecs-cpu-02 (2026-11-23 05:02-05:42 UTC): no scaling event; gate NOT MET

Raw: `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/`. Derived: `summary.md`,
`per-minute.csv` here. Commit `504e3da`, task definition `:7`, CPU target 10 %, rate limit 10,000/min.

## What happened

| Stage | Kind | Clients | Requests | 200 | p50 ms | p95 ms |
|---|---|---|---|---|---|---|
| baseline | query | 2 | 81 | 79 | 3,301 | 8,295 |
| load | light (`GET /v1/graph/nodes/<id>`) | 30 | 8,730 | **0** | 2,177 | 5,501 |
| load | query | 2 | 369 | **369** | 4,387 | 8,320 |
| cooldown | query | 2 | 214 | 214 | 3,325 | 6,840 |

- **Every graph-node read failed with HTTP 502** (8,697), plus 33 client timeouts. The route
  (`GraphService.node`) runs the 2-hop `Neighbourhood` template in Neptune and retries once; a
  `StoreFailure` twice maps to `DOWNSTREAM_FAILURE` (502). The five ids chosen were the
  best-connected researchers in the slice, the worst case for a 2-hop query, and each failed call took
  about 2.5 s, consistent with two timed-out attempts. **Not verified:** the service does not log the
  store error at INFO, so the exact cause (timeout or a query error) is inferred, not observed.
- Failing calls cost little CPU: average CPU reached 18 % and 21 % for two minutes (05:08-05:09),
  then stayed at 5-8 %. Target tracking needs three consecutive minutes above 10 %, so the
  AlarmHigh never fired and Application Auto Scaling recorded **0 activities**.
- **The query path was healthy under this load:** 583 of 583 queries in the load and cooldown
  stages returned 200 (2 clients), p50 3.3-4.4 s, p95 6.8-8.3 s. Two baseline queries hit the client's
  60 s timeout.
- Clock offset to AWS (HTTP `Date`, 1 s resolution): -0.5 s before, +0.9 s after the run.

## What it shows

1. A defect: `GET /v1/graph/nodes/<id>` returns 502 for highly connected researchers on the live
   Neptune graph. It is recorded here and routed to the service and storage owners; it was not fixed
   during the run.
2. The load design needs a request that succeeds and costs CPU. Run 03 must first confirm with a
   probe which graph read returns 200.

No configuration or code changed during the run. The next attempt is a new experiment id.

## Correction after the route probe (2026-11-23, `experiments/elasticity/probe_routes.py`, run by the human)

The "worst case for a 2-hop query" reading above was **wrong**. The probe, three calls each on task
`16.58.227.211`:

| Route | Result |
|---|---|
| `GET /v1/graph/nodes/<62-work researcher>` | 502 `DOWNSTREAM_FAILURE: the graph store is unavailable`, about 1.12 s |
| `GET /v1/graph/nodes/<2-work researcher>` | same, about 1.12 s |
| `.../neighbors?depth=1&limit=10`, both researchers | same, about 1.12 s |
| `GET /v1/evidence/ev-0000000000000000` | 404 `NOT_FOUND`, about 31 ms |

Every REST graph route fails at the same speed whatever the researcher's size, while the query
workflow, which reads the same Neptune port with the depth-1 `DirectCollaborators` template, succeeds.
Both REST graph routes always run the depth-2 `Neighbourhood` template (`GraphService.runNeighbourhood`,
even for `depth=1`). That query (`NeptuneBoundedGraph.pathQuery`) matches every researcher as a candidate
`finish` node before a `*1..2` variable-length path; each attempt fails in about 0.55 s, too fast for the
2,000 ms graph timeout. The Neptune error text is not logged, so the exact rejection is **not verified**.
Recorded as a defect in `docs/incidents/2026-11-23-graph-routes-502.md`.
