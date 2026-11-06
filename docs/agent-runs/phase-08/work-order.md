# Phase 8 work order — embeddings and S3 Vectors

Status: **PREPARED** by the orchestrator, 2026-11-05. This is **not** a ratification
record and records no human decision.

Baseline: HEAD `4b4430d` ("docs(phase-07): record the human's acceptance of the
phase-7 commit"), working tree clean except the untracked `.vscode/tasks.json` that every
previous phase excluded. `origin/master` is at the same commit and nothing was pushed.

Phase 7 is accepted **with conditions** (human gate, hand-filled 11/05/26, decision
APPROVE WITH CONDITIONS, accepted commit `e0788650bd554522492850f845ab27e042ae7bed`).

## Authority

- Assignment: `README.md` "Phase 8: create embeddings and populate S3 Vectors"
  (lines 1434-1495), including its five required indexes and its gate.
- Ownership (`docs/agents.md` matrix):
  - `storage-engineer` owns `modules/storage/**` (adapters, loaders, contract tests,
    bounded load test).
  - `rag-engineer` owns `modules/rag/**` (retrieval, evidence, prompts, retrieval
    evaluation).
  - `build-engineer` owns `build.sbt` and `project/**` except version values.
  - `dependency-updater` owns version values in `project/Dependencies.scala`.
  - `test-engineer` owns `tests/**`.
  - `documentation-engineer` owns general docs and the final report.
  - `code-reviewer` is read-only.
  - `infra-engineer` owns `infra/terraform/**`; this phase creates **no**
    infrastructure.
- Constitution: `CLAUDE.md` — one writer per artifact, provenance, definition of done
  (`bash scripts/build/check.sh`), no self-ratification, destructive AWS operations
  blocked by hooks.

## Phase 7 conditions carried into Phase 8 (not reinterpreted)

1. Scoped round-3 confirmation review of the `DERIVED_FROM`/opaque-endpoint repair is
   complete; it is **not** reopened here. Phase 8 adds no Neptune writes.
2. Live AWS conformance remains **out of scope** until infrastructure is separately
   authorised. Phase 8 therefore performs **no** live S3 Vectors ingestion, no Bedrock
   call, no S3 write, and no DynamoDB write. The AWS ingestion half of the README work
   order is recorded as **PENDING, NOT SATISFIED** in
   `docs/agent-runs/phase-08/pending-aws-ingestion.md`.
3. A row-level handoff (Phase 7 Option A) requires a separate Phase 6 amendment and is
   **not** authorised. Phase 8 consumes deterministic fixtures, not Phase 6 Parquet.
4. The unresolved `DERIVED_FROM` target-model question stays open for the live-loading
   phase. Phase 8 does not touch it and does not claim it closed.

Additional inherited limitations that Phase 8 does **not** claim to close: live AWS
untested, OpenSearch omitted, Phase 6 obligations E7 / `per-work-self-join` / M3 / n3,
and `DynamoAttributes.fromAttributeValue` null mapping.

## Definition of done for this phase

- `bash scripts/build/check.sh` exit 0, run once per supervised gate, not repeated after
  every edit. One supervised build at a time.
- Every new behaviour has a test that fails before the change (fixtures are
  deterministic; no clock, randomness, locale or host name enters a rendered document or
  a vector key).
- No commit, push, deployment, AWS mutation or human-gate approval without explicit
  human authorization.

## Interface contract (fixed before any order starts)

The dependency direction is `rag -> storage -> core`. `storage` must not depend on
`rag`. Therefore `storage` owns generic ingestion primitives and `rag` composes them.

### `modules/storage` — package `dev.scholarchain.storage.embedding`

| File | Responsibility |
|---|---|
| `EmbeddingFingerprint.scala` | `EmbeddingFingerprint(textHash, modelVersion, vectorKey)` and the content-version formula `<modelVersion>-<textHash.take(16)>`. |
| `EmbeddingMetadata.scala` | Closed metadata bundle (vector key, entity id/kind, document type, source dataset, model version, text hash, run id, year window, topic id, institution id) plus `toVectorMetadata`, validated against `VectorMetadataPolicy` and each index's allowed keys. |
| `ContentHashLedger.scala` | Port + in-memory + ordinary-S3-backed (JSON lines under the `semantic-context` prefix) dedup ledger. Skip iff `textHash` **and** `modelVersion` match; re-embed when the model version changes; new text is a new vector key. |
| `SemanticDocumentStore.scala` | Writes rendered text to ordinary S3 under `semantic-context/<dataset>/run=<runId>/v=<modelVersion>/<docType>-<docId>.txt` (one single-segment file name, S3-safe), returns the object key + SHA-256; `fetch` verifies the stored hash. |
| `EmbeddingRunLedger.scala` | Writes a `RUN#<runId>` `META` row and one `STAGE#embedding` row carrying attempts, retries, written, skipped, rejected, failures and model version, through the `KeyValueStore` port. Explicit timestamps are supplied by the caller. |
| `EmbeddingWorkQueue.scala` | Manifest-driven, bounded planning: validates items, partitions into `toEmbed` (bounded batches of `batchSize`), `skippedUnchanged`, `rejected`, and proves `offered = toEmbed + skippedUnchanged + rejected`. |
| `VectorIndexSchema` (edit) | Extend each index's `allowedMetadataKeys` with the Phase 8 metadata keys. Do not change the five index names, dimensions or document types. |

### `modules/rag` — package `dev.scholarchain.rag.semantic`

| File | Responsibility |
|---|---|
| `SemanticDocument.scala` | Closed input records for researcher, community, paper, collaboration path and topic/institution summary; `SemanticDocument` with deterministic chunks. |
| `DeterministicRenderers.scala` | Templates for researcher profile, community profile, collaboration path, representative-paper summary and topic/institution summary. Sorted inputs, fixed separators, no clock, no randomness. Metric values are **quoted** from the supplied metric rows and labelled as stored values. |
| `ChunkingPolicy.scala` | Deterministic paragraph/sentence-boundary chunking with overlap, minimum size, stable chunk ids `<docId>-c<index>` (no `#`, so the id is usable in an S3 file name) and per-chunk hash. |
| `EmbeddingModel.scala` | `EmbeddingModelVersion(id, dimension, family, provider)`, an `EmbeddingModel` port, `LocalDeterministicEmbeddingModel` (documented **test double**, hashing trick over word unigrams/bigrams, L2-normalised) and a declared-but-disabled Bedrock model descriptor whose `embed` returns `ModelInvocationDisabled` without any network call. |
| `SemanticContext.scala` | Compact synthesis-agent context: ordered items with vector key, entity id, document type, text pointer, text hash, model version, score and year window; a fixed exactness banner stating that counts, shortest paths, components and bridge metrics come from metric/graph stores, never from vector similarity. |
| `SemanticIngestionPipeline.scala` | Composes rendering, chunking, the embedding model, the storage work queue, the content-hash ledger, the semantic-document store, the run ledger and the existing `VectorStore.upsert`. Bounded; no live AWS. |
| `RetrievalService.scala` | Query `VectorStore`, map hits to `SemanticContext`, resolve text through the S3 pointer. |
| `src/test/.../semantic/**` | Determinism, chunking, dedup, retry, key/text binding and neighbor tests. |
| `src/contract/.../semantic/**` | Retrieval contract suite with known expected neighbors. |

## Gate mapping (README line 1488)

| Gate item | Mechanism |
|---|---|
| Same vector key cannot silently refer to different text | Vector key = `kind#sch1:<id>#<modelVersion>-<textHash16>`; ledger refuses a key whose recorded `textHash` differs; metadata carries `textHash` and a test asserts fetch-through-pointer hash equality. |
| Embedding model version is stored | `modelVersion` metadata key on every vector, plus run-ledger stage row. |
| Source text / profile fetchable via ordinary S3 pointer | `textRef` on every Phase 8 record; `SemanticDocumentStore.fetch` + hash check. |
| Retrieval smoke tests pass | `rag` contract suite with fixtures and known expected neighbors. |
| Exact counts/paths/components/bridges from graph or metric stores | `SemanticContext` has no metric fields; renderers only quote supplied stored values; exactness banner test. |
| Cost and object counts reported | `reports/S2b-rag-report.md` states per-index vector counts, document counts, chunk counts and the measured ordinary-S3 text-object count; `reports/S1a-storage-report.md` states ledger-object counts. **No cost figure is measured or modeled**, so this item is **partially unsatisfied**; live throughput, latency and cost are **PENDING**. |

The README lists the vector key among the stored metadata fields. The implementation stores
it as the **record key** (`VectorRecord.key`), which is the S3 Vectors identity, and stores
`textHash` and `modelVersion` as metadata. The key is therefore present on every record and
returned on every hit (`VectorMatch.key`), but it is not duplicated as a metadata pair.

## Orders

| Order | Owner | Scope |
|---|---|---|
| S0 | orchestrator | Baseline verification + this work order. |
| S1a | `storage-engineer` | Fingerprint, metadata, S3 text store, allow-list; unit tests. |
| S1b | `storage-engineer` | Content-hash ledger, run ledger, bounded work queue; unit tests. |
| S2a | `rag-engineer` | Renderers, chunking, embedding model, semantic context; unit tests. |
| S2b | `rag-engineer` | Ingestion pipeline, retrieval service, retrieval contract suite. |
| S1c | `storage-engineer` | `textRef` metadata contract repair (review finding from integration). |
| S2c | `rag-engineer` | Pipeline uses the declared `textRef`; records proven against the real planner. |
| S3 | `code-reviewer` | Round 01: REQUEST CHANGES (5 MAJOR, no BLOCKING). |
| S1d | `storage-engineer` | Terminal failed-stage row, supersession ledger, ledger/queue invariants. |
| S2d | `rag-engineer` | Model-version query scope, failed-run recording, supersession filtering, negative tests, object counts. |
| S3b | `code-reviewer` | Scoped confirmation review of the repairs. |
| S4 | orchestrator | Final supervised gate (`bash scripts/build/check.sh`), evidence capture, unsigned human-gate package. |

`tests/**` is intentionally unchanged: the Phase 8 proofs live in the owning modules
(storage unit tests, rag retrieval contract tests) and duplicating them in `tests/**`
would double the run time for no new evidence.

## Explicitly out of scope

Live AWS ingestion; Bedrock invocation; SQS or any new AWS service; Terraform; service
HTTP routes; Phase 9 runtime agents; any change to Phase 6/7 contracts other than the
additive metadata allow-list above.
