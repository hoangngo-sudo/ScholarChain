# S1a — storage report (Phase 8, order S1a)

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 8 order S1a — ingestion primitives (embedding fingerprint, embedding metadata,
semantic document store) plus the additive `VectorIndexSchema` metadata allow-list extension and
their unit tests.

No AWS call was made. No network call of any kind was made. No Terraform was run. Nothing was
committed or pushed. Only `modules/storage/**` and this report file were written.

## Files created

- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingFingerprint.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingMetadata.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/SemanticDocumentStore.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingFingerprintSpec.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingMetadataSpec.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/SemanticDocumentStoreSpec.scala`
- `docs/agent-runs/phase-08/reports/S1a-storage-report.md` (this file)

## Files modified

- `modules/storage/src/main/scala/dev/scholarchain/storage/s3vectors/VectorIndexSchema.scala`
  - Only the five `allowedMetadataKeys` sets and the object/`IndexDefinition` doc comment changed.
    Index names, `requiresTextRef` and `documentType` are untouched.
  - `researcher-profile-v1`: `researcherId, identityScope, source, documentType` + `modelVersion,
    textHash, runId, yearStart, yearEnd, topicId, institutionId` (11 keys).
  - `collaboration-community-v1`: `communityId, identityScope, yearStart, yearEnd, documentType`
    + `modelVersion, textHash, runId, source, topicId, institutionId` (11 keys).
  - `paper-abstract-v1`: `workId, source, yearStart, yearEnd, documentType` + `modelVersion,
    textHash, runId, topicId, institutionId` (10 keys).
  - `collaboration-path-v1`: `researcherId, communityId, yearStart, yearEnd, documentType` +
    `modelVersion, textHash, runId, source, topicId, pathId` (11 keys).
  - `topic-institution-summary-v1`: `topicId, institutionId, documentType` + `modelVersion,
    textHash, runId, source, yearStart, yearEnd` (9 keys).
  - Every set is at or below `VectorMetadataPolicy.MaxKeys` (20); a test asserts this.

## Public API implemented

```scala
package dev.scholarchain.storage.embedding

final case class EmbeddingFingerprint(textHash: String, modelVersion: String, vectorKey: String)

object EmbeddingFingerprint {
  val ContentVersionHashLength: Int = 16
  def textHashOf(text: String): String
  def contentVersion(modelVersion: String, textHash: String): Either[StorageError, String]
  def vectorKey(entityKind: String, stableId: String, modelVersion: String, textHash: String): Either[StorageError, String]
  def fingerprint(entityKind: String, stableId: String, modelVersion: String, textHash: String): Either[StorageError, EmbeddingFingerprint]
  def validateModelVersion(modelVersion: String): Either[StorageError, String]
  def validateTextHash(textHash: String): Either[StorageError, String]
}

final case class EmbeddingMetadata(
  vectorKey: String, entityId: String, entityKind: String, primaryIdAttribute: String,
  documentType: String, sourceDataset: String, modelVersion: String, textHash: String,
  runId: String, yearStart: Option[Int], yearEnd: Option[Int],
  topicId: Option[String], institutionId: Option[String]
) {
  def toVectorMetadata: Vector[(String, String)]
  def problems(index: String): Vector[String]
  def isWellFormedFor(index: String): Boolean   // convenience, problems(index).isEmpty
}

final case class StoredSemanticDocument(textRef: String, sha256: String, byteLength: Long)

final class SemanticDocumentStore(blobs: BlobStore, bucket: String, dataset: String) {
  val prefix: String        // "semantic-context"
  val contentType: String   // "text/plain; charset=utf-8"
  def put(runId: String, version: String, documentType: String, documentId: String, text: String): Either[StorageError, StoredSemanticDocument]
  def get(textRef: String): Either[StorageError, String]
  def verify(textRef: String, expectedSha256: String): Either[StorageError, Unit]
}

