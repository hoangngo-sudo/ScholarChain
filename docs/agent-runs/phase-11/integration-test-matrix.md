# Phase 11 integration test matrix

Assembled by the orchestrator, 2026-11-12. Records what the Phase 11 tests actually exercise. Every
test below lives in `tests/src/test/scala/dev/scholarchain/tests/phase11/` unless stated.

Legend — component provenance:
- **REAL** — production code, unmodified.
- **FIX** — a local, hand-built fixture (not a dataset reading).
- **FAKE** — a documented test double (e.g. the deterministic hashing embedding).
- **NONE** — boundary not exercised; recorded as a gap.

| # | Boundary (human request §3) | Production components (REAL) | Fixture / fake | Test | Status |
|---|---|---|---|---|---|
| I1 | Phase 6 analytics outputs → Phase 7 storage contracts | `LoadResult`, `VectorPlan` reconciliation identities | synthetic counts | `Phase11StorageContractSpec` (2 tests) | PARTIAL — unit of the reconciliation *types*, not a Phase 6 export or Phase 7 loader (gap G3) |
| I2 | Phase 7 storage ports → Phase 8 semantic retrieval | `VectorStore.query`, `VectorMatch` metadata association | FAKE `InMemoryVectorStore` (a `storage/.../fake/` double, not production) | `Phase11VectorPortSpec` (1 test) | PASS |
| I3 | Phase 8 retrieval → Phase 9 runtime agents | `CollaborationWorkflow` stages (`semantic` stage present in the plan) | FAKE deterministic embedding; FIX directory | `Phase11IntegrationSpec` (via workflow through stack) | PARTIAL — see gap G1 |
| I4 | Phase 9 `CollaborationWorkflow` → Phase 10 `WorkflowGateway` | `CollaborationWorkflowGateway` over `LocalRuntime.workflowFactory` | FIX | `Phase11IntegrationSpec` (I5) | PASS |
| I5 | REST → routing → auth → workflow → verification → audit | `ServiceStack`, `Router`, `ApiAuth`, gateway, `SynchronizedAuditStore`, `ClaimVerificationAgent` | FIX | `Phase11IntegrationSpec` "I5/I8" | PASS |
| I6 | Async submit → completion → result → explain | `AsyncQueryRunner`, `JobService`, `ResultRegistry`, `ExplainService` | FIX | `Phase11IntegrationSpec` "I6" | PASS |
| I7 | Resolution, ambiguity, filters, graph metrics, community evidence | `ResearcherResolverAgent`, `CollaborationMetricsAgent`, `CommunityAnalystAgent`, `PathFinderAgent`, `GraphService` | FIX | `Phase11IntegrationSpec` "I7" (unknown researcher, graph neighborhood, parameter rejection) | PARTIAL — see gap G2 |
| I8 | Trace / query / evidence / claim / audit consistency | whole stack | FIX | `Phase11IntegrationSpec` "I5/I8" | PASS — see observation O1 |

## Coverage statement

- **Real vs fake:** the HTTP surface, router, authentication, workflow adapter, Phase 9 agents and
  Phase 7 in-memory ports are **real production code**. The researcher directory, metrics, graph and
  community stores are a **hand-built three-researcher fixture** (`LocalRuntime`), explicitly not a
  dataset reading. The embedding model is the **deterministic hashing test double**.
- **No end-to-end data ingestion is claimed.** The Parquet→row-level boundary remains unsupported
  until the Dependency D decision is authorised (`parquet-ingestion-analysis.md`). No test asserts
  ingestion of a real dataset.
- **No AWS integration is claimed.** No test contacts Neptune, S3 Vectors, Voyage AI, DeepSeek, DynamoDB or S3.

## Gaps and observations

- **G1 (I3, partial).** Retrieval→runtime is proven at the port boundary (I2) and the workflow runs
  the `semantic` stage, but the fixture vector store is empty, so no semantic hit reaches a claim.
  A populated semantic-context fixture would strengthen I3; deferred because building compliant
  vector metadata (documentType→entity mapping, `textRef`, `textHash`, `modelVersion`) is
  Phase 8-owned fixture work, not a Phase 11 test-tree change.
- **G2 (I7, partial).** Ambiguity abstention and graph-neighborhood bounds are proven; a positive
  community-evidence binding (bridge record → numeric claim) is covered by the existing module
  suites (`modules/rag/src/test`, `modules/spark/src/test`) rather than duplicated here.
- **G3 (I1, partial).** I1 exercises the reconciliation *types* (`LoadResult`, `VectorPlan`) with
  synthetic counts; it does not read a Phase 6 Parquet export or run a Phase 7 loader. The negative
  case asserts the defensive helper `requireReconciled` throws — production returns a typed error,
  so that assertion is about the type contract, not a live loader. A true Phase 6→7 row path needs
  the Dependency D NDJSON sibling (blocked on a human decision).
- **O1 (I8 observation, not a defect).** In **async** mode the public identifier is `job-…`
  (`QueryAcceptedResponse.queryId`, `JobView.queryId`, `QueryResponse.queryId` from the result
  endpoint, and `ExplainView.queryId`), while `ExplainView.auditQueryId` is the internal `q-…`
  workflow id. Both are consistent and both are resolvable; the wire deliberately exposes
  `auditQueryId` as a distinct field. In **sync** mode the two coincide. This is recorded so a
  reader does not mistake the divergence for an inconsistency.
