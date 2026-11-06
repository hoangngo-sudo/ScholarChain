# S3 review — round 02 (scoped confirmation)

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 8, S3b — read-only confirmation of the S1d (storage) and S2d (rag) repairs of round-01 findings M1–M5, m1–m6, m8, m10
FILES CREATED: none (read-only role; the orchestrator writes this report)
FILES MODIFIED: none
COMMANDS RUN: none (read-only role; no terminal/execute tool). Reviewed recorded output of
             `bash scripts/build/check.sh` recorded_at=2026-11-05T21:28:12.032Z (S1c),
                                  recorded_at=2026-11-05T21:59:57.351Z (S2c),
                                  recorded_at=2026-11-05T22:46:09.157Z (S1d gate)
TEST RESULTS: not executed by the reviewer. Claimed targeted results read from reports:
              storage/Test 201 passed; rag/Test 44; rag/Contract 11. The newest approved gate
              (22:46:09.157Z, in the S1d section of S1a-storage-report.md) lists rag/Test 39 and
              rag/Contract 7 — the pre-S2d counts. NO approved gate covering the S2d tree exists.
VALIDATION RESULTS: "FILES MODIFIED" claims are contradicted by the tree in two places (NF1, NF2);
                    gate-record references are dangling (NF3); one failure path still leaves no
                    terminal row (NF4)
ASSUMPTIONS: no git access; the scope is the working tree as read. No diff against `4b4430d`,
             so "additive only" is verified from file content, not from a diff.