object SemanticDocumentStore {
  val Prefix: String = "semantic-context"
  val ContentType: String = "text/plain; charset=utf-8"
}
```

Contract notes:

- Content version is `<modelVersion>-<textHash.take(16)>`; `textHash` must be 64 lowercase hex and
  `modelVersion` must be non-blank with no `#`, `/`, whitespace or control character. Failures are
  `StorageError.IllegalIdentifier`, never exceptions.
- `EmbeddingMetadata.toVectorMetadata` emits, in fixed order: `primaryIdAttribute -> entityId`,
  `source`, `documentType`, `modelVersion`, `textHash`, `runId`, then `yearStart`/`yearEnd` when
  present, then `topicId`/`institutionId` when present. Each key is emitted at most once; when the
  primary id attribute is `topicId` or `institutionId`, the optional value of the same name is not
  repeated and the primary value wins. `identityScope` is never written.
- `EmbeddingMetadata.problems(index)` reports blank required values, keys not allowed by the named
  index, repeated emitted keys, a primary id attribute that collides with a reserved key, Phase 7
  metadata policy violations (count, per-value bytes, total bytes), an unparsable vector key, a
  vector key whose entity id or kind disagrees with the bundle, and `yearStart > yearEnd`.
- `SemanticDocumentStore.put` writes UTF-8 under
  `semantic-context/<dataset>/run=<runId>/v=<modelVersion>/<documentType>-<documentId>.txt` using
  `StorageKeys.s3ObjectKey`, and returns the key, the real SHA-256 of the written bytes and their
  length. `verify` re-reads the bytes and compares the recomputed hash, returning
  `StorageError.MalformedRow` on a mismatch. Blank references return `StorageError.IllegalIdentifier`
  before any store access.

## Tests added

| Suite | Tests | Names |
|---|---|---|
| `EmbeddingFingerprintSpec` | 13 | text hash is lowercase-hex SHA-256 of the UTF-8 bytes; content version is model + 16 hex; same entity/text/model gives same key; different text gives different key; different model gives different key; different entity gives different key; invalid text hash rejected; invalid model version rejected; entity kind with delimiter rejected; unstable entity id rejected; key validates under `StorageKeys.validateVectorKey`; fingerprint carries hash/model/key; fingerprint rejects invalid input without throwing |
| `EmbeddingMetadataSpec` | 15 | fixed key order; rendered values; absent optionals not emitted; no key emitted twice (incl. `topicId` primary collision); well-formed profile bundle; key not allowed by `paper-abstract-v1` reported; unknown index reported; `yearStart > yearEnd` reported; blank required value reported; entity id / vector key mismatch reported; unparsable vector key reported; oversized value reported; every allow-list within `MaxKeys`; planner accepts a profile bundle with a small embedding and a `textRef`; planner rejects a paper-abstract bundle with a disallowed key |
| `SemanticDocumentStoreSpec` | 10 | put/get round trip; stored hash equals SHA-256 of the UTF-8 bytes; key starts with `semantic-context/` and is run/version scoped; verify passes; verify fails after the bytes at the key were replaced; verify fails on a wrong expected hash; blank reference rejected; document type with `/` rejected; mutable `latest` version rejected; missing key yields `BackendUnavailable` |

38 new tests. Storage suite total after this order: **135 passed, 0 failed, 0 errors**.

## Commands run

```text
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "storage/scalafmtAll" "storage/Contract/scalafmt"      # exit 0
sbt "storage/Test/test"                                    # exit 0 after the fix below
```

`bash scripts/build/check.sh` was deliberately **not** run (reserved for the supervised S4 gate per
the work order).

## Exact tail of `sbt "storage/Test/test"`

```text
Test run dev.scholarchain.storage.embedding.EmbeddingMetadataSpec finished: 0 failed, 0 ignored, 15 total 0.034s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec started
dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec: finished 0.013s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec finished: 0 failed, 0 ignored, 4 total 0.014s
[info] Passed: Total 135, Failed 0, Errors 0, Passed 135
[success] Total time: 6 s, completed Nov 5, 2026, 12:39:16 PM
```

