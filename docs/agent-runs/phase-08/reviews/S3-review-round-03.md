# S3 review — round 03 (scoped confirmation)

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 8, S3c — read-only scoped confirmation that S2e closed NF4/NF6, S2f closed
            NF5, and that the round-02 M1–M5 verdicts and gate-record repairs now hold
FILES CREATED: none (read-only role; the orchestrator writes this report verbatim)
FILES MODIFIED: none
COMMANDS RUN: none (read-only role; no terminal/execute tool). Reviewed the recorded output of
              `bash scripts/build/check.sh` as transcribed in `raw/gate-run-03.md`, and the
              marker text of `.github/.last-test-run` (read as a file).
TEST RESULTS: not executed by the reviewer. Claimed and read: rag/Test 50, rag/Contract 12
              (`S2b-rag-report.md:1078`, `:1083`); marker at 2026-11-06T03:33:45.670Z lists
              `rag/Test` 5 suites / `rag/Contract` 1 suite.
VALIDATION RESULTS: NF4, NF5, NF6 substantively closed in code; gate item 6 honestly reported as
                    partially unsatisfied in `work-order.md` and `human-gate.md`; three MINOR
                    documentation gaps remain (§6)
ASSUMPTIONS: no git access, so "changed by S2e/S2f" is inferred from the reports and from file
             content, not from a diff; `RESUME.md` was excluded from evidence as instructed
RISKS: §6 N1–N3; residual risks listed in `S2b-rag-report.md` (minimal row zeroes, normalised
       retries) remain and are now disclosed in `human-gate.md` §4.9
MANUAL ACTION REQUIRED: orchestrator records this report; orchestrator or documentation-engineer
                        repairs N1–N3; no code repair is requested
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human decision on `human-gate.md` §6, with AWS ingestion permanently recorded as
           PENDING — NOT SATISFIED
