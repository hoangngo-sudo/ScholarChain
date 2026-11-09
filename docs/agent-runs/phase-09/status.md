# Phase 9 status — runtime collaboration-analysis agents

Recorded by the orchestrator, 2026-11-06. This is a status record, **not** a gate, **not** a review
verdict, and **not** an approval. It states what exists and what does not.

## Baseline verified before any change

| Check | Result |
|---|---|
| HEAD at Phase 9 start | `940c84f` — `docs(phase-08): record the accepted commit hash in the gate` |
| Phase 8 accepted implementation | `feea562` (matches `phase-08/human-gate.md` §6.4) |
| Phase 7 accepted implementation | `e078865` |
| `origin/master` | `940c84f` — **nothing pushed** |
| Working tree at start | clean except the untracked `.vscode/tasks.json` every prior phase excluded |
| Phase 8 decision | APPROVE WITH CONDITIONS (MN, 11/05/26) |
| AWS ingestion | **PENDING — NOT SATISFIED** (`phase-08/pending-aws-ingestion.md`) |
| `DERIVED_FROM` target model | **OPEN** — unchanged by this phase |

No Phase 6, 7 or 8 source file was edited. Phase 9 adds `modules/rag/.../runtime/**` and the Phase 9
documents only.

## What is implemented

All ten stages of the README Phase 9 work order exist in
`modules/rag/src/main/scala/dev/scholarchain/rag/runtime/`:

| Stage | Package | Key types |
|---|---|---|
| 1 QueryPlannerAgent | `runtime/plan` | `QueryPlan`, `QueryOperation` (11 allow-listed), `RankingMetric`, `PublicationYearWindow`, `InjectionGuard` |
| 2 ResearcherResolverAgent | `runtime/identity` | `DirectoryResearcher`, `ResearcherDirectory`, `ResolutionPolicy`, `NameResolution`, `ResolutionSet` |
| 3 CollaborationMetricsAgent | `runtime/metrics` | `MetricName` (14 stored measures), `MetricRecord`, `MetricStore`, `InMemoryMetricStore` |
| 4 PathFinderAgent | `runtime/graph` | `GraphQueryTemplate` (3 templates), `TemplateParameter`, `BoundedGraphPort`, `InMemoryBoundedGraph`, `CoauthorPath` |
| 5 CommunityAnalystAgent | `runtime/community` | `CommunityFact`, `BridgeFact`, `CommunityStore`, `CommunityEvidence` |
| 6 SemanticContextAgent | `runtime/semantic` | `DescriptiveEvidence`, `SemanticEvidence`, `SemanticUntrustedText` (reuses Phase 8 `RetrievalService`) |
| 7 EvidenceBuilderAgent | `runtime/evidence` | `EvidenceKind`, `EvidenceItem`, `EvidenceBundle`, `EvidenceSources` |
| 8 AnswerSynthesisAgent | `runtime/answer` | `ClaimType`, `AnswerClaim`, `AnswerModel`, `AnswerPrompt`, `AnswerValidator`, `DeterministicAnswerModel` |
| 9 ClaimVerificationAgent | `runtime/verify` | `VerificationOutcome` (4 verdicts), `ClaimVerification`, `VerificationReport` |
| 10 Audit + workflow | `runtime/audit`, `runtime` | `AuditRecord`, `AuditStore`, `InMemoryAuditStore`, `CollaborationWorkflow`, `FinalAnswer` |

The end-to-end sequence is `CollaborationWorkflow.run(question)`:

```
question → plan → resolution → metrics / bounded graph / community / semantic
         → evidence bundle → synthesis → claim verification → final answer → audit
```

## Test results (measured)

| Suite | Tests | Result |
|---|---|---|
| `QueryPlannerSpec` | 21 | pass |
| `ResearcherResolverSpec` | 18 | pass |
| `CollaborationMetricsSpec` | 14 | pass |
| `PathFinderSpec` | 15 | pass |
| `CommunityAnalystSpec` | 13 | pass |
| `SemanticContextAgentSpec` | 8 | pass |
| `EvidenceBuilderSpec` | 12 | pass |
| `AnswerSynthesisSpec` | 20 | pass |
| `ClaimVerificationSpec` | 25 | pass |
| `CollaborationWorkflowSpec` | 25 | pass |
| **Phase 9 total** | **171** | **pass** |

