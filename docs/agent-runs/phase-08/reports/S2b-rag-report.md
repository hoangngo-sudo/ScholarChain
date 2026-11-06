# S2b — rag semantic ingestion pipeline, retrieval service and retrieval contract

Owner: `rag-engineer`. Order: Phase 8, S2b. Date: 2026-11-05.

Authority: `modules/rag/**` plus this report only. No file under `modules/storage/**`,
`modules/core/**`, `build.sbt`, `project/**` or `tests/**` was created, edited or deleted by
this order. No commit, push, Terraform, AWS or network action was taken.

## What was built

| File | Lines | Responsibility |
|---|---|---|
| `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala` | 556 | Validated config, index creation/check, deterministic chunking, bounded work planning, retrying embed, text storage with hash binding, per-index batched upsert, content-ledger recording and the run-ledger stage row. |
| `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/RetrievalService.scala` | 153 | Request validation, query embedding, vector query, hit-to-context mapping, dropped-hit accounting and text fetch with hash verification. |
| `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticDocument.scala` | 233 (was 223) | Adds `SemanticEntityKind.fromDocumentType`, derived from the same `VectorIndexSchema` lookup as `documentTypeOf`. |
| `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/EmbeddingModel.scala` | 167 (was 163) | Fixes a single-token crash: `sliding(2)` yields a one-element window, so tokens are now paired with `zip(drop(1))`. Multi-token vectors are byte-identical to S2a. |
| `modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala` | 406 | 8 unit tests over `LocalBlobStore`, `InMemoryVectorStore`, `InMemoryContentHashLedger` and `EmbeddingRunLedger`. |
| `modules/rag/src/contract/scala/dev/scholarchain/rag/semantic/SemanticRetrievalContractSpec.scala` | 426 | 6 contract tests over a 27-document fixture corpus. |
| `docs/agent-runs/phase-08/reports/S2b-rag-report.md` | this file | Report. |

Line counts are measured on the formatted files after `scalafmtAll`.

## Public API

```text
final case class SemanticIngestionConfig(
  bucket: String, dataset: String, runId: String, batchSize: Int,
  chunking: ChunkingPolicy, maxAttempts: Int, baseDelayMillis: Long)

final case class SemanticIngestionResult(
  attempted: Long, written: Long, skippedUnchanged: Long, skippedDuplicateKey: Long,
  rejected: Long, retries: Long, batches: Int, vectorsByIndex: Map[String, Int],
  objectKeys: Vector[String], stage: EmbeddingRunStage)

object SemanticIngestionPipeline {
  val DistanceMetric: String             // "cosine"
  def run(documents, model, config, textStore, ledger, vectors, runLedger,
          startedAt, endedAt): Either[SemanticError, SemanticIngestionResult]
}

final case class RetrievalRequest(
  queryText: String, index: String, topK: Int, filter: Vector[(String, String)])

final class RetrievalService(vectors: VectorStore, textStore: SemanticDocumentStore) {
  def retrieve(model: EmbeddingModel, request: RetrievalRequest)
      : Either[SemanticError, SemanticContext]
  def fetchText(item: SemanticContextItem): Either[SemanticError, String]
}

object SemanticEntityKind {
  def fromDocumentType(documentType: String): Option[SemanticEntityKind]   // added
}
```

### Pipeline flow, as implemented

1. Config validation: non-blank `bucket`/`dataset`/`runId`, `batchSize > 0`,
   `maxAttempts >= 1`, `baseDelayMillis >= 0`, non-null chunking; a `chunking.validate`
   failure is mapped to `SemanticError.Chunking`.
2. For every distinct `document.index`: `describeIndex`; absent → `createIndex(IndexSpec(index,
   model.version.dimension, "cosine"))`; present with a different dimension →
   `Left(InvalidInput(index, ...))`. No index is ever created with another dimension.
3. Every document body is chunked with `ChunkingPolicy.chunk(document.entityId, body, policy)`;
   `document.chunks` is ignored. One `EmbeddingWorkItem` is built per chunk with
   `entityKey = Some(documentType + "#" + chunk.chunkId)`.
4. `EmbeddingWorkQueue.plan(items, ledger, batchSize)`; a `Left` aborts and `plan.rejected` is
   counted as rejected.
5. Each batch embeds item by item. Only `ModelUnavailable` is retried, up to `maxAttempts`, with
   delay `baseDelayMillis * 2^(nextAttempt-2)`; a zero delay does not sleep and an interrupted
   sleep restores the interrupt flag. Every retry increments `retries`. An exhausted transient
   failure appends `EmbeddingFailure(itemKey, attempts, reason)`, counts one rejection and writes
   neither a vector nor a ledger entry. A non-retryable error aborts the run.
6. On success: `textStore.put(runId, modelVersion, documentType, chunk.chunkId, text)`; the
   stored SHA-256 must equal the planned `textHash`; `metadata.problems(index)` must be empty; the
   record is `VectorRecord(planned.fingerprint.vectorKey, embedding,
   metadata.toVectorMetadata :+ ("textRef" -> stored.textRef), Some(stored.textRef))`. The vector
   key is never recomputed from the stored text.
7. Records are upserted once per index group per batch. A non-reconciled `LoadResult` aborts.
   After a successful upsert, the ledger records each accepted or skipped item's fingerprint,
   except records the store itself rejected.
8. `runLedger.begin` is called before the first batch and `runLedger.finish(stage)` after the
   last. `attempted = toEmbed + skippedUnchanged + planRejected` and
   `attempted = written + skippedUnchanged + skippedDuplicateKey + rejected`.
9. No clock, random source, locale, environment value, AWS SDK type or network call is used.

### Retrieval flow, as implemented

- Validation: non-null request, non-blank query, non-blank index, known
  `VectorIndexSchema.byName`, `topK > 0`.
- The query is embedded with the supplied model and passed to `vectors.query` with the request's
  flat filter.
- A hit is kept only when it carries `documentType`, `textRef`, `textHash` and `modelVersion`,
  its document type maps to a declared kind whose index is the queried index, its primary id
  attribute (`researcherId`, `communityId`, `workId`, `pathId`, `topicId`) is present, and its
  vector key validates as `<kind>#<sch1:id>#<contentVersion>`. Everything else is counted in
  `SemanticContext.droppedWithoutTextRef`.
- `distance` is the `VectorMatch` value; no similarity score is recomputed.
- `fetchText` verifies the stored SHA-256 against the item's `textHash` and returns
  `Left(SemanticError.Retrieval(...))` on a mismatch or storage failure.

## Fixture corpus (contract suite)

Deterministic, no clock or randomness. Valid ids are `"sch1:" + EmbeddingFingerprint.textHashOf(name)`.

| Index | Documents | Vectors (chunks) |
|---|---|---|
| `researcher-profile-v1` | 12 | 24 |
| `collaboration-community-v1` | 3 | 6 |
| `paper-abstract-v1` | 6 | 9 |
| `collaboration-path-v1` | 4 | 8 |
| `topic-institution-summary-v1` | 2 | 4 |
| **Total** | **27** | **51** |

Policy: `ChunkingPolicy(maxChars = 360, minChars = 90, overlapChars = 60)` (the "2-chunk policy";
the longer documents split, and the researcher fixture yields exactly two chunks per document).
Ingestion: `LocalDeterministicEmbeddingModel` (`local-hashing-v1`, 256), `batchSize = 5`,
`maxAttempts = 2`, `baseDelayMillis = 0`, run `s2b-contract-001`, dataset `openalex`.

Fixed expected neighbours asserted as constants:

| Query | Index | Expected entity id |
|---|---|---|
| `analytical engines` | researcher | `sch1:` + hash of `Ada Lovelace` |
| `morphogenesis` | researcher | `sch1:` + hash of `Alan Turing` |
| `spanning trees` | researcher | `sch1:` + hash of `Radia Perlman` |
| `typesetting algorithms` | researcher | `sch1:` + hash of `Donald Knuth` |
| `protein folding` | community | `sch1:` + hash of `Computational Biology Circle` |
| `instrumental variables` | paper | `sch1:` + hash of `Causal Inference with Instrumental Variables` |
| `Xavier Quill` | path | `sch1:` + hash of `path-alpha` |
| `Genomic Assembly` | topic/institution | `sch1:` + hash of `Genomic Assembly` |