First run of the same command failed with one assertion
(`no metadata key is emitted twice`: "metadata key 'topicId' is emitted 2 times"). The cause was a
duplicate check that ran over the pre-dedup candidate list, contradicting the required rule that the
`topicId` primary/optional collision is emitted once without being a problem. The check was moved to
the emitted list and a reserved-key collision check was added; the rerun is the tail above. The
failing run is preserved in `/tmp/s1a-storage-test.log` history terms only (overwritten by the
rerun); no result is invented.

## Assumptions

- `EmbeddingMetadata.problems` takes its allowed-key set from `VectorIndexSchema.byName(index)`; an
  unknown index name is reported rather than treated as "all keys allowed".
- `entityKind` must equal the vector key's first segment and `entityId` its second; both mismatches
  are reported.
- `EmbeddingFingerprint.textHashOf` requires non-null text; a null argument is a programming error,
  not a modelled `StorageError`.
- `SemanticDocumentStore.verify` compares the hash of the bytes read back, not of a re-decoded
  string.

## Limitations

- Unit-level only: the store is exercised against `LocalBlobStore` (local filesystem). Live S3,
  S3 Vectors ingestion, Bedrock and throughput/latency/cost remain **PENDING** per the work order.
- `SemanticDocumentStore` does not implement conditional create; two writers of the same
  run/version/type/id would overwrite each other (same bytes if the text is identical).
- The bounded load test for the storage ingestion path belongs to S2 composition
  (`SemanticIngestionPipeline`) and is not part of S1a; this order's evidence is the unit suite.
- `LocalBlobStore` keeps a single version per key, so version-aware reads are unproven here.

## Manual action required

None for S1a. The supervised `bash scripts/build/check.sh` gate remains S4's.

NEXT GATE: code review (S3), then the supervised S4 gate.

---

# S1c — integration repair: `textRef` on the vector metadata contract

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 8, S1c — allow the `textRef` pointer the S2b pipeline writes, and validate it.
Date: 2026-11-05.

No AWS call was made. No network call of any kind was made. No Terraform was run. Nothing was
committed or pushed. Only `modules/storage/**` and this report file were written; `modules/rag/**`,
`modules/core/**`, `build.sbt`, `project/**` and `tests/**` were not touched.

## Defect being repaired

`SemanticIngestionPipeline` writes
`metadata.toVectorMetadata :+ ("textRef" -> stored.textRef)` (`modules/rag/.../SemanticIngestionPipeline.scala`,
lines 440-446), flagged in the S2b report's "Assumptions and deviations" item 1. None of the five
`VectorIndexSchema` allow-lists contained `textRef`, so `VectorBatchPlanner.plan` rejected every
Phase 8 record on the real path. The rag tests did not catch it because the in-memory vector store
does not validate metadata. The Phase 8 gate requires the text pointer to travel with the vector
result, so storage had to accept it.

## Files modified

- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingMetadata.scala`
  - `textRef: Option[String] = None` added as the **last** constructor parameter, so every existing
    construction (including `EmbeddingWorkQueue.metadataOf`, which plans before the document is
    written) compiles unchanged.
  - `toVectorMetadata` emits `"textRef" -> <value>` **last**, only when defined and non-blank. All
    pre-existing keys keep their order; the `topicId`/`institutionId` primary-collision rule is
    unchanged.
  - `problems(index)` gains, only when `textRef` is defined: non-blank; must start with
    `semantic-context/`; must not contain `#` or whitespace; and, as a forward guard, the named
    index must allow a `textRef` key. `textRef` remains **optional**, because planning happens
    before the ordinary-S3 write; `VectorBatchPlanner` still enforces `record.textRef` for indexes
    whose `requiresTextRef` is true.
  - Doc comments updated: the fixed-order sentence now ends with "and `textRef` last when present".