RISKS: see NF1–NF9 and the disclosed-limitation analysis in §4
MANUAL ACTION REQUIRED: orchestrator records this report; owners repair NF1–NF4 that are theirs;
                        orchestrator repairs NF2/NF3 and rewrites human-gate §1/§3/§4
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: S4 final supervised gate on the repaired tree, then human review of human-gate.md
```

**Verdict: REQUEST CHANGES**

## Model-independence disclosure

This review runs in a separate session with separate context, but on the same `deepseek-flash`
(DeepSeek V4.1 Flash) model family as the implementation. **This is not cross-model validation.**
Shared blind spots are possible and are not excluded by this review. Any claim that this review
provides independent model-level assurance would be false.

## Scope limits

- No write, edit, execute, or delegation tool was used; no test was executed. Every "passes" in
  this report is a claim I read, not an observation I made.
- I could not enumerate a git diff. I read every named file in its current state plus the phase
  records.

---

## 1. Per-finding table

| ID | Claimed repair | Verdict | Evidence (file:line) |
|---|---|---|---|
| **M1** | Query scoped to `modelVersion`; conflicting caller filter refused; foreign-version hits dropped and counted | **FIXED** | Filter appended/refused at `RetrievalService.scala:133-149`; in-process re-check at `:174-185` (`droppedOtherModelVersion`); mixed-index proof `SemanticRetrievalContractSpec.scala:607-671` (filter-ignoring store → 1 v2 item, 1 dropped); negative case `:799-802`. Header still one version (`SemanticContext.scala:59-62`). |
| **M2** | Terminal `failed` row on every abort after `begin` | **PARTIAL** | `EmbeddingRunLedger.fail` exists and skips only reconciliation (`EmbeddingRunLedger.scala:106-121`, `:167-190`); pipeline calls it on both abort paths (`SemanticIngestionPipeline.scala:187`, `:192`); tests `SemanticIngestionPipelineSpec.scala:408-445`, `:447-478`. **But** a failure *inside* `fail` still leaves only `META status=started` (`SemanticIngestionPipeline.scala:187` discards the `Left`, and `EmbeddingRunLedger.scala:192-217` rejects the row before writing) — see NF4. |
| **M3** | Cost and object counts honestly reported | **PARTIAL / slightly over-claimed** | Counts now measured and asserted (`S2b-rag-report.md:682-687`, `SemanticRetrievalContractSpec.scala:595-596`); cost honestly declared unmeasured (`S2b-rag-report.md:689-691`, `pending-aws-ingestion.md:20-22`). But `human-gate.md:31` says "repared (measured counts reported)" without repeating that the gate item remains **partially unsatisfied** — the report says so at `S2b-rag-report.md:534` and `:747`. See §5. |
| **M4** | Stale gate/status records repaired | **PARTIAL** | `raw/gate-run-02.md` added and honest about being storage+rag only. `status.md:57` still says M4 is "addressed in this revision", and `status.md` still describes round-01 as open with S1d/S2d as "Next steps" (`:91-95`). `human-gate.md:18-22` points at `raw/gate-run-03.md`, which does not exist. See NF3. |
| **M5** | Replaced content enumerable; stale hits droppable | **PARTIAL** | Enumeration implemented (`SupersessionLedger.scala:41-51`, `:147-181`), recorded deterministically (`SemanticIngestionPipeline.scala:638-689`), filtered at retrieval (`RetrievalService.scala:153-158`, `:181-184`), tests `SemanticIngestionPipelineSpec.scala:510-562`, `SemanticRetrievalContractSpec.scala:674-725`. **Superseded vectors are still not dropped from the store**, and **shrinking same-index re-renders create no supersession entry at all** — see NF5. |
| **m1** | (was) identity change silently skipped when text+model match but key differs | **FIXED** | `ContentHashLedger.scala:88-89` now `Left(MalformedMetadata(keyContradiction))`; tests `ContentHashLedgerSpec.scala:101-108`. |
| **m2** | (was) `finish` never checked failures against `rejected`/`retries` | **FIXED** | `EmbeddingRunLedger.scala:192-217`; tests `EmbeddingRunLedgerSpec.scala:196-234`. The `retries >= sum(attempts-1)` check is sound and does not reject a legitimate sequence — the pipeline increments one retry per attempt and records `attempts = retries + 1` (`SemanticIngestionPipeline.scala:698-716`, asserted `:394-397`). See §3(c). |
| **m3** | documentType must match index | **FIXED** | `EmbeddingWorkQueue.scala:181-186`; tests `EmbeddingWorkQueueSpec.scala:173-199`. |
| **m4** | `objectKeys` lists every text object written | **FIXED** | Recorded at the point of write (`SemanticIngestionPipeline.scala:496`); pre-abort batch counters committed (`:444-450`); tests `SemanticIngestionPipelineSpec.scala:480-507`, `:447-478`, corpus `SemanticRetrievalContractSpec.scala:595-596`. |
| **m5** | S2c red-before-green overclaim corrected | **FIXED (documentation)** | Correction note `S2b-rag-report.md:403-410`; history not rewritten. |
| **m6** | Negative retrieval gaps, institution identity | **FIXED** | `RetrievalService.scala:205-230` (`topicId`/`institutionId`, key/entity check); `SemanticContext.scala:36-51`, `:100-115`; tests `SemanticContextSpec.scala:84-124`, `SemanticRetrievalContractSpec.scala:727-762`, `:764-803`. |
| **m7** | Blob-ledger O(n²), model-scoped text duplication | **NOT ADDRESSED (disclosed)** | Disclosed `human-gate.md:93-95`, `status.md:73-76`, `S1a-storage-report.md:503-505`. Correctly disclosed, correctly not fixed. |
| **m8** | Work-order deviations | **FIXED** | `work-order.md:83` (`<docId>-c<index>`), `:73` (`<docType>-<docId>.txt`), `:101` (vector key as record key). |
| **m9** | JDK Unicode dependence in the test double | **NOT ADDRESSED (disclosed)** | Disclosed `human-gate.md:96-98`. |
| **m10** | `topic-institution-summary` identity loss in compact context | **FIXED in code / disclosure now understates it** | `institutionId`/`topicId` carried (`SemanticContext.scala:44-51`) and rendered (`:100-115`). The §4 text is now the *understated* side — see §4 item 6. |
| **n1** | Failure-entry `|` not escaped | **NOT ADDRESSED (disclosed)** | `EmbeddingRunLedger.scala:209-213` unchanged; `renderFailure` still concatenates. No reader parses it yet, so risk is latent. |
| **n2** | `InMemoryVectorStore` Euclidean vs declared cosine | **NOT ADDRESSED (disclosed)** | Disclosed `human-gate.md:96-98`. |
| **n3** | Test double in `src/main`; indexes created before first failure | **NOT ADDRESSED (disclosed)** | Disclosed `status.md:80-82`. `SemanticIngestionPipeline.scala:132` still runs `ensureIndexes` before the first `embed`. |

**Summary: M1, m1–m6, m8, m10 fixed. M2, M3, M4, M5 partial. m7, m9, n1–n3 correctly disclosed, not fixed.**

---

## 2. Regression check on previously passing gate items

| Gate item | Verdict | Evidence |
|---|---|---|
| Same vector key cannot silently refer to different text | **PASS** | Key derivation unchanged; contradiction path strengthened (`ContentHashLedger.scala:76-89`); tests `ContentHashLedgerSpec.scala:81-108`, `SemanticRetrievalContractSpec.scala:366-389`. |
| Embedding model version stored | **PASS** | Metadata `EmbeddingMetadata.scala:204`; stage row `EmbeddingRunLedger.scala:151-154`; tests `SemanticIngestionPipelineSpec.scala:296`, `:310`, `SemanticRetrievalContractSpec.scala:531-538`. |
| Source text fetchable via ordinary-S3 pointer | **PASS (local)** | `textRef` validated before the upsert and bound (`SemanticIngestionPipeline.scala:521-556`); `fetchText` re-verifies (`RetrievalService.scala:88-101`); `SemanticRetrievalContractSpec.scala:349-364` still green in the S2d targeted run. |
| Retrieval smoke tests pass | **PASS (targeted run only)** | `SemanticRetrievalContractSpec.scala:455-…`; additions are new tests, not replacements. **Freshness NOT proven by an approved wrapper** — see NF3. |
| Exactness banner / no metric field | **PASS** | `SemanticContext.scala:88-91`; reflection test extended and still exact (`SemanticContextSpec.scala:64-92`). |
| Cost and object counts | **PARTIAL** (see §5) | — |
| Determinism | **PASS** | No clock/random/env added in the new code; supersession format is sorted and deduplicated (`SupersessionLedger.scala:206-224`); context render deterministic (`SemanticContext.scala:80-95`). |
| Module boundary `rag -> storage -> core` | **PASS** | `rag` imports only storage ports/ids/schema (`SemanticIngestionPipeline.scala:3-21`); no `storage -> rag` import. |
| Secret handling / Terraform-only / no destructive op | **PASS** | Supersession ledger exposes no delete (`SupersessionLedger.scala:20-28`, trait `:41-51`); no AWS type in the new code. |
| **Recorded evidence coverage of the repaired tree** | **FAIL** | See NF3 — there is no approved-gate record for the S2d tree. |

---

## 3. Answers to the three specific questions

**(a) Can a superseded vector still be returned when the caller omits the ledger? Is that disclosure honest?**
**Yes, and the disclosure is now accurate but narrower than the real exposure.**
`new RetrievalService(vectors, textStore)` defaults `supersession` to `None`
(`RetrievalService.scala:58`), and `supersededKeys()` then returns the empty set
(`:153-158`), so both the replaced and replacement vectors are returned — asserted and documented
(`:50-53`, `SemanticRetrievalContractSpec.scala:712-724`). The disclosure is **honest about that
case**. It is **not** honest about the *default production wiring*: `SemanticIngestionPipeline.run`
also default the ledger to `None` (`SemanticIngestionPipeline.scala:135`), so a run that does not
pass a ledger records **no supersession entry anywhere**, and a later retrieval *with* a ledger
returns stale vectors as if they were current. Neither `human-gate.md:88-90` nor the class doc
states that consequence. This is NF6.

**(b) Can a failed run still leave no terminal row on any path (including a failure inside `fail`)?**
**Yes.** Three paths leave `META status=started` with no stage row:
1. `finish` returns `Left` and the fallback `fail` also returns `Left`
   (`SemanticIngestionPipeline.scala:189-195`) — for example an oversize counter cannot fail, but a
   `KeyValueStore` write failure can. The second `Left` is discarded (`:192`) and the caller sees
   only the first error.
2. The primary abort path `fail(stage, error.message)` returns `Left`
   (`:187`, discarded) — e.g. `error.message` is blank.
3. **Any `Left` from `processBatches` whose `stageOf` produces a `retries` smaller than
   `sum(attempts-1)`** — because `fail` now applies `requireFailureCoverage`
   (`EmbeddingRunLedger.scala:192-217`, called from `validateStage` at `:186`). That is precisely
   the class of run M2 exists for. Concretely: `SemanticIngestionPipeline.scala:428-457` commits
   `batchOutcome.retries` and `batchOutcome.failures` even when the batch aborted (`:446-451`), but
   `:187` then calls `fail` with those counters — if a batch has both an exhausted-failure item
   *and* a later fatal item, `retries` covers only the first (`:475-479` increments per attempt and
   `:476` adds the used retries), so the inequality can hold or fail depending on interleaving.
   The ledger is stricter than the pipeline, and the pipeline does not react when the ledger
   refuses. This is NF4.
   *Note:* the `fail` **write itself** is retried only by the supervisor; the pipeline does not
   re-attempt. No test covers a `fail` that returns `Left` (`SemanticIngestionPipelineSpec.scala:408`
   and `:447` use an `InMemoryKeyValueStore` that always succeeds).

**(c) Does `finish`'s new `retries >= sum(attempts-1)` check reject a legitimate retry sequence?**
**No.** The check is `stage.retries < retriedAttempts → Left` (`EmbeddingRunLedger.scala:209-217`),
where `retriedAttempts = Σ max(0, attempts-1)`. The pipeline records exactly `attempts = retries+1`
for every exhausted item (`SemanticIngestionPipeline.scala:698-716`) and adds `usedRetries` per
attempt to the accumulator (`:476`, `:456`). Asserted directly at
`SemanticIngestionPipelineSpec.scala:375-379` (2 retries, no failures) and `:392-397`
(2 retries, one failure with `attempts=3`). A legitimate single-item retry-exhausted stage
therefore satisfies it exactly. The check rejects only internally inconsistent rows.
A **cosmetic** caveat: `fail` also applies it (`EmbeddingRunLedger.scala:110-121`, `:186`), which is
correct in principle but is the trigger for NF4(3).

---

## 4. Accuracy of `human-gate.md` §4 (disclosed limitations)

| Item | Text | Accurate? |
|---|---|---|
| 1 | No live AWS ingestion; ≥10,000 vectors PENDING | **Accurate.** |
| 2 | No cost/throughput/latency measured or modeled | **Accurate** for this tree (`pending-aws-ingestion.md:20-22`). |
| 3 | Local test double; Bedrock disabled | **Accurate.** |
| 4 | Blob content-hash ledger O(n²); text model-scoped | **Accurate**, but omits that `BlobSupersessionLedger.record` has the identical read-modify-write shape (`S1a-storage-report.md:503-505` says so; the gate does not). **Understated.** |
| 5 | Live deletion not implemented; keys enumerable | **Accurate** for the primitive. But it omits that **shrinking documents** produce no supersession entry and leave permanently unenumerable orphan keys (`SemanticIngestionPipeline.scala:638-689` records only `replaced` items the plan offered). **Understated** — see NF5. |
| 6 | topic-institution shares entity id; institution in metadata | **Accurate about the entity id; the second clause is now stale in the wrong direction.** `SemanticContextItem` carries `topicId` and `institutionId` and renders them (`SemanticContext.scala:44-51`, `:100-115`), which is exactly what the *requirement* needed; the honest residual is that the institution is not part of the identity, not that it "is carried in the item metadata" as if unavailable. Reads as if m10 were not fixed. **Overstates the limitation.** |
| 7 | Euclidean vs cosine; JDK Unicode | **Accurate.** |
| 8 | Phase 6/7 obligations open | **Accurate.** |
| **Missing** | — | ① Retrieval without a ledger returns stale vectors *and* an ingestion run without a ledger cannot enumerate them (NF6). ② No approved gate covers the repaired tree (NF3). ③ A failed `fail` leaves only `started` (NF4). |

**Conclusion: §4 is understated in items 4, 5 and 6, and omits three material limitations.**

---

## 5. Gate item "Cost and object counts" (M3)

**Still unmet, but now honestly reported in the proper place.**
- Object counts: **measured** — 51 text objects / 51 vectors / 27 documents, asserted
  (`S2b-rag-report.md:684-687`, `SemanticRetrievalContractSpec.scala:588-597`).
- Ledger object counts: **measured** (0 corpus / 1 per dedicated blob test, `:686-687`).
- Cost: **neither measured nor modeled**, stated explicitly (`S2b-rag-report.md:689-691`), and the
  S2d report marks the gate item "**partially unsatisfied**" (`:534`, `:747`).
- `pending-aws-ingestion.md:20-22` no longer claims a modeled cost — the round-01 false claim is
  gone. **Fixed.**
- **But** `human-gate.md:31` lists M3 as "repaired" with no qualification, and `work-order.md:101`
  describes the gate row under "Cost and object counts reported" without repeating "partially
  unsatisfied". A human reading only the gate file would conclude the item is met.
**Verdict: counts are honestly reported; cost is honestly absent; the consolidated gate file
overstates completion.** NF7.

---

## 6. New findings (ranked)

### MAJOR

**NF1 — `SemanticIngestionPipeline.scala` was changed by the S2d order, but the S2d report says
`modules/storage/**` was not touched *and* the S1d report claims it edited storage files whose
evidence does not line up.** *Defect in the report/ownership record, not the code.*
`S2b-rag-report.md:518` says "Only `modules/rag/**` and this report file were written", which is
true. But `S1a-storage-report.md:327-520` (S1d) claims `modules/storage/**` edits exactly one
approved gate at 22:46:09.157Z whose suite list (`:459-473`) reports `rag/Test 39`, `rag/Contract 7`.
Those are the **pre-S2d** rag counts (S2d's own tails report 44 and 11, `:648-674`). So storage was
gated against a rag tree that no longer exists, and the authoritative per-module "gate passed" for
the S2d tree does not exist under `docs/agent-runs/phase-08/raw/`. *Owner: orchestrator +
owners' reports.* **This blocks any APPROVE.**

**NF2 — `human-gate.md` §1 and §3 assert repairs that the code only partially delivers.**
§1 points at `raw/gate-run-03.md` for exit code, `[error]` lines, marker and freshness
(`human-gate.md:18-21`) and §1 lists it at `:22`; **the file does not exist** (only
`gate-run-01.md` and `gate-run-02.md`). §3 lists M2, M3, M4 and M5 as "repaired" (`:26-32`) when
this review finds all four PARTIAL. *Owner: orchestrator.*

**NF3 — `status.md` is stale and now contradicts the repairs it is supposed to record.**
It still carries the round-01 verdict as current (`status.md:1`, `:55`), lists S1d/S2d as
"Next steps" (`:91-95`), and reports `rag/Test 39` / `rag/Contract 7` (`:35-36`) as the current
counts when the S2d tails report 44/11 (`S2b-rag-report.md:664-674`). *Owner: orchestrator.*

**NF4 — A failed terminal write still leaves `META status=started`; the pipeline discards the
second error.**
`SemanticIngestionPipeline.scala:187` and `:192` bind `val _ = runLedger.fail(...)` and return the
original error. If `fail` itself returns `Left` (store failure, blank reason, or the new
failure-coverage rule at `EmbeddingRunLedger.scala:192-217`), there is still **no terminal row**,
and the operator sees neither the abort reason nor the reason the ledger refused.
No test exercises a failing `runLedger` (`SemanticIngestionPipelineSpec.scala:408-478` use
`InMemoryKeyValueStore`). *Owner: `rag-engineer`.*

**NF5 — Shrinking or same-index re-renders are not superseded, so stale vectors remain both
retrievable and unenumerable.**
`supersede` records only when `replaces(decision)` — `ReplaceContentChanged` or
`ReembedModelChanged` (`SemanticIngestionPipeline.scala:681-687`) — and `recordOne` only runs for
items the plan offered (`:638-648`). If a document grows from 4 chunks to 2, chunk `-c3` and `-c4`
are never in the next plan, so no supersession entry is written and their vector keys stay live
forever. `human-gate.md:88-90` does not state this; it only says live deletion is unimplemented.
Round-01 M5 explicitly named this case ("A document that shrinks also leaves ledger entries and
vectors for chunk indices that no longer exist"). *Owner: `rag-engineer`.*

### MINOR

**NF6 — The "disclosed fallback" of retrieval is narrower than the ingestion default.**
See §3(a). Both `RetrievalService.scala:58` and `SemanticIngestionPipeline.scala:135` default to
`None`; neither doc nor `human-gate.md` states that an ingestion run without a ledger records
nothing. *`rag-engineer` + orchestrator.*

**NF7 — Consolidated gate files overstate M3.** See §5. *Orchestrator.*

**NF8 — `SupersessionLedger` validates shape, not meaning.** The trait validates the vector keys
syntactically but never that they belong to `entityKey` or that `previousModelVersion` matches the
key's model segment (`SupersessionLedger.scala:66-83`). A caller that swaps the two keys records a
backwards supersession and retrieval would then drop the *current* vector. Disclosed in
`S1a-storage-report.md:506-507`; not disclosed in the gate. *`storage-engineer`.*

**NF9 — Evidence drift in `raw/gate-run-02.md`.** It says pass-1 mutation numbers "Exactly the
intended tests failed and nothing else" but the recorded `rag/Test` tail shows `Total 44` with
`Failed 4` in one pass (`S2b-rag-report.md:583-592`), while gate-run-02's suite line lists
`rag/Test 5` (`:16`). The two are different runs, which is fine, but gate-run-02 does not say the
mutation counts came from the S2d session, not from the 21:59:57 run. *Orchestrator.*

### NIT

**n4** — `EmbeddingRunLedger.scala:118-121` and `:192-217` duplicate the `null` guard on
`failures`; harmless, but the second is unreachable.

---

## 7. Final message

**Verdict: REQUEST CHANGES.**

**Fixed:** M1; m1, m2, m3, m4, m5, m6, m8, m10.
**Partial:** M2 (NF4), M3 (NF7), M4 (NF2, NF3), M5 (NF5).
**Disclosed, not fixed (accepted):** m7, m9, n1, n2, n3.
**New majors:** NF1 evidence coverage, NF2 gate-file claims, NF3 stale status, NF4 terminal-row
gap, NF5 shrinking/cross-index orphans.

**Model-independence:** this review is same-family `deepseek-flash`, not cross-model validation;
shared blind spots are possible.

The file `docs/agent-runs/phase-08/reviews/S3-review-round-02.md` was **not** written by me
(read-only role, no write tool); the orchestrator must save this report verbatim to that path.