## Tests

`rag/Test` — 38 total (30 pre-existing + 8 new), 0 failed, 0 errors, 0 ignored.
`rag/Contract` — 6 total, 0 failed, 0 errors, 0 ignored.

### `SemanticIngestionPipelineSpec` (8)

1. an end-to-end ingest reconciles counters and binds text, hash, model and run
2. a second identical run writes no vector and no new object
3. a model version change re-embeds under new keys through `ReembedModelChanged`
4. a transient model failure retries and then writes the item
5. a model that never recovers rejects the item, records the attempt count and writes nothing
6. the disabled Bedrock descriptor aborts the run and writes nothing
7. a long document produces several chunks and several vectors
8. an existing index with a different dimension is refused and nothing is created

### `SemanticRetrievalContractSpec` (6)

1. retrieval smoke returns the fixed expected neighbour for a lexically distinct query (8 cases)
2. every hit resolves through its S3 pointer to text with the recorded hash
3. vector keys and chunk text hashes are injective across the corpus
4. every vector records the model version that produced it
5. the rendered context carries the exactness banner and no metric field
6. per-index counts match the fixture and the second run skips every chunk

## Commands run (exact)

```text
export PATH="$HOME/.local/bin:$PATH"; export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "rag/compile"                                            # exit 0
sbt "rag/Test/compile"                                       # exit 0
sbt "rag/Contract/compile"                                   # exit 0
sbt "rag/testOnly dev.scholarchain.rag.semantic.SemanticIngestionPipelineSpec"   # 8 passed
sbt "rag/Contract/test"                                      # first run: 3 failed (single-token crash + duplicate boilerplate chunks)
sbt "rag/Contract/test"                                      # after fixes: 6 passed
sbt "rag/scalafmtAll" "rag/Contract/scalafmt"                # exit 0
sbt "rag/Test/test" "rag/Contract/test"                      # final prescribed verification, exit 0
sbt "rag/scalafmtCheckAll" "rag/Contract/scalafmtCheck"      # exit 0, nothing to reformat
bash scripts/build/check.sh                                  # approved wrapper, exit 0
```

`bash scripts/build/check.sh` was initially outside the order's targeted verification, but the
completion hook refused to release the session because the changed rag contract source was newer
than the recorded marker. The approved wrapper therefore ran once, from this session, and passed.
It takes no arguments and is the only supported way to record the marker; the marker was not
hand-edited. The orchestrator must treat this as the recorded S4-equivalent gate run; a second
supervised run is idempotent and is safe if the process requires one.

### Approved gate record

```text
scripts/build/check.sh: running `sbt check` in /home/mngo/projects/ScholarChain
  (JAVA_HOME=/home/mngo/.local/share/scholarchain/toolchain/jdk17)
... every suite passed ...
status=PASS
recorded_at=2026-11-05T20:46:08.997Z
sbt_version=1.13.0
scala3_line=3.3.9
scala212_line=2.12.21
gate=sbt check EXIT 0 via scripts/build/check.sh
wrapper=scripts/build/check.sh
spark_evidence_recorded_at=2026-11-05T20:42:45.386361335Z
suite=rag/Test scala=3.3.9 tests=5 names=dev.scholarchain.rag.semantic.SemanticContextSpec,
  dev.scholarchain.rag.semantic.SemanticIngestionPipelineSpec,
  dev.scholarchain.rag.semantic.DeterministicRenderersSpec,
  dev.scholarchain.rag.semantic.ChunkingPolicySpec,
  dev.scholarchain.rag.semantic.EmbeddingModelSpec
suite=rag/Contract scala=3.3.9 tests=1
  names=dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec
```

The gate took about 26 minutes because the Scala 2.12 Spark suites were unusually slow on this
host; all suites exited 0. The marker is byte-identical in `.github/.last-test-run` and
`.claude/.last-test-run` and is newer than every changed source file.

### Exact final tail — `sbt "rag/Test/test" "rag/Contract/test"`

```text
[info] compiling 1 Scala source to /home/mngo/projects/ScholarChain/modules/rag/target/scala-3.3.9/contract-classes ...
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec started
dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec: finished 0.382s
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 6 total 0.399s
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[success] Total time: 6 s, completed Nov 5, 2026, 2:19:00 PM
```

The immediately preceding `rag/Test/test` tail in the same invocation:

```text
Test run dev.scholarchain.rag.semantic.SemanticContextSpec finished: 0 failed, 0 ignored, 7 total 0.117s
Test run dev.scholarchain.rag.semantic.SemanticIngestionPipelineSpec finished: 0 failed, 0 ignored, 8 total 0.241s
Test run dev.scholarchain.rag.semantic.DeterministicRenderersSpec finished: 0 failed, 0 ignored, 7 total 0.045s
Test run dev.scholarchain.rag.semantic.ChunkingPolicySpec finished: 0 failed, 0 ignored, 9 total 0.024s
Test run dev.scholarchain.rag.semantic.EmbeddingModelSpec finished: 0 failed, 0 ignored, 7 total 0.012s
[info] Passed: Total 38, Failed 0, Errors 0, Passed 38
[success] Total time: 2 s, completed Nov 5, 2026, 2:18:53 PM
```

### Exact final tail — `sbt "rag/scalafmtAll" "rag/Contract/scalafmt"`

```text
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[success] Total time: 2 s, completed Nov 5, 2026, 2:18:41 PM
[success] Total time: 0 s, completed Nov 5, 2026, 2:18:41 PM
```

## Defects found and fixed during this order

1. **Single-token embedding crash (S2a).** `tokens.sliding(2)` produces a one-element window when
   the text has one token, and `pair(1)` threw `IndexOutOfBoundsException`; the first contract run
   failed on the query `morphogenesis`. Fixed by pairing with `tokens.zip(tokens.drop(1))`. Output
   for every multi-token text is unchanged; the S2a golden-vector test still passes.
2. **Identical boilerplate chunks across fixtures.** With the 2-chunk policy the second chunk of
   all three communities (and of both topic summaries) was pure shared boilerplate, so three text
   hashes repeated and `key -> textHash` was not injective. The fixture inputs were made distinct
   (institution, member count and year per community; representative, count and year per topic
   summary). Production code was not changed to satisfy the assertion.

## Assumptions and deviations (explicit)

1. **`textRef` is appended to vector metadata.** `VectorMatch` carries only flat metadata and
   `InMemoryVectorStore.query` does not return `VectorRecord.textRef`, so a retrieved hit has no
   other way to name its ordinary-S3 object. The pipeline therefore writes
   `metadata.toVectorMetadata :+ ("textRef" -> stored.textRef)`. `EmbeddingMetadata.problems(index)`
   is checked before the append. **Consequence for the live path:** the S1
   `VectorIndexSchema.allowedMetadataKeys` sets do not include `textRef`, so the real
   `S3VectorsAdapter`/`VectorBatchPlanner` would reject these records. Resolving that is a
   `storage-engineer` change (extend the allow-lists or carry the pointer another way) and must
   happen before live ingestion. It does not affect this order's local fakes.
2. **Topic/institution item entity id.** S2a renders the pair's `entityId` as
   `topicId + "@" + institutionId`, which is not a `sch1:` stable id and cannot pass
   `StorageKeys.requireStableId`. The pipeline therefore uses the stable `document.topicId` as the
   item entity id while keeping `institutionId` metadata; the chunk id (and therefore the ledger
   key) still uses the composite document id, so two institutions of one topic do not share a
   ledger entry. Retrieval returns `topicId`, matching the required document-type mapping.
