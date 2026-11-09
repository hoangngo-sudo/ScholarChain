# Phase 10 review findings

Reviewer: `code-reviewer` (read-only). Implementation owner: `service-engineer`.
Report delivered 2026-11-09. Assembled verbatim in substance by the orchestrator; the reviewer
wrote no file.

**Independence disclosure.** Same `deepseek-flash` model family as the implementation. This is
**not** cross-model validation; shared blind spots are possible.

**Verdict: REQUEST CHANGES.**

**Explicit statement from the reviewer.** No tests and no gates were run by the reviewer. Every
statement about behavior is a static reading of source and tests, not command output. The reviewer
could not verify: compilation, the focused test counts, `sbt check`, thread-safety of shared Phase 9
stores, or working-tree cleanliness.

## BLOCKING

### B1 — Idempotency check-then-act race allows double execution
`service/QueryService.scala:129–176`, `core/Stores.scala:34–66`. `lookup` and `store` are each
atomic, but the sequence is not: two concurrent requests with the same key both observe `Miss`,
both run the workflow, and the second overwrites the first. Repair: one atomic reservation.

## MAJOR

### M1 — Circuit breaker half-open can latch permanently
`core/Runtime.scala:54–78`; `QueryService.scala:193–217,227–236`. `allow()` sets
`halfOpenProbeInFlight`; admitted paths that return `NOT_READY`, `QUEUE_SATURATED`, or an unexpected
`Throwable` never record success or failure, so every later `allow()` is false.

### M2 — `depth` is validated but never applied
`http/Router.scala:253–259`, `service/GraphService.scala:54,58,79,160–166`. `depth=2` is accepted,
the template binds only `researcherId` and `limit`, and the response hard-codes `depth: 1`.

### M3 — Documented status mapping disagrees with implementation
`http/Router.scala:322–324,352`, `api/ErrorCode.scala:35`; docs `work-order.md` §4 and `status.md`.
Unknown request field and non-integer query parameter return `422`, while the documents said `400`.

### M4 — Published contract examples are not producible by the service
`src/contract/resources/api-examples.json`. A `SUCCEEDED` job view showed `queryId: job-…` while the
success path rewrote it to `q-…`; graph nodes omitted an edge endpoint; health omitted the
`configuration` check. The contract test only round-tripped JSON.

### M5 — Adapter fallback 500 omits trace identifiers
`http/JdkHttpServer.scala:85–98`. The catch-all wrote a bare body with no `requestId`/`traceId` and
no headers.

### M6 — Focused-test counts have no raw evidence
`docs/agent-runs/phase-10/status.md` asserted 56 + 4 passed; the evidence directory contained no
captured output.

## MINOR

| ID | Finding | Location |
|---|---|---|
| m1 | Evidence-id collision when identical questions share a millisecond | `core/Stores.scala:114–131`, `core/Ids.scala` |
| m2 | Replayed body carries the original request/trace ids | `QueryService.scala:155–173`, `Router.scala:210–214` |
| m3 | Accepted `queryId` changed on job success | `api/Responses.scala:31`, `QueryService.scala:337` |
| m4 | Unresolvable bundle ids can appear in claim evidence | `api/Views.scala:65,113` |
| m5 | Graph fetch used a hard-coded 100; cursor range ignored configured cap | `service/GraphService.scala:58,64,~140` |
| m6 | Role isolation can leak route existence via 405 | `Router.scala:93,96,115,130,149,167` |
| m7 | Async `Throwable` bypasses the breaker; sync `recordSuccess` precedes `registry.put` | `QueryService.scala:384` |
| m8 | `JobStore.create` can evict a running job | `core/Stores.scala:221–225` |
| m9 | Shared Phase 9 stores across concurrent workflows unverified | `WorkflowGateway.scala:60–95`, `LocalRuntime.scala` |

## NIT

n1 double authentication; n2 metrics miss adapter errors; n3 dead over-size header; n4 `//` paths
match; n5 plaintext HTTP and `0.0.0.0` default; n6 token length side channel; n7 evidence/node bodies
omit ids while other bodies include them; n8 explain on an incomplete job returns 404 rather than 409.

## Test-adequacy gaps the reviewer named

Concurrent idempotency; `depth=2` behavior; contract examples vs. live response; circuit
shutdown/queue-saturation probe paths; replay trace-id consistency; identical-question evidence-id
collision; adapter fallback headers; unknown-field status versus documentation.

## Ownership observations

All reviewed production sources are under `modules/services/src/{main,test,contract}`. No
`spark`/`hadoop`/`tests` imports appear in services source. The reviewer could not run `git`, so
working-tree cleanliness, `build.sbt`, and `tests/**` were unverified by inspection.

Repairs and residual risks are recorded in `review-response.md`.