`rag/Test/test` total: **221 passed, 0 failed, 0 errors** (171 Phase 9 + 50 pre-existing Phase 8
semantic tests).

An earlier version of this table read 142 and predated the review repairs. It was wrong in this file,
not in the runner: review rounds 01 and 02 added regression tests, so the Phase 9 count rose from 142
to 166. The table is now regenerated from the source rather than carried forward.

## Gate status — NOT PASSED

`bash scripts/build/check.sh` was run once against this tree and **did not pass**. The single
failure is:

```
dev.scholarchain.spark.CommunityDetectionSpec
  the assignment does not depend on the partition count
  java.util.concurrent.TimeoutException: test timed out after 300 seconds
```

This test is **pre-existing Phase 6 Spark code**, owned by `spark-engineer`, and Phase 9 did not
modify it (`git diff --stat HEAD -- modules/spark` is empty). The `[error]` line count for the whole
run was **0**; the failure was a test-level timeout, not a compilation or assertion failure.

**Measured follow-up (2026-11-06 / 07).** The suite was re-run on its own and failed identically
(`Failed: Total 26, Failed 1, Passed 25`, 335 s), and again inside a full gate run
(`Failed: Total 253, Failed 1, Errors 0, Passed 252`, 414 s). The cause is **pre-existing and not a
Phase 9 regression** — `git diff --stat HEAD -- modules/spark` is empty.

**An earlier diagnosis in this file was wrong and is corrected here.** It claimed `build.sbt` set no
`munitTimeout` so munit's "300 s default" applied, and that `build-engineer` should raise it. That is
false on three counts, established by `build-engineer` against the pinned `munit_2.12-1.3.6` artifact:

- munit's actual default is **30 s**, not 300 s.
- `munitTimeout` is a **virtual method on the suite**, not a test-framework argument and not
  readable from a system property. There is **no build-level mechanism**; a `testOptions` entry would
  be silently ignored.
- `CommunityDetectionSpec` **already overrides `munitTimeout` to 300 s in its own source**
  (`modules/spark/src/test/scala/dev/scholarchain/spark/CommunityDetectionSpec.scala`). That override
  is the source of the "300 seconds" in the failure line.

Also corrected: the Phase 6 figures (774 s, 406 s) are **suite** durations including untimed
`beforeAll`/`afterAll`, not per-test durations. They do not prove any single test body exceeds 300 s.
No one has yet measured the failing test's own passing duration.

**Routing.** The fix, if one is warranted, is a change to a **test source under
`modules/spark/src/test/scala/**`**, owned by `spark-engineer` — not a build-definition change. That
owner must first measure the test's real passing duration, then decide whether the budget should
change and to what. Raising it without that measurement would loosen a determinism assertion's budget
on no measured basis.

## Root cause found — host contention, not a defective test

The real cause was found on 2026-11-07 and it was **not** the test and **not** the timeout.

Two orphaned JVMs were running on this host, 19 hours old, **two full CPU cores** between them:

```
PID 1219464  started 2026-11-06 22:26:13  elapsed 68681s  ~105% CPU
PID 1242805  started 2026-11-06 22:58:39  elapsed 66735s  ~106% CPU
```

Both were `dev.scholarchain.rag.runtime.debug.FullPlanProbe` — a throwaway probe used while debugging
the planner, since **deleted**. Their thread dumps show the identical hot stack:

```
at QueryPlannerAgent.cleanName(QueryPlannerAgent.scala:276)
at QueryPlannerAgent.scanNames(QueryPlannerAgent.scala:238)
at QueryPlannerAgent.researcherNamesOf(QueryPlannerAgent.scala:210)
at QueryPlannerAgent.plan(QueryPlannerAgent.scala:54)
at dev.scholarchain.rag.runtime.debug.FullPlanProbe$.main(FullPlanProbe.scala:13)
```