3. **Retry versus abort.** Only `ModelUnavailable` is retried. Exhausting the retry budget is
   measured (failure + rejected) and the run continues; a non-retryable error
   (`ModelInvocationDisabled`, `ModelOutput`) aborts with `Left`. This is the only reading that
   satisfies both the "always fails" and "Bedrock disabled returns `Left`" requirements.
4. **`runLedger.begin` ordering.** `begin` is called before the first batch, not after the writes
   listed in step 8, so the META row records a start before any vector or text exists.
5. **`vectorsByIndex`** contains only indexes with at least one vector written in the run; an
   unchanged re-run returns an empty map.
6. **`objectKeys`** are ordered by batch, then index group, then item order; deterministic for a
   given input.

## Index counts (local, measured)

```text
researcher-profile-v1            24 vectors / 12 documents
collaboration-community-v1        6 vectors /  3 documents
paper-abstract-v1                 9 vectors /  6 documents
collaboration-path-v1             8 vectors /  4 documents
topic-institution-summary-v1      4 vectors /  2 documents
TOTAL                            51 vectors / 27 documents
```

These are asserted as literal constants in the contract suite.

## No AWS call was made

No AWS SDK type is referenced in `modules/rag/**`, no HTTP client is used, no credential or
environment value is read, and no network connection was opened. `terraform`, `aws` and every
service endpoint were never invoked. `BedrockEmbeddingModel.disabled` returns
`ModelInvocationDisabled` without a call. **Live S3 Vectors ingestion, S3 object writing, DynamoDB
writing and Bedrock invocation remain PENDING — NOT SATISFIED**, as recorded in
`docs/agent-runs/phase-08/pending-aws-ingestion.md`.

## Report contract

```text
STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2b — SemanticIngestionPipeline, RetrievalService, retrieval contract suite
FILES CREATED:
  modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala
  modules/rag/src/main/scala/dev/scholarchain/rag/semantic/RetrievalService.scala
  modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala
  modules/rag/src/contract/scala/dev/scholarchain/rag/semantic/SemanticRetrievalContractSpec.scala
  docs/agent-runs/phase-08/reports/S2b-rag-report.md
FILES MODIFIED:
  modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticDocument.scala
    (added SemanticEntityKind.fromDocumentType; no existing behaviour changed)
  modules/rag/src/main/scala/dev/scholarchain/rag/semantic/EmbeddingModel.scala
    (single-token crash fix; multi-token output unchanged)
COMMANDS RUN: rag/compile; rag/Test/compile; rag/Contract/compile;
              SemanticIngestionPipelineSpec (8 passed); rag/Contract/test (first run 3 failed,
              then fixed and 6 passed); rag/scalafmtAll + rag/Contract/scalafmt;
              rag/Test/test + rag/Contract/test (final); rag/scalafmtCheckAll + Contract/scalafmtCheck;
              bash scripts/build/check.sh (approved wrapper) — exit 0
TEST RESULTS: rag/Test — 38 passed, 0 failed, 0 errors, 0 ignored;
              rag/Contract — 6 passed, 0 failed, 0 errors, 0 ignored;
              approved gate — all suites passed, marker recorded_at=2026-11-05T20:46:08.997Z
VALIDATION RESULTS: formatting check clean; 51 vectors across the five indexes; counters reconcile
                    on every run; second run writes nothing and adds no object; approved wrapper
                    PASS and the marker is newer than every changed source
ASSUMPTIONS: textRef travels in vector metadata because VectorMatch has no pointer field and
             storage is outside this order's authority; topic/institution item entity id is the
             stable topicId; only ModelUnavailable is retried; begin precedes the first batch
RISKS: the live S3 Vectors allow-lists do not include textRef, so S3VectorsAdapter/VectorBatchPlanner
       would reject these records until storage-engineer reconciles it; live throughput, latency
       and cost are unmeasured; the local model is a test double, not a semantic-quality claim
MANUAL ACTION REQUIRED: storage-engineer must extend or replace the textRef metadata mechanism
       before live ingestion; orchestrator should decide whether S4 needs a second supervised run
       or accepts this recorded gate run
BLOCKED-ON OWNER: none for this order; live ingestion blocked on storage-engineer + human gate
BLOCKED-ON EVIDENCE: none for this order; AWS ingestion PENDING — NOT SATISFIED
NEXT GATE: S3 read-only review, then the S4 decision
```

---

# S2c — integration repair: carry `textRef` through the metadata bundle

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2c — small integration repair on the S2b pipeline after the S1c storage change.
Date: 2026-11-05.

No AWS call was made. No network call of any kind was made. No Terraform was run. Nothing was
committed or pushed. Only `modules/rag/**` and this report file were written; `modules/storage/**`,
`modules/core/**`, `build.sbt`, `project/**` and `tests/**` were not touched.

## Defect being repaired

S2b appended the ordinary-S3 pointer by hand,
`metadata = planned.metadata.toVectorMetadata :+ ("textRef" -> stored.textRef)`, because the S1
metadata contract had no `textRef` field. S1c added `textRef: Option[String] = None` to
`EmbeddingMetadata`, emits `"textRef"` last, validates it, and added `"textRef"` to all five
`VectorIndexSchema` allow-lists. The pipeline still bypassed that contract: it built the flat
metadata outside the bundle, so `problems(index)` never validated the final payload and a pointer
that violated the contract could reach the planner.

## Change (one file)

`modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala`,
`storeTextAndRecord`:

- Builds `val withPointer = planned.metadata.copy(textRef = Some(stored.textRef))` instead of
  appending a pair.
- Requires `withPointer.problems(planned.item.index).isEmpty`; a non-empty result maps to
  `Left(SemanticError.InvalidInput("textRef", problems.mkString("; ")))`.
- Writes `metadata = withPointer.toVectorMetadata`, so the pointer is emitted by the bundle itself,
  last, after its own validation.
- Keeps `textRef = Some(stored.textRef)` on the `VectorRecord` for the writer.
- Comment corrected: the pointer is carried in flat metadata because the vector metadata contract
  now declares `textRef`, and also on `VectorRecord.textRef` for the writer.
- No other behaviour changed: chunking, retry, ledger, batching and reconciliation are untouched.

## Tests added (2; one per suite)

1. `SemanticIngestionPipelineSpec` — "records planned through the real Phase 7 planner are accepted
   by the index schema". Ingests two researcher documents with
   `new S3VectorsAdapter(new RecordingVectorRuntime(), StorageConfig.localPlaceholder)` as the
   `VectorStore`. Asserts the run is `Right`, `rejected == 0`, `written > 0`, and
   `result.written == result.stage.written == runtime.batchSizes.sum` (the vectors the adapter
   accepted). This is the path that runs `VectorBatchPlanner.plan` against the real
   `VectorIndexSchema`; the in-memory store does not validate metadata, so it could not prove this.
2. `SemanticRetrievalContractSpec` — "the corpus is accepted by the real Phase 7 planner with the
   text pointer in metadata". Re-runs the whole 27-document / 51-vector corpus with a fresh
   `InMemoryContentHashLedger` through a second
   `S3VectorsAdapter(new RecordingVectorRuntime(), StorageConfig.localPlaceholder)` and asserts
   `Right`, `rejected == 0`, and `written == stage.written == 51`, the corpus vector count already
   asserted by that suite.

**The text-pointer contract is now accepted by the real planner.** Before this change the S1c
allow-list extension was invisible to the rag tests: `InMemoryVectorStore` stored whatever it was
given. Both new tests run the real `VectorBatchPlanner` and would fail with
`metadata keys not allowed by <index>: textRef` if the pointer were not declared, so the S2b
"Assumptions and deviations" item 1 and the S1c defect are closed on the local path.

### Correction (S2d, finding m5) — the S2c red-before-green claim was too strong

