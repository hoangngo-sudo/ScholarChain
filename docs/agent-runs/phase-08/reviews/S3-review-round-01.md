## Review basis and limits (read-only)

I could not write `docs/agent-runs/phase-08/reviews/S3-review-round-01.md`: the `code-reviewer` role is read-only and this session has no write/edit/execute tool. The full report content is below; the orchestrator (owner of `docs/agent-runs/phase-08/**`) must save it verbatim to that path.

I could not enumerate the git diff (no execute/git tool). I reviewed every file named in the work order in its current state, plus `.github/.last-test-run`, `.claude/.last-test-run`, and all `docs/agent-runs/phase-08/**` records. I did not execute any test. Any change outside the named paths is outside this evidence.

---

# S3 review — round 01

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 8, S3 — read-only review of S1/S1c (storage) and S2a/S2b/S2c (rag)
FILES CREATED: none (read-only; the requested review file must be written by the orchestrator)
FILES MODIFIED: none
COMMANDS RUN: none (read-only role; no terminal/execute tool)
TEST RESULTS: not executed by the reviewer; reviewed `.github/.last-test-run` and `.claude/.last-test-run`
VALIDATION RESULTS: recorded marker `status=PASS recorded_at=2026-11-05T21:59:57.351Z`,
                    `gate=sbt check EXIT 0 via scripts/build/check.sh`, suite list includes
                    `rag/Test` (5 suites) and `rag/Contract` (1 suite); freshness not independently verifiable
ASSUMPTIONS: the review scope is the uncommitted working tree described in the request; no git access to confirm it
RISKS: see M1-M5
MANUAL ACTION REQUIRED: orchestrator records this report at the requested path; owners repair M1-M5
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: targeted repair + one supervised `bash scripts/build/check.sh` run recorded under `docs/agent-runs/phase-08/raw/`
```

**Verdict: REQUEST CHANGES**

## Model-independence disclosure

The review runs in a separate session with separate context, but on the same `deepseek-flash` (DeepSeek V4.1 Flash) model family as implementation. **This is not cross-model validation.** Shared blind spots are possible and are not excluded by this review. Any claim that this review provides independent model-level assurance would be false.

---

## Findings

### BLOCKING

None.

### MAJOR

**M1 — Retrieval is not scoped to the embedding model version, so a mixed-model index returns incomparable distances.**
`RetrievalService.scala:58-73` passes only the caller's `filter` to `vectors.query` and stamps `modelVersion = model.version.id` on the whole `SemanticContext`, while each item keeps its own `modelVersion` (`RetrievalService.scala:142`). `SemanticIngestionPipelineSpec.scala:266-295` proves that after a model change the *same index* holds v1 and v2 vectors (`:288` asserts `2 * first.attempted`, `:294` asserts both versions present). A later query embedded with v2 is compared against v1 vectors that live in a different vector space, and the rendered context claims one model version while containing two.
*Why it matters:* "the embedding model version is stored" is necessary but not sufficient; without a filter the retrieval path silently returns semantically meaningless neighbours after any model upgrade. The smoke tests use one model, so they cannot catch it.
*Owner:* `rag-engineer`.

**M2 — A fatal abort leaves `META status=started` and no terminal ledger row, so failures are not fully recorded.**
`SemanticIngestionPipeline.scala:127` writes the META row, `:128` runs the batches, and `:145` is the only `finish` call. Any `Left` from `processBatches` (non-retryable model error, storage error, planner rejection) returns before `finish`, so `EmbeddingRunLedger` (`:76` `status=started`) has no `STAGE#embedding` row and no failure list. The expected local path — `BedrockEmbeddingModel.disabled` — is exactly this case; the test at `SemanticIngestionPipelineSpec.scala:333-360` checks vectors and files but never reads the key-value store.
*Why it matters:* the README Phase 8 work order requires "Record failures and retry counts in RunLedger"; an operator reading DynamoDB sees a run that started and never ended, with no failure evidence. Retry-exhausted failures are recorded correctly; fatal aborts are not.
*Owner:* `rag-engineer` (pipeline) and `storage-engineer` (a typed terminal/failed stage row).