- `modules/storage/src/main/scala/dev/scholarchain/storage/s3vectors/VectorIndexSchema.scala`
  - `"textRef"` added to all five `allowedMetadataKeys` sets. Names, `requiresTextRef` and
    `documentType` unchanged. Key counts are now `researcher-profile-v1` 12,
    `collaboration-community-v1` 12, `paper-abstract-v1` 11, `collaboration-path-v1` 12,
    `topic-institution-summary-v1` 10 — all at or below `VectorMetadataPolicy.MaxKeys` (20).
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingMetadataSpec.scala`
  (extended, not rewritten).

## Tests added (6 new; the suite is now 21 tests)

1. a textRef is emitted last when present and omitted when absent
2. a bundle carrying a semantic-context textRef has no problems for `researcher-profile-v1`
3. a textRef outside the `semantic-context/` prefix is reported
4. a textRef containing the `#` delimiter or whitespace is reported
5. a record with `textRef` metadata and `textRef = Some(...)` is planned for **all five** indexes
   (4-dim embedding, no rejections, `isReconciled(1)` per index)
6. a `researcher-profile-v1` record whose `VectorRecord.textRef` is `None` is still rejected

The pre-existing "every index allow-list stays within the metadata key policy" test still covers
the `MaxKeys` bound; no other test was modified.

## Commands run (exact)

```text
export PATH="$HOME/.local/bin:$PATH"; export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
sbt "storage/scalafmtAll" "storage/Contract/scalafmt"     # exit 0
sbt "storage/Test/test"                                   # exit 0
bash scripts/build/check.sh                               # exit 0 (see below)
```

`bash scripts/build/check.sh` was **not** in the order's targeted verification list, but the
completion hook refused to release the session because the changed storage sources were newer than
the recorded test marker. The approved wrapper therefore ran once from this session — the same
precedent the S2b report records — and passed. The marker was not hand-edited. Outcome:

```text
scripts/build/check.sh: running `sbt check` in /home/mngo/projects/ScholarChain
  (JAVA_HOME=/home/mngo/.local/share/scholarchain/toolchain/jdk17)
... every suite passed ...
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-05T21:28:12.032Z)
```

### Exact final block of the approved gate run

```text
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 38, Failed 0, Errors 0, Passed 38
[info] Passed: Total 25, Failed 0, Errors 0, Passed 23, Skipped 2
[info] Passed: Total 87, Failed 0, Errors 0, Passed 87
[info] Passed: Total 180, Failed 0, Errors 0, Passed 180
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
[success] Total time: 220 s (0:03:40.0), completed Nov 5, 2026, 3:28:11 PM
```

`storage/Contract` reports `Passed 23, Skipped 2`: the two skipped tests are
`storage/aws/S3AwsIntegrationSpec` and `storage/aws/DynamoDbAwsIntegrationSpec`, which self-skip
without live AWS credentials. That is the same behaviour the previous gate recorded and is
consistent with this order making no AWS call.


## Exact tail of the final `sbt "storage/Test/test"`

```text
Test run dev.scholarchain.storage.embedding.EmbeddingMetadataSpec started
dev.scholarchain.storage.embedding.EmbeddingMetadataSpec: finished 0.02s
Test run dev.scholarchain.storage.embedding.EmbeddingMetadataSpec finished: 0 failed, 0 ignored, 21 total 0.02s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec started
dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec: finished 0.015s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec finished: 0 failed, 0 ignored, 4 total 0.015s
[info] Passed: Total 180, Failed 0, Errors 0, Passed 180
[success] Total time: 6 s, completed Nov 5, 2026, 2:50:02 PM
```

The first run of the same command failed one test: the new five-index test supplied
`institutionId` to `collaboration-path-v1`, whose allow-list does not contain that key
(`metadata keys not allowed by collaboration-path-v1: institutionId`). That was a fixture error in
the new test, not a production defect; the fixture now omits `institutionId` for the path bundle.
The rerun is the tail above.

## Assumptions and deviations (explicit)