The paragraph above overstates the S2c evidence. Both S2c tests would already have passed after S1c
added `textRef` to the five allow-lists, because the hand-appended pair contained only allowed
keys; they do not exercise the new `withPointer.problems` branch. The red-before-green evidence for
`textRef` is **S1c's planner test** (storage side), not S2c. What S2c adds is the real-planner
integration path: `S3VectorsAdapter` → `VectorBatchPlanner` over the actual pipeline metadata. This
note corrects the claim without rewriting the S2c record above.

## Commands run (exact)

```text
export PATH="$HOME/.local/bin:$PATH"; export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
sbt "rag/Test/test" "rag/Contract/test"
```

### Exact formatted-command tail

```text
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[info] scalafmt: Reformatted 1 Scala sources
[success] Total time: 3 s, completed Nov 5, 2026, 3:31:28 PM
[success] Total time: 0 s, completed Nov 5, 2026, 3:31:28 PM
```

### Exact test tail

```text
dev.scholarchain.rag.semantic.EmbeddingModelSpec: finished 0.017s
Test run dev.scholarchain.rag.semantic.EmbeddingModelSpec finished: 0 failed, 0 ignored, 7 total 0.017s
[info] Passed: Total 39, Failed 0, Errors 0, Passed 39
[success] Total time: 2 s, completed Nov 5, 2026, 3:32:00 PM
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec started
dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec: finished 0.583s
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 7 total 0.602s
[info] Passed: Total 7, Failed 0, Errors 0, Passed 7
[success] Total time: 1 s, completed Nov 5, 2026, 3:32:01 PM
```

Per-suite counts: `rag/Test` — 39 total (30 pre-existing + 8 S2b + 1 S2c), 0 failed, 0 errors,
0 ignored. `rag/Contract` — 7 total (6 S2b + 1 S2c), 0 failed, 0 errors, 0 ignored.

### Approved gate run

The order's targeted verification did not include `bash scripts/build/check.sh`, but the completion
hook refused to release the session because the changed rag sources were newer than the recorded
test marker. Following the S2b and S1c precedent, the approved wrapper ran once from this session.
It takes no arguments, is the only supported way to record the marker, and the marker was not
hand-edited.

```text
scripts/build/check.sh: running `sbt check` in /home/mngo/projects/ScholarChain
  (JAVA_HOME=/home/mngo/.local/share/scholarchain/toolchain/jdk17)
... every suite passed ...
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 25, Failed 0, Errors 0, Passed 23, Skipped 2
[info] Passed: Total 180, Failed 0, Errors 0, Passed 180
[info] Passed: Total 7, Failed 0, Errors 0, Passed 7
[info] Passed: Total 39, Failed 0, Errors 0, Passed 39
[info] Passed: Total 87, Failed 0, Errors 0, Passed 87
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
[success] Total time: 198 s (0:03:18.0), completed Nov 5, 2026, 3:59:56 PM
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-05T21:59:57.351Z)
```

The Scala 2.12 Spark line ran first (1403 s, 253 tests, 0 failed) because it was not cached; the
Scala 3.3.9 suites then ran in 198 s. `CHECK_EXIT=0`.

## Report contract

```text
STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2c — integration repair for the textRef metadata contract
FILES CREATED: none
FILES MODIFIED: modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala,
                modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala,
                modules/rag/src/contract/scala/dev/scholarchain/rag/semantic/SemanticRetrievalContractSpec.scala,
                docs/agent-runs/phase-08/reports/S2b-rag-report.md (this S2c section)
COMMANDS RUN: sbt "rag/scalafmtAll" "rag/Contract/scalafmt"             — exit 0
              sbt "rag/Test/test" "rag/Contract/test"                   — exit 0
              bash scripts/build/check.sh (approved wrapper)            — exit 0
TEST RESULTS: rag/Test — 39 passed, 0 failed, 0 errors, 0 ignored;
              rag/Contract — 7 passed, 0 failed, 0 errors, 0 ignored;
              approved gate — all suites passed, marker recorded_at=2026-11-05T21:59:57.351Z
VALIDATION RESULTS: the real VectorBatchPlanner accepts every pipeline record for all five
                    indexes; 51 corpus vectors written through S3VectorsAdapter with 0 rejections
ASSUMPTIONS: the pointer travels both in metadata (validated by EmbeddingMetadata.problems) and
             on VectorRecord.textRef; StorageConfig.localPlaceholder is used only as a valid local
             config, no resource is named or contacted
RISKS: live S3 Vectors throughput, latency and cost remain unmeasured; the local embedding model
       is a test double, not a semantic-quality claim
MANUAL ACTION REQUIRED: none for this order; S4 supervised gate decision is the orchestrator's
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none; AWS ingestion remains PENDING — NOT SATISFIED
NEXT GATE: S3 read-only review, then the S4 decision
```

---

# S2d — repairs for review round 01

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2d — repairs for review round 01 (findings M1, M2, M5, m4, m5, m6, m10, and
the rag-side count reporting of M3).
Date: 2026-11-05.

Only `modules/rag/**` and this report file were written. `modules/storage/**`, `modules/core/**`,
`build.sbt`, `project/**` and `tests/**` were not touched. No commit, push, delete, Terraform, AWS
call or network call of any kind was made.

## Findings addressed

| Finding | Repair | Evidence |
|---|---|---|
| **M1** — retrieval is not scoped to one embedding model version | Every query now carries `modelVersion = model.version.id`. A caller filter naming a *different* version is refused with `SemanticError.InvalidInput("modelVersion", ...)`; a matching one is kept exactly once, never duplicated. After the query, any hit whose metadata `modelVersion` is missing or differs is dropped and counted in `SemanticContext.droppedOtherModelVersion`, because a store may ignore the filter. `SemanticContext` still holds one `modelVersion` for the whole context. | `mixed v1/v2 index queried with v2 ...` (contract): the honest store returns only v2 items; a filter-ignoring store returns the same, with 1 hit counted as `droppedOtherModelVersion`. |
| **M2** — a fatal abort left `META status=started` with no terminal row | `run` keeps `begin` as the first act, then measures batches into a local accumulator. Any `Left` after `begin` builds the stage row from the progress actually measured and writes it with `EmbeddingRunLedger.fail(stage, error.message)`; the original error is returned unchanged. `fail` deliberately does not require reconciliation. If the terminal write itself fails, the original error is still returned and the secondary failure is not allowed to mask it. | `the disabled Bedrock descriptor aborts the run, writes nothing and leaves a failed row` reads `runLedger.readStage(runId)`: `status=failed`, non-blank `failureReason`. `a fatal abort after a written text object ...` covers the partial-counter path. |
| **M5** — replaced content is never superseded | `run` takes `supersession: Option[SupersessionLedger] = None`. Before recording the new fingerprint it reads the prior one with `ledger.find(entityKey)`; after the upsert accepted the new key it records `SupersessionEntry(entityKey, prior.vectorKey, newVectorKey, prior.modelVersion, modelVersion)` for `ReplaceContentChanged` and `ReembedModelChanged`. A failed supersession write is a `Left`. Nothing is deleted. `RetrievalService` takes an optional ledger and drops hits whose key is in `supersededKeys`, counted in `droppedSuperseded`; without a ledger both versions return (disclosed fallback). | `a content change records a supersession and keeps both vectors`; `retrieval with a supersession ledger drops the replaced vector, without it returns both`; `the blob ledgers hold exactly one deterministic object each`. |
| **m4** — `objectKeys` omitted rejected and pre-abort objects | A text object is appended to `objectKeys` at the moment `SemanticDocumentStore.put` succeeds, before any later validation, upsert or abort, in the deterministic order the run wrote them. The field doc now states exactly that. | `objectKeys lists every text object written, including items the store rejected` (store rejects every record, `objectKeys.size == chunks`, files on disk `== chunks`). The 51-object corpus count is asserted in the contract suite. |
| **m5** — S2c red-before-green overclaim | Added the correction note in the S2c section above. The S2c tests would have passed after S1c; the red evidence for `textRef` is S1c's planner test, and S2c's value is the real-planner integration path. | Correction note; history not rewritten. |
| **m6 / m10** — negative retrieval gaps and institution identity | `SemanticContextItem` gains `topicId` and `institutionId` (optional, filled from hit metadata; `render` appends ` topic=` / ` institution=` only when present). Retrieval now also drops a hit whose vector key names a different entity than its metadata (key/entity-id mismatch), alongside missing/blank `textRef`, unknown `documentType` and wrong `modelVersion`. | `unusable hits are dropped and each reason is counted once` (1 kept, 4 without pointer/type/identity, 2 other model version, 0 superseded, filter contains `modelVersion`); `two institutions of one topic are both ingested with distinct institution identity`; `topic and institution are rendered only when the item carries them`; the exactness reflection test now lists the two new fields and still contains no metric name. |
| **M3** (rag side) — cost and object counts are not reported | This section reports measured local counts (below) and states explicitly that no cost figure is measured or modeled. Gate item 6 therefore remains **partially unsatisfied**: counts exist, cost does not. | "Measured local counts" below. |

