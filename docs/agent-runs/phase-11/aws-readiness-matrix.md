# Phase 11 AWS readiness matrix

Assembled by the orchestrator, 2026-11-12. **Secondary workstream.** No AWS resource was created,
modified or destroyed; no live AWS call was made; nothing here replaces a Phase 11 P0 acceptance
criterion. Grounded in `docs/agent-runs/phase-12-prep/aws-readiness-plan.md` and
`decision-register.md`.

> **SUPERSEDED 2026-11-12 (human decision):** the approved AI providers are now **Voyage AI** for
text embeddings (`voyage-4-lite`) and **DeepSeek Flash** for answer synthesis. **Bedrock/Titan is
removed** from the architecture — no Bedrock adapter, model-access quota, or Bedrock IAM is required.
The rows below are updated accordingly; row letters A–G are kept for continuity and H is added for
the synthesis provider.

State vocabulary (per human request §12):
**IMPLEMENTED — LOCALLY TESTED** · **DESIGN COMPLETE — AWAITING IMPLEMENTATION** ·
**BLOCKED — HUMAN DECISION** · **REQUIRES LIVE AWS VALIDATION** · **PENDING — NOT SATISFIED**.

| Dep | Item | Current state (Phase 11 exit) | Owner | Required changes | Local test coverage | Completion phase |
|---|---|---|---|---|---|---|
| A | Amazon Neptune runtime | **DESIGN COMPLETE — AWAITING IMPLEMENTATION** | `storage-engineer` | implement `NeptuneRuntime` over `NeptunedataClient` (`startLoaderJob`, `executeOpenCypherQuery`); config-endpoint, SigV4, timeouts, bounded retries; no credentials in source | `RecordingNeptuneRuntime` + `NeptuneGraphAdapterSpec`/`NeptuneCsvSpec` prove adapter logic; real runtime not built | Phase 12 (adapter) / Phase 14 (live load) |
| B | Amazon S3 Vectors runtime | **DESIGN COMPLETE — AWAITING IMPLEMENTATION** | `storage-engineer` | implement `VectorIndexRuntime` over `S3VectorsClient` (`createIndex`, `getIndex`, `putVectors`, `queryVectors`); batch/retry/pagination; preserve the **pinned** embedding dimension (see dimension decision) + key contracts | `RecordingVectorRuntime` + `S3VectorsAdapterSpec`/`VectorBatchPlannerSpec`; real runtime not built | Phase 12 (adapter) / Phase 14 (live) |
| C | Voyage AI embeddings (`voyage-4-lite`) | **DECIDED — AWAITING IMPLEMENTATION** (2026-11-12: replaces Bedrock/Titan) | `rag-engineer` | implement `EmbeddingModel` over the Voyage AI HTTPS API (`/v1/embeddings`, model `voyage-4-lite`, explicit `output_dimension`, `input_type` query/document); credentials from Secrets Manager/env; timeouts + retry on 429/5xx; validate vector length against the index | `LocalDeterministicEmbeddingModel` test double; new client tests to use a recording HTTP transport | Phase 12 (client) / Phase 14 (live) |
| H | DeepSeek Flash answer synthesis | **DECIDED — AWAITING IMPLEMENTATION** (2026-11-12) | `rag-engineer` | implement the Phase 9 `AnswerModel` seam over the DeepSeek Flash chat API; **claim verification is preserved** (every numeric/descriptive claim is still verified against the evidence bundle); credentials from Secrets Manager/env; timeouts + bounded retry | existing `DeterministicAnswerModel` double; new client tests to use a recording HTTP transport | Phase 12 (client) / Phase 14 (live) |
| D | Phase 6 Parquet → row-level ingestion | **DECIDED — AWAITING IMPLEMENTATION** (Option A approved 2026-11-12) | `spark-engineer` (export) + `storage-engineer` (reader) | add NDJSON sibling export (Option A) — additive, preserves Parquet; Phase 6 contract amendment authorised. Storage-side `NdjsonRowSource` already exists. | `NdjsonRowSourceSpec`/`CsvRowSourceSpec` prove reader; the export sibling does not exist yet | Phase 12 |
| E | S3 bucket architecture | **DECIDED — AWAITING TERRAFORM AUTHORING** (4 buckets + 6-prefix map; vector bucket separate, 2026-11-12) | human architect | keep four standard buckets with explicit six-prefix mapping; S3 Vectors vector bucket separate; see `s3-bucket-decision.md` | n/a | Phase 12 |
| F | `DERIVED_FROM` target model | **DECIDED — AWAITING SCHEMA AMENDMENT** (Option C1 `SourceRecord`, 2026-11-12) | human architect + `storage-engineer` | add a `SourceRecord` vertex with stable ids; implement the `NeptuneSchema` amendment + ratify the sixth label in Phase 12; see `derived-from-schema-decision.md` | no Phase 6 rows for `DERIVED_FROM`; nothing at risk today | Phase 12 (amendment) / live graph load |
| G | ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** | `experiment-engineer` | reproducible ingestion procedure + local simulation only; actual ingestion requires an authorised live pilot | `vector-ingestion-prep.md`; local simulation validates logic, **not** the count | Phase 14/15 or approved pilot |

