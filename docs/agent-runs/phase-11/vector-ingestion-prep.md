# ≥ 10,000 live vectors — ingestion preparation (Dependency G)

**STATUS: PENDING — NOT SATISFIED.** Prepared 2026-11-12. This cannot be satisfied by local-only
work. It records a reproducible procedure, the local simulation that validates the **logic**, and the
evidence a future authorised live run must capture. It does **not** claim the requirement is met.

## 1. Why it cannot be satisfied in Phase 11

- No real `VectorIndexRuntime` exists (`aws-readiness-matrix.md` Dependency B) and no live Voyage AI
  embedding client exists (Dependency C).
- Phase 11 is forbidden to make live AWS calls.
- A local fake count is not evidence of a live stored-vector count.

## 2. Reproducible ingestion procedure (for an authorised live pilot)

1. **Select corpus & count.** Choose the two exported semantic tables
   (`semantic-researcher-profile`, `semantic-work-summary`) from the Phase 6 export; document the
   exact `runId`/`version` and the source row count. The target is ≥ 10,000 vectors (or an
   instructor-approved smaller bound — a human decision, DR-11).
2. **Embed.** Render each document with the Phase 8 renderers, embed with **Voyage AI
   `voyage-4-lite`** at the pinned `output_dimension` (recommended 1024; 256 if approved), record
   `modelVersion` and `textHash` on
   every vector (the content-hash ledger prevents re-embedding unchanged text).
3. **Batch & retry.** Batch size within `StorageConfig.batchSize` (policy `[1,100]`); retry only on
   transient `StorageError.BackendUnavailable`, with the existing exponential backoff in
   `S3VectorsAdapter`.
4. **Dedupe & idempotency.** Stable vector key `<entityKind>#sch1:<id>#<contentVersion>`; a reload
   overwrites the same key (no duplicate). Within a batch, last-write-wins with `skippedDuplicates`
   counted by `VectorBatchPlanner`.
5. **Validate.** Assert index metric `cosine` and dimension `1024`; validate metadata against the
   index allow-list; assert `LoadResult` reconciles (`attempted = written + skipped + rejected`).
6. **Verify stored count.** Query the index / list vectors via the real runtime and record the actual
   stored count — the only acceptable proof of the count.
7. **Record evidence.** Command, environment, scale, raw output, elapsed time, failure/reject counts,
   duplicate counts, latency samples, index counts, metadata schema, embedding model version,
   timestamp. Preserve failed and partial runs.
8. **Cleanup.** Delete the test indexes/vector bucket **wholesale** (per-vector delete is not
   implemented; Phase 8 records supersession but does not delete). Destructive steps require explicit
   human approval (`phase-12-prep/aws-readiness-plan.md` §7).

## 3. Local simulation (what Phase 11 actually validated)

`tests/src/test/scala/dev/scholarchain/tests/phase11/Phase11VectorIngestionPrepSpec.scala` builds
**10,000** `VectorRecord`s (9,000 distinct keys + 1,000 deliberate duplicates), plans them with
`VectorBatchPlanner` at batch size 100, writes them through the `VectorStore` port
(`InMemoryVectorStore`), and asserts:

- accepted = 9,000, skipped duplicates = 1,000, rejected = 0, offered = 10,000 (reconciled);
- batching yields 90 full batches, each ≤ 100;
- the stored-vector count equals the distinct-key count (9,000);
- embedding dimension and metadata association survive; a planted key resolves by similarity.

This proves the **batching / dedupe / reconciliation / count-accounting logic** at scale. It is
explicitly **not** a live count and **not** a semantic-quality result (the embedding double is a
hashing trick).

## 4. Human decisions required before the live run

- Approve the corpus and the exact vector count target (DR-10, DR-11).
- Approve the target account/region, budget and teardown (DR-2, DR-12).
- Authorise the limited November 14–15 pilot (if pursued) in writing.