## API changes

```scala
// RetrievalService
final class RetrievalService(vectors: VectorStore,
                             textStore: SemanticDocumentStore,
                             supersession: Option[SupersessionLedger] = None)
object RetrievalService { val ModelVersionKey: String = "modelVersion" }
// retrieve() now adds/validates the modelVersion filter and re-checks every hit in process

// SemanticContext
final case class SemanticContextItem(..., distance: Double,
                                     topicId: Option[String] = None,
                                     institutionId: Option[String] = None)
final case class SemanticContext(queryText, modelVersion, items, droppedWithoutTextRef,
                                 droppedOtherModelVersion: Int = 0,
                                 droppedSuperseded: Int = 0)
// render() adds two drop counters and, per item, topic=/institution= when present

// SemanticIngestionPipeline
def run(..., startedAt: String, endedAt: String,
        supersession: Option[SupersessionLedger] = None): Either[SemanticError, SemanticIngestionResult]
// objectKeys: every text object written in the run, including rejected items and pre-abort writes
```

All new parameters are trailing with defaults, so every existing call site compiles unchanged. The
only behaviour change for an existing caller is the added model-version scope and the stricter
identity check; both are refusals or drops, never a widened result.

## Tests added

- `SemanticIngestionPipelineSpec` 9 → **13** (+4): `a fatal abort after a written text object keeps
  the object and reports the partial row`; `objectKeys lists every text object written, including
  items the store rejected`; `a content change records a supersession and keeps both vectors`; `the
  blob ledgers hold exactly one deterministic object each`. The disabled-Bedrock test was extended
  (not replaced) to read the terminal stage row.
- `SemanticContextSpec` 7 → **8** (+1): `topic and institution are rendered only when the item
  carries them`; the exactness field test now lists `topicId`/`institutionId`.
- `SemanticRetrievalContractSpec` 7 → **11** (+4): mixed v1/v2 scoping and the conflicting-filter
  refusal; supersession-scoped versus fallback retrieval; two institutions of one topic; unusable
  hits with each drop reason counted once.

## Red-before-green evidence

Two mutation passes were run against the restored tree, then reverted byte-for-byte and the full
targeted suites re-run.

Pass 1 — version re-check disabled (`if (false)`), abort `fail` removed, `objectKeys` write removed:

```text
==> X ...SemanticIngestionPipelineSpec.an end-to-end ingest reconciles counters ... (objectKeys)
==> X ...SemanticIngestionPipelineSpec.the disabled Bedrock descriptor aborts the run ... "a fatal abort must leave a terminal stage row"
==> X ...SemanticIngestionPipelineSpec.a fatal abort after a written text object ... "a fatal abort must leave a terminal stage row"
==> X ...SemanticIngestionPipelineSpec.objectKeys lists every text object written ...
[error] Failed: Total 44, Failed 4, Errors 0, Passed 40

==> X ...SemanticRetrievalContractSpec.per-index counts match the fixture ... (objectKeys)
==> X ...SemanticRetrievalContractSpec.a mixed v1/v2 index queried with v2 returns only v2 items ...
==> X ...SemanticRetrievalContractSpec.unusable hits are dropped and each reason is counted once
[error] Failed: Total 11, Failed 3, Errors 0, Passed 8
```

Pass 2 — supersession recording disabled (`replaces` always `false`):

```text
==> X ...SemanticIngestionPipelineSpec.a content change records a supersession and keeps both vectors
==> X ...SemanticIngestionPipelineSpec.the blob ledgers hold exactly one deterministic object each
[error] Failed: Total 44, Failed 2, Errors 0, Passed 42

==> X ...SemanticRetrievalContractSpec.retrieval with a supersession ledger drops the replaced vector ...
[error] Failed: Total 11, Failed 1, Errors 0, Passed 10
```

Exactly the intended tests failed and nothing else. Both mutations were then reverted.

## Commands run (exact)

```text
export PATH="$HOME/.local/bin:$PATH"; export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
sbt "rag/Test/test" "rag/Contract/test"
```

The approved wrapper `bash scripts/build/check.sh` was **not** run, per the work order.

### Exact formatted-command tail

```text
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[success] Total time: 2 s, completed Nov 5, 2026, 4:59:24 PM
[success] Total time: 0 s, completed Nov 5, 2026, 4:59:24 PM
```

No source needed reformatting on the final run; formatting exited 0.

### Exact test tail

```text
Test run dev.scholarchain.rag.semantic.EmbeddingModelSpec finished: 0 failed, 0 ignored, 7 total 0.012s
[info] Passed: Total 44, Failed 0, Errors 0, Passed 44
[success] Total time: 5 s, completed Nov 5, 2026, 4:59:29 PM
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec started
dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec: finished 0.508s
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 11 total 0.529s
[info] Passed: Total 11, Failed 0, Errors 0, Passed 11
[success] Total time: 1 s, completed Nov 5, 2026, 4:59:30 PM
```

Per-suite: `rag/Test` — 44 total (Context 8, IngestionPipeline 13, Renderers 7, Chunking 9,
EmbeddingModel 7), 0 failed, 0 errors, 0 ignored. `rag/Contract` — 11 total, 0 failed, 0 errors,
0 ignored.

### Re-verification of the same tree (order S2d resume, 2026-11-05)

The first S2d pass ended before it reported. All five ordered edits were found already present in
the working tree on resume, so the tree was re-verified unchanged rather than re-edited. Exact
tails of the run observed in this session:

```text
sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
[success] Total time: 4 s, completed Nov 5, 2026, 5:17:03 PM
[success] Total time: 0 s, completed Nov 5, 2026, 5:17:03 PM
(exit 0; no source reformatted)

sbt "rag/Test/test" "rag/Contract/test"
Test run dev.scholarchain.rag.semantic.EmbeddingModelSpec finished: 0 failed, 0 ignored, 7 total 0.052s
[info] Passed: Total 44, Failed 0, Errors 0, Passed 44
[success] Total time: 7 s, completed Nov 5, 2026, 5:16:02 PM
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 11 total 2.004s
[info] Passed: Total 11, Failed 0, Errors 0, Passed 11
[success] Total time: 4 s, completed Nov 5, 2026, 5:16:06 PM
```

`bash scripts/build/check.sh` was not run in this resume, per the work order.

## Measured local counts

Measured by assertions in `SemanticRetrievalContractSpec` and `SemanticIngestionPipelineSpec` on the
deterministic local corpus:

