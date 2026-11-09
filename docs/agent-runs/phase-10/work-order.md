# Phase 10 work order — RESTful microservices

Prepared by the orchestrator, 2026-11-09, from the human request that opened Phase 10 and
from `README.md` §"Phase 10: expose the runtime through RESTful microservices"
(lines 1576–1670). This is a planning and ordering record. It is **not** a gate, not an
approval, and not evidence that any route, test or gate ran. The human decision lives only
in `human-gate.md`.

## 0. Baseline

| Item | Value |
|---|---|
| HEAD at Phase 10 start | `ce6dfe7` — `docs(phase-09): record the accepted commit hash in the gate` |
| Phase 9 accepted implementation | `948a473` — `feat(phase-09): add runtime collaboration-analysis agents` (human-accepted, 11/09/26) |
| `origin/master` | `ce6dfe7` — nothing pushed |
| Working tree at start | clean except untracked `.vscode/tasks.json` and `docs/agent-runs/phase-12-prep/`, both excluded by every prior phase |
| Phase 9 decision | APPROVE WITH CONDITIONS (MN, 11/08/26) |
| AWS ingestion | **PENDING — NOT SATISFIED** (`phase-08/pending-aws-ingestion.md`) |
| `DERIVED_FROM` target model | **OPEN** — unchanged by this phase |
| ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** |

Phase 10 **adds** `modules/services/**` and Phase 10 evidence. It edits **no** accepted
Phase 6/7/8/9 source file, no build definition, and no version ledger entry.

## 1. Scope and owner

| Item | Value |
|---|---|
| Sole implementing role | `service-engineer` |
| Write envelope | `modules/services/**` (main, test and contract trees) |
| Read-only inputs | `modules/rag/**` runtime types and `CollaborationWorkflow`; `modules/storage/**` ports and local fakes; `modules/core/**` config contracts; `README.md`; `docs/agents.md`; `docs/agent-runs/phase-09/**` |
| Forbidden | any edit to `modules/core`, `modules/rag`, `modules/storage`, `modules/spark`, `modules/hadoop`, `modules/entity-resolution`, `tests/**`, `build.sbt`, `project/**`, `infra/**`, `.github/**`, `.claude/**`; any AWS provisioning or live AWS call; any push, amend, reset or history rewrite |
| Review | `code-reviewer`, read-only, after implementation and focused tests |
| Human gate | human architect; the orchestrator prepares a draft only |

Every file this phase writes is inside the `service-engineer` envelope
(`modules/services/**`) or is orchestrator-assembled evidence under
`docs/agent-runs/phase-10/**`. No other owner's artifact is touched.

## 2. Reconcile the human plan against the README

The human request lists nine implementation priorities. The README Phase 10 block is
authoritative and adds requirements the list does not name. The reconciliation is:

| Human priority | README requirement | Resolution |
|---|---|---|
| 1. Expose `CollaborationWorkflow` | Query API | `WorkflowGateway` adapter; routes call the real Phase 9 workflow |
| 2. Typed schemas + validation | JSON contracts, typed error model | uPickle wire models; strict decoding; `422` validation |
| 3. Preserve ambiguity, evidence, uncertainty, verification | Explain API; no hidden chain-of-thought | Response carries resolutions, evidence ids, uncertainties and verdicts; explain returns audit fields only |
| 4. Bounds, timeouts, HTTP errors, secure config | Timeouts, bounded retries, circuit breakers, no secrets | Per-request deadline, bounded body/queue, circuit breaker, redacted config |
| 5. Independent deploy/scale | "independently scalable services for queries, evidence, graph exploration, jobs, health, and audit access" | One codebase, six launch roles (`query`, `jobs`, `evidence`, `graph`, `explain`, `ops`) sharing one router; each role exposes only its route group |
| 6. Reuse Phase 9 | — | No planner, retrieval, synthesis or verification logic is copied into the service layer |
| 7. Local integration tests hit the real workflow | End-to-end API test | `CollaborationWorkflowGateway` over a bounded local fixture; one lifecycle test asserts a verified, evidence-backed answer |
| 8. Errors, concurrency, boundaries | Required HTTP behavior + tests | Failure, concurrency and role-boundary suites |
| 9. Independent review + gate | Gate block | Read-only review, then draft gate for the human |

