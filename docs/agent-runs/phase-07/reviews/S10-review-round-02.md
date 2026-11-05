# S10 — follow-up review (round 2) and round-3 repairs

Date: 2026-11-05. Reviewer: `code-reviewer` (read-only, separate session/context).
Repairs: `storage-engineer` scope via the orchestrator.

## Verdict received

**APPROVE WITH CONDITIONS** on the Round-1 repairs. Six of the seven original findings
were materially fixed. Conditions: one new MAJOR and four guard gaps.

Review independence: separate session and context, but the **same
`deepseek-flash` family** as the implementation. This is **not** cross-model
validation, and shared blind spots are possible.

## New MAJOR (resolved in round 3)

**Blanket endpoint validation over-rejected `DERIVED_FROM`.** Validating `~from`/`~to` as
`sch1:` ids for every spec made `DERIVED_FROM` unloadable, because its `toColumn` is
`sourceRecordId`, a raw upstream provenance key (for example `dblp:conf/...`).

Resolution — calibrated but still fail-closed:
- `EdgeSpec` gained `opaqueEndpointColumns` (default empty).
- `NeptuneCsv.validateEdge` validates every endpoint as a stable id **except** columns a
  spec explicitly declares opaque.
- `NeptuneSchema.DerivedFromEdge` declares `opaqueEndpointColumns = Vector("sourceRecordId")`.
- Guard tests: `DERIVED_FROM` accepts a raw `sourceRecordId`; `PUBLISHED_IN` (no opaque
  column) still rejects a non-stable endpoint.

## Conditions closed in round 3

| Condition | Repair | Guard |
|---|---|---|
| M-1 unguarded (`S3BlobStore.contentHash`) | No code change needed; the empty-bytes fallback was already gone. | `S3BlobStoreFailureSpec` uses a dynamic `S3Client` proxy: `headObject` returns no hash and `getObjectAsBytes` fails, asserting a typed error (not a hash of empty bytes); a second case asserts key validation. |
| M-4 partial (only `COAUTHORED_WITH` tested) | Per-spec validation calibrated. | `NeptuneCsvSpec`: `DERIVED_FROM` opaque accepted; `PUBLISHED_IN` non-stable rejected. |
| M-5 unguarded (access-pattern text) | Text corrected to "versions of one artifact". | `DynamoTablesSpec` asserts the pattern text and that the artifact sort key starts `<id>#v`. |
| M-6 unguarded (SDK exception mapping) | Already mapped; needed a test. | `DynamoDbAdapterFailureSpec` uses a dynamic `DynamoDbClient` proxy: service failure → `BackendUnavailable`; missing key attributes → `MalformedMetadata` before the service call. |
| M-2 partial (`loadVertices` / loader failure untested) | No code change needed. | `NeptuneGraphAdapterSpec`: vertex-only rejection uploads/submits nothing; a loader submission failure returns `BackendUnavailable`. |

## MINOR/NIT fixed in round 3

- `S3VectorsAdapter.submitBatches` now **stops at the first failed batch** instead of
  submitting later batches and then returning an error. Guarded by a multi-batch failure
  test (`batchSize=1`, `maxAttempts=1`, second batch never attempted).
- `S3VectorsAdapter` no longer calls `requireReconciled()` (which throws) out of an
  `Either` API; it returns `MalformedRow` when counters do not reconcile.
- `GraphLoadOutcome.artifactKey` documentation now states the empty string means "no
  artefact was written" (all rows rejected).
- `CsvRowSource` duplicate-header rejection is guarded by a test.
- S9 §3 corrected: keys are **version-shaped**, not immutable; `put` overwrites
  unconditionally and immutability would come from S3 versioning or a conditional put.

## Remaining known limitations (disclosed, not fixed)

- `DynamoAttributes.fromAttributeValue` maps unsupported attribute kinds (binary, sets,
  maps) to `NullValue`. Phase 7 never writes those kinds; a reader of a table containing
  them would see nulls. Recorded for a later phase.
- Live AWS behaviour is untested; the two AWS suites are present and gated off.
- Two real-export Test cases are existence-guarded and skip on a clean checkout.

## Storage suite after round 3

`storage/Test/test` = **94 passed**; `storage/Contract/test` = **23 passed, 2 skipped**.
The full repository gate is re-run after these source changes and recorded in
`raw/gate-run-02.md`.
