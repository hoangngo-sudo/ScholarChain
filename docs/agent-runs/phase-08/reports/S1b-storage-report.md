# S1b — storage report (Phase 8, order S1b)

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 8 order S1b — content-hash ledger, embedding run ledger and bounded embedding
work queue, additive to S1a, with unit tests.

No AWS call was made. No network call of any kind was made. No Terraform was run. Nothing was
committed or pushed. Only `modules/storage/**` and this report file were written.

## Files created

- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/ContentHashLedger.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedger.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingWorkQueue.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/ContentHashLedgerSpec.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedgerSpec.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingWorkQueueSpec.scala`
- `docs/agent-runs/phase-08/reports/S1b-storage-report.md` (this file)

## Files modified

None. S1a sources and `VectorIndexSchema` are unchanged. `build.sbt`, `project/**`,
`modules/rag/**`, `modules/core/**` and `tests/**` were not touched.

## Public API implemented

```scala
package dev.scholarchain.storage.embedding

sealed trait LedgerDecision extends Product with Serializable
object LedgerDecision {
  case object EmbedNew extends LedgerDecision
  case object SkipUnchanged extends LedgerDecision
  final case class ReembedModelChanged(previousModelVersion: String) extends LedgerDecision
  final case class ReplaceContentChanged(previousTextHash: String) extends LedgerDecision
}

trait ContentHashLedger {
  def find(entityKey: String): Either[StorageError, Option[EmbeddingFingerprint]]
  def record(entityKey: String, fingerprint: EmbeddingFingerprint): Either[StorageError, Unit]
}

object ContentHashLedger {
  val FieldSeparator: Char = '\t'
  def decide(entityKey: String, previous: Option[EmbeddingFingerprint],
             next: EmbeddingFingerprint): Either[StorageError, LedgerDecision]
  def requireRecordable(fingerprint: EmbeddingFingerprint): Either[StorageError, EmbeddingFingerprint]
  def requireEntityKey(entityKey: String): Either[StorageError, String]
  def hasSeparator(value: String): Boolean
}

final class InMemoryContentHashLedger extends ContentHashLedger

final class BlobContentHashLedger(blobs: BlobStore, bucket: String, dataset: String)
    extends ContentHashLedger {
  val prefix: String                      // "semantic-context"
  val objectKey: Either[StorageError, String]
}

object BlobContentHashLedger {
  val SubPrefix: String   // "embedding-ledger"
  val FileName: String    // "content-hash-ledger.tsv"
  val ContentType: String // "text/tab-separated-values; charset=utf-8"
  val FieldCount: Int     // 4
  def objectKeyFor(dataset: String): Either[StorageError, String]
  def encode(entries: Vector[(String, EmbeddingFingerprint)]): String
  def decode(text: String, source: String): Either[StorageError, Vector[(String, EmbeddingFingerprint)]]
}

final case class EmbeddingFailure(itemKey: String, attempts: Int, reason: String)

final case class EmbeddingRunStage(
    runId: String, modelVersion: String, startedAt: String, endedAt: String,
    attempted: Long, written: Long, skippedUnchanged: Long, skippedDuplicateKey: Long,
    rejected: Long, retries: Long, failures: Vector[EmbeddingFailure]
) {
  def totalSkipped: Long
  def isReconciled: Boolean
}

final class EmbeddingRunLedger(store: KeyValueStore, table: String = "RunLedger") {
  def begin(runId: String, modelVersion: String, startedAt: String): Either[StorageError, WriteOutcome]
  def finish(stage: EmbeddingRunStage): Either[StorageError, WriteOutcome]
  def readMeta(runId: String): Either[StorageError, Option[Row]]
  def readStage(runId: String): Either[StorageError, Option[Row]]
}

object EmbeddingRunLedger {
  val StageName: String          // "embedding"
  val FailureSeparator: Char     // '|'
  def renderFailure(failure: EmbeddingFailure): String
  def reconciliationLine(stage: EmbeddingRunStage): String
}

final case class EmbeddingWorkItem(
  entityKind: String, entityId: String, primaryIdAttribute: String, index: String,
  documentType: String, sourceDataset: String, modelVersion: String, runId: String, text: String,
  yearStart: Option[Int] = None, yearEnd: Option[Int] = None,
  topicId: Option[String] = None, institutionId: Option[String] = None,
  entityKey: Option[String] = None
) { def ledgerKey: String }

final case class PlannedEmbedding(item: EmbeddingWorkItem, fingerprint: EmbeddingFingerprint,
  decision: LedgerDecision, metadata: EmbeddingMetadata)

final case class EmbeddingWorkPlan(toEmbed: Vector[PlannedEmbedding],
  skippedUnchanged: Vector[PlannedEmbedding], batches: Vector[Vector[PlannedEmbedding]],
  rejected: Vector[RejectedRecord], offered: Long) {
  def isReconciled: Boolean
  def reconciliationLine: String
}

object EmbeddingWorkQueue {
  val DuplicateEntityKeyReason: String = "duplicate entityKey in this batch"
  def plan(items: Vector[EmbeddingWorkItem], ledger: ContentHashLedger,
           batchSize: Int): Either[StorageError, EmbeddingWorkPlan]
}
```

Contract notes:

- `decide` is pure: no clock, randomness, locale or host name. `None` is `EmbedNew`; identical
  text hash and model version is `SkipUnchanged`; identical text with a new model version is
  `ReembedModelChanged`; changed text is `ReplaceContentChanged`. A recorded key that equals the
  offered key while the text hash differs, or while the model version differs, is
  `Left(StorageError.MalformedMetadata(...))` — the key/text-binding gate.
- `InMemoryContentHashLedger.record` is idempotent and replaces the entry for the key; contradiction
  detection lives in `decide`, which sees the previous entry first.
- `BlobContentHashLedger` writes one object at
  `semantic-context/<dataset>/embedding-ledger/content-hash-ledger.tsv`, one line per entry
  `<entityKey>TAB<textHash>TAB<modelVersion>TAB<vectorKey>`, sorted by entity key, with a trailing
  newline. A field carrying TAB, CR or LF is `Left(StorageError.IllegalIdentifier)`. An absent
  object reads as an empty ledger; a malformed, repeated or short/long line is
  `Left(StorageError.MalformedRow(...))` and is never skipped. Re-recording the same fingerprint
  produces byte-identical content.
- `EmbeddingRunLedger.begin` writes the `RUN#<runId>`/`META` row (`status=started`,
  `modelVersion`, `startedAt`) with `WriteCondition.IfAbsent`, so a retried begin is `Skipped` and
  never rewrites the start time. `finish` writes `RUN#<runId>`/`STAGE#embedding` with `Always` and
  refuses (typed `MalformedRow`, nothing written) when
  `attempted != written + skippedUnchanged + skippedDuplicateKey + rejected`, when a counter is
  negative, or when a failure has a blank item key/reason or a negative attempt count. Failures are
  written as `StorageValue.TextList` of `<itemKey>|<attempts>|<reason>`, plus `failureCount` and
  `retries`. Rows are built with `Row.of`-style unique attribute names; a duplicate name would be a
  typed error, not an exception. The class drives only the `KeyValueStore` port.
- `EmbeddingWorkQueue.plan` validates in the fixed order (declared index, non-blank text, stable
  `sch1:` entity id, computable fingerprint, empty `metadata.problems(index)`), rejects later
  duplicates of an accepted entity key with the fixed reason, keeps the first accepted item,
  classifies accepted items through `ContentHashLedger.decide`, groups `toEmbed` with
  `grouped(batchSize)` in input order, and never writes to the ledger. `batchSize <= 0` rejects
  every item with a reason naming the batch size, mirroring `VectorBatchPlanner`. A ledger backend
  failure or a key-contradiction decision aborts the whole plan with `Left`.

## Tests added

| Suite | Tests | Names |
|---|---|---|
| `ContentHashLedgerSpec` | 15 | unrecorded key is EmbedNew; same text+model skipped; new model re-embeds; new text replaces content (same and new model); one key cannot carry two texts; one key cannot carry two model versions; in-memory record is idempotent and find returns it; in-memory rejects a blank entity key; blob ledger round-trips and persists across instances; entries sorted by entity key; recording twice leaves one line and identical bytes; absent object reads empty; malformed line is an error; TAB/CR/LF fields rejected |
| `EmbeddingRunLedgerSpec` | 9 | begin creates the META row; retried begin is `Skipped`; finish writes the STAGE row with retries/failureCount/failures and unique attribute names; non-reconciled counters return `Left` and write nothing; `readMeta`/`readStage` return what was written; unknown run returns `None`; negative counter rejected; blank failure reason rejected; unusable run id rejected |
| `EmbeddingWorkQueueSpec` | 15 | new item planned with fingerprint; unchanged text+model skipped; planning never records; model change re-embeds; content change re-embeds; unknown index rejected; blank text rejected; non-`sch1:` id rejected; disallowed metadata rejected; impossible year window rejected; duplicate entity key rejected after the first; batches never exceed the batch size and preserve input order; `batchSize = 0` rejects everything; `offered` reconciles for a mixed batch; rejected record keeps the entity key label |

39 new tests. Storage suite total after this order: **174 passed, 0 failed, 0 errors** (135 before
this order + 39 new).

## Commands run

```text
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "storage/Test/compile"                             # exit 0 after fixing a Char split and a type mismatch
sbt "storage/scalafmtAll" "storage/Contract/scalafmt"  # exit 0
sbt "storage/Test/test"                                # exit 0
```

`bash scripts/build/check.sh` was deliberately **not** run; it is reserved for the supervised S4
gate per the work order.

## Exact tail of `sbt "storage/Test/test"`

```text
Test run dev.scholarchain.storage.embedding.EmbeddingWorkQueueSpec started
dev.scholarchain.storage.embedding.EmbeddingWorkQueueSpec: finished 0.033s
Test run dev.scholarchain.storage.embedding.EmbeddingWorkQueueSpec finished: 0 failed, 0 ignored, 15 total 0.034s
Test run dev.scholarchain.storage.source.RowFormatSpec started
dev.scholarchain.storage.source.RowFormatSpec: finished 0.013s
Test run dev.scholarchain.storage.source.RowFormatSpec finished: 0 failed, 0 ignored, 3 total 0.014s
Test run dev.scholarchain.storage.s3.S3BlobStoreFailureSpec started
dev.scholarchain.storage.s3.S3BlobStoreFailureSpec: finished 0.241s
Test run dev.scholarchain.storage.s3.S3BlobStoreFailureSpec finished: 0 failed, 0 ignored, 2 total 0.242s
Test run dev.scholarchain.storage.source.CsvRowSourceSpec started
dev.scholarchain.storage.source.CsvRowSourceSpec: finished 0.007s
Test run dev.scholarchain.storage.source.CsvRowSourceSpec finished: 0 failed, 0 ignored, 4 total 0.007s
Test run dev.scholarchain.storage.SerializationRoundTripSpec started
dev.scholarchain.storage.SerializationRoundTripSpec: finished 0.012s
Test run dev.scholarchain.storage.SerializationRoundTripSpec finished: 0 failed, 0 ignored, 3 total 0.012s
Test run dev.scholarchain.storage.embedding.EmbeddingMetadataSpec started
dev.scholarchain.storage.embedding.EmbeddingMetadataSpec: finished 0.014s
Test run dev.scholarchain.storage.embedding.EmbeddingMetadataSpec finished: 0 failed, 0 ignored, 15 total 0.014s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec started
dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec: finished 0.011s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec finished: 0 failed, 0 ignored, 4 total 0.011s
[info] Passed: Total 174, Failed 0, Errors 0, Passed 174
[success] Total time: 2 s, completed Nov 5, 2026, 12:45:19 PM
```

The same run reported the two other new suites earlier in the log:

```text
Test run dev.scholarchain.storage.embedding.EmbeddingRunLedgerSpec finished: 0 failed, 0 ignored, 9 total 0.042s
Test run dev.scholarchain.storage.embedding.ContentHashLedgerSpec finished: 0 failed, 0 ignored, 15 total 0.041s
```

## AWS and evidence statement

No AWS API was invoked, directly or indirectly. No network connection was opened. No Terraform
command was run. Every store used by the tests is local: `InMemoryKeyValueStore` and
`LocalBlobStore` over a temporary directory. Live S3, DynamoDB, S3 Vectors, Bedrock and OpenSearch
behaviour is **not** proven here. Throughput, latency and cost remain **PENDING**; this order
records no runtime or performance measurement.

## Assumptions

- The default ledger identity `documentType + "#" + entityId` is the pipeline's identity; an
  explicit `entityKey` overrides it and is used verbatim when non-blank.
- Duplicate detection runs after an item's own validation, so an invalid later duplicate is
  rejected for its validation reason rather than as a duplicate; the first *valid* item reserves
  the key. This keeps every offer classified exactly once.
- A key contradiction returned by `ContentHashLedger.decide` aborts the plan with `Left` instead of
  rejecting the single item, because it means the ledger and the rendered fingerprint disagree
  about identity, not that one record is malformed.
- Ledger and stage rows carry no identity scope, TTL or clock-derived field; all timestamps are
  caller-supplied strings.

## Limitations

- The blob ledger rewrite is read-modify-write of the whole object; concurrent writers to the same
  dataset can lose an entry. It is intended for a single supervised run per dataset, which is the
  Phase 8 scope. Conditional writes would need an S3 precondition the `BlobStore` port does not
  expose.
- `LocalBlobStore` keeps one version per key; S3 version-aware reads of the ledger are unproven.
- `finish` overwrites the stage row with `Always`; intermediate stage retries are only visible
  through `retries` and `failures`, not as separate rows.
- The bounded load test for the composed ingestion path belongs to S2
  (`SemanticIngestionPipeline`); this order's evidence is the unit suite, per the work order.

## Manual action required

None for S1b. The supervised `bash scripts/build/check.sh` gate remains S4's.

NEXT GATE: code review (S3), then the supervised S4 gate.