README items with no counterpart in the human list: Jobs API, Graph exploration API,
`/metrics`, pagination/cursoring, idempotency, authentication/authorization, health vs
readiness. All are implemented.

## 3. Transport decision (records `docs/agent-runs/phase-10/decisions.md` D1)

**D1 — Transport is the JDK `com.sun.net.httpserver` adapter behind a pure router.**

- Phase 2 left the transport choice to Phase 10 (`build.sbt`, `services` block).
- The router is transport-agnostic: `HttpRequest → HttpResponse`, no sockets in tests.
- The JDK adapter is shipped with the runtime JDK 17 (`--release 17`), so **no new
  dependency and no version-ledger change** is introduced. That keeps the single JSON
  library (`uPickle`, already transitive from `core`) and the byte-for-byte dependency
  ledger intact.
- Consequence, stated plainly: the JDK server is not a high-performance production
  edge server. It is bounded (body size, worker pool, queue, deadline), and the router is
  the contract a future adapter (http4s/Pekko) can serve without changing routes. This is
  a deliberate trade for dependency discipline and deterministic local tests, and it is
  disclosed as a residual risk in the gate.

## 4. Required surface

| Method | Path | Role group | Auth | Success |
|---|---|---|---|---|
| POST | `/v1/query` | query | bearer | `200` sync answer, `202` async job |
| GET | `/v1/jobs/{jobId}` | jobs | bearer | `200` state |
| GET | `/v1/jobs/{jobId}/result` | jobs | bearer | `200` result, `409` not finished |
| GET | `/v1/evidence/{evidenceId}` | evidence | bearer | `200` provenance |
| GET | `/v1/graph/nodes/{nodeId}` | graph | bearer | `200` node |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | graph | bearer | `200` bounded neighbourhood |
| GET | `/v1/explain/{queryId}` | explain | bearer | `200` audit projection |
| GET | `/healthz` | ops | none | `200` live |
| GET | `/readyz` | ops | none | `200` ready, `503` not ready |
| GET | `/metrics` | ops | none | `200` text when enabled, `404` when disabled |

### Status mapping

| Code | When |
|---|---|
| `200` | success |
| `202` | async query accepted |
| `400` | malformed JSON, malformed path or query parameter |
| `401` | missing/invalid bearer token |
| `403` | missing scope |
| `404` | unknown route, job, query, evidence id or graph node |
| `405` | known path, wrong method |
| `409` | idempotency key reused with a different body; idempotent request in progress; job result not ready |
| `413` | body exceeds the configured bound |
| `415` | body is not JSON |
| `422` | unknown field / unsupported constraint or semantic validation failure |
| `429` | rate limit exceeded or async queue saturated |
| `500` | unexpected internal failure (message never echoes internals) |
| `502` | downstream workflow failure |
| `503` | not ready; circuit open |
| `504` | workflow deadline exceeded |

Every error body carries `requestId` and `traceId`. Every response carries
`X-Request-Id` and `X-Trace-Id`.

## 5. Timeout, retry, circuit policy

| Control | Policy |
|---|---|
| Request body | `SCHOLARCHAIN_MAX_REQUEST_BYTES`, default 65,536; over bound → `413` |
| Query deadline | `SCHOLARCHAIN_QUERY_TIMEOUT_MS`, default 10,000, hard maximum 30,000 |
| Graph call | `SCHOLARCHAIN_GRAPH_TIMEOUT_MS`, default 2,000, capped by `BoundedGraphPort.MaxTimeoutMillis` |
| Graph depth | fixed at 1 by the current bounded `Neighbourhood` template; `depth` other than 1 is `422 UNSUPPORTED_CONSTRAINT` |
| Retries | zero automatic retries on POST (a retry needs an `Idempotency-Key`); at most one bounded retry for read-only graph reads |
| Circuit breaker | opens after `SCHOLARCHAIN_CIRCUIT_FAILURES` consecutive downstream failures (default 3); open for `SCHOLARCHAIN_CIRCUIT_COOLDOWN_MS` (default 15,000); half-open admits one probe |
| Async queue | `SCHOLARCHAIN_JOB_WORKERS` default 2, `SCHOLARCHAIN_JOB_QUEUE` default 8; full queue → `429` |
| Rate limit | `SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE` default 60 per principal; token bucket |

## 6. Security

- Bearer token from `SCHOLARCHAIN_API_TOKEN` only; never from a file in the repo, never
  logged, never echoed. Comparison is constant-time.