**M3 — Gate item "Cost and object counts are reported" is only partially satisfied, and the pending record says otherwise.**
No report states an absolute ordinary-S3 object count and no report states any cost figure (grep of `docs/agent-runs/phase-08/**` for cost/object figures). `pending-aws-ingestion.md:23-24` nevertheless says "only local object counts and modeled cost are reported", which is not true. `work-order.md:101` names `reports/S2-storage-report.md` and `reports/S3-rag-report.md` as the evidence; neither file exists (actual reports are `S1a`, `S1b`, `S2a`, `S2b`).
*Why it matters:* one of the six README gate items is unmet, and the phase's own gate mapping points at non-existent evidence.
*Owner:* `rag-engineer` and `storage-engineer` (their reports) and the orchestrator (work-order mapping).

**M4 — The phase-local gate record does not describe the current tree.**
`raw/gate-run-01.md:60-65` says the gate covers storage only and that `modules/rag/**` was not changed. `status.md:34-36` claims "**S4 supervised gate PASSED**" for that storage-only run, `status.md:44-45` says `modules/rag/**` still contains only `.gitkeep` (false), and `status.md:46` says "no Phase 8 gate is claimed". The gate that actually covers the rag code is the 21:59:57 run, recorded only in `.github/.last-test-run` / `.claude/.last-test-run` and in report prose; there is no `raw/gate-run-02.md` with command, scope, console hash and freshness output.
*Why it matters:* a reviewer or auditor cannot reconstruct the final gate's scope or freshness from the phase directory, and the status record contradicts both the tree and the marker. The marker itself is real and matches the claim, but the phase record is not honest about what it covers.
*Owner:* orchestrator (`docs/agent-runs/**`; outside `storage-engineer`/`rag-engineer` authority).

**M5 — Replaced content is never superseded, so stale vectors and stale text remain retrievable.**
`ContentHashLedger.decide` returns `ReplaceContentChanged` (`ContentHashLedger.scala:78-90`) and the pipeline writes a new key (`SemanticIngestionPipeline.scala:440-452`), records only the new fingerprint (`:499-520`), and never deletes or marks the old vector or the old text object. A document that shrinks also leaves ledger entries and vectors for chunk indices that no longer exist.
*Why it matters:* the literal gate ("same key cannot refer to different text") still holds, but after any re-render the index holds two versions of one entity and top-K can return the obsolete one; there is no way to enumerate stale keys because the ledger keeps only the newest entry. This must be resolved before the PENDING AWS ingestion can be marked satisfied. Deletion of live S3/vector data is a destructive operation and needs human approval.
*Owner:* `rag-engineer` (supersession policy) and `storage-engineer` (a delete/supersede primitive behind an approved hook).

### MINOR