## SDK compatibility notes

- AWS SDK v2 `2.57.3` (`project/Dependencies.scala`) is the single pin. `s3`, `dynamodb`,
  `neptunedata`, `s3vectors` are already Compile deps of `modules/storage` and the module compiles,
  so those artifacts resolve at that version.
- Bedrock is **removed** from the architecture (2026-11-12). Voyage AI and DeepSeek Flash are plain
  HTTPS/JSON providers reached with the JDK `HttpClient` and the existing `uPickle` — **no new
  dependency, no `bedrockruntime` artifact, no version-ledger change**. Outbound egress to
  `api.voyageai.com:443` and `api.deepseek.com:443` is required (see Phase 12 handoff).
- No adapter is described as live-AWS validated. A local fake passing is not acceptance evidence.

## Embedding-dimension decision (must be one value everywhere)

The dimension must be identical across the Voyage request, the five S3 Vectors indexes, stored
vectors and queries. `voyage-4-lite` supports `output_dimension` in **{2048, 1024, 512, 256}** with a
**default of 1024** (Voyage AI model docs, checked 2026-11-12). The current S3 Vectors design assumes
1024.

- **DECIDED 2026-11-12: pin `output_dimension = 1024`.** It is the Voyage default, matches the
  existing five-index schema, and keeps retrieval quality. No index-schema change is needed.
- 256 (the "friend's config") was considered and **not chosen**; it would require updating all five
  `VectorIndexSchema` dimensions, `EmbeddingModelVersion.dimension`, stored vectors and the retrieval
  filter together.

The pinned value (**1024**) is recorded in one place and asserted against every index at ingest time.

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
- **Voyage AI embeddings:** `final class VoyageEmbeddingModel(http: HttpTransport, apiKey: SecretRef,
  modelId: String = "voyage-4-lite", dimension: Int) extends EmbeddingModel`, with
  `version = EmbeddingModelVersion(modelId + "-d" + dimension, dimension, "voyage-4", "voyage-ai")`.
  `embed` → `POST /v1/embeddings` body `{input:[text], model:"voyage-4-lite",
  input_type:"document", output_dimension: dimension}`, decode `data[0].embedding`, assert
  `length == dimension`; map 429/5xx to `SemanticError.ModelUnavailable`, malformed output to
  `SemanticError.ModelOutput`. API key from Secrets Manager/env only.
- **DeepSeek Flash synthesis:** `final class DeepSeekAnswerModel(http: HttpTransport, apiKey:
  SecretRef, modelId: String) extends AnswerModel`. Drafts the answer from the evidence-bundle prompt;
  the Phase 9 `ClaimVerificationAgent` still verifies every numeric and descriptive claim against the
  bundle, so a synthesis error cannot yield an unverified claim. Timeouts + bounded retry. API key
  from Secrets Manager/env only.

All three are unit-testable through the existing abstract seams with a recording client, without any
live call — which is exactly the Phase 11 contract test pattern already used for the fakes.