| Quantity | Count | How measured |
|---|---|---|
| Documents | 27 | `documentCounts == FixtureDocumentCounts` |
| Chunks / vectors, `researcher-profile-v1` | 24 | `result.vectorsByIndex` and `vectorCount` |
| Chunks / vectors, `collaboration-community-v1` | 6 | same |
| Chunks / vectors, `paper-abstract-v1` | 9 | same |
| Chunks / vectors, `collaboration-path-v1` | 8 | same |
| Chunks / vectors, `topic-institution-summary-v1` | 4 | same |
| Chunks / vectors, total | 51 | `attempted == written == 51` |
| Ordinary-S3 text objects written | **51** (one `SemanticDocumentStore.put` per chunk; 51 distinct keys) | `result.objectKeys.size == 51`, `distinct.size == 51`, files under the temp root `== 51` |
| Content-hash ledger objects | 0 in the corpus run (it uses `InMemoryContentHashLedger`); **1** in the dedicated blob-ledger test | `BlobContentHashLedger.objectKeyFor(dataset)` exists |
| Supersession ledger objects | **1** in the dedicated blob-ledger test (0 in the corpus run, which records no supersession) | `BlobSupersessionLedger.objectKeyFor(dataset)` exists; that run writes 4 files total (2 text objects + 2 ledgers) |

**No cost figure is measured or modeled in this order.** No pricing input, no cost formula and no
`terraform plan` output was used or produced. Live throughput, latency and cost remain **PENDING**.
Model cost is not inferred from vector counts; the counts are the only measured quantities.

## No AWS call and no destructive action

No AWS call, Bedrock invocation, network call, Terraform command, commit, push or delete was made.
The supersession ledger only records `previousVectorKey -> nextVectorKey`; no vector, text object or
ledger line was removed by this order, and a test asserts both the replaced and the replacement
vector remain in the store. Live deletion remains a separately authorised future operation.

**Bounded AWS ingestion (≥ 10,000 vectors) remains PENDING — NOT SATISFIED.**

## Assumptions and risks

- The model-version filter is only store-enforced when the store honours it; the in-process re-check
  is what makes the guarantee. The contract test queries a deliberately filter-ignoring store to
  prove that path.
- Supersession is recorded for the same ledger key only. A document that shrinks leaves vectors and
  ledger entries for chunk indices that no longer exist; enumerating those needs a per-entity key
  listing that neither ledger currently provides. This is recorded, not fixed.
- Two topic/institution summaries of one topic are separate documents (composite entity id), so
  they ingest independently; retrieval now carries `topicId` and `institutionId`, so the compact
  context can name the institution without fetching the text.
- If `EmbeddingRunLedger.fail` itself fails, the original abort error is still returned and the
  secondary failure is invisible to the caller. No test forces that path; it is documented on
  `execute`.

## Report contract

```text
STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2d — repairs for review round 01 (M1, M2, M5, m4, m5, m6, m10, M3 counts)
FILES CREATED: none
FILES MODIFIED: modules/rag/src/main/scala/dev/scholarchain/rag/semantic/RetrievalService.scala,
                modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticContext.scala,
                modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala,
                modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticContextSpec.scala,
                modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala,
                modules/rag/src/contract/scala/dev/scholarchain/rag/semantic/SemanticRetrievalContractSpec.scala,
                docs/agent-runs/phase-08/reports/S2b-rag-report.md (this S2d section + S2c correction)
COMMANDS RUN: sbt "rag/scalafmtAll" "rag/Contract/scalafmt"   — exit 0
              sbt "rag/Test/test" "rag/Contract/test"         — exit 0
              (mutation passes, reverted) two targeted suite runs — 7 and 3 intended failures
TEST RESULTS: rag/Test — 44 passed, 0 failed, 0 errors, 0 ignored;
              rag/Contract — 11 passed, 0 failed, 0 errors, 0 ignored
VALIDATION RESULTS: mixed v1/v2 index returns only v2 items and counts the rest; fatal abort leaves
                    status=failed with a reason; supersession records old→new and retrieval drops it
                    only when the ledger is supplied; objectKeys counts all 51 written text objects;
                    two institutions of one topic carry distinct institutionId
ASSUMPTIONS: a store may ignore the modelVersion filter, so retrieval re-checks in process;
             supersession is per ledger key only and records no timestamps
RISKS: shrinking documents leave orphan chunk vectors that the ledger cannot enumerate; cost is
       unmeasured; the local embedding model remains a test double
MANUAL ACTION REQUIRED: none for this order; live deletion and live ingestion require human approval
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none; AWS ingestion remains PENDING — NOT SATISFIED
NEXT GATE: S3 re-review of S2d; gate item 6 stays partially unsatisfied until a cost figure exists
```

---

# S2e — round-02 findings NF4 and NF6

```text
STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, S2e — close S3 round-02 findings NF4 (a failed terminal write still leaves
            only META status=started) and NF6 (ingestion could run without a supersession ledger)
FILES CREATED: none
FILES MODIFIED: modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala
                modules/rag/src/main/scala/dev/scholarchain/rag/semantic/RetrievalService.scala
                modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala
                modules/rag/src/contract/scala/dev/scholarchain/rag/semantic/SemanticRetrievalContractSpec.scala
                docs/agent-runs/phase-08/reports/S2b-rag-report.md (this section)
COMMANDS RUN: sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
              sbt "rag/Test/test" "rag/Contract/test"
              one local mutation run of rag/Test/testOnly (see "Mutation check")
TEST RESULTS: rag/Test 46 passed, 0 failed; rag/Contract 12 passed, 0 failed
VALIDATION RESULTS: both targeted suites green on the final tree; the mutation check shows both new
                    NF4 tests fail against the pre-fix behaviour
ASSUMPTIONS: EmbeddingRunLedger and KeyValueStore were read, never edited. This report file is the
             only non-rag artifact written.
RISKS: see "Residual risks"
MANUAL ACTION REQUIRED: human gate re-record; a minimal terminal row reports zero counters
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: S4 final supervised gate on the repaired tree
```

## Findings addressed

### NF4 — the terminal write is now total, and no `Left` is discarded

Before, `execute` did `val _ = runLedger.fail(stage, error.message)` on both abort paths. If
`fail` returned `Left` — a store refusal, a blank reason, or the `requireFailureCoverage` rule —
the run kept only `META status=started` and the caller never learned why.

`execute` now routes every abort through `terminalFailure`, which makes three attempts:

1. `runLedger.fail(stage, abort)` with the measured counters and the original abort message.
2. On `Left`, `runLedger.fail(normalisedStage(stage), "abort; counters normalised: " + abort)`,
   where `normalisedStage` sets `retries = max(stage.retries, sum(attempts - 1))`, cuts
   `failures` to `stage.rejected` entries when the list is longer, and leaves every other counter
   unchanged.
3. On a second `Left`, `runLedger.fail(minimalStage(stage), …)` with every counter `0`, no
   failures, and the same `runId`/`modelVersion`/`startedAt`/`endedAt`. The reason names both
   earlier refusals.

If a terminal row was written by any of the three, the **original error is returned unchanged**.
Only when all three are refused does the caller receive a `SemanticError.StorageFailure` whose
`reason` names the abort, the measured-counter refusal, the normalised refusal and the minimal
refusal. `SemanticIngestionResult` was not extended: the failure path carries no result, and no
mutable "last error" state was added.

### NF6 — `supersession` is mandatory for ingestion, optional for retrieval

- `SemanticIngestionPipeline.run` now takes `supersession: SupersessionLedger`, positional after
  `runLedger`, with **no default**. The `Option` was removed through `execute`, `processBatches`,
  `writeGroups`, `recordAccepted`, `recordOne` and `supersede`; `supersede` no longer has the
  "no ledger, accept silently" branch.
- The method doc states the reason: a run that replaces or re-embeds content without a ledger
  writes vectors that can never be enumerated for later cleanup.
- `RetrievalService` deliberately keeps `supersession: Option[SupersessionLedger] = None`. Its
  class doc now explains why: retrieval must stay usable, `droppedSuperseded == 0` is then a
  deliberate value rather than evidence of freshness, and a caller can detect staleness by
  comparing an item's `textHash` with the hash of the text `fetchText` returns.

## Migration note for the new mandatory parameter

```scala
// before
SemanticIngestionPipeline.run(documents, model, config, textStore, ledger, vectors,
                              runLedger, startedAt, endedAt)
// after — positional, after runLedger:
SemanticIngestionPipeline.run(documents, model, config, textStore, ledger, vectors,
                              runLedger, supersession, startedAt, endedAt)
```