- `textRef` was also added to the bundle's internal `reservedKeys` set, so `primaryIdAttribute =
  "textRef"` is reported as a reserved-key collision. Not requested verbatim; it keeps the
  "a key the bundle writes on its own cannot be an identity attribute" rule uniform.
- The prefix/`#`/whitespace rules were chosen to match what `SemanticDocumentStore.put` actually
  produces: `semantic-context/<dataset>/run=<runId>/v=<modelVersion>/<documentType>-<chunkId>.txt`,
  where the chunk id is `<docId>-c<index>` and therefore free of `#`, `/` and whitespace.
- The `problems` guard against an index that does not allow `textRef` is unreachable after this
  change; it is a guard against a future index definition, and `VectorBatchPlanner` would reject
  such a record anyway.
- No red-before-green run of the new planner test is available against the pre-change schema in
  this session; the pre-change rejection path is already proven by the existing
  "an unknown metadata key rejects the record" planner test and by the S2b flag.

## Limitations that remain

- This order does not change `modules/rag/**`: the pipeline still appends the `textRef` pair itself
  in addition to `EmbeddingMetadata`. Storage now accepts it; the S2b report's flagged risk is
  resolved on the allow-list side only.
- Live S3 Vectors ingestion, S3 object writing, DynamoDB writing and Bedrock invocation remain
  **PENDING — NOT SATISFIED** per `docs/agent-runs/phase-08/pending-aws-ingestion.md`.

NEXT GATE: S3 read-only review. The S4 supervised gate was recorded once by this session through
`bash scripts/build/check.sh` (marker `recorded_at=2026-11-05T21:28:12.032Z`); the orchestrator may
treat it as the S4-equivalent run or ask for one more supervised run, which is idempotent.

---

# S1d — repairs for review round 01

```text
STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 8, S1d — repairs for review round 01 (findings M2, M5, m1, m2, m3)
```

Date: 2026-11-05.

```text
OWNER: storage-engineer
FILES CREATED:
  modules/storage/src/main/scala/dev/scholarchain/storage/embedding/SupersessionLedger.scala
  modules/storage/src/test/scala/dev/scholarchain/storage/embedding/SupersessionLedgerSpec.scala
FILES MODIFIED:
  modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedger.scala
  modules/storage/src/main/scala/dev/scholarchain/storage/embedding/ContentHashLedger.scala
  modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingWorkQueue.scala
  modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedgerSpec.scala
  modules/storage/src/test/scala/dev/scholarchain/storage/embedding/ContentHashLedgerSpec.scala
  modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingWorkQueueSpec.scala
  docs/agent-runs/phase-08/reports/S1a-storage-report.md (this section)
```

Only `modules/storage/**` and this report were written. `modules/rag/**`, `modules/core/**`,
`build.sbt`, `project/**` and `tests/**` were not touched. Nothing was committed or pushed.

```text
COMMANDS RUN:
  export PATH="$HOME/.local/bin:$PATH"; export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
  sbt "storage/scalafmtAll" "storage/Contract/scalafmt"
  sbt "storage/Test/test"
  (mutation check only) sbt "storage/Test/testOnly <the four affected specs>" against deliberately
  reverted branches, then the branches were restored and the full suite was run again
  bash scripts/build/check.sh
TEST RESULTS: storage/Test — Total 201, Failed 0, Errors 0, Passed 201
                scripts/build/check.sh — PASS (sbt check exit 0)
VALIDATION RESULTS: scalafmt exit 0; mutation run produced the 4 expected failures and nothing else;
                    every gate suite passed (see the gate tail below)
```

## Findings addressed

