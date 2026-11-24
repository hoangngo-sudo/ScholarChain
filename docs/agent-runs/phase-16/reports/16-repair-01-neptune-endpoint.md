# Phase 16 repair 01: the Neptune SDK client never received the cluster endpoint

STATUS: COMPLETE

OWNER: storage-engineer (`modules/storage/**`), service-engineer (`modules/services/**`)

Executed by the Claude Code orchestrator session under a **human-approved exception** (2026-11-23,
"Yes, fix Neptune"): the owning specialists bind `deepseek-flash`, which this runtime cannot resolve
(`16A-experiment-engineer-blocked.md`), and the deadline left no time to route the repair through the
Copilot runtime. Recorded as a deviation from the one-owner rule, not hidden.

WORK ORDER: repair of defect 2 in `experiments/evaluation/RUN-REPORT.md` (Order 16-A).

## Evidence of the defect

- `experiments/evaluation/raw/phase16-eval-001/` (frozen): 7 query responses carry
  `graph store 'neptune' is unavailable: execute openCypher query: SdkClientException: Received an
  UnknownHostException`.
- Neptune itself was healthy (agent, read-only, 2026-11-23): cluster `scholarchain-dev-neptune`
  `available`, instance `db.t4g.medium` `available`; task definition `:8` carries
  `SCHOLARCHAIN_NEPTUNE_ENDPOINT=scholarchain-dev-neptune.cluster-crg0usaug8e3.us-east-2.neptune.amazonaws.com`
  and port 8182.
- Cause: `NeptuneSdkRuntime.buildClient(region)` built `NeptunedataClient.builder().region(...).build()`
  with no `endpointOverride`, and `AwsClientFactory.neptune(region)` had no way to pass the endpoint.
  `neptunedata` has no usable regional default for a private cluster, so every graph read resolved a
  host that does not exist. The configured endpoint was loaded and validated but never used.

## Consequence for earlier records

- **The deployed service has never read Neptune** (task definitions `:4` to `:8`). Answers came from the
  S3 NDJSON directory and metric ports; the "coauthors of Nan Guan" smoke tests passed on that data.
- `docs/incidents/2026-11-23-graph-routes-502.md` blamed the depth-2 query text. That diagnosis was
  **wrong**; the 502s have this cause. The incident record is corrected in the same change.
- Elasticity runs 02-04: the query requests returned HTTP 200 without graph evidence; the scaling
  results do not depend on it.

## Change

FILES MODIFIED:
- `modules/storage/src/main/scala/dev/scholarchain/storage/neptune/NeptuneSdkRuntime.scala`: `buildClient(region, endpoint, port)` sets `endpointOverride(https://<endpoint>:<port>)`; new `endpointUri` refuses a blank host, a scheme or path, and a port outside 1..65535
- `modules/services/src/main/scala/dev/scholarchain/services/runtime/AwsClientFactory.scala`: `neptune(region, endpoint, port)`
- `modules/services/src/main/scala/dev/scholarchain/services/runtime/AwsRuntime.scala`: passes `appConfig.neptune.endpoint` and `appConfig.neptune.port`
- `modules/services/src/test/scala/dev/scholarchain/services/runtime/AwsFixture.scala`: the recording factory records the endpoint and port it received
- `modules/services/src/test/scala/dev/scholarchain/services/runtime/AwsRuntimeSpec.scala`: new test
- `modules/storage/src/test/scala/dev/scholarchain/storage/neptune/NeptuneSdkRuntimeSpec.scala`: two new tests

FILES CREATED:
- `docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md`

COMMANDS RUN:
- `sbt "storage/testOnly *NeptuneSdkRuntimeSpec; services/testOnly *AwsRuntimeSpec *RuntimeBootstrapSpec"`
- `bash scripts/build/check.sh`

TEST RESULTS: new tests fail before the change (they call `buildClient(region, endpoint, port)` and
`endpointUri`, which did not exist, so the suites did not compile) and pass after: storage 13/13, services
31/31; full gate recorded in the commit's marker.

VALIDATION RESULTS: **met on 2026-11-24** (task definition `:11`): graph routes 200, and a coauthor query
answers with graph evidence through every workflow stage; details in the last section below.

