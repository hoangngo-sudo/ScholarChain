# Phase 10 review response and repair record

Owner: `service-engineer` (implementation), assembled by the orchestrator, 2026-11-09.
Review evidence: `review-findings.md` (read-only `code-reviewer`, verdict **REQUEST CHANGES**).

Every finding below names the repair and the test or static evidence that covers it. No accepted
Phase 6/7/8/9 file was edited.

## BLOCKING

### B1 — Idempotency check-then-act race → **REPAIRED**

`IdempotencyStore` now exposes one atomic `reserve(principal, key, fingerprint)` returning
`Reserved`, `Replay`, `Conflict`, or `InProgress`. Exactly one concurrent caller reserves; others
receive `409 IDEMPOTENCY_IN_PROGRESS` (new error code) or replay a completed response. A failed run
calls `release`, so a retry is not permanently blocked.

Evidence: `IdempotencyApiSpec` "concurrent requests with one key execute exactly once" (one blocked
leader, five concurrent followers, exactly one gateway call, then a replay).

## MAJOR

### M1 — Circuit half-open could latch → **REPAIRED**

- `CircuitBreaker.isOpenNow` is a non-consuming fast-fail used by async submission.
- The async worker consumes a probe only when it starts work (`circuit.allow()`), and every outcome
  (success, timeout, downstream failure, shutdown, unexpected `Throwable`) records success or
  failure.
- The synchronous path records failure on `ShuttingDown` and wraps the call so an unexpected
  `Throwable` records failure before propagating.
- `recordSuccess` now happens only after the result is stored.

Evidence: `FailureApiSpec` circuit tests (open, async 503, cooldown probe success) and
`HealthApiSpec` circuit-state test.

### M2 — `depth` accepted and ignored → **REPAIRED (narrowed contract)**

`depth` is fixed at 1 for the current bounded template. `depth=2` and `depth=3` return
`422 UNSUPPORTED_CONSTRAINT`; `depth=1` succeeds. The response reports the actual one-hop depth.
Supporting two hops requires a depth-aware Phase 9 template and is not claimed.

Evidence: `GraphApiSpec` depth assertions.

### M3 — Documented status mapping disagreed with behavior → **REPAIRED (docs aligned)**

Contract chosen: unknown request field is a semantic constraint (`422`); a malformed path value is
`400 INVALID_PATH_PARAMETER`; a non-integer query value is `400 INVALID_PARAMETER`; semantic range
violations are `422`. `ErrorCode.InvalidParameter` was added. `work-order.md` and `status.md` now
state exactly this table, and `ApiContractSpec` asserts every code-to-status row.

Evidence: `ApiContractSpec` status table; `ValidationApiSpec`; `GraphApiSpec`.

### M4 — Contract examples were not producible → **REPAIRED**

- `jobView` keeps `queryId = job-…` because the job id is now stable; the success path no longer
  rewrites `queryId` to the audit id (the audit id is registered as a registry alias instead).
- `graphNeighborhood.nodes` now lists both endpoints of every edge.
- `healthView` includes the `configuration` check the service always emits.
- `ApiContractSpec` adds a live test that runs a real query through `ServiceStack` and compares the
  complete object-key shape of the actual response with the published example.

Evidence: `ApiContractSpec` "the query response example has exactly the field shape a live response
produces".

### M5 — Adapter fallback dropped trace ids → **REPAIRED**

`JdkHttpServer` now builds its fallback through `Router.internalError`, which emits
`X-Request-Id`, `X-Trace-Id`, and both ids in the error body, and records the status. `payloadTooLarge`
does the same.

Evidence: static reading; `ServerAdapterSpec` covers the normal and over-size paths.

### M6 — Focused-test counts had no raw evidence → **REPAIRED (evidence attached)**

After the repaired tree passes, the focused-run and gate summaries are stored under
`docs/agent-runs/phase-10/raw/` as bounded excerpts with command, timestamp, exit code, counts and
the SHA-256 of the full log. The full 50 MB gate log is not committed (see
`git-size-audit.md`, option B).

## MINOR

| Finding | Repair |
|---|---|
| m1 evidence-id collision on identical question + millisecond | `ResultRegistry` adds a monotonic per-store nonce to every evidence-id derivation |
| m2 replay body carried the original ids | Replay re-serialises the stored payload with the current request/trace ids |
| m3 accepted query id changed | Job `queryId` is stable at the job id; the audit id is a registry alias |
| m4 unresolved evidence ids leaked | Claim and verification views emit only ids that resolve in the registry |
| m5 graph fetch ignored configured cap | Fetch and cursor validation both bound by `graphMaxResults` |
| m6 role isolation leaked via 405 | Authorization and role filter run before the method check on every protected route |
| m7 async `Throwable` bypassed the breaker | Every worker outcome records success or failure |
| m8 job capacity could evict a running job | Eviction removes a terminal job only; capacity may temporarily exceed |
| m9 shared stores unverified | `WorkflowGateway` documents the read-only assumption; only the audit sink is wrapped |
| n1 double authentication | `gate` returns the authenticated principal and the route reuses it |
| n2 metrics missed adapter errors | `payloadTooLarge` and `internalError` record status |
| n3 dead over-size header | removed |
| n4 non-canonical paths | a path containing `//` is `404` |
| n5 plaintext HTTP / `0.0.0.0` | disclosed in `decisions.md` D1 as a deployment risk: TLS terminates at the load balancer; the token must not cross an untrusted network |
| n6 token length side channel | both values are SHA-256 hashed before the constant-time compare |
| n7 evidence/node bodies omit ids | headers carry both ids on every response; noted as a shape choice |
| n8 explain on an incomplete job is 404 | accepted: the run does not exist yet; the job endpoint reports `409 JOB_NOT_FINISHED` |

## Residual risks (not defects)

- The JDK HTTP server is not a production edge server; TLS and connection hardening belong to the
  deployment front end (Phase 12+).
- The local runtime is a bounded fixture, not a data claim; live Neptune, S3 Vectors and Bedrock
  remain Phase 12+ dependencies.

## Round 2 re-review and residual repairs

A fresh read-only review returned **APPROVE WITH CONDITIONS**. It closed B1 and every M finding, and
named seven new minor findings (N1–N7). The conditions and repairs:

| Finding | Repair |
|---|---|
| N1 reservation leak when work throws | `execute` releases the reservation in a `catch` around the work; `FailureApiSpec` adds a throw-then-retry test |
| N2 `complete` could evict a pending reservation | eviction skips pending entries and stops if none is evictable |
| N3 async recorded success before storing the result | async worker stores the result and alias before `recordSuccess` |
| N4 async result body reported the audit id | `JobService.result` reports the stable job id; explain echoes the requested id and keeps the audit id in `auditQueryId` |
| N5 config advertised depth 2 | `SCHOLARCHAIN_GRAPH_MAX_DEPTH` now defaults to 1 and accepts 1 only |
| N6 replayed `202` lacked `Location`/`Retry-After` | replay of an accepted response sets both headers |
| N7 evidence excerpt lacked a hash | the focused excerpt records the log SHA-256 and per-suite totals; the final gate excerpt records its own |

Test-adequacy gaps: the N1 throw-then-retry path is now covered; adapter-fallback header behavior
and identical-question/same-clock evidence ids remain static-reading evidence, disclosed in the gate.

Final focused result after these repairs: **59 unit + 5 contract = 64 passed**
(`raw/focused-tests-after-repair.txt`).