Every caller must pass a `SupersessionLedger`: `InMemorySupersessionLedger` in tests,
`BlobSupersessionLedger` for local object storage, and the durable ledger once live. This is a
**source-breaking** change for callers outside `modules/rag/**`. There are none in this tree (the
Phase 6 orchestrator and `services` do not call the pipeline), but a future caller must be given a
ledger rather than silently defaulting to `None`.

## Test names and counts

`modules/rag`, +4 tests:

- `SemanticIngestionPipelineSpec` (13 → **15**)
  - "a stage write the ledger refuses is retried normalised and then as a minimal row, and the
    caller sees both the abort and the ledger failure"
  - "one refused stage write is retried once and the original abort error is returned"
- `SemanticRetrievalContractSpec` (11 → **12**)
  - "retrieval without a supersession ledger reports zero dropped and a stale item is detectable
    by its textHash"

New test double, defined in the spec file and confined to `modules/rag/**` test sources:
`StageWriteFailingStore(refusals)` — a `KeyValueStore` that delegates to `InMemoryKeyValueStore`
but refuses every `put` whose sort key starts with `STAGE#embedding`, counting attempts.
`refusals = -1` refuses all three writes; `refusals = 1` refuses only the measured write, so the
normalisation retry succeeds.

What the tests assert:

- `refused == 3`: the measured, normalised **and** minimal writes were all attempted, so no `Left`
  was dropped.
- With all three refused, the returned error is a `StorageFailure` whose message contains
  `aborted`, `no terminal ledger row could be written` and `stage row write refused` — both causes.
- With one refusal, the returned error is the **original** `ModelInvocationDisabled` (not wrapped),
  and the terminal row exists with `status = failed` and a reason beginning
  `abort; counters normalised:`.
- Retrieval without a ledger returns both vectors with `droppedSuperseded == 0`, every item's
  `fetchText` text hashes back to its `textHash`, and the two hashes differ so the stale item is
  identifiable.

## Mutation check (test sensitivity, not a gate)

I temporarily replaced `terminalFailure` with the old `val _ = runLedger.fail(stage,
error.message); Left(error)` and ran the pipeline spec:

```text
==> X …SemanticIngestionPipelineSpec.a stage write the ledger refuses is retried normalised and then as a minimal row, and the caller sees both the abort and the ledger failure
==> X …SemanticIngestionPipelineSpec.one refused stage write is retried once and the original abort error is returned
[error] Failed: Total 15, Failed 2, Errors 0, Passed 13
```

The source was then restored byte-for-byte from a backup (`diff -q` reported identical) before the
final run below.

## Exact verification tails

`sbt "rag/scalafmtAll" "rag/Contract/scalafmt"` — `FMT_EXIT=0`; log ends:

```text
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[success] Total time: 4 s, completed Nov 5, 2026, 5:31:25 PM
[success] Total time: 0 s, completed Nov 5, 2026, 5:31:25 PM
```

Final `sbt "rag/Test/test" "rag/Contract/test"` (recorded 2026-11-05, 5:34:05–5:34:06 PM local):

```text
Test run dev.scholarchain.rag.semantic.SemanticContextSpec finished: 0 failed, 0 ignored, 8 total 0.187s
Test run dev.scholarchain.rag.semantic.SemanticIngestionPipelineSpec finished: 0 failed, 0 ignored, 15 total 0.581s
Test run dev.scholarchain.rag.semantic.DeterministicRenderersSpec finished: 0 failed, 0 ignored, 7 total 0.055s
Test run dev.scholarchain.rag.semantic.ChunkingPolicySpec finished: 0 failed, 0 ignored, 9 total 0.037s
Test run dev.scholarchain.rag.semantic.EmbeddingModelSpec finished: 0 failed, 0 ignored, 7 total 0.021s
[info] Passed: Total 46, Failed 0, Errors 0, Passed 46
[success] Total time: 11 s, completed Nov 5, 2026, 5:34:05 PM
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 12 total 0.792s
[info] Passed: Total 12, Failed 0, Errors 0, Passed 12
[success] Total time: 2 s, completed Nov 5, 2026, 5:34:06 PM
```

The first attempt of the new retrieval test failed because I hashed the raw body instead of the
chunked text (`SemanticRetrievalContractSpec.scala:768`); chunking normalises whitespace, so the
test now hashes the chunk. That was a defect in my test, not in the code; it is recorded here
because failed runs are preserved.

I did **not** run `bash scripts/build/check.sh`, as the work order requires only the targeted
suites.

## Residual risks

- A minimal row records every counter as `0`, so it under-reports a run that did write text
  objects. It is the last resort and its reason says so; a reader must not treat a zero-count
  failed row as proof that nothing was written.
- `normalisedStage` raises `retries` to satisfy the ledger's coverage rule. That value is
  consistent with the recorded failures but is not the raw measurement; the prefixed reason marks
  it as a repair.
- NF5 (shrinking documents are still not superseded) is **not** addressed by this order and
  remains open.
- NF8 (the supersession ledger validates shape, not meaning) is a `storage-engineer` finding and
  remains open.

## Security statement

No AWS call, no `terraform` command, no network call, no deletion and no commit/push was made. The
only process started was the local `sbt` build. `modules/storage/**`, `modules/core/**`,
`build.sbt`, `project/**` and `tests/**` were read-only for this order and were not edited; the
`modules/storage/**` entries visible in `git status` predate this order and belong to other owners.

---

## S2f — close round-02 finding NF5 (orphaned chunks of a shrinking document)

```text
STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 8, order S2f — close round-02 finding NF5
FILES CREATED: modules/rag/src/main/scala/dev/scholarchain/rag/semantic/ContentHashLedgerDirectory.scala
FILES MODIFIED: modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala
               modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala
               docs/agent-runs/phase-08/reports/S2b-rag-report.md (this section)
COMMANDS RUN: sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
              sbt "rag/Test/test" "rag/Contract/test"
              (earlier diagnostics: sbt "rag/compile", sbt "rag/Test/testOnly ...SemanticIngestionPipelineSpec")
TEST RESULTS: rag/Test 50 passed; rag/Contract 12 passed
VALIDATION RESULTS: formatting clean; both suites green on the S2f tree
ASSUMPTIONS: the call site holds the BlobStore/bucket/dataset it used to build the BlobContentHashLedger
RISKS: RunLedger stage row does not carry orphansSuperseded (documented gap); InMemoryContentHashLedger is not enumerable
MANUAL ACTION REQUIRED: none for rag; the reviewer must re-check NF5 against this tree
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: next supervised gate record must include the S2f tree
```

### 1. The defect and the shape of the fix

`EmbeddingWorkQueue.plan` can decide only about the entity keys it is offered. When a document is
re-rendered shorter (3 chunks → 2), the ledger entry and the vector of index `-c3` are never
offered, never planned, and never superseded: they stay retrievable and no supersession ledger
names them. NF5 is that gap, and it is a rag consumer problem, not a storage defect: the
`ContentHashLedger` port is lookup-only by contract.

The fix adds one rag-owned read port in `modules/rag/**` and one step in the pipeline. `modules/storage/**`,
`modules/core/**`, `build.sbt`, `project/**` and `tests/**` were not edited.

### 2. `ContentHashLedgerDirectory` (new, rag-owned)

```scala
trait ContentHashLedgerDirectory {
  def entries: Either[StorageError, Vector[(String, EmbeddingFingerprint)]]
}
object ContentHashLedgerDirectory {
  val NotEnumerableReason = "ledger cannot be enumerated; orphan detection is unavailable"
  def fromBlobs(blobs: BlobStore, bucket: String, dataset: String): Either[SemanticError, ContentHashLedgerDirectory]
  def apply(ledger: ContentHashLedger, blobs: BlobStore, bucket: String, dataset: String): Either[SemanticError, ContentHashLedgerDirectory]
}
```