- Health and readiness never expose configuration values, endpoints or credentials.
- No stack trace, exception class, file path or secret in any response body.
- Idempotency and result stores are in-memory and bounded; no request body is logged.
- `ServiceConfig.toString` is redacted; a configuration error names the key, never the
  value.

## 7. Orders

| Order | Owner | Deliverable | Acceptance |
|---|---|---|---|
| `P10-1` | `service-engineer` | wire models, strict decoding, typed errors, config | `ValidationApiSpec` |
| `P10-2` | `service-engineer` | auth, request/trace ids, rate limit | `AuthApiSpec` |
| `P10-3` | `service-engineer` | `WorkflowGateway` + real Phase 9 adapter, result registry | `LifecycleApiSpec` |
| `P10-4` | `service-engineer` | query sync/async, idempotency, jobs | `QueryApiSpec`, `AsyncJobApiSpec`, `IdempotencyApiSpec` |
| `P10-5` | `service-engineer` | evidence, graph, explain | `EvidenceApiSpec`, `GraphApiSpec`, `ExplainApiSpec` |
| `P10-6` | `service-engineer` | health, readiness, metrics, roles | `HealthApiSpec`, `BoundaryApiSpec` |
| `P10-7` | `service-engineer` | timeout, downstream failure, circuit, concurrency | `FailureApiSpec`, `ConcurrencyApiSpec` |
| `P10-8` | `service-engineer` | JDK adapter + contract examples | `ServerAdapterSpec`, `ApiContractSpec` |
| `P10-9` | `service-engineer` | focused suites, then `sbt check` | exact counts in `command-output.txt` |
| `P10-10` | `code-reviewer` | read-only review | `review-findings.md` verdict |

## 8. Required tests (README block, mapped)

| README test | Suite |
|---|---|
| Successful synchronous query | `QueryApiSpec` |
| Asynchronous query path | `AsyncJobApiSpec` |
| Invalid JSON | `ValidationApiSpec` |
| Unsupported query constraint | `ValidationApiSpec` |
| Missing evidence | `EvidenceApiSpec` |
| Idempotent repeated request | `IdempotencyApiSpec` |
| Timeout and downstream failure | `FailureApiSpec` |
| Unauthorized request | `AuthApiSpec` |
| Health and readiness distinction | `HealthApiSpec` |
| Full query-to-evidence lifecycle with fakes | `LifecycleApiSpec` |
| (gate) end-to-end API test reaches an evidence-backed answer | `LifecycleApiSpec` against the real `CollaborationWorkflow` |
| Concurrency and service boundaries | `ConcurrencyApiSpec`, `BoundaryApiSpec` |

## 9. Gate

A source-changing agent runs focused suites during implementation and `sbt check` once
against the final tree. The Phase 10 gate additionally requires:

- routes do not embed retrieval algorithms;
- error responses include trace ids;
- health checks expose no secrets;
- request/response examples match contract tests;
- at least one end-to-end API test reaches an evidence-backed answer on bounded fixtures;
- route table, status mapping, timeout policy, dependency graph, authentication method and
  exact test counts are reported.

## 10. AWS readiness carried forward (no live call in this phase)

| Dependency | State after Phase 10 |
|---|---|
| Real Neptune runtime | **OPEN** — local `InMemoryBoundedGraph` only |
| Real S3 Vectors runtime | **OPEN** — Phase 8 adapter exists, not exercised live |
| Real embedding model (Bedrock) | **OPEN** — deterministic local model only |
| Phase 6 Parquet → row-level ingestion | **OPEN** — unchanged |
| S3 bucket architecture decision | **OPEN** — human decision |
| `DERIVED_FROM` target model | **OPEN** — human decision |
| ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** |

## 11. Git safety

- No push. No amend, reset, rebase or history rewrite. The Phase 9 accepted hash
  `948a473` and its record `ce6dfe7` are immutable.
- Before any push, the oversized Phase 9 gate logs must be audited and options reported.
  Measured at Phase 10 start: three tracked blobs of 50,794,998 / 50,538,567 / 50,515,614
  bytes under `docs/agent-runs/phase-09/raw/`; `.git` is 52 MB. Options are recorded in
  `docs/agent-runs/phase-10/git-size-audit.md`; **none is executed without authorization**,
  because every history rewrite would change an accepted hash.