```

**Verdict: CONFIRMED WITH CONDITIONS**

The conditions are documentation-only (N1–N3 in §6) and do not touch code, tests, contracts, or
the gate. No BLOCKING and no MAJOR finding remains.

## Model-independence disclosure

This review runs in a separate session with separate context and separate tools, but on the same
`deepseek-flash` (DeepSeek V4.1 Flash) model family as the implementation. **This is not
cross-model validation.** Shared blind spots are possible and are not excluded by this review.
Any claim that this review provides independent model-level assurance would be false.

## Scope limits

- No write, edit, execute, or delegation tool was used. Every "passes" below is a claim I read,
  not an observation I made. I did not run `bash scripts/build/check.sh`, any `sbt` task, or any
  test.
- I could not enumerate a git diff. I read the named source files in their current state plus
  every phase record under `docs/agent-runs/phase-08/**` except `RESUME.md`, which the work order
  declares temporary scaffolding.

---

## 1. Per-item table

| ID | Claimed state | Verdict | Evidence (file:line) |
|---|---|---|---|
| **NF1** | Report/gate coverage gap; closes when `raw/gate-run-03.md` exists | **FIXED** | `raw/gate-run-03.md` exists (`:1-41`), records exit 0, 0 `[error]`, marker `2026-11-06T03:33:45.670Z`, console sha256 `203d83ad…dad2e2`, and a freshness check naming only `modules/spark/target/` artifacts (`:27-31`). Scope claims the full Phase 8 tree (`:35-38`). Caveat N3: the console itself is `/tmp`, outside the repo. |
| **NF2** | `human-gate.md` §1 dangling `gate-run-03` reference; §3 overclaimed repairs | **FIXED** | `human-gate.md:18-22` now resolves to an existing file; §3 `:57-67` says M2 "verified in code", M3 "stays **partially unsatisfied**", M4 "repaired", M5 "orphan-chunk retirement … **nothing is deleted**". |
| **NF3** | `status.md` stale and self-contradictory | **FIXED (residual: N2)** | `status.md:3` now reads "local implementation complete, review repairs open"; `:58-62` mark M2–M5 as carried forward, not fixed; `:89-97` next steps are the gate and round 03. Residual count staleness at `:34` (N2). |
| **NF4** | Every abort path ends with a terminal row or a surfaced failure | **FIXED** | Three-attempt escalation `SemanticIngestionPipeline.scala:253-289`; called from both abort paths `:222`, `:226`; ledger refusal rules `EmbeddingRunLedger.scala:186-233`; tests `SemanticIngestionPipelineSpec.scala:749-797` (all three refused → 3 attempts, `StorageFailure` naming both causes) and `:799-830` (one refusal → original error, failed row with `abort; counters normalised:`). See §3(a). |
| **NF5** | Shrinking re-render retires removed chunk keys; retired convention distinguishable | **FIXED** | `retireOrphans` `SemanticIngestionPipeline.scala:585-643`; retired entry shape `:629-636`; direction-sensitive drop `RetrievalService.scala:207`; tests `SemanticIngestionPipelineSpec.scala:900-977` (3→2 chunks, `orphansSuperseded == 1`, `supersededKeys` contains the vanished key, history has `previous == next`, retrieval drops it), `:979-1035` (no directory → 0 orphans, stale hit returned, documented), `:1037-1069` (growing → 0 orphans). See §3(b). |
| **NF6** | Mandatory supersession parameter threaded everywhere | **FIXED** | No default at `SemanticIngestionPipeline.scala:148-158`; threaded through `execute` `:196-212`, `processBatches` `:671-678`, `writeGroups` `:802-806`, `recordAccepted` `:834-839`, `recordOne` `:873-875`, `supersede` `:891-895`; no `Option` branch remains; all production callers are in-suite and pass a ledger; `RetrievalService.scala:68-72` keeps the deliberate optional default and documents why (`:54-61`). See §3(c). |
| **M1** | Retrieval scoped to `modelVersion`, mixed-index proof | **FIXED** | `RetrievalService.scala:133-149`, `:174-185`, `:207-211`; tests `SemanticRetrievalContractSpec.scala:604-664`; drop-counter assertion `:832-853`. |
| **M2** | Terminal `failed` row on every abort | **FIXED** (was PARTIAL via NF4) | `SemanticIngestionPipeline.scala:214-289`; `EmbeddingRunLedger.scala:100-121`; tests `:463-501`, `:503-535`, `:749-830`. |
| **M3** | Cost and object counts honestly reported | **FIXED as disclosure** (item itself still partially unsatisfied, correctly) | Counts measured `SemanticRetrievalContractSpec.scala:588-600`; cost declared absent `S2b-rag-report.md:689-691`; gate item marked **partially unsatisfied** `work-order.md:101` and `human-gate.md:63-64`; `pending-aws-ingestion.md:23-25`. |
| **M4** | Stale gate/status records repaired | **FIXED (residual: N2)** | `raw/gate-run-02.md` present; `raw/gate-run-03.md` present; `human-gate.md:18-22`, §3 `:60-65`; `status.md:3`, `:58-62`, `:89-97`. |
| **M5** | Replaced content enumerable and stale hits droppable, including shrinkage | **FIXED** | `SupersessionLedger.scala:41-51`, `:147-181`, `:206-224`; `supersede` `SemanticIngestionPipeline.scala:887-925`; `retireOrphans` `:585-643`; `RetrievalService.scala:207`, `:153-158`; tests listed under NF5 above. |
| **m1** | Identity contradiction on same text/model, different key | **FIXED** | `ContentHashLedger.scala:88-89`; `ContentHashLedgerSpec.scala:101-108`. |
| **m2** | `finish`/`fail` check failures against `rejected`/`retries` | **FIXED** | `EmbeddingRunLedger.scala:186-233`; `EmbeddingRunLedgerSpec.scala:196-234`. Unchanged by S2e/S2f; still exact for legitimate sequences. |
| **m3** | documentType must match index | **FIXED** | `EmbeddingWorkQueue.scala:181-186`; `EmbeddingWorkQueueSpec.scala:173-199`. |
| **m4** | `objectKeys` lists every text object written | **FIXED** | Recorded at write `SemanticIngestionPipeline.scala:496`; pre-abort counters committed `:707-712`; tests `SemanticIngestionPipelineSpec.scala:537-565`. See §5(a). |
| **m5** | Red-before-green overclaim corrected | **FIXED (documentation)** | `S2b-rag-report.md:403-410`. |
| **m6** | Negative retrieval gaps, institution identity | **FIXED** | `RetrievalService.scala:205-230`; `SemanticContext.scala:36-51`, `:100-115`; tests `SemanticRetrievalContractSpec.scala:839-882`, `:764-803`. |
| **m7** | Blob-ledger O(n²), model-scoped text | **DISCLOSED, not fixed** | `human-gate.md:87-92` (now also names `BlobSupersessionLedger.record`); `status.md:71-75`. |
| **m8** | Work-order deviations | **FIXED** | `work-order.md:83`, `:73`, `:101`. |
| **m9** | JDK-Unicode dependence of the test double | **DISCLOSED, not fixed** | `human-gate.md:95-97`. |
| **m10** | topic-institution identity in compact context | **FIXED, disclosure now accurate** | Carried and rendered `SemanticContext.scala:44-51`, `:100-115`; §4.6 rewritten honestly `human-gate.md:98-101` ("institution is not part of the vector identity"). |
| **n1** | Failure-entry `|` not escaped | **DISCLOSED** | `EmbeddingRunLedger.scala:209-213`; no reader parses it yet; latent only. |
| **n2** | Euclidean vs declared cosine | **DISCLOSED** | `human-gate.md:95-97`. |
| **n3** | Test double in `src/main`; indexes before first failure | **DISCLOSED** | `status.md:80-82`; `SemanticIngestionPipeline.scala:132` still runs `ensureIndexes` before `begin`. |
| **NF7** | Consolidated gate files overstate M3 | **FIXED** | `work-order.md:101`; `human-gate.md:63-64`. |
| **NF8** | `SupersessionLedger` validates shape, not meaning | **NOT FIXED / UNDISCLOSED (MINOR, carried)** | `SupersessionLedger.scala:66-83` unchanged; `human-gate.md` §4 still does not state that a caller can record a backwards supersession. This is the one carried finding whose owner (`storage-engineer`) was never tasked (N1). |
| **NF9** | Evidence drift in `raw/gate-run-02.md` | **FIXED for gate-02; analogous ambiguity in gate-03 (N3)** | `raw/gate-run-02.md:7-13` now labels orchestrator-verified vs session-reported; `raw/gate-run-03.md:12` states the console was not committed. |

**Summary: NF1–NF7 fixed; NF8 carried, M5-adjacent but latent; NF9 fixed for gate-02. No NOT FIXED
item in the round-02 M/NF set except NF8.**

---

## 2. Gate item 6 — cost and object counts (question 4)

**Honestly reported as partially unsatisfied. Confirmed.**

- Object counts are measured, not inferred: 51 text objects, 51 vectors, 27 documents asserted at
  `SemanticRetrievalContractSpec.scala:588-600`, with `assertEquals(totalChunks, 51L)` at `:593`.
- Cost is neither measured nor modelled: `S2b-rag-report.md:689-691`,
  `pending-aws-ingestion.md:23-25`.
- The consolidated gate file no longer claims otherwise: `human-gate.md:63-64` says the item
  "stays **partially unsatisfied**", and the work-order mapping row says the same
  (`work-order.md:101`). The round-02 NF7 overclaim is gone.
- Residual wording nit: `human-gate.md:26-27` describes the ordinary-S3 ledger object count as
  "0 corpus / 1 per dedicated blob test" only in the report (`S2b-rag-report.md:686-687`), not in
  the gate file. The gate file is still accurate; it is simply less specific. Not a finding.

**Question 4 answer: yes — item 6 is now honestly reported, and M1–M5 hold.**

---

## 3. Answers to the three code questions (questions 1–3)

**(a) NF4 — can any abort path still end with only `META status=started`? Are all terminal-write
`Left`s surfaced or impossible? Can the escalation loop?**

**No started-only path remains that the pipeline itself can cause.** After `begin` succeeds, every
`Left` in `execute` reaches `terminalFailure` (`SemanticIngestionPipeline.scala:222`, `:226`), and
`terminalFailure` attempts three writes and, if all three are refused, returns
`SemanticError.StorageFailure` naming the abort and all three refusals (`:271-288`). The caller
therefore always learns the outcome; no `Left` is discarded. The only remaining started-only state
is the case where the run process dies between `begin` and the terminal write, which no in-process
code can cover and no phase record claims to cover.

The three attempts terminate: `terminalFailure` is a fixed sequence of exactly three calls with no
recursion and no re-entry (`:259`, `:264`, `:270`); `normalisedStage` and `minimalStage` are pure
functions of `stage` (`:291-324`). `SemanticIngestionPipelineSpec.scala:749-797` asserts
`failing.refused == 3`, i.e. exactly three attempts for a permanently refusing store.

**Two documentation-grade caveats, not defects:**

1. The minimal row can itself be refused for reasons the normalisation cannot repair — a blank
   `stage.endedAt` or `stage.runId` (config already rejects blank `runId`), or a `null` entry in the
   failure list. `normalisedStage` filters `null` failures only in the retry-normalisation step, so
   the first attempt may fail on `requireFailures` (`EmbeddingRunLedger.scala:258-289`) and the
   normalised attempt then removes them. That is handled. `requireCounters` is satisfied by
   construction because no accumulator can produce a negative (`SemanticIngestionPipeline.scala:301-309`,
   `:705-710`, `:856-870`). So the residual is: a **persistently unavailable** `KeyValueStore`,
   which is exactly the case the third attempt and the surfaced `StorageFailure` exist for.
2. The class doc `SemanticIngestionPipeline.scala:119-128` and `human-gate.md:106-109` state the
   all-zero minimal row's limitation. That is now disclosed (see §4).

**(b) NF5 — does a shrinking re-render retire removed chunk keys, and can the retired convention be
confused with a real replacement? Is the directory adapter honest?**

Retirement works only when a `ContentHashLedgerDirectory` is supplied (`:585-590`), and the
directory is enumerable only for `BlobContentHashLedger` (`ContentHashLedgerDirectory.scala:83-95`).
`InMemoryContentHashLedger` is refused with a typed `SemanticError.InvalidInput`
(`:83-95`) which the pipeline converts to `Right(0L)` (`:585-590`) — a silent zero at the pipeline
boundary, but disclosed at `human-gate.md:92-95` today. `SemanticIngestionPipelineSpec.scala:1071-1105`
proves the refusal istyped and the run succeeds with zero orphans.

**The retired convention cannot be confused with a real replacement, in the retrieval direction.**
A replacement records `previous -> next` and `supersededKeys` collects `previous`
(`SupersessionLedger.scala:147-152`). A retirement records `k -> k` (`SemanticIngestionPipeline.scala:629-636`),
so only `k` enters the dropped set. A real replacement whose old and new keys happen to be equal is
impossible by construction: the vector key embeds the content hash (`ContentHashLedger.scala:76-89`
refuses a key that refers to a different text), and `supersede` (`SemanticIngestionPipeline.scala:906-921`)
only fires for `ReplaceContentChanged`/`ReembedModelChanged`. So a `k -> k` entry can only mean
retirement; a real replacement never produces one. The direction is correct at
`RetrievalService.scala:207`.

**One semantic caveat, disclosed in code but not in the gate file.** A retired entry puts the key
into the **same** superseded set as a replaced key, so retrieval will also drop any *future, valid*
vector with that key. Today the key can never legitimately return, because the key embeds the text
hash and a chunk that reappears with the same text would be skipped as `skippedUnchanged`, never
re-written. If chunking ever allows a chunk with the same id and the same text to reappear after
having been retired, the stale entry would suppress a valid vector. This is latent and out of
Phase 8's scope, but it is not stated in `human-gate.md` §4.5 (see N2).

**Adapter honesty.** The adapter does not pretend to enumerate: absent object → `Vector.empty`
(`ContentHashLedgerDirectory.scala:113-116`) because the blob ledger's semantics say an absent object
is an empty ledger; it re-decodes with storage's own codec (`:117-120`), so a malformed line is a
`Left`; and `apply` refuses every non-blob ledger with a typed reason (`:83-95`). No reflection.

**(c) NF6 — is the mandatory parameter threaded everywhere, and can a production caller omit it?**

Yes. `supersession: SupersessionLedger` has no default (`SemanticIngestionPipeline.scala:148-158`)
and every private helper takes it by value with no `Option` (`:196-212`, `:671-678`, `:802-806`,
`:834-839`, `:873-875`, `:891-895`). Within the repo there are exactly nine `.run(` call sites, all
in `modules/rag/src/test` or `modules/rag/src/contract`, and all pass a `supersession` argument
(`SemanticIngestionPipelineSpec.scala:176`, `:466`, `:506`, `:697`, `:724`, `:757`, `:805`, `:878`,
`:1087`; `SemanticRetrievalContractSpec.scala:276`, `:340`, `:563`). No production caller exists in
`services`, `tests`, or elsewhere (grep across `modules/**` and `tests/**`). `RetrievalService`
keeps the optional default deliberately and now says why (`RetrievalService.scala:54-61`), matching
`human-gate.md:102-105` item 8.

---

## 4. Accuracy of `human-gate.md` §4 (question 5)

| Item | Text | Accurate? |
|---|---|---|
| 1 | No live AWS ingestion; ≥10,000 vectors PENDING — NOT SATISFIED | **Accurate** (`pending-aws-ingestion.md:1-25`). |
| 2 | No cost/throughput/latency measured or modelled | **Accurate**. |
| 3 | Local test double; Bedrock disabled | **Accurate**. |
| 4 | Blob content-hash ledger O(n²); `BlobSupersessionLedger.record` same shape; model-scoped text | **Accurate** — round-02's understatement is fixed (`:87-92`). |
| 5 | No live deletion; enumerable including retired chunk keys; **orphan detection limited to document types present in the run**; **in-memory ledger cannot be enumerated**; `orphansSuperseded` not in the stage row | **Accurate** (`:93-97`). No overstatement: it does not claim all orphans are found. |
| 6 | topic = entity id; institution not part of vector identity; ids carried and rendered | **Accurate** — round-02's "overstates the limitation" direction is fixed (`:98-101`). |
| 7 | Euclidean vs cosine; JDK Unicode | **Accurate**. |
| 8 | Retrieval without a ledger returns stale vectors; ingestion **requires** a ledger (compile-time) | **Accurate** (`:102-105`). |
| 9 | Terminal fallbacks: measured → normalised → all-zero; the last proves the run ended, not what it measured | **Accurate and new** (`:106-109`); matches `SemanticIngestionPipeline.scala:186-198`, `:291-324`. |
| 10 | Phase 6/7 obligations open | **Accurate**. |

**§1's gate reference now resolves.** All five `raw/gate-run-03.md` references at `:18-21` are valid,
`:22` lists the file, and the file exists.

**Conclusion: §4 no longer understates or overstates any listed limitation. Two omissions remain
(N2): the retired-key suppression of a future identical chunk, and NF8.** Neither is a statement
that got worse; both were simply never added.

---

## 5. New-defect sweep on the S2e/S2f changes (question 6)

**(a) `objectKeys`.** Unchanged in shape and still measured at the write
(`SemanticIngestionPipeline.scala:487-508`). S2e/S2f did not touch it. `SemanticIngestionPipelineSpec.scala:537-565`
still proves objects of store-rejected vectors are included, and `:503-535` proves the object before a
fatal abort is included. The 51-object contract assertion is unchanged (`SemanticRetrievalContractSpec.scala:595-597`).
No new defect.

**(b) Counter reconciliation.** `stageOf` (`:330-360`) is unchanged by the new steps:
`rejected = planRejected + failures.size + storeRejected`, `attempted = toEmbed + skippedUnchanged + planRejected`,
`written`/`skippedDuplicateKey`/`retries` come from the accumulator. `orphansSuperseded` is
deliberately **outside** the stage row (`:236-249`), and `human-gate.md:93-97` says so. The new
`fail`-refusal path cannot corrupt the counters because `runLedger.fail` writes the stage row before
any accumulator mutation (`terminalFailure` returns `Left`/`StorageFailure`; the result is never
constructed on that path). `SemanticIngestionPipelineSpec.scala:459-461` still asserts
`stage.isReconciled` on the normal path; nothing in the S2e/S2f diff can affect reconciliation.
No new defect.

**(c) Retrieval drop counters.** `mappedContext` (`RetrievalService.scala:167-200`) still assigns
each hit to exactly one bucket with fixed precedence (other-model-version → superseded → pointer/
identity). The S2f change is that retirement adds a key to `supersededKeys`; it does not add a new
counter or change precedence. Mixed-index proof and its counts remain correct
(`SemanticRetrievalContractSpec.scala:638-664`, `:832-853`). No new defect.

**(d) New code quality observations (not defects).**

1. `retireOrphans`'s doc says the "owning document identity" rule decides orphans
   (`:534-540`), and `offeredKeys` (`:646-650`) compares only against keys offered **in this run's
   chunked set**, which is the correct rule. A document type shared by two documents is safe
   because a document that did not re-render is not in `chunked`, so its keys are not in
   `offeredKeys` — but such a document's keys **are** in `recorded` and share the document type.
   They would be retired. Nothing in Phase 8 re-renders a subset of a document type, so this cannot
   trigger today, and `human-gate.md:92-95` limits orphan detection to "document types present in
   the run", which is narrower than reality — the real limit is "documents present in the run". I
   record this as **N2a** (MINOR, disclosure wording) and as an implementation risk to note, not a
   defect.
2. `retireOrphans` treats `port == null` as `Right(0L)` (`:588`) even though the type is not nullable;
   harmless.
3. The returned `SemanticIngestionResult.orphansSuperseded` counts written retirement entries, not
   discovered orphans — if a retirement write fails the run is a `Left`, so the counter is honest.
4. `ContentHashLedgerDirectory` imports `BlobContentHashLedger` (a class, not only a port) from
   `storage`, which is within the declared `rag -> storage` direction and adds no cycle
   (`storage` imports nothing from `rag`; grep confirms). Boundary intact.

---

## 6. New findings (ranked)

### BLOCKING

None.

### MAJOR

None.

### MINOR

**N1 — NF8 remains undisclosed in the consolidated gate file and has no assigned owner.**
`SupersessionLedger.scala:66-83` still validates only shape; a caller that swaps
`previousVectorKey`/`nextVectorKey` records a backwards supersession and retrieval would drop the
current vector (`RetrievalService.scala:207`). Round 02 assigned it to `storage-engineer`; no S2e/S2f
order or note closed or scheduled it, and `human-gate.md` §4 does not list it. *Type: risk
(disclosure). Owner: `storage-engineer` to fix, orchestrator to disclose in §4.*

**N2 — Two §4 wordings are narrower than the truth.** *Type: question / disclosure.*
- (a) `human-gate.md:92-95` says orphan detection is "limited to document types present in the run";
  the code's real limit is "documents present in the run", so a sibling document of the same type
  that was not re-rendered would have its chunks retired (`SemanticIngestionPipeline.scala:601-611`,
  `:646-650`). Cannot trigger in Phase 8's fixture.
- (b) A retired key enters the same dropped set as a replaced key, so a future valid vector with that
  same key would be suppressed. Latent, unreachable while keys embed the text hash, but unstated.
- (c) `status.md:34` still reports `Rag/Test 39 passed; rag/Contract 7 passed`, which is the
  pre-S2c count, while the newest gate marker records 5/1 suites and `S2b-rag-report.md:1078`,
  `:1083` report 50/12. Round-02 NF3's count staleness is only partly repaired.
*Owner: orchestrator (human-gate.md, status.md).*

**N3 — `raw/gate-run-03.md` cannot be reproduced from the repository.** *Type: risk (evidence
durability).* It cites `/tmp/p8-gate-console.log` and identifies it by SHA-256 (`:8-12`), and it
correctly says the console is not committed. The `[error]` count of 0 and the console SHA-256 are
therefore claims about a file outside the repository, with no committed artifact of the console tail;
round-02 NF9 asked for provenance labels, not for durability. The gate itself is not in doubt — the
marker in `.github/.last-test-run` reads the same `recorded_at`, the same suite list, and the same
`scala3_projects` — but a reviewer or auditor cannot re-derive the console hash. *Owner:
orchestrator.*

### NIT

**n4** — `retireOrphans`'s `port == null` branch is unreachable for a non-nullable parameter
(`SemanticIngestionPipeline.scala:588`). **n5** — `human-gate.md:26` still calls round 02 "the
round-02 confirmation" without naming `reviews/S3-review-round-02.md`, and after this review is
saved §3 will also need a round-03 line.

---

## 7. Is the phase ready for a human decision?

**Yes, for a local-verification decision only, and the question must be asked with the AWS half
permanently marked NOT SATISFIED.**

- The code, tests, and gate are in a consistent state: NF4, NF5, NF6 are closed with tests that
  fail against the pre-fix behaviour (mutation run recorded at `S2b-rag-report.md:960-975`), and the
  final gate on this tree records exit 0 with 0 `[error]` (`raw/gate-run-03.md:6-7`).
- Gate item 6 is honestly reported as partially unsatisfied (`work-order.md:101`, `human-gate.md:63-64`),
  and every remaining limitation in §4 is accurate.
- **Live AWS ingestion remains PENDING — NOT SATISFIED.** No vector index, S3 object, DynamoDB item,
  or Bedrock call exists (`pending-aws-ingestion.md:17-25`); no throughput, latency, or cost figure
  exists; and the README's ≥10,000-vector requirement is unmet. A human approving §6.1 must not
  read that approval as acceptance of the AWS half, and §6.2 exists to record that separately.
- The three MINOR conditions (N1–N3) are documentation-only and can be closed by the orchestrator
  before the human signs; I request none of them as a code repair.

**I recommend the human decision be taken after N1–N3 are applied, on the same tree, with no
re-gate required** — none of them touches source, build, or the marker.

---

## 8. Final message

**Verdict: CONFIRMED WITH CONDITIONS.**
**Fixed:** NF1, NF2, NF3, NF4, NF5, NF6, NF7 and NF9 (gate-02); M1, M2, M3 (as disclosure), M4, M5;
m1–m6, m8, m10.
**Disclosed, not fixed (accepted):** m7, m9, n1, n2, n3.
**Conditions (MINOR, documentation only):** N1 (NF8 undisclosed), N2 (three §4/status wordings),
N3 (gate console not reproducible from the repo).

Model-independence: same `deepseek-flash` family, not cross-model validation; shared blind spots are
possible.

The file `docs/agent-runs/phase-08/reviews/S3-review-round-03.md` was **not** written by me — this
role has no write tool. The orchestrator must save this report verbatim to that path.