| Finding | Repair | Owner status |
|---|---|---|
| **M2** — a fatal abort leaves `META status=started` and no terminal ledger row | `EmbeddingRunLedger.fail(stage, reason)` writes the `STAGE#embedding` row with `status="failed"` and `failureReason`, without requiring reconciliation. `finish` now writes `status="finished"` and no reason. A `"status"` attribute is present on both paths. | Storage side **complete**. The `rag` pipeline must still call `fail` on its abort path — `modules/rag/**` is `rag-engineer`'s authority and is not edited here. |
| **M5** — replaced content is never superseded, stale keys are not enumerable | New `SupersessionLedger` + `BlobSupersessionLedger` records `previousVectorKey -> nextVectorKey` and answers `supersededKeys`, so a later bounded delete can act on an exact list. Nothing is deleted. | Storage primitive **complete**. Recording entries from the pipeline and the actual bounded delete are outside this order; see "Limitations". |
| **m1** — same text + same model + different key was `SkipUnchanged` | `ContentHashLedger.decide` returns `Left(StorageError.MalformedMetadata(label, "…same text and model version but a different vector key…"))`. All other branches unchanged. | Complete. |
| **m2** — `finish` never checked `failures` against `rejected`/`retries` | `finish` (and `fail`) refuse `failures.size > rejected` and `retries < sum(max(0, attempts - 1))`, with nothing written. | Complete. |
| **m3** — `prepare` never checked `documentType` against the index | `prepare` rejects a mismatch right after the index is resolved, naming the offered value, the index and the index's document type. Existing reasons and their order are otherwise unchanged. | Complete. |

## New API

```scala
// EmbeddingRunLedger
private def writeStageRow(stage, status: String, failureReason: Option[String]): Either[StorageError, WriteOutcome]
def finish(stage: EmbeddingRunStage): Either[StorageError, WriteOutcome]            // status="finished"
def fail(stage: EmbeddingRunStage, reason: String): Either[StorageError, WriteOutcome] // status="failed"

// SupersessionLedger.scala
final case class SupersessionEntry(entityKey, previousVectorKey, nextVectorKey,
                                   previousModelVersion, nextModelVersion)
trait SupersessionLedger {
  def record(entry: SupersessionEntry): Either[StorageError, Unit]
  def supersededKeys: Either[StorageError, Set[String]]
  def history(entityKey: String): Either[StorageError, Vector[SupersessionEntry]]
}
final class InMemorySupersessionLedger extends SupersessionLedger
final class BlobSupersessionLedger(blobs: BlobStore, bucket: String, dataset: String) extends SupersessionLedger
```

`BlobSupersessionLedger` stores one tab-separated line per entry under
`semantic-context/<dataset>/embedding-ledger/supersession-ledger.tsv`, sorted by
`(entityKey, previousVectorKey, nextVectorKey)` (with the model versions as a final tie-break, so the
order is total), identical entries de-duplicated, trailing newline, absent object read as empty.
A malformed, duplicated, short or long line is `Left(StorageError.MalformedRow(...))`; it is never
skipped. TAB, CR and LF are rejected in any field, and both vector keys go through
`StorageKeys.validateVectorKey`.

## Tests added (21 new; the four suites are now 14 + 16 + 17 + 13)

- `EmbeddingRunLedgerSpec` (+5, now 14): `finish` writes `status=finished` and no `failureReason`;
  `fail` writes `status=failed`, the reason and the partial (non-reconciling) counters; `readStage`
  returns the failed row; `fail` rejects a blank reason and writes nothing; `finish` refuses
  `failures.size > rejected`; `finish` refuses `retries < sum(attempts - 1)`.
- `SupersessionLedgerSpec` (new, 13): record/history/supersededKeys in memory and on blobs;
  idempotent record; sorted, byte-identical rewrite; persistence across instances; the documented
  object key; absent object reads empty; short line, long line and duplicated line each rejected;
  TAB/CR/LF rejected; invalid vector key rejected; `supersededKeys` never contains a `nextVectorKey`
  unless it was itself later replaced.
- `ContentHashLedgerSpec` (+1, now 16): same text + same model + different key is a contradiction.
- `EmbeddingWorkQueueSpec` (+2, now 17): mismatched document type rejected naming both values;
  matching document type accepted.

## Red-before-green evidence

