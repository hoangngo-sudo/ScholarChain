# Phase 15 gate checklist: each README gate line and its evidence

README Phase 15 ("run the data pipeline and elasticity experiments"), as narrowed by supervisor
ruling 1 of 2026-11-16 (two dataset sizes, up to 10,000 real vectors, a smaller elasticity experiment,
essential functionality evaluated on real data).

| Gate line | Status | Evidence |
|---|---|---|
| At least one scale-out and one scale-in event are shown | **Met** | Run 04: "Setting desired count to 2" 15:11:57 UTC and "to 3" 15:13:57 (scale-out); "to 2" 15:35:54 and "to 1" 15:38:54 (scale-in), all `Successful`. `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/scaling-activities.json`, `alarms.json`, `service-events.json`; `derived/…-04-…/findings.md`, `summary.md` |
| Metrics use synchronized timestamps | **Met** | Every client timestamp is UTC; CloudWatch, alarm and ECS times are converted to UTC before the per-minute join (`summarize.py`, after the fix recorded in run 03's findings). The host-to-AWS clock offset is measured before and after each run from the HTTP `Date` header and stored in `run.json` (+2.7 s / +1.5 s in run 04); joins are at one-minute resolution |
| Raw experiment data is preserved | **Met** | Four runs and the failure step under `experiments/elasticity/raw/`, each written once and committed unchanged (`492be0b`, `2bafd1c`, `c7121c6`, `783fa02`, `a7c272a`); derived tables are regenerated from them by `summarize.py` |
| Costs and limits are stated | **Met, with two open checks** | `cost-record.md`: AWS $5.27 month-to-date, DeepSeek ¥5.36 (about $0.75), Voyage through OpenRouter $0.021, total about $6.04 against the $25 ceiling. Open: Neptune is not shown in the AWS breakdown, and the page does not say whether credits are netted. Limits are listed in `cost-record.md` and each run's findings |
| Failures are reported, not edited out of existence | **Met** | Runs 01-03 did not scale and are kept with their findings: run 01 (query path load-sheds, circuit opens), run 02 (every graph route returns 502; open incident `docs/incidents/2026-11-23-graph-routes-502.md`), run 03 (rate limiter caps one task near 10-14 % CPU). The 50,000-work entity-resolution failure stays in `scale-comparison.md`; failed ingestion runs 001-004 stay in `vector-ingestion.md` |

## Work-order experiments (README Phase 15 work order)

| Experiment | Status |
|---|---|
| A, B: Hadoop and Spark baseline and burst on EMR | **Not run.** EMR was not applied (Phase 13 deviation D-1). The local runner at 2,000 / 10,500 / 50,000 works is the substitute (`scale-comparison.md`): execution times, peak memory and the size difference are measured; cluster scaling is not |
| C: embedding backlog on SQS with worker scaling | **Not run.** Ingestion ran as one batch (`vector-ingestion.md`: 3,074 vectors); the SQS queues exist in Terraform but no worker service was deployed |
| D: query load at several concurrency levels | **Run at reduced scale.** Run 01: 1, 10, 25 query clients (p50/p95/p99, errors, CPU). Runs 02-04: 2 query clients under 30 light clients |
| E: retrieval modes (graph-only, vectors-only, fused) | Moved to Phase 16 (evaluation) |
| F: failure and recovery | **Run.** Task stop: replacement created 1.3 s, running 21.7 s, ready within 37 s (`derived/failure-step-20261123T163208Z.md`); circuit breaker (run 01), rate limiter (runs 03-04), idempotent replay (smoke test) |

Required scaling-rule table: the runner service used ECS target tracking on CPU (`infra/terraform/autoscaling.tf`,
min 1, max 3). DynamoDB is on-demand (Phase 12). The other rows (EMR managed scaling, embedding-worker and
rank/synthesis services) have no deployed component to scale and are recorded as not implemented.

Every manifest is committed (`experiments/elasticity/manifest*.json`), and no implementation was tuned
during a run: each change (the target 40 → 10 → 5 %, the light request) is a new experiment id.