1. **`ContentHashLedger.scala:85-86`** — if text and model match but the vector key differs, the decision is `SkipUnchanged`, so an identity change is silently skipped and the new key is never written. Unreachable when `entityKind` is derived from `documentType`, but the ledger's job is to make identity contradictions loud. *`storage-engineer`; risk.*
2. **`EmbeddingRunLedger.scala:85-197`** — `finish` reconciles counters but never checks that `failures` corresponds to the `rejected` count; a stage can under-report failures and still be accepted. *`storage-engineer`; risk.*
3. **`EmbeddingWorkQueue.scala:172-192`** — `prepare` validates the index name, text, stable id, fingerprint and allowed metadata keys, but never checks that `item.documentType` equals `VectorIndexSchema.byName(index).documentType`. A mislabelled record passes the planner and is only dropped at retrieval (`RetrievalService.scala:127-134`). *`storage-engineer`; defect (defence in depth).*
4. **`SemanticIngestionPipeline.scala:409-418, 516`** — text objects are written before the upsert, but `objectKeys` lists only items the store accepted; store-rejected items and objects written before a fatal abort are omitted. The field's doc says "object keys written in this run". *`rag-engineer`; defect (reporting).*
5. **The S2c tests would pass before the S2c change.** `SemanticIngestionPipelineSpec.scala:404-435` and `SemanticRetrievalContractSpec.scala:409-440` would already have passed after S1c added `textRef` to the allow-lists, because the hand-appended pair contained only allowed keys. They do not guard the new `withPointer.problems` branch. The S2c report's claim that they "would fail with `metadata keys not allowed ... textRef`" is evidence for S1c, not S2c. *`rag-engineer`; question (red-before-green overclaim).*
6. **Test gaps in the negative direction.** `SemanticRetrievalContractSpec.scala:349-364` asserts only `droppedWithoutTextRef == 0`; no test feeds a hit with a missing/blank `textRef`, an unknown `documentType`, a kind/index mismatch, or a key/id mismatch. `SemanticContextSpec.scala:31` supplies the dropped count as a literal. No test exercises `skippedDuplicateKey` or `storeRejected`, and no test has two institutions for one topic. *`rag-engineer`; risk.*
7. **`ContentHashLedger.scala:195-206`** — the blob ledger rewrites the entire TSV per accepted chunk (O(n²) writes, read-modify-write, no precondition); a 10,000-vector run means 10,000 GET+PUT of a growing object. Separately, text objects are model-version scoped (`SemanticDocumentStore.scala:57-63`), so a model change duplicates identical text objects, and removed chunks leave ledger entries. This is the dominant live cost/latency factor and is not quantified. *`storage-engineer`; risk.*
8. **Work-order deviations were disclosed but the order was not amended.** Chunk ids are `<docId>-cN` (`ChunkingPolicy.scala:126`) vs `<docId>#c<index>` (`work-order.md:83`); text path is `.../<docType>-<docId>.txt` (`SemanticDocumentStore.scala:62`) vs `.../<docType>/<docId>.txt` (`work-order.md:73`); the README lists the vector key among metadata fields, but it is only the record key (`EmbeddingMetadata.scala:78-96`). *orchestrator + owners; question.*
9. **`EmbeddingModel.scala:105-120`** — tokenisation depends on `Character.isLetterOrDigit`, whose Unicode tables change with the JDK, while the model id stays `local-hashing-v1`. Same text + same model can yield different vectors after a JDK upgrade. Test-double only, and the golden test will fail loudly. *`rag-engineer`; risk.*
10. **`topic-institution-summary` limitation is only partly disclosed.** `SemanticIngestionPipeline.scala:333-336` reduces the entity id to `topicId`, so two institutions of one topic share one `entityId`; `SemanticContextItem` (`SemanticContext.scala:32-43`) carries no `topicId`/`institutionId`, so the retrieved item cannot name the institution without fetching the text. The S2b report (`:261-268`) discloses the id change but not the loss of institution identity in the compact context, and no test covers it. *`rag-engineer`; risk.*

### NIT

1. `EmbeddingRunLedger.scala:209-213` — failure entries use an unescaped `|`; a model error containing `|` makes the rendered entry ambiguous (no reader parses it today).
2. `InMemoryVectorStore.scala:79-96` ranks by Euclidean distance while indexes declare `cosine` (`SemanticIngestionPipeline.scala:105`). Equivalent only while every vector is L2-normalised; disclosed, but the smoke test therefore does not prove the declared metric.
3. `EmbeddingModel.scala:53` — the test double ships in `src/main`, so production code can reach it; and `ensureIndexes` will create 1024-dimension indexes for the disabled Bedrock descriptor before the first `embed` fails. Harmless locally; both are avoidable.

---

## Gate-item table

