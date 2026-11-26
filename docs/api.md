# API route reference

Owner: `documentation-engineer`. This page is the route reference for the REST service in
`modules/services`. It is read from the router and the wire types, not from a running deployment:
`modules/services/src/main/scala/dev/scholarchain/services/http/Router.scala`,
`modules/services/src/main/scala/dev/scholarchain/services/http/ServiceRole.scala`,
`modules/services/src/main/scala/dev/scholarchain/services/api/Wire.scala`,
`modules/services/src/main/scala/dev/scholarchain/services/api/ApiError.scala`,
`modules/services/src/main/scala/dev/scholarchain/services/auth/ApiAuth.scala`, and
`modules/services/src/contract/resources/api-examples.json`.

The deployed role is `all`, so every route below is exposed by the runner. A different role is a
launch-time filter over the same route table: a route outside the role's group returns 404, not
403.

## 1. Authentication and roles

- Authentication is one bearer token in `Authorization: Bearer <token>`. The comparison is
  constant-time over SHA-256 digests; a missing, malformed or wrong token is the same
  undifferentiated 401 response. The 401 carries `WWW-Authenticate: Bearer`.
- The deployment token holds every scope: `query:read`, `evidence:read`, `graph:read`,
  `explain:read`, `jobs:read`.
- A missing scope is 403 FORBIDDEN. A route outside the service role's group is 404 NOT_FOUND.
- `/healthz`, `/readyz` and `/metrics` are not authenticated; they are available only when the
  service role includes the `ops` group, which the deployed `all` role does.
- Every response carries `X-Request-Id` and `X-Trace-Id`.

Service role groups (`ServiceRole`): `all`, `query`, `jobs`, `evidence`, `graph`, `explain`, `ops`.

## 2. Common behaviour

- Content type: request bodies must be `application/json` (415 UNSUPPORTED_MEDIA_TYPE otherwise);
  responses are `application/json` except `/metrics`.
- Query-string parameters: every route rejects unknown parameters with 422
  UNSUPPORTED_CONSTRAINT, except `GET /v1/graph/nodes/{id}/neighbors`, which accepts `depth`,
  `limit`, `cursor` and `edgeTypes`.
- A duplicated slash in the path (`//`) is 404.
- Errors use one envelope:

```json
{
  "error": {
    "code": "UNAUTHORIZED",
    "message": "a valid bearer token is required",
    "requestId": "req-aaaaaaaaaaaaaaaaaaaa",
    "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
    "details": []
  }
}
```

## 3. Route table

| Method | Path | Auth | Scope | Role group | Success | Notes |
|---|---|---|---|---|---|---|
| GET | `/healthz` | none | none | ops | 200 | liveness |
| GET | `/readyz` | none | none | ops | 200 or 503 | readiness, checks in the body |
| GET | `/metrics` | none | none | ops | 200 text | 404 when metrics are disabled |
| POST | `/v1/query` | bearer | `query:read` | query | 200 or 202 | synchronous or asynchronous query |
| GET | `/v1/jobs/{jobId}` | bearer | `jobs:read` | jobs | 200 | job status |
| GET | `/v1/jobs/{jobId}/result` | bearer | `jobs:read` | jobs | 200 | result of a succeeded job |
| GET | `/v1/evidence/{evidenceId}` | bearer | `evidence:read` | evidence | 200 | one evidence item |
| GET | `/v1/graph/nodes/{nodeId}` | bearer | `graph:read` | graph | 200 | one researcher node |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | bearer | `graph:read` | graph | 200 | bounded neighbourhood |
| GET | `/v1/explain/{queryId}` | bearer | `explain:read` | explain | 200 | plan, stages, verification, counters |

Any other path is 404. A known path with the wrong method is 405 with an `Allow` header.

## 4. POST /v1/query

Request:

```json
{
  "question": "Who are the coauthors of Nan Guan?",
  "mode": "sync"
}
```

| Field | Required | Values |
|---|---|---|
| `question` | yes | non-empty string |
| `mode` | no | `sync` (default) or `async` |

Unknown fields are rejected with 422 UNSUPPORTED_CONSTRAINT rather than ignored. An empty body or
invalid JSON is 400 INVALID_JSON. A body over the configured bound is 413 PAYLOAD_TOO_LARGE. A
query string on this route is 422.

Idempotency:

- Optional `Idempotency-Key` header, 8 to 128 characters of letters, digits, `-`, `_` or `:`.
- The key is scoped to the authenticated subject and a fingerprint of `(question, mode)`.
- A repeat with the same key and same body replays the stored response with
  `Idempotency-Replayed: true` and new request and trace ids.
- Same key, different body: 409 IDEMPOTENCY_CONFLICT.
- Same key while the first request is still running: 409 IDEMPOTENCY_IN_PROGRESS.
- Entries live 300,000 ms; the store holds 512 entries.

Synchronous response (200), abbreviated:

