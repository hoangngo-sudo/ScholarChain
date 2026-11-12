# Phase 11 AWS readiness matrix

Assembled by the orchestrator, 2026-11-12. **Secondary workstream.** No AWS resource was created,
modified or destroyed; no live AWS call was made; nothing here replaces a Phase 11 P0 acceptance
criterion. Grounded in `docs/agent-runs/phase-12-prep/aws-readiness-plan.md` and
`decision-register.md`.

State vocabulary (per human request §12):
**IMPLEMENTED — LOCALLY TESTED** · **DESIGN COMPLETE — AWAITING IMPLEMENTATION** ·
**BLOCKED — HUMAN DECISION** · **REQUIRES LIVE AWS VALIDATION** · **PENDING — NOT SATISFIED**.

| Dep | Item | Current state (Phase 11 exit) | Owner | Required changes | Local test coverage | Completion phase |
|---|---|---|---|---|---|---|
| A | Amazon Neptune runtime | **DESIGN COMPLETE — AWAITING IMPLEMENTATION** | `storage-engineer` | implement `NeptuneRuntime` over `NeptunedataClient` (`startLoaderJob`, `executeOpenCypherQuery`); config-endpoint, SigV4, timeouts, bounded retries; no credentials in source | `RecordingNeptuneRuntime` + `NeptuneGraphAdapterSpec`/`NeptuneCsvSpec` prove adapter logic; real runtime not built | Phase 12 (adapter) / Phase 14 (live load) |
| B | Amazon S3 Vectors runtime | **DESIGN COMPLETE — AWAITING IMPLEMENTATION** | `storage-engineer` | implement `VectorIndexRuntime` over `S3VectorsClient` (`createIndex`, `getIndex`, `putVectors`, `queryVectors`); batch/retry/pagination; preserve 1024-dim + key contracts | `RecordingVectorRuntime` + `S3VectorsAdapterSpec`/`VectorBatchPlannerSpec`; real runtime not built | Phase 12 (adapter) / Phase 14 (live) |
| C | Bedrock embeddings | **DESIGN COMPLETE — AWAITING IMPLEMENTATION** | `rag-engineer` (client) + `build-engineer` (artifact) | implement `EmbeddingModel` over `bedrockruntime` invoke for `amazon.titan-embed-text-v2:0` (dim 1024); add `"software.amazon.awssdk" % "bedrockruntime" % Dependencies.awsSdk` to `rag` deps; validate dim vs index; handle throttling/timeouts | `LocalDeterministicEmbeddingModel` (test double) + disabled `BedrockEmbeddingModel`; mocked-response tests not yet written | Phase 12 (client) / Phase 14 (live) |
| D | Phase 6 Parquet → row-level ingestion | **DECIDED — AWAITING IMPLEMENTATION** (Option A approved 2026-11-12) | `spark-engineer` (export) + `storage-engineer` (reader) | add NDJSON sibling export (Option A) — additive, preserves Parquet; Phase 6 contract amendment authorised. Storage-side `NdjsonRowSource` already exists. | `NdjsonRowSourceSpec`/`CsvRowSourceSpec` prove reader; the export sibling does not exist yet | Phase 12 |
| E | S3 bucket architecture | **DECIDED — AWAITING TERRAFORM AUTHORING** (4 buckets + 6-prefix map; vector bucket separate, 2026-11-12) | human architect | keep four standard buckets with explicit six-prefix mapping; S3 Vectors vector bucket separate; see `s3-bucket-decision.md` | n/a | Phase 12 |
| F | `DERIVED_FROM` target model | **DECIDED — AWAITING SCHEMA AMENDMENT** (Option C1 `SourceRecord`, 2026-11-12) | human architect + `storage-engineer` | add a `SourceRecord` vertex with stable ids; implement the `NeptuneSchema` amendment + ratify the sixth label in Phase 12; see `derived-from-schema-decision.md` | no Phase 6 rows for `DERIVED_FROM`; nothing at risk today | Phase 12 (amendment) / live graph load |
| G | ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** | `experiment-engineer` | reproducible ingestion procedure + local simulation only; actual ingestion requires an authorised live pilot | `vector-ingestion-prep.md`; local simulation validates logic, **not** the count | Phase 14/15 or approved pilot |

## SDK compatibility notes

- AWS SDK v2 `2.57.3` (`project/Dependencies.scala`) is the single pin. `s3`, `dynamodb`,
  `neptunedata`, `s3vectors` are already Compile deps of `modules/storage` and the module compiles,
  so those artifacts resolve at that version.
- Bedrock needs one artifact the ledger does not yet declare: `bedrockruntime` at the **same**
  `Dependencies.awsSdk` value (no new version value is required). Adding it is a `build.sbt`
  structure change owned by `build-engineer`.
- No adapter is described as live-AWS validated. A local fake passing is not acceptance evidence.

## Why the adapters are not implemented in Phase 11

The existing seams (`NeptuneRuntime`, `VectorIndexRuntime`, `EmbeddingModel`) were deliberately
built so a real runtime is a drop-in. Implementing one requires (a) exact SDK request/response field
names verified against the SDK jars, and (b) the only meaningful acceptance — a live call — which
Phase 11 is forbidden to make. Shipping an SDK adapter that compiles but has never touched a live
service, and that could not be offline-verified against the SDK API surface in this environment,
would trade a small gain for a real risk of a broken adapter presented as "implemented". The
deliberate Phase 11 outcome is therefore a **precise implementation design** (below) rather than
unverified code, with the class recorded honestly as DESIGN COMPLETE — AWAITING IMPLEMENTATION.

### Implementation design (for Phase 12, `storage-engineer` / `rag-engineer`)

- **Neptune:** `final class NeptuneSdkRuntime(client: NeptunedataClient, config: StorageConfig)
  extends NeptuneRuntime`. `startBulkLoad` → `StartLoaderJobRequest` (source = the `s3://` URL,
  format = `csv`, mode = `merge`, region from config, an IAM role ARN sourced from Secrets Manager /
  env — never a literal); `query` → `ExecuteOpenCypherQueryRequest`, map rows to `Row`. Timeouts and
  bounded retries wrap the client; errors map to `StorageError.BackendUnavailable` for transient
  failures only.
- **S3 Vectors:** `final class S3VectorsSdkRuntime(client: S3VectorsClient, config: StorageConfig)
  extends VectorIndexRuntime`. `ensureIndex`/`describeIndex` → `CreateIndex`/`GetIndex`;
  `putBatch` → `PutVectors` (≤ configured batch); `query` → `QueryVectors`, mapping
  `VectorMatch(key, distance, metadata)`. Retry reuses `S3VectorsAdapter`'s transient classification.
- **Bedrock:** `final class BedrockEmbeddingModel(client: BedrockRuntimeClient, modelId: String,
  region: String) extends EmbeddingModel`, `version = EmbeddingModelVersion(modelId, 1024,
  "titan-embed-text-v2", "amazon-bedrock")`. `embed` → InvokeModel with the Titan v2 JSON body,
  decode `embedding`, assert length 1024, map throttling/model errors to
  `SemanticError.ModelUnavailable`/`ModelOutput`. Credentials only through the default provider
  chain.

All three are unit-testable through the existing abstract seams with a recording client, without any
live call — which is exactly the Phase 11 contract test pattern already used for the fakes.
