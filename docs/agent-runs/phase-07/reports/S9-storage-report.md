# S9 — storage adapters report

Prepared 2026-11-04 by the orchestrator on behalf of `storage-engineer`. This report
describes what Phase 7 implements, the keys and indexes it uses, its failure and
retry policy, and the AWS limits it respects, **captured from current documentation
on 2026-11-04**. It does not claim a live load: Phase 7 is **local verification**
(D2), not AWS validation.

---

## 1. What is delivered

| Adapter | Port | Local fake | Contract suite | AWS proof |
|---|---|---|---|---|
| Ordinary S3 | `port.BlobStore` | `fake.LocalBlobStore` | `BlobStoreContract` | gated `S3AwsIntegrationSpec` |
| Neptune | `port.GraphStore` | `fake.InMemoryGraphStore` | `GraphStoreContract` | not run (no cluster; see §8) |
| DynamoDB | `port.KeyValueStore` | `fake.InMemoryKeyValueStore` | `KeyValueStoreContract` | gated `DynamoDbAwsIntegrationSpec` |
| S3 Vectors | `port.VectorStore` | `fake.InMemoryVectorStore` | `VectorStoreContract` | not run (no vector bucket; see §8) |
| OpenSearch | — | — | — | **intentionally omitted** (S6) |

Supporting pieces: `manifest.LoadManifest` (reads the four Phase 6 CSV manifests and
validates them), `source.CsvRowSource` / `source.NdjsonRowSource`, `s3.TableUploader`
and `s3.S3RunManifest`, `neptune.NeptuneCsv` / `NeptuneSchema`,
`s3vectors.VectorBatchPlanner` / `VectorIndexSchema`, `config.StorageConfig` /
`StorageNames`, `ids.StorageKeys`, `util.Sha256`.

Test evidence: `storage/Test/test` passes in full; `storage/Contract/test` passes with the two
gated AWS suites skipped. Two of the Test cases are **existence-guarded**: they read the real
`target/phase-06-spark/s12-local-007` export and skip on a clean checkout, so the passed count is
machine-dependent. See §10 for the exact commands.

## 2. Data contract and the D1 finding (carried, not hidden)

The Phase 6 run of record `s12-local-007` wrote **18 tables / 674 rows as Parquet**,
plus four CSV **manifests that contain no records** (18 metadata rows each). Per
`decisions.md` D1:

- The four CSV manifests are read as the **load index** (`manifest.LoadManifest`).
- Row-level input is read through `port.RowSource` in **CSV or NDJSON** only.
- **Parquet is refused** with a typed error that names the dependency implication.
  Reading the real Parquet needs either a Phase 6 NDJSON sibling export
  (`spark-engineer`) or a `parquet-hadoop` pin (`dependency-updater`). Neither is done
  in Phase 7.
- The **S3 adapter is fully exercisable today** because it uploads bytes and hashes
  them; a local test uploads the real `researcher-nodes` table (4 files) into
  `LocalBlobStore` and checks the hashes.

## 3. Ordinary S3

- **Prefixes:** `raw`, `curated`, `graph`, `semantic-context`, `reports`, `logs`
  (`StorageNames.S3Prefixes`).
- **Object key:** `<prefixRoot>/<dataset>/run=<runId>/v=<version>/<fileName>`
  (`StorageKeys.s3ObjectKey`). The version is mandatory and `latest` is rejected, so a
  key is **version-shaped** and a load is reproducible. The adapter does not itself
  enforce write-once: `put` overwrites unconditionally, and immutability would come from
  S3 versioning or a conditional put, not from this code.
- **Content hash:** SHA-256 of the exact bytes, written as object metadata `sha256`
  (`TableUploader`, `Sha256`).
- **Run manifest:** `reports/run-manifests/run=<runId>/v=<version>/manifest.csv`,
  one row per uploaded object with `prefix,dataset,runId,version,fileName,key,sha256,byteLength,sourceRef`.
- **Bookkeeping skipped:** `_SUCCESS`, `.crc`, hidden and `._` files are not uploaded.
- **Key safety:** a key with an absolute path, an empty segment, `.`/`..`, a backslash
  or a control character is refused (`ObjectKeyPolicy`).

## 4. Neptune

- **Vertex labels:** `Researcher`, `Work`, `Venue`, `Institution`, `Topic`.
- **Relationship types (all eight defined, two have Phase 6 source rows today):**
  `AUTHORED` (from `authored-edges`) and `COAUTHORED_WITH` (from `coauthored-with`) have
  rows; `PUBLISHED_IN`, `AFFILIATED_WITH`, `HAS_TOPIC`, `RESOLVES_TO`, `DERIVED_FROM`,
  `SUPPORTED_BY` are **defined in `NeptuneSchema`** so a loader accepts them when a
  source table exists, but Phase 7 does not invent rows for them.