They were spinning in an **infinite loop** in an early build of `scanNames`, in which `cursor += 1`
had been placed outside the inner `while`. The current source has it inside the loop and terminates;
`scanNames` today is unaffected. The two processes were simply never reaped when their launching
shell died, and kept burning cores.

Killing them dropped host load from **2.06 to 0.00** and freed ~2 GB. Every earlier "it is slow on
this host / the host is not overloaded" judgement in this file was made **while those processes were
running**, and the load figures quoted earlier (2.60) were measured under that same contention.

**Correction to a claim in this file.** The earlier statement "the host is not overloaded: load
average 2.60 on 10 CPUs" was true as a CPU figure but wrong as a conclusion — the load was being
produced by our own runaway processes, so it was neither idle nor a fair measurement environment.

## Measurement on the quiet host

`CommunityDetectionSpec` passes: **26/26, 0 failed**, suite 371 s, wall 538 s
(`raw/S-spark-community-detection-focused.log`; per-test data from
`modules/spark/target/test-reports/TEST-dev.scholarchain.spark.CommunityDetectionSpec.xml`).

Per-test durations — this is the number nobody had:

| Test | Duration |
|---|---|
| `the assignment does not depend on the partition count` | **242.53 s** |
| `no community spans two connected components of the scope's graph` | 24.14 s |
| `the resolved-only scope holds no provisional member and no provisional edge` | 23.40 s |
| `the invariant pass reports zero violations in every check` | 22.64 s |
| `a dropped membership row makes the row-count invariant fire, not pass` | 21.45 s |
| (all remaining 21 tests) | < 1 s each |

So the claim "this test has always exceeded 300 s" was **false**. Its true cost is 242.53 s: it passed,
with only **19% headroom**. Under the contention from the runaway JVMs it crossed 300 s and timed out.
The test is correct and the assertion must stand.

## Applied fix (narrow, measured, test-local)

`spark-engineer` raised `CommunityDetectionSpec`'s own `munitTimeout` from **300 s to 900 s**
(3.7× the measured 242.53 s), with the measurement cited in the Scaladoc. Nothing else changed:
`build.sbt` is untouched, no assertion, fixture or production source was modified, and
`git diff --stat` shows only that one test file.

Verification by the owner, re-run by the orchestrator: `sparkAnalytics/Test/test` is
**253 passed, 0 failed**.

This record does **not** claim the gate passed. The gate result is recorded separately below.

## Review round 02 and the repairs that followed

Round 02 (`reviews/S3-review-round-02.md`) returned **REQUEST CHANGES**. Its adjudication, including
two findings the orchestrator **refuted** against the code, is in
`reviews/orchestrator-verification-round-02.md`.

Concurring with round 02: B1–B4 are genuinely closed. Confirmed open: M1 (bridge half), M3
(`parseBundle` still reads the rendered prompt), M4 (contract contradiction), and minors m1, m2, m3,
m5, m6.

**Refuted** — these must not be counted as defects:

- **N1** "a `weighted-degree` claim can be compared against another string": false.
  `EvidenceItem.declared(measure)` is an exact `find(_.measure == measure)`
  (`evidence/EvidenceBundle.scala:85-86`), and the bridge item declares `bridge-score`,
  `participation-coefficient`, `weighted-degree` and `degree` as four distinct measures. No bypass.
  The real issue is inconsistent naming, which is hygiene, not correctness.
- **N2** "the parser loses declared values containing ` | `": false. `EvidenceBundle.render` appends
  `declared=` **before** `| works=`, and the declared payload is comma-separated with no ` | ` in it,
  so `split(" | ").headOption` takes the whole payload by construction.
- A subagent claim that `ResearcherResolverAgent.shared` sorts tokens so multi-word context never
  phrase-matches: false. `shared` does phrase containment.

**Repaired after round 02**: R5 (bridge records respect the plan's filters, excluded researchers
become an explicit omission), R7 (dead `firstNumber` and `IdentifierMetricNames` deleted, stale
Scaladoc rewritten), R10 (three regression tests made discriminating), R4 (measure naming made
consistent), and **R11** (`perResearcher` now applies `topic`/`institution`/`venue` as well as the year
window — it previously applied the year window only, so a filtered question returned metrics over the
whole population).

