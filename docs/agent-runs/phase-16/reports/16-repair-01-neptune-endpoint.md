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

VALIDATION RESULTS: live verification after the new image is deployed: `GET /v1/graph/nodes/<id>` and a
coauthor query must return graph evidence instead of `UnknownHostException`; recorded below when run.

ASSUMPTIONS: the task's security group already allows 8182 to Neptune (Phase 12 network module).

RISKS: if the VPC or security group blocks 8182, the error changes from `UnknownHostException` to a
timeout; that would be a separate network fix.

MANUAL ACTION REQUIRED: the human builds and pushes the image from the committed tree
(`scripts/build/package-image.sh`, ECR push) and applies the new `image_tag`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: live verification, then the Phase 16 evaluation rerun (`phase16-eval-002`) and the Phase 16 gate.