| # | README gate item (line 1488) | Verdict | Evidence |
|---|---|---|---|
| 1 | Same vector key cannot silently refer to different text | **PASS** | Key = `kind#sch1:<id>#<model>-<hash16>` (`EmbeddingFingerprint.scala:63-75`); contradiction returns `Left` (`ContentHashLedger.scala:78-84`); tests `ContentHashLedgerSpec.scala:81,91`, `SemanticRetrievalContractSpec.scala:366-389` (key/hash injective and key→hash→text equal). Residual: 64-bit key truncation; a fresh ledger would not catch a collision. |
| 2 | Embedding model version is stored | **PASS** | `EmbeddingMetadata.scala:204` (metadata), `EmbeddingRunLedger.scala:116-130` (stage row); tests `SemanticRetrievalContractSpec.scala:391-400`, `SemanticIngestionPipelineSpec.scala:180-190`. |
| 3 | Source text/profile fetchable through its ordinary-S3 pointer | **PASS (local); live NOT PROVEN** | `textRef` written last and validated (`EmbeddingMetadata.scala:147-160, 211-214`); `SemanticDocumentStore.scala:45-90`; pipeline binds pointer (`SemanticIngestionPipeline.scala:440-452`); test `SemanticRetrievalContractSpec.scala:349-364`. No live S3 fetch: the only `VectorIndexRuntime` implementation is `RecordingVectorRuntime`, and the AWS suites self-skip. Correctly PENDING. |
| 4 | Retrieval smoke tests pass | **PASS (recorded gate); freshness NOT PROVEN** | `SemanticRetrievalContractSpec.scala:322-345` (8 fixed neighbours); `.github/.last-test-run:1-2` records `status=PASS`, `sbt check EXIT 0`, and the `rag/Contract` suite in the same run. I did not execute it; no `find -newer` output exists for the 21:59:57 run. |
| 5 | Exact counts, shortest paths, components, bridge metrics come from graph/metric stores | **PASS** | `SemanticContextItem` has no metric field (`SemanticContext.scala:32-43`) and reflection proves it (`SemanticContextSpec.scala:60-76`); fixed exactness banner (`SemanticContext.scala:79-83`); renderers only quote supplied values under `StoredMetricsHeader` (`DeterministicRenderers.scala:97-120`). |
| 6 | Cost and object counts are reported | **FAIL** | Per-index vector counts are reported (51) and document counts (27) in `S2b-rag-report.md`, but no cost figure and no absolute ordinary-S3 object count exist; `pending-aws-ingestion.md:23-24` falsely claims a modeled cost; `work-order.md:101` cites two non-existent report files. See M3. |
| 6b | Bounded AWS ingestion (≥10,000 vectors) marked PENDING, not satisfied | **PASS (honesty)** | `pending-aws-ingestion.md:3-24`, `work-order.md:38-41`, and every report repeat "PENDING — NOT SATISFIED"; no AWS SDK in `modules/rag/**`; the Bedrock descriptor refuses without a network call (`EmbeddingModel.scala:145-160`). |

**Additional requirement checks**

| Requirement | Verdict | Evidence |
|---|---|---|
| Deterministic rendering/chunking/keys/metadata; no clock, randomness, locale, host, env | **PASS** | Grep of `modules/rag/.../semantic/**` and `modules/storage/.../embedding/**` finds no clock/random/env/default-locale use; `Locale.ROOT` used for lowering and `String.format`; sorted collections; deterministic FNV hashing (`EmbeddingModel.scala:105-140`). Caveat m9. |
| Content-hash dedup: unchanged skipped, model change re-embeds, changed text new key | **PASS** | `ContentHashLedger.scala:78-90`; tests `ContentHashLedgerSpec.scala:50-95`, `EmbeddingWorkQueueSpec.scala` (skip/re-embed/replace), `SemanticIngestionPipelineSpec.scala:266-295`; second-run no-op `SemanticRetrievalContractSpec.scala:442-...`. |
| Counter reconciliation | **PASS** | `EmbeddingWorkQueue.isReconciled`, `EmbeddingRunLedger.isReconciled` (`:45`) refuses a non-reconciled row (`:85-95`), pipeline identity at `SemanticIngestionPipeline.scala:130-142`; tests assert `stage.isReconciled`. |
| Retry/failure accounting; failures never silently dropped | **PARTIAL** | Retries and exhausted failures counted (`SemanticIngestionPipeline.scala:430-500`, `SemanticIngestionPipelineSpec.scala:300-332`); fatal aborts leave no row (**M2**). |
| Phase 7 integration: all five indexes pass the real planner; `textRef` consistent | **PASS** | `SemanticRetrievalContractSpec.scala:409-440` runs the 27-document/51-vector corpus through `S3VectorsAdapter` → `VectorBatchPlanner`, 0 rejected; `EmbeddingMetadataSpec.scala:309-327` covers all five allow-lists; `textRef` duplicated to metadata + `VectorRecord.textRef` deliberately. Retrieval reads metadata only, so the duplication is load-bearing (n/a live). |
| Module boundaries / one-writer | **PASS** | No `storage → rag` import; `rag → storage` only to ports/ids/schema; no AWS SDK/hadoop/spark imports in `modules/rag`; each repair touched only its owner's module. |
| Secrets / Terraform-only infra | **PASS** | No credential type or env read in the new code; no `infra/**` change in scope; no AWS call. |
| Phase 6/7 limitations and `DERIVED_FROM` not silently closed | **PASS** | `work-order.md:31-42`, `status.md`, `pending-aws-ingestion.md`, and all reports keep them open. |
| Test quality (gate asserted, not restated; no masked failure) | **PARTIAL** | Strong: golden vector, reflection no-metric-field, real-planner tests, injectivity, repeated-render equality, S2a mutation check. Gaps: m5, m6, m2. |