**R11 was found by the orchestrator, not by the reviewer.** It is the broader form of the same gap
round 02 flagged on the bridge path only.

**A defect in the repair work, disclosed**: one of the R10 tests was presented as the discriminating
B4 regression, but the pre-fix verifier already read `value`, so that test passed before the repair.
Only the `text`-only test discriminates. The misleading comment was corrected rather than left to
imply coverage that did not exist.

## Evidence runs, including the ones that were discarded

| Run | Outcome | Disposition |
|---|---|---|
| 03 | `scalafmt` rejected 1 file; aborted before tests | **failed**, preserved |
| 04 | exit 0, 0 errors, marker `2026-11-08T06:02:24Z` | passing, but predates the round-02 repairs |
| 05 | stopped mid-run | **abandoned**, because the tree was modified while it executed. Marked ABANDONED in the file |
| 06 | exit 0, 0 errors, marker `2026-11-08T21:25:23Z` | passing, but predates the R6/R7 repairs |
| 07 | exit 0, 0 errors, marker `2026-11-08T23:56:11Z`, rag **221** | **the authoritative run cited by the human gate** |

Run 05 is the one worth naming: it was stopped deliberately. A gate whose tree changes while it runs
is not evidence, so it was abandoned rather than reported as a pass. This is the same discipline as
preserving failed evidence — a run that does not describe a fixed tree tells you nothing.

## Phase 9 status at the time of writing

- Code: complete, 171 Phase 9 test bodies across 10 specs; `rag/Test/test` **221 passed**
  (171 + 50 pre-existing Phase 8), `sparkAnalytics` **253 passed**.
- Gate: **passing** (run 07, the first run to cover R6/R7), see `human-gate.md` §2 for the quoted
  footer. Marker `2026-11-08T23:56:11.843Z`, 0 stale files.
- Repaired: **R5, R10, R4, R11, R6, R7, U1**. R6 (whole-line prompt truncation) and R7 (the double now
  reads `request.bundle` instead of re-parsing the prompt) were the last two evidence-integrity
  majors and are closed as of run 07.
- Open defects: R8, R9, R3, U2 and the minor set. None is an evidence-integrity failure; U2 is a
  disclosed coverage narrowing (the rendered prompt format has no production consumer now that the
  parser is gone, so a render contract test was added to hold it).
- Not satisfied and not waived: live AWS ingestion of ≥ 10,000 vectors (**PENDING — NOT SATISFIED**),
  and `DERIVED_FROM` for live loading.
- Nothing committed or pushed; no AWS resource created, modified or destroyed.
- Phase 8 provenance discrepancy: **RESOLVED** — the ratified `phase-08/human-gate.md` was restored and
  is now byte-identical to `HEAD` (`940c84f`); see `human-gate.md` §8.

## Carry-forward obligations accepted at the Phase 9 gate (condition 1)

The human's gate condition 1 requires R8, R9, R3 and U2 to be **resolved or explicitly dispositioned
before Phase 12 Terraform plan review**. All four live in `modules/rag`, so the owner is
`rag-engineer` for every one of them. None is an evidence-integrity failure; they are correctness-hygiene
and coverage items.

| ID | Item | Owner | Deadline | Required outcome |
|---|---|---|---|---|
| R8 | `QueryPlan.question` is documented as "retained only for audit and quoting; no stage parses it again into work", but the resolver uses it for affiliation/coauthor disambiguation | `rag-engineer` | before Phase 12 Terraform plan review | Either correct the contract text to permit disambiguation-only use, or route disambiguating context through a dedicated typed field. The two statements must stop contradicting each other |
| R9 | `rankedTotal` is measured (pre-cut population) but never written into the audit record, so "top N of M" has no binding path | `rag-engineer` | before Phase 12 Terraform plan review | Add the field to `AuditRecord` and bind it, or record an explicit disposition that the answer surface does not claim "of M" |
| R3 | The B4 digit rule is duplicated in `AnswerSynthesisAgent.validate` and `ClaimVerificationAgent.verifyDescription` as two independent expressions | `rag-engineer` | before Phase 12 Terraform plan review | Extract one shared predicate so validation and verification cannot drift apart |
| U2 | Since `parseBundle` was removed, no production code consumes the rendered prompt format; only a test-local contract test holds it | `rag-engineer` | before Phase 12 Terraform plan review | Either accept the narrowing with a recorded rationale, or add a real consumer assertion (for example a live-model prompt-contract check) when Bedrock is enabled |