ASSUMPTIONS: the task's security group already allows 8182 to Neptune (Phase 12 network module).

RISKS: if the VPC or security group blocks 8182, the error changes from `UnknownHostException` to a
timeout; that would be a separate network fix.

MANUAL ACTION REQUIRED: the human builds and pushes the image from the committed tree
(`scripts/build/package-image.sh`, ECR push) and applies the new `image_tag`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: live verification, then the Phase 16 evaluation rerun (`phase16-eval-002`) and the Phase 16 gate.

## Live verification after deployment (task definition `:9`, image `54722d3`, 2026-11-23)

- `/healthz` and `/readyz` 200 on task `c4a66cea…` (`18.191.110.22`).
- The `UnknownHostException` is gone: the client now reaches Neptune. Neptune then refused every path
  query with **HTTP 400** (`graph_check.py`, run by the human):
  `BadRequestException … Unsupported reduce expression . Only 'key <op> other' or 'other <op> key' with
  <op> in {+, *} are supported.` (request id `54d105c5-0b60-bf0e-b445-3ca61a7a9ce3`).
- Route probe (`experiments/elasticity/probe_routes.py`): every graph route 502 in about 0.3 s (a fast
  rejection, not a timeout); the first query after start returned 504, the next 200 with that error in
  its uncertainties.

## Repair 01b: the path key's `reduce` step

`NeptuneBoundedGraph.pathQuery` built `pathKey` with `reduce(key = '', n IN nodes(path) | key + id(n) + '>')`,
two operators in one step. Changed to `key + id(n)`: node ids are fixed-length stable ids, so the
concatenation is unambiguous, and the key is only used to group and order hop rows. New test in
`NeptuneBoundedGraphSpec` checks the emitted text of every path query (direct collaborators, neighbourhood,
shortest path at depths 1-6); it fails on the old text and passes on the new (rag 28/28).

RISK: the rest of this query (`UNWIND range(...)`, list indexing, relationship properties) has never run
against Neptune either; a further incompatibility would show the same way in the live check.

## Live verification after repair 01b (task definition `:10`, image `e3c6618`, 2026-11-24)

- Route probe (human): **every graph route returns HTTP 200** in about 0.2 s: node lookups for a
  62-work and a 2-work researcher, and depth-1 neighbours (7,621 bytes for the best-connected researcher).
  The graph port reads Neptune for the first time on the deployed service.
- Two coauthor queries (`graph_check.py`) returned **HTTP 504 `QUERY_TIMEOUT`**: the workflow's 10 s
  default budget. With real graph evidence the synthesis and verification calls handle much larger
  bundles; before the fix the graph step failed at once and the workflow finished in about 4 s.

## Repair 01c: query budget

`SCHOLARCHAIN_QUERY_TIMEOUT_MS` is now set by Terraform (`var.runner_query_timeout_ms`, default 30000,
the largest value `ServiceConfig` accepts). Configuration only; no code or image change.

## Live verification after repair 01c (task definition `:11`, image `e3c6618`, query budget 30 s, 2026-11-24)

Task `2f9c22a5…` at `52.14.102.177`, `/readyz` 200. Two runs of `graph_check.py` (human), "Who are the
coauthors of Nan Guan?":

| Run | HTTP | Stages | Abstained | Claims | Evidence | Node | Neighbours |
|---|---|---|---|---|---|---|---|
| 1 | 200 | plan, resolve, **graph**, evidence, synthesis, verify, audit | no | 12 | 12 | 200, degree 159 | 200, 11 |
| 2 | 200 | same | no | 11 | 12 | 200, degree 159 | 200, 11 |

Remaining warnings in the answer, both separate known defects (Order 16-A `RUN-REPORT.md`): the metric
store does not map `max-team-size`, and the dataset catalogue renders coverage counts as -1 ("not recorded").

**Result:** the deployed service reads Neptune for the first time; the Graph-RAG query path works end to
end. Every earlier live result (Phase 14-15 smoke tests, elasticity runs, `phase16-eval-001`) was measured
without graph evidence, and is kept as recorded. The Phase 16 evaluation should be re-run (`phase16-eval-002`).
