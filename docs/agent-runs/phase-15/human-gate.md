# Phase 15 human gate

> Prepared by the orchestrator on 2026-11-23 from the committed evidence. **The decision, date and
> initials below are the human's to fill.** No agent may author them.

## Evidence

| README gate line | Status | Where |
|---|---|---|
| At least one scale-out and one scale-in event | met (run 04: 1→2→3, then 3→2→1) | `elasticity-gate.md`, `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-04-20261123T150307Z/findings.md` |
| Metrics use synchronized timestamps | met | `elasticity-gate.md` |
| Raw experiment data is preserved | met | `experiments/elasticity/raw/` |
| Costs and limits are stated | met, two open checks (Neptune line, credits) | `cost-record.md` |
| Failures are reported | met (runs 01-03, graph-route incident, 50k entity resolution, ingestion runs 001-004) | `elasticity-gate.md` |

Also delivered in this phase: real DBLP data at 2,000 / 10,500 / 50,000 works (`scale-comparison.md`);
Neptune loaded with the 10.5k graph; the service on `SCHOLARCHAIN_RUNTIME=aws` (smoke 8/8); 3,074
researcher-profile vectors (`vector-ingestion.md`); the failure step (`derived/failure-step-20261123T163208Z.md`).

Deviations (accepted under supervisor ruling 1 and Phase 13 D-1): EMR experiments A and B, the SQS
embedding backlog (C) and OpenSearch were not run; retrieval-mode comparison (E) moves to Phase 16. The CPU
target is 5 % because the service is bound by its downstream calls and its own rate limiter.

Open after this phase: incident `docs/incidents/2026-11-23-graph-routes-502.md`; autoscaling is **off**
again (task definition `:8`, rate limit 60/min); the demo ingress rule is still open.

Delivered commit: `85df17cb8b469527022983ec3ae9b2080f4bf33e`, the same commit as the first line of `commit.txt`.

## Decision (human fills)

- Decision (ACCEPTED or REJECTED): ACCEPT
- Accepted commit hash: 85df17cb8b469527022983ec3ae9b2080f4bf33e
- Deviations above acknowledged (yes/no): yes
- Date: 11/23/26
- Initials: MN