These are carried as **open**, not waived. If any is dispositioned rather than fixed, the disposition
must be written down here with its rationale before Phase 12 plan review closes.

## Defects the tests caught (all fixed)

These are recorded because each was a real behaviour bug, not a test adjustment:

1. **Planner name scanner looped forever** — `split("\\\\s+")` is a literal backslash in Scala, so
   the token loop never advanced. This is what hung earlier diagnostic runs.
2. **The planner could not find names** — a bare `\b` next to `\p{L}` plus a capture that started at
   the trigger word meant "how many publications does Ada Lovelace have" yielded nothing; and
   "Ada Lovelace and Barbara Liskov" was scanned as one name. Replaced with a token scan and an
   explicit joining-word set.
3. **No name could ever resolve** — `exactWeight` 0.70 sat below `autoResolveScore` 0.80, so an
   exact full-name match still abstained. Now 0.90 exact / 0.80 containment.
4. **Identity evidence was silently dropped** — the evidence-id pattern could not span the digits in
   `EV-identity-1`, so every identity line failed to parse.
5. **The model read the researcher id from the wrong field** — it scanned the label, but the builder
   writes the id into the value, making a correct identity claim verify as `CONFLICTING`.
6. **Identifier metrics were typed as numeric** — `component-id` and `community-id` carry no number,
   so synthesis validation rejected them. Now typed descriptive; the verifier accepts a descriptive
   claim that rests on stored evidence.
7. **Path evidence did not state its hop count**, so a correct path claim verified as `UNSUPPORTED`.
8. **Ambiguity abstention did not record its reasons** in the audit record.

## Known limitations (disclosed, not fixed)

- The synthesis model is a **deterministic local double** (`local-deterministic-answer-v1`). It
  proves the contracts and the wiring; it is **not evidence of language-model quality**, and no
  Bedrock invocation occurs. `BedrockAnswerModel.disabled` refuses rather than calling the network.
- The metric, community and graph ports are backed by **in-memory fixtures**, not by the Phase 6
  Parquet export. A live adapter is a later phase; `rag` must never depend on `sparkAnalytics`
  (Scala 2.12 only).
- No cost, latency or throughput measurement of a real model or a real vector store.
- The planner is a fixed keyword grammar, deliberately not a model: that is what makes "user text
  cannot become database code" structurally true. Its recall on unusual phrasings is therefore
  limited, and an unclassifiable question **abstains** rather than guessing.
- Semantic retrieval treats vector similarity as descriptive only; the local embedder is the Phase 8
  hashing test double, with the same limitations Phase 8 §4 recorded.

## Carried obligations (unchanged)

- AWS ingestion PENDING — NOT SATISFIED.
- `DERIVED_FROM` target model OPEN.
- Phase 6 obligations (E7, `per-work-self-join-disclosure`, two M3 items, n3) remain open.
- Phase 8 §4 limitations 1-13 stand; Phase 9 removes none.

## Next steps

1. Establish whether the `CommunityDetectionSpec` timeout is environmental or real, and record the
   measurement. Do not edit Spark source; that is `spark-engineer`'s artifact.
2. Obtain one complete passing `bash scripts/build/check.sh` run against the final tree.
3. Independent read-only review by `code-reviewer`; repairs for BLOCKING/MAJOR findings.
4. Assemble `human-gate.md` with every decision field **blank**.

No commit, push, deployment, AWS mutation or human-gate signature has occurred or is authorised.