---

## Determinism, boundaries, provenance

- **Determinism:** no clock, `Random`, `UUID`, default locale, host name or environment value in rendered documents, chunks, vector keys, metadata or the local embedder. Distinct evidence: `DeterministicRenderersSpec` (repeat + permutation), `ChunkingPolicySpec` (repeat), `EmbeddingModelSpec` (golden vector), `SemanticContextSpec` (repeat). The only residual is JDK Unicode dependence in the test double (m9).
- **Boundaries:** `rag -> storage -> core` respected; `storage` has no `rag` import; `VectorIndexSchema` changes are additive (allow-lists + doc comment) with names, dimensions, document types and `requiresTextRef` unchanged (`VectorIndexSchema.scala:44-140`). I could not diff against `4b4430d`, so "additive only" is verified from content, not from a diff.
- **Provenance/scope:** no AWS call, no Bedrock invocation, no Terraform, no commit/push is claimed; the code contains no network path that could contradict that. I cannot verify "nothing committed or pushed". The contract corpus is synthetic and has no checksum/manifest record; no external dataset is read, so the data-transformation provenance rule is not triggered, but a corpus fingerprint would make the fixture reusable evidence.

---

## Final message

**Verdict: REQUEST CHANGES.**

**BLOCKING:** none.

**MAJOR:**
1. **M1** — `RetrievalService.scala:58-73` (query without a `modelVersion` constraint; header stamped at `:71`) while `SemanticIngestionPipelineSpec.scala:288,294` proves v1 and v2 vectors coexist in one index.
2. **M2** — `SemanticIngestionPipeline.scala:127-145` writes `META status=started` and skips `finish` on any fatal abort; `EmbeddingRunLedger.scala:76` leaves no terminal/failure row.
3. **M3** — gate item "Cost and object counts" unmet: no cost or absolute object count anywhere, `pending-aws-ingestion.md:23-24` claims a modeled cost that does not exist, and `work-order.md:101` cites two non-existent report files.
4. **M4** — gate record stale/contradictory: `raw/gate-run-01.md:60-65` covers storage only, `status.md:34-36,44-46` both claims and denies a Phase 8 gate and falsely says `modules/rag/**` is empty; no `raw/` record for the 21:59:57 marker run.
5. **M5** — `ContentHashLedger.scala:78-90` + `SemanticIngestionPipeline.scala:499-520`: replaced content is never superseded, so stale vectors/text stay retrievable and cannot be enumerated.

**MINOR: 10** (plus 3 nit).

**Model-independence:** this review is same-family `deepseek-flash`, not cross-model validation; shared blind spots are possible.

The file `docs/agent-runs/phase-08/reviews/S3-review-round-01.md` was **not** written by me (read-only role, no write tool); the orchestrator must write the report above to that path.