```json
{
  "queryId": "q-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "status": "completed",
  "answer": {
    "text": "Ada Lovelace has 24 publications.\n",
    "abstained": false,
    "claims": [
      {
        "claimId": "C1",
        "claimType": "metric",
        "text": "Ada Lovelace has 24 publications.",
        "value": "24",
        "subjectId": "sch1:...",
        "evidenceIds": ["ev-0123456789abcdef"],
        "measure": "publication-count",
        "verdict": "VERIFIED"
      }
    ],
    "removedClaimIds": [],
    "uncertainties": [],
    "allVerified": true
  },
  "plan": {
    "operation": "collaboration-counts",
    "researcherNames": ["Ada Lovelace"],
    "yearWindow": null,
    "comparisonWindow": null,
    "topic": null,
    "venue": null,
    "institution": null,
    "rankingMetric": "publication-count",
    "topK": 10,
    "rejected": []
  },
  "resolutions": [
    {
      "name": "Ada Lovelace",
      "status": "resolved",
      "canonicalId": "sch1:...",
      "displayName": "Ada Lovelace",
      "confidence": 0.97,
      "candidates": [],
      "reason": null
    }
  ],
  "stages": ["plan", "resolve", "metrics", "evidence", "synthesis", "verify", "audit"],
  "evidenceIds": ["ev-0123456789abcdef"],
  "verificationStatus": "verified",
  "auditPersisted": true,
  "requestId": "req-aaaaaaaaaaaaaaaaaaaa",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

`verificationStatus` is the verifier's outcome string. The recorded live runs show `verified` and
`unverified` (`docs/evaluation.md` section 3.3). An abstained answer still returns 200; abstention
is a result, not an HTTP error.

Asynchronous response (202):

```json
{
  "queryId": "job-aaaaaaaaaaaaaaaaaaaa",
  "jobId": "job-aaaaaaaaaaaaaaaaaaaa",
  "status": "QUEUED",
  "submittedAtEpochMillis": 1762560000000,
  "statusUrl": "/v1/jobs/job-aaaaaaaaaaaaaaaaaaaa",
  "resultUrl": "/v1/jobs/job-aaaaaaaaaaaaaaaaaaaa/result",
  "requestId": "req-aaaaaaaaaaaaaaaaaaaa",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

The 202 carries `Location: <statusUrl>` and `Retry-After: 1`.

Status codes for this route: 200, 202, 400, 401, 403, 404 (route filtered by role), 405, 409, 413,
415, 422, 429, 500, 502, 503, 504. See section 7.

## 5. Read routes

### 5.1 GET /v1/evidence/{evidenceId}

Returns one evidence item. `evidenceId` must be an `ev-` id returned in a query response; an
unknown id is 404. Shape:

```json
{
  "evidenceId": "ev-0123456789abcdef",
  "bundleEvidenceId": "EV-metric-1",
  "queryId": "q-...",
  "kind": "metric",
  "deterministic": true,
  "subjectId": "sch1:...",
  "label": "publication-count",
  "value": "24",
  "provenance": "metric store run=phase10-local-001 metricVersion=phase-06-s14-metrics-1",
  "supportingWorkIds": [],
  "declaredValues": [{ "measure": "publication-count", "value": "24" }],
  "sourceUri": null
}
```

### 5.2 GET /v1/graph/nodes/{nodeId}

Returns `{ "nodeId": "sch1:...", "displayName": "...", "degree": 2 }`. An unknown node is 404.

### 5.3 GET /v1/graph/nodes/{nodeId}/neighbors

Query parameters:

| Parameter | Default | Meaning |
|---|---|---|
| `depth` | 1 | must be exactly `1`; any other integer is refused with 422 UNSUPPORTED_CONSTRAINT |
| `limit` | 20 (capped by `graphMaxResults`, 100) | maximum neighbours |
| `cursor` | none | continuation token from `nextCursor` |
| `edgeTypes` | none | comma-separated list; `COAUTHORED_WITH` is the deployed edge type |

Response: `nodeId`, `depth`, `edgeTypes`, `nodes`, `edges`, `truncated`, `timedOut`,
`nextCursor`, `requestId`, `traceId`. Each edge carries `fromId`, `fromName`, `toId`, `toName`,
`weight`, `years` and `supportingWorkIds`. An unknown node is 404. A non-integer `depth` or `limit`
is 400 INVALID_PARAMETER. An unknown parameter is 422. A graph store failure is 502
DOWNSTREAM_FAILURE; a graph call over the 2,000 ms timeout is a failure the service reports as a
bounded result (`timedOut` true) or as a store failure, depending on the port.

Depth is bounded to one hop by the service itself: `GraphService.validateDepth` accepts `1` and
refuses every other integer with 422 UNSUPPORTED_CONSTRAINT
(`modules/services/src/main/scala/dev/scholarchain/services/service/GraphService.scala:103-111`).
The configuration field `graphMaxDepth` is not consulted on this path. It defaults to `2` in the
local configuration (`ServiceConfig.scala:80`). The environment parser accepts only `1`:
`SCHOLARCHAIN_GRAPH_MAX_DEPTH` is parsed with minimum 1 and maximum 1 (`ServiceConfig.scala:165`),
and any other value appends a problem (`ServiceConfig.scala:104`, in the integer parser at
`:97-107`) so configuration loading returns `Left(problems)` (`ServiceConfig.scala:171-172`) and
startup fails; the parser does not clamp. The deployed maximum and the hardcoded request bound
therefore agree. A request with a non-integer `depth` fails earlier in the router as 400
INVALID_PARAMETER.

### 5.4 GET /v1/explain/{queryId}

Returns the stored plan, rendered plan, stages, prompt versions, model versions, evidence ids,
score components, counters, per-claim verification outcomes, verification status, removed and
weakened claim ids, abstention flag, audit flag and latency. Unknown query is 404.

### 5.5 GET /v1/jobs/{jobId} and GET /v1/jobs/{jobId}/result

`jobId` status values: `QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`, `TIMED_OUT`. The status view
carries `submittedAtEpochMillis`, `startedAtEpochMillis`, `completedAtEpochMillis`, `stage`,
`error` (`code`, `message`) and `resultUrl` when the job succeeded.

The result route returns the query result. A job that has not finished is 409 JOB_NOT_FINISHED; a
job that did not succeed is 409 JOB_NOT_SUCCEEDED. An unknown job is 404.

### 5.6 Health routes

`GET /healthz` returns a liveness view. `GET /readyz` returns 200 when the checks pass and 503
NOT_READY otherwise; the body lists checks such as `configuration`, `workflow` and
`workflow.circuit`. `GET /metrics` returns text metrics when `metricsEnabled` is true; otherwise
the route is 404. The deployed service has metrics disabled by default.

## 6. Idempotency and asynchronous jobs, in order

1. The caller sends `POST /v1/query` with an optional `Idempotency-Key`.
2. The router authenticates, authorizes, rate-limits, validates the key and reserves it.
3. Synchronous mode runs the workflow inside the request and returns 200. Asynchronous mode queues
   a job and returns 202 with `statusUrl` and `resultUrl`.
4. The caller polls `statusUrl` with `Retry-After` spacing, then reads `resultUrl`.
5. The reserved key is completed with the 200 or 202 body; a replay returns that body with
   `Idempotency-Replayed: true`.
6. If the request fails, the reservation is released, so a retry with the same key is allowed.

## 7. Error codes and HTTP statuses

The mapping is asserted by `ApiContractSpec` in `modules/services/src/contract/scala/dev/scholarchain/services/ApiContractSpec.scala`:

| Code | HTTP | Meaning |
|---|---|---|
| INVALID_JSON | 400 | body is empty or not valid JSON |
| INVALID_PARAMETER | 400 | a query parameter is not an integer |
| INVALID_PATH_PARAMETER | 400 | a path parameter is malformed |
| UNAUTHORIZED | 401 | missing, malformed or wrong bearer token |
| FORBIDDEN | 403 | token lacks the route's scope |
| NOT_FOUND | 404 | unknown route, node, evidence, job or query |
| METHOD_NOT_ALLOWED | 405 | wrong method; `Allow` header is set |
| IDEMPOTENCY_CONFLICT | 409 | same key, different body |
| IDEMPOTENCY_IN_PROGRESS | 409 | same key, first request still running |
| JOB_NOT_FINISHED | 409 | result requested before completion |
| JOB_NOT_SUCCEEDED | 409 | result requested for a failed or timed-out job |
| PAYLOAD_TOO_LARGE | 413 | body over the configured bound |
| UNSUPPORTED_MEDIA_TYPE | 415 | body is not `application/json` |
| UNSUPPORTED_CONSTRAINT | 422 | unknown field, unknown parameter, unsupported mode, or a graph `depth` other than 1 |
| VALIDATION_FAILED | 422 | a required field is missing or invalid |
| RATE_LIMITED | 429 | per-subject rate limit exceeded |
| QUEUE_SATURATED | 429 | asynchronous queue is full |
| INTERNAL_ERROR | 500 | unexpected server failure |
| DOWNSTREAM_FAILURE | 502 | a store or provider call failed |
| NOT_READY | 503 | readiness check failed |
| CIRCUIT_OPEN | 503 | workflow circuit is open |
| QUERY_TIMEOUT | 504 | query exceeded its budget |
| JOB_TIMED_OUT | 504 | asynchronous job exceeded its budget |

## 8. Limits that affect callers

| Limit | Value |
|---|---|
| Requests per minute per subject | 60 deployed |
| Query budget | 30,000 ms deployed |
| Request body | 65,536 bytes default; 1,048,576 absolute ceiling |
| Idempotency key | 8 to 128 characters |
| API token | at least 16 characters |
| Job workers / queue | 2 / 8 |

Full limits and sources are in `docs/service-limits.md`.

## 9. Contract tests

`ApiContractSpec` round-trips every published example through the codecs, checks that every error
code maps to its documented status, checks the example field shape against a live local response,
and checks that an error message never contains a token value. A codec change without an example
change, or the reverse, fails that test.
