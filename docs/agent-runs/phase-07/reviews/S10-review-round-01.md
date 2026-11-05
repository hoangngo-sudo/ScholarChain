# S10 — review round 01 and repairs

Date: 2026-11-04. Reviewer: `code-reviewer` (read-only). Repairs: `storage-engineer`
scope via the orchestrator.

## Verdict received

**REQUEST CHANGES** — one BLOCKING, six MAJOR, and several MINOR/NIT findings.

## BLOCKING and MAJOR findings and how each was resolved

| # | Severity | Finding | Resolution | Evidence |
|---|---|---|---|---|
| B-1 | BLOCKING | `VectorBatchPlanner` produced no batches for `batchSize <= 0` while `upsert` still reported `written = accepted`, so a misconfiguration reported a zero-write success. | `S3VectorsAdapter.upsert` now calls `config.validated` and returns `InvalidConfiguration`; the planner rejects every record with a reason when `batchSize <= 0`. | `S3VectorsAdapterSpec` ("invalid configuration is refused…"); `VectorBatchPlannerSpec` ("non-positive batch size rejects every record") |
| M-1 | MAJOR | `S3BlobStore.contentHash` fell back to the SHA-256 of empty bytes when metadata was absent and `get` failed. | It now re-hashes the actual bytes via `get`, propagating failure; keys are validated first. | `BlobStoreContract` ("contentHash of an absent key is an error…") |
| M-2 | MAJOR | `NeptuneGraphAdapter` / `S3VectorsAdapter` had no runtime double and no adapter-level test; S9 overstated coverage. | Added `RecordingNeptuneRuntime` and `RecordingVectorRuntime`; added `NeptuneGraphAdapterSpec` and `S3VectorsAdapterSpec` (upload+submit, reject-all short-circuit, batching, retry, duplicate keys, malformed metadata, invalid config). S9 §8 reworded. | New specs; S9 §8 |
| M-3 | MAJOR | The planner did not enforce the stable vector-key shape. | Added `StorageKeys.validateVectorKey` and called it in the planner; added a rejection test. | `VectorBatchPlannerSpec` ("a key that does not match the stable vector-key shape is rejected") |
| M-4 | MAJOR | Edge endpoint validation was opt-in, so six of eight relationship types could write unvalidated endpoints. | `NeptuneCsv.validateEdge` now validates `~id`, `~from` and `~to` for **every** spec, fail-closed. | `NeptuneCsvSpec`; `NeptuneGraphAdapterSpec` |
| M-5 | MAJOR | `ArtifactRegistry` access pattern described listing by artifact type, which its key shape does not serve; the test only asserted non-empty patterns. | Corrected the pattern to "versions of one artifact"; key builders remain asserted. S9 §5 corrected. | `DynamoTablesSpec` |
| M-6 | MAJOR | DynamoDB/S3 adapters caught only service exceptions, so `SdkClientException` could escape the `Either` contract. | `DynamoDbAdapter` now catches `SdkException` (after `ConditionalCheckFailedException`); `S3BlobStore.contentHash`/`exists` catch `SdkException` and validate keys. | Code + contract suites |

## MINOR findings also fixed

- `DynamoDbAdapter.put` validates that the item carries the schema's `pk`/`sk` before writing.
- Row sources reject duplicate CSV header names; `DynamoAttributes.rowToItem` rejects duplicate attribute names.
- `NeptuneCsv` rejects nested-record property values and scalar values containing the `;` list separator.
- `VectorMetadataPolicy.MaxTotalBytes` reduced to 1,900 (below the documented 2 KB filterable limit); S9 corrected to "1,900 bytes".
- Unknown-index rejection now names the index, not the record key.
- `sessionTurn` pads to 12 digits and rejects negative sequences.
- `S3BlobStore.exists` validates the key.
- Contract additions: absent-`contentHash` error; state-level graph idempotency (`InMemoryGraphStoreSpec`); `paper-abstract-v1` `textRef` test.

## Remaining known limitations (disclosed, not fixed)

- Neptune and S3 Vectors live conformance is not wired to a live endpoint (no infrastructure in Phase 7). Adapter-level local behaviour is covered with recording runtimes.
- Two Test cases are existence-guarded on the real Phase 6 export and skip on a clean checkout; S9 states that the passed count is machine-dependent.
- `DynamoAttributes.fromAttributeValue` maps unsupported attribute kinds (binary, sets, maps) to `NullValue`. Phase 7 never writes those kinds; a reader of a table that contains them would see nulls. Noted for a later phase.

## Gate after repairs

`bash scripts/build/check.sh` exited 0 and the wrapper stamped
`status=PASS recorded_at=2026-11-05T07:01:07.428Z`. Storage suites: 83 Test passed;
Contract 23 passed, 2 skipped. See `raw/gate-run-01.md`.

A confirmation review round is advisable but was not obtained before this record; this
file does not claim one. Review remains same-family (DeepSeek V4.1 Flash) and is not
cross-model validation.