Each repaired branch was temporarily reverted (status constant back to `started`; `decide` back to
`SkipUnchanged`; the document-type check removed; the ledger's `distinct` removed) and the four
suites were run:

```text
==> X ...EmbeddingRunLedgerSpec.finish writes the STAGE row ... (status assertion)
==> X ...ContentHashLedgerSpec.the same text and model version under a different vector key is a contradiction ... found Right(SkipUnchanged)
==> X ...EmbeddingWorkQueueSpec.a document type that does not match the index is rejected, naming both values
==> X ...SupersessionLedgerSpec.recording the same entry again rewrites identical bytes
[error] Failed: Total 60, Failed 4, Errors 0, Passed 56
```

Exactly the four intended tests failed and nothing else. The branches were then restored
(byte-for-byte) and the full suite was rerun for the tail below. The mutation was a temporary edit
inside `modules/storage/**`; no test or fixture was weakened.

## Exact tail of `sbt "storage/Test/test"` (post-restore)

```text
dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec: finished 0.013s
Test run dev.scholarchain.storage.neptune.NeptuneGraphAdapterSpec finished: 0 failed, 0 ignored, 4 total 0.013s
[info] Passed: Total 201, Failed 0, Errors 0, Passed 201
[success] Total time: 8 s, completed Nov 5, 2026, 4:14:45 PM
```

`bash scripts/build/check.sh` was **not** in the order's targeted verification list. The completion
hook nevertheless refused to release the session because the changed storage sources were newer
than the recorded test marker, so the approved wrapper ran once from this session — the same
precedent the S2b and S1c sections record. The marker was not hand-edited. It passed:

```text
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-05T22:46:09.157Z)
```

### Exact final block of the approved gate run

```text
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 25, Failed 0, Errors 0, Passed 23, Skipped 2
[info] Passed: Total 7, Failed 0, Errors 0, Passed 7
[info] Passed: Total 39, Failed 0, Errors 0, Passed 39
[info] Passed: Total 201, Failed 0, Errors 0, Passed 201
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] Passed: Total 87, Failed 0, Errors 0, Passed 87
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
[success] Total time: 202 s (0:03:22.0), completed Nov 5, 2026, 4:46:08 PM
```

The `Skipped 2` line is the pre-existing AWS integration suite self-skipping without credentials;
it is not a new skip. The gate ran no AWS call and no network call.

## No destructive action

No delete operation of any kind was issued against any store, ledger, object, table or AWS resource.
The supersession ledger only **enumerates** stale `previousVectorKey` values; it exposes no delete
method and writes no tombstone outside its own TSV object. No AWS call was made. No network call of
any kind was made (the only `BlobStore` used is `LocalBlobStore` over a temporary local directory).
No Terraform was run, and nothing was committed or pushed.

**Live deletion remains PENDING and requires explicit human approval.** Acting on
`supersededKeys` is a destructive operation and is not part of Phase 8 as ordered.

## Assumptions and limitations

- `fail` intentionally skips the reconciliation check (documented on the method) but still enforces
  every other validation, including the new failure/retry coverage rules.
- The failure-coverage rules are only as good as the caller's counters: a pipeline that reports zero
  failures and zero rejected items still reconciles. That is a reporting defect on the pipeline
  side, not something this ledger can detect.
- The supersession ledger records what it is told. Nothing in `modules/storage/**` can know that the
  `rag` pipeline replaced a vector; wiring `record` into `SemanticIngestionPipeline` is
  `rag-engineer`'s work. Until then `supersededKeys` is accurate but empty for live runs.
- `BlobSupersessionLedger.record` is still a read-modify-write of the whole object with no
  precondition, the same cost shape as `BlobContentHashLedger` (review finding m7). It is
  byte-deterministic and idempotent, but not concurrency-safe across independent writers.
- `SupersessionLedger` does not validate that the vector keys belong to `entityKey`, or that
  `previousModelVersion` matches the key's model segment; it validates shape only.

NEXT GATE: S3 re-review of S1d. The approved `bash scripts/build/check.sh` run recorded above
(`recorded_at=2026-11-05T22:46:09.157Z`, sbt exit 0) satisfies the completion hook. Live AWS
ingestion and live deletion stay PENDING with human approval.