- **`COAUTHORED_WITH` properties:** `jointPublicationCount`, `firstCollaborationYear`,
  `lastCollaborationYear`, `identityProvenance`, `windowStartYear`, `windowEndYear`,
  `evidenceWorkIds`, `evidenceSnapshotIds`, `evidenceTruncated`, `observationCount`.
- **Evidence traceability:** `evidenceWorkIds` is required and every element must be a
  `sch1:` stable id; a missing or non-stable evidence pointer rejects the row
  (`NeptuneCsv`, `NeptuneCsvSpec`).
- **Identifiers:** Neptune `~id` values are the **Spark-emitted ids verbatim**
  (`sch1:` + 64 hex), validated by `StorageKeys.requireStableId`. No second id scheme.
- **Opaque endpoint exemption:** a raw upstream reference (`DERIVED_FROM.sourceRecordId`) is not
  a `sch1:` id, so a spec may name it in `EdgeSpec.opaqueEndpointColumns`. The exemption is
  deliberately narrow: the column must be `fromColumn` or `toColumn` (any other name rejects
  every row), and the value must be one non-blank scalar — a missing, blank, whitespace-only,
  list-valued or null endpoint still rejects the row, so an empty `~to` cannot be written.
- **CSV shape:** vertices `~id,~label,props…`; edges `~id,~from,~to,~label,props…`;
  multi-valued properties joined with `;`.
- **Update strategy:** port-level upsert intent (match on `~id`), making a reload idempotent. The
  concrete Neptune loader parameter is set by the real runtime, which Phase 7 does not implement.
- **Runtime credentials:** the port is `readOnly = true`; the runtime role is expected
  to allow `s3:Get*`/`s3:List*` on the loader input and read-only graph queries (see
  §7). The adapter exposes no delete or mutation beyond the merge load.

## 5. DynamoDB

Five required tables plus one optional. All use explicit `pk`/`sk` attributes.

| Table | pk | sk | TTL |
|---|---|---|---|
| `RunLedger` | `RUN#<runId>` | `META` or `STAGE#<stage>` | none (durable) |
| `EntityLinkCache` | `ENTITY#<id>` | `LINK#<system>#<target>` | `expiresAtEpochSeconds` |
| `QuerySession` | `SESSION#<id>` | `META` or `TURN#<seq>` (zero-padded) | `expiresAtEpochSeconds` |
| `EvidenceBundle` | `BUNDLE#<id>` | `META` or `EVIDENCE#<id>` | `expiresAtEpochSeconds` |
| `ArtifactRegistry` | `ARTIFACT#<type>` | `<artifactId>#v<version>` | none (durable) |
| `ResearcherMetricCache` (optional) | `METRIC#<id>` | `SCOPE#<scope>` | `expiresAtEpochSeconds` |

- **Access patterns** are stated next to each table (`DynamoTables`). `DynamoTablesSpec` asserts
  the declared key names and the concrete key values `DynamoKeys` produces; the ArtifactRegistry
  pattern was corrected to describe *versions of one artifact*, which is what the key shape serves.
- **Conditional writes:** `IfAbsent` → `attribute_not_exists(#pk)`; `IfEquals(attr, v)` →
  `#c = :c`. A `ConditionalCheckFailedException` is a `Skipped` write, not an error.
- **TTL only where disposable:** caches, sessions and evidence bundles have a TTL; the
  run ledger and artifact registry do not.
- **Optional table justification:** `ResearcherMetricCache` exists only if a measured
  hot read pattern for researcher metrics appears; the access pattern is `METRIC#<id>` /
  `SCOPE#<scope>`.

## 6. S3 Vectors

- **Five required indexes:** `researcher-profile-v1`, `collaboration-community-v1`,
  `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`
  (`VectorIndexSchema`).
- **Stable vector key:** `<entityKind>#<stableId>#<contentVersion>`
  (`StorageKeys.vectorKey`); identical reload overwrites the same vector.
- **Metadata contract per index** (closed set of filterable keys):
  - researcher-profile: `researcherId, identityScope, source, documentType`
  - collaboration-community: `communityId, identityScope, yearStart, yearEnd, documentType`
  - paper-abstract: `workId, source, yearStart, yearEnd, documentType`
  - collaboration-path: `researcherId, communityId, yearStart, yearEnd, documentType`
  - topic-institution-summary: `topicId, institutionId, documentType`
- **Long text is never metadata.** `researcher-profile-v1` and `paper-abstract-v1`
  require a `textRef` to an ordinary-S3 object; a record without one is rejected. Metadata
  values are capped at 512 bytes and total metadata at **1,900 bytes**, below the 2 KB
  filterable limit in §7.
- **Batching:** `VectorBatchPlanner` groups accepted records into batches of
  `StorageConfig.batchSize` (policy range 1–100; S3 Vectors allows up to 500
  `PutVectors` per call).
- **Duplicate keys within one call:** last write wins, earlier duplicates counted as
  `skippedDuplicates`; across calls the stable key makes reload idempotent.
- **Rejected vectors** are recorded with key and reason; `LoadResult` reconciles
  `attempted = written + skipped + rejected`.

