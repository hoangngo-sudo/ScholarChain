# Phase 10 status — RESTful microservices

Recorded by the orchestrator, 2026-11-09. This is a status record, **not** a gate, **not** a review
verdict, and **not** an approval.

## Baseline

| Check | Result |
|---|---|
| HEAD at Phase 10 start | `ce6dfe7` — `docs(phase-09): record the accepted commit hash in the gate` |
| Phase 9 accepted implementation | `948a473` (human-accepted, 11/09/26) |
| `origin/master` | `ce6dfe7` — nothing pushed |
| Working tree at start | clean except untracked `.vscode/tasks.json` and `docs/agent-runs/phase-12-prep/` |
| Phase 9 decision | APPROVE WITH CONDITIONS (MN, 11/08/26) |
| AWS ingestion | **PENDING — NOT SATISFIED** (`phase-08/pending-aws-ingestion.md`) |
| `DERIVED_FROM` target model | **OPEN** |
| ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** |

No accepted Phase 6/7/8/9 source file is edited. No build definition, version ledger, Terraform,
control-plane file, or `tests/**` file is edited.

## What exists

`modules/services/src/main/scala/dev/scholarchain/services/`:

| Area | Key types |
|---|---|
| Wire contract | `QueryRequest`, `QueryResponse`, `QueryAcceptedResponse`, `JobView`, `EvidenceView`, `GraphNodeView`, `GraphNeighborhoodView`, `ExplainView`, `HealthView`, `ErrorEnvelope`; codecs in `ApiJson` |
| Typed errors | `ErrorCode` with the status table; `ApiError` |
| Transport-neutral HTTP | `HttpRequest`, `HttpResponse`, `Router`, `JdkHttpServer`, `ServiceRole` |
| Configuration | `ServiceConfig` (environment only, redacted; hard ceilings; token required) |
| Authentication | `ApiAuth` (constant-time bearer comparison, scopes) |
| Policy | `RateLimiter`, `CircuitBreaker`, `IdempotencyStore`, `JobStore`, `ResultRegistry`, `MetricsRegistry` |
| Composition | `ServiceStack`, `LocalRuntime`, `ServiceMain` |
| Workflow adapter | `WorkflowGateway`, `CollaborationWorkflowGateway`, `SynchronizedAuditStore` |
| Services | `QueryService`, `AsyncQueryRunner`, `JobService`, `EvidenceService`, `GraphService`, `ExplainService`, `HealthService` |

### Route table

| Method | Path | Role group | Auth | Success |
|---|---|---|---|---|
| POST | `/v1/query` | query | bearer `query:read` | `200` sync / `202` async |
| GET | `/v1/jobs/{jobId}` | jobs | bearer `jobs:read` | `200` |
| GET | `/v1/jobs/{jobId}/result` | jobs | bearer `jobs:read` | `200`, `409` not finished |
| GET | `/v1/evidence/{evidenceId}` | evidence | bearer `evidence:read` | `200` |
| GET | `/v1/graph/nodes/{nodeId}` | graph | bearer `graph:read` | `200` |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | graph | bearer `graph:read` | `200` |
| GET | `/v1/explain/{queryId}` | explain | bearer `explain:read` | `200` |
| GET | `/healthz` | ops | none | `200` |
| GET | `/readyz` | ops | none | `200` / `503` |
| GET | `/metrics` | ops | none | `200` when enabled / `404` |

### Status-code mapping

`400` malformed JSON, malformed path or query parameter · `401` missing/invalid token ·
`403` missing scope · `404` unknown route, job, query, evidence or graph node · `405` wrong method ·
`409` idempotency conflict, idempotency in progress, job not finished, job not succeeded ·
`413` body over bound · `415` non-JSON body · `422` unknown field, unsupported constraint or semantic
validation · `429` rate limit or queue saturation · `500` internal · `502` downstream workflow failure ·
`503` not ready or circuit open · `504` query timeout / job timed out.

### Timeout and resource policy

| Control | Value |
|---|---|
| Query deadline | `SCHOLARCHAIN_QUERY_TIMEOUT_MS`, default 10,000, ceiling 30,000 |
| Graph call | `SCHOLARCHAIN_GRAPH_TIMEOUT_MS`, default 2,000, ceiling 5,000 |
| Graph depth | fixed at 1 (the current bounded template); other depths are `422` |
| Request body | `SCHOLARCHAIN_MAX_REQUEST_BYTES`, default 65,536, ceiling 1,048,576 |
| Async workers / queue | `SCHOLARCHAIN_JOB_WORKERS` default 2; `SCHOLARCHAIN_JOB_QUEUE` default 8 |
| Retries | none on POST; one bounded retry on a read-only graph store failure |
| Circuit breaker | `SCHOLARCHAIN_CIRCUIT_FAILURES` default 3; cooldown default 15,000 ms; guards sync and async submission |
| Rate limit | `SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE` default 60 per principal |

### Dependency graph

`services -> core, rag, storage` (unchanged). No new external dependency. JSON is `uPickle`,
already transitive from `core`. Transport is the JDK `com.sun.net.httpserver` adapter
(`decisions.md` D1).

## Measured focused results

| Command | Result |
|---|---|
| `sbt "services/Test/test"` | **59 passed, 0 failed, 0 errors** |
| `sbt "services/Contract/test"` | **5 passed, 0 failed, 0 errors** |
| **Total** | **64 passed** |

Suites: `QueryApiSpec` 5, `AsyncJobApiSpec` 3, `ValidationApiSpec` 10, `AuthApiSpec` 5,
`HealthApiSpec` 5, `IdempotencyApiSpec` 5, `FailureApiSpec` 6, `EvidenceApiSpec` 3,
`ExplainApiSpec` 3, `GraphApiSpec` 4, `LifecycleApiSpec` 2, `ConcurrencyApiSpec` 3,
`BoundaryApiSpec` 4, `ServerAdapterSpec` 1, `ApiContractSpec` 5.

Raw focused evidence: `raw/focused-tests-after-repair.txt`. The first full gate run is preserved as
a bounded excerpt in `raw/gate-run-01-failed-excerpt.txt`; it failed on a residual reference left by
a review repair and was superseded.

These are focused-run counts. The full `sbt check` result is recorded only in the gate evidence
file, not here.

## Gate status

**PASS — final run `gate-run-03` on the frozen repaired tree.**

| Field | Value |
|---|---|
| Command | `bash scripts/build/check.sh` |
| Exit | **0** |
| `[error]` lines | **0** |
| Marker | `.github/.last-test-run` `status=PASS`, `recorded_at=2026-11-09T16:02:12.541Z` |
| Freshness | **0** tracked files newer than the marker (excluding `target/`) |
| `services/Test` | **59 passed**, 14 suites |
| `services/Contract` | **5 passed**, 1 suite |
| Spark block | **332 passed, 0 failed** |
| Full log | 50,418,133 bytes, `dc3d39c3f9c2c16514b7ade21d058fbb04df88b25c0eb70db994df27b49c9805` |

Bounded evidence: `raw/gate-command-output.txt`. The earlier run 01 (compile failure) and the
abandoned run 02 (stopped because a review repair changed the tree) are preserved as bounded excerpts
or noted in this record; neither is reported as a pass.

## What is not done

- No live AWS call, no provisioning, no Bedrock invocation, no Neptune or S3 Vectors runtime.
- No deployment; no Docker image, no ECS service, no push.
- The independent read-only review verdict is recorded separately in `review-findings.md`.
- The human decision in `human-gate.md` is the human's to make.