**Enumerable-ledger limitation.** Only `BlobContentHashLedger` is enumerable. Its public `objectKey`
names the one ledger object it owns, and that object is a deterministic, sorted TSV of every entry;
the adapter reads it back through the storage module's own `BlobContentHashLedger.decode`, so a
malformed line is a `Left` and never a silently skipped entry — no second format was invented.

`InMemoryContentHashLedger` keeps its entries in a **private** map with no public enumeration
member. It is therefore **not** enumerable: `apply` refuses it with
`Left(SemanticError.InvalidInput("ledger", NotEnumerableReason))`. No structural or reflective
lookup (`getClass.getMethod("entries")` and the like) is used anywhere; that was rejected by the
work order and would in any case depend on private state that no contract protects.

**Why the blob store is a parameter.** `BlobContentHashLedger` takes the `BlobStore`, `bucket` and
`dataset` as constructor arguments **without public accessors**, so an adapter built from the ledger
alone could not read it back without reflection. The supported path is therefore
`fromBlobs(blobs, bucket, dataset)`, where the call site supplies the three values it already used to
create the ledger. `apply(ledger, blobs, bucket, dataset)` keeps the required
`apply(ContentHashLedger)` shape while refusing every non-blob ledger.

### 3. The retired-entry convention

For every orphan, `SemanticIngestionPipeline.retireOrphans` records:

```scala
SupersessionEntry(entityKey, prior.vectorKey, prior.vectorKey, prior.modelVersion, prior.modelVersion)
```

i.e. **`previousVectorKey == nextVectorKey` and `previousModelVersion == nextModelVersion`**. That
equality is the marker: a key that exists on both sides was *retired* (it no longer exists), not
*moved* to a new key. Nothing is deleted — the ledger entry, the text object and the vector all
remain — exactly as a replacement's previous vector remains. `SupersessionLedger.requireEntry`
validates shape rather than forbidding equal keys, so the entry is recordable, and `RetrievalService`
drops any hit whose key is in `supersededKeys`, so the retired chunk stops being returned.

**Which entries are orphans.** An entry is retired only when all of these hold:

1. its `entityKey` starts with `<documentType>#` for a document type **present in this run**;
2. this run's plan did **not offer** its entity key;
3. the run is given a directory (`Some`), not `None`.

Condition 2 is evaluated against every key offered by this run — chunks that planned to embed,
chunks the ledger skipped as unchanged, chunks the plan rejected — so a *growing* re-render and a
*changed-text* re-render retire nothing: every existing index is offered again and superseded by the
normal `recordOne` path.

**Ordering.** Retirement runs after planning and before `runLedger.begin` / the first batch, and the
orphan keys are sorted before writing, so the recorded bytes are deterministic. A failed **write** of
a retirement entry is a `Left` (a discovered orphan that cannot be enumerated defeats the purpose);
only enumeration failures and a non-enumerable ledger are tolerated, and each is reported below.

### 4. Pipeline signature and result

`run` gained a last parameter `directory: Option[ContentHashLedgerDirectory] = None`.
`SemanticIngestionResult` gained a last field `orphansSuperseded: Long = 0L`.

| Configuration | Behaviour | `orphansSuperseded` |
|---|---|---|
| directory = `Some(blob directory)`, document shrank | orphans retired, stale hits filtered | count of retired entries |
| directory = `Some(blob directory)`, document grew/changed | nothing retired | 0 |
| directory = `None` | run succeeds; stale keys stay unenumerable (documented fallback) | 0 |
| directory = `None` **or** a refused/non-enumerable adapter | typed, reported skip; run succeeds | 0 |

### 5. The RunLedger stage-row gap (documented)

`orphansSuperseded` is reported **only** on `SemanticIngestionResult`. It is **not** in the
`EmbeddingRunStage` row, because `EmbeddingRunStage` lives in `modules/storage/**` and adding a
column there would require a storage change this order forbids. **Gap:** a reader of the run ledger
alone cannot see how many orphans a run retired; the count is available only from the in-process
result. It is also deliberately **not** folded into `skippedDuplicateKey` or `rejected`, so no
existing counter changes meaning.

### 6. Tests (`SemanticIngestionPipelineSpec`)

New tests (4), for a spec of **19** total (was 15):

| Test | Proves |
|---|---|
| `a shrinking re-render retires the vanished chunk through the ledger directory` | 3 chunks → 2; `orphansSuperseded == 1`; the vanished key is in `supersededKeys`; its history entry has `previousVectorKey == nextVectorKey`; the vector is still physically stored (3, nothing deleted); `RetrievalService` reports `droppedSuperseded >= 1` and never returns the retired key |
| `a shrinking re-render without a directory reports zero orphans and keeps the stale hit` | same scenario, `directory = None`: `orphansSuperseded == 0`, the key is absent from `supersededKeys`, and retrieval **still returns** the stale hit — the documented fallback, and the proof that the two behaviours differ |
| `a growing re-render adds chunks and retires none` | 2 chunks → 3: `orphansSuperseded == 0`, `supersededKeys` empty |
| `a ledger that cannot be enumerated is refused by the adapter and reported, not silent` | `InMemoryContentHashLedger` → `Left(InvalidInput('ledger', NotEnumerableReason))`; the pipeline with such a directory succeeds with `orphansSuperseded == 0` |

All tests use a `BlobContentHashLedger` + `BlobSupersessionLedger` over a real `LocalBlobStore` in a
temp directory and `ContentHashLedgerDirectory.fromBlobs`.

### 7. Exact command tails observed

```
sbt "rag/scalafmtAll" "rag/Contract/scalafmt"
[info] scalafmt: Formatting 2 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[info] scalafmt: Formatting 1 Scala sources (/home/mngo/projects/ScholarChain/modules/rag)...
[info] scalafmt: Reformatted 2 Scala sources
[success] Total time: 3 s, completed Nov 5, 2026, 5:41:47 PM
[success] Total time: 0 s, completed Nov 5, 2026, 5:41:47 PM

sbt "rag/Test/test" "rag/Contract/test"
Test run dev.scholarchain.rag.semantic.SemanticIngestionPipelineSpec finished: 0 failed, 0 ignored, 19 total 0.53s
[info] Passed: Total 50, Failed 0, Errors 0, Passed 50
[success] Total time: 8 s, completed Nov 5, 2026, 5:42:06 PM
[info] compiling 1 Scala source to .../modules/rag/target/scala-3.3.9/contract-classes ...
[info] done compiling
Test run dev.scholarchain.rag.semantic.SemanticRetrievalContractSpec finished: 0 failed, 0 ignored, 12 total 0.556s
[info] Passed: Total 12, Failed 0, Errors 0, Passed 12
[success] Total time: 4 s, completed Nov 5, 2026, 5:42:10 PM
```

`bash scripts/build/check.sh` was **not** run, as instructed.

### 8. Honest limits

- **Superseded vectors are still not dropped.** NF5's first half (no supersession entry for a
  shrinking document) is closed; the second half (reclaiming the storage) remains a destructive
  operation behind the human gate, exactly as before.
- The retired-entry convention overloads `SupersessionEntry`'s meaning for the `x == x` case. A
  consumer that wants to distinguish "retired" from "replaced" must compare the two keys; the
  storage validator intentionally does not enforce this reading (NF8 remains a storage finding).
- Orphan detection is scoped to the **document types present in this run**. A run that processes a
  subset of a dataset's documents cannot retire orphans of the documents it did not receive.
- `InMemoryContentHashLedger` remains non-enumerable, so in-memory-only flows (tests, dry runs) get
  `orphansSuperseded == 0` unless a blob directory is supplied.

### Security statement

No AWS call, no `terraform` command, no network call, no deletion of any S3, DynamoDB, Neptune or
vector object, and no commit/push was made. The only processes started were the local `sbt` build and
the local test suites; the tests write to OS temp directories only. `modules/storage/**`,
`modules/core/**`, `build.sbt`, `project/**` and `tests/**` were read but not edited.