## 7. Service limits (read 2026-11-04)

| Limit | Value | Source (read 2026-11-04) |
|---|---|---|
| S3 Vectors filterable metadata per vector | 2 KB | https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html |
| S3 Vectors total metadata per vector | 40 KB | same |
| S3 Vectors total metadata keys per vector | 50 | same |
| S3 Vectors dimension per vector | 1–4,096 | same |
| S3 Vectors vectors per `PutVectors` call | 500 | same |
| S3 Vectors request payload | 20 MiB | same |
| S3 Vectors top-K per query | 10,000 | same |
| S3 Vectors filter constraints per query (ENHANCED) | 100 | same |
| S3 Vectors vector key length | up to 1,024 characters | https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-vectors.html |
| DynamoDB partition key length | 1–2,048 bytes | https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Constraints.html |
| DynamoDB sort key length | 1–1,024 bytes | same |
| DynamoDB item size | 400 KB | same |
| DynamoDB nested attribute depth | 32 | same |
| Neptune bulk load jobs queued at once | 64 | https://docs.aws.amazon.com/neptune/latest/userguide/limits.html |
| Neptune most recent jobs tracked | 1,024 | same |
| Neptune error details stored per job | 10,000 | same |
| Neptune loader S3 permissions | `s3:Get*`, `s3:List*` on the bucket | https://docs.aws.amazon.com/neptune/latest/userguide/bulk-load-tutorial-IAM.html |

Policy values in code (`VectorMetadataPolicy`, `StorageConfig` bounds) are set **below**
these limits. Where a value is a ScholarChain policy rather than an AWS limit, the code
says so.

## 8. AWS boundary — what is and is not run

- **No live AWS call, no provisioning, no spend** occurs in Phase 7 (D2).
- The bounded suites `S3AwsIntegrationSpec` and `DynamoDbAwsIntegrationSpec` are
  **present and skipped by default**. They require an existing bucket and DynamoDB table
  supplied by a human, and they **do not delete** anything (deletion is a Phase 7
  non-goal).
- To run them (a human decision, after an infrastructure decision):
  ```
  export SCHOLARCHAIN_AWS_INTEGRATION=1
  export SCHOLARCHAIN_AWS_REGION=eu-west-1
  export SCHOLARCHAIN_AWS_BUCKET=<existing bucket>
  export SCHOLARCHAIN_AWS_RUNLEDGER_TABLE=<existing RunLedger table>
  sbt "storage/Contract/testOnly dev.scholarchain.storage.aws.*"
  ```
- **Neptune and S3 Vectors live conformance is not run and not wired to a live
  endpoint**, because Phase 7 creates no cluster or vector bucket. Their *local* behaviour —
  CSV shape, identifier validation, evidence validation, batching, duplicate-key handling,
  malformed metadata, retry — is covered by default-running tests, including adapter-level
  tests that drive `NeptuneGraphAdapter` and `S3VectorsAdapter` through recording runtimes
  (`RecordingNeptuneRuntime`, `RecordingVectorRuntime`). This is a stated limitation of a
  local-verification phase, not a hidden gap.

## 9. Cleanup procedures

- **Local:** the fakes write under `java.nio.file.Files.createTempDirectory(...)` and the
  tests delete those directories afterwards; nothing under the repository is created.
- **Live S3 (if a human enables the gated suite):** objects are written under
  `selftest/<uuid>/`. They are **not** deleted by the test, because deletion is a Phase 7
  non-goal. A human removes `s3://<bucket>/selftest/` after the run.
- **Live DynamoDB:** one `RUN#<uuid>` `META` row is written and not deleted; a human
  removes it. There is no TTL on `RunLedger` by design.
- **Neptune:** no cleanup is defined because Phase 7 performs no live load.

## 10. Commands

```
sbt "storage/Test/test"       # 97 passed (2 existence-guarded)
sbt "storage/Contract/test"   # 23 passed, 2 skipped (gated AWS suites)
bash scripts/build/check.sh   # repository definition of done
```

## 11. Inherited obligations (still open — not closed by Phase 7)

E7 (`ResearcherMetrics`/`ConnectedComponents` `release()`), `per-work-self-join-disclosure`,
the two M3 items `APPLIED, NOT EXERCISED`, n3 (work nodes are one per source record — no
storage key implies a merged work), and the never-asserted `work.sourceRecordId` vs
`provenance.sourceRecordId` relation. Phase 7 does not claim any of these closed. RR1–RR9
are carried: loading 674 rows is **not** scale evidence (RR1), the DBLP checksum must
travel with the S3 manifest chain (RR2), identity coverage travels with identity data
(RR3), no merged-work key (RR4), `1.0/1.0` is never a quality figure (RR5), Phase 5 labels
are not ground truth (RR6), the two conflict counts are never combined (RR7), link volume
is not accuracy (RR8), and the synthetic DBLP fixture never reaches a loader (RR9).
