# Phase 10 decision record

Prepared by the orchestrator, 2026-11-09. A decision here is an implementation choice, not a
human decision. Human-owned decisions belong in `human-gate.md`.

## D1 — HTTP transport: JDK `com.sun.net.httpserver` behind a pure router

**Decision.** Routes are expressed as a pure function
`HttpRequest => HttpResponse`. The deployable adapter is
`com.sun.net.httpserver.HttpServer` from JDK 17.

**Why.**

1. Phase 2 deferred the transport choice to Phase 10 (`build.sbt`, `services` block) but
   did not require a third-party framework.
2. The repository has one JSON library (`uPickle`, obtained transitively from `core`) and a
   deliberately exact version ledger. A framework such as http4s or Pekko would add a
   transitive family (cats-effect / Akka) and a ledger entry for no requirement that this
   phase states.
3. A pure router makes every HTTP behavior testable without a socket, a port, or a flaky
   timeout, and lets the same behavior be served by a different adapter later.

**Alternatives rejected.**

| Option | Why not |
|---|---|
| http4s + Ember | adds cats-effect and a large transitive graph; compile cost |
| Pekko HTTP | adds an actor runtime and a second streaming model |
| Cask | simplest, but still a new ledger entry and its server defaults are opaque |
| A hand-written socket server | more code than the JDK adapter, no benefit |

**Consequence.** The JDK server is not a production edge server. It is bounded by the
service's own body limit, worker pool, queue and deadline, and it is disclosed as a residual
risk. The adapter serves plaintext HTTP and the default bind address is `0.0.0.0`; a deployment
must terminate TLS at its load balancer and must not let the bearer token cross an untrusted
network. Moving to a production adapter changes only the adapter, not the router contract.

## D2 — Service decomposition: one codebase, six roles

**Decision.** A `ServiceRole` selects a route group (`query`, `jobs`, `evidence`, `graph`,
`explain`, `ops`, or `all`). Each role is launched by the same `ServiceMain` with a
different argument and exposes only its routes.

**Why.** The README requires independently scalable services without requiring six
repositories. Role filtering is testable, preserves one writer for the surface, and lets a
deployment scale query and graph processes separately. A later split into separate sbt
modules is a build change, not a route rewrite.

## D3 — Evidence identity is run-scoped

**Decision.** Bundle evidence ids (`EV-metric-1`, …) are unique within a run, not across
runs. The service therefore publishes a registry id `ev-<16 hex>` derived from
`sha256(queryId + "|" + bundleEvidenceId + "|" + index)` and returns both `evidenceId` and
`bundleEvidenceId`.

**Why.** Two runs legitimately reuse `EV-metric-1`. Without a registry id,
`GET /v1/evidence/{id}` would silently return the wrong run's item. The registry is bounded
and expires with the result registry.

## D4 — Synchronous and asynchronous paths share one bounded executor

**Decision.** Both modes run the same `WorkflowGateway`. Sync calls it with the request
deadline; async submits to a worker pool after acquiring a queue permit.

**Why.** The README's fast/slow-path separation is about resource policy, not a different
algorithm. Sharing the gateway means the async result is the same object a sync caller
would have received, and one lifecycle test proves both.

## D5 — Idempotency is request-fingerprint based

**Decision.** `Idempotency-Key` is optional. When present, the store keys on
(principal, key) and compares `sha256(question + "|" + mode)`. A replay returns the stored
2xx response with `Idempotency-Replayed: true`; a different fingerprint returns `409`.

**Why.** Reusing a key with a different body is a client bug, not a cache miss. Returning
the first response would silently answer the wrong question.

## D6 — No chain-of-thought, ever

**Decision.** `/v1/explain/{queryId}` projects only fields already on `AuditRecord`,
`QueryPlan`, `WorkflowResult.stages` and `VerificationReport`. Removed claim ids are
returned; removed claim text is not.

**Why.** The README forbids hidden chain-of-thought, and the Phase 9 audit record has no
field that could hold one. The service does not add one.
