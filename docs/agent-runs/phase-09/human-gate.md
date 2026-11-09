# Phase 9 human gate — runtime collaboration-analysis agents

**Status: HUMAN DECISION RECORDED AND ACCEPTED.** §6.1–§6.3 and §6.5 were completed **by the human
architect** on 11/08/26 (initials MN), selecting **APPROVE WITH CONDITIONS** (§6.1). §6.4 (accepted
commit hash) was entered by the human on 11/09/26 as
`948a4732790af6b6836fe8c65fef1d44906cf7d0`, the commit that contains this signed decision.

Every statement in §1–§5, §7 and §8 is a factual agent-assembled record. It is not an approval. No
agent signed, inferred or pre-filled any decision field; the signature in §6.5 and the hash in §6.4 are
the human's.

Date prepared: 2026-11-08. Phase 8 is accepted **with conditions** (11/05/26, MN, accepted commit
`feea562`). Baseline HEAD at Phase 9 start was `940c84f`, tree clean except the untracked
`.vscode/tasks.json` that every prior phase excluded. Phase 9 was committed locally at `948a473` on
2026-11-08 and **has not been pushed**; `origin/master` remains `940c84f`.

---

## 1. Evidence

| Item | Value |
|---|---|
| Gate command | `bash scripts/build/check.sh` (approved wrapper, no arguments) |
| Gate exit code | recorded in the footer of `raw/S-gate-run-07-command-output.txt` |
| `[error]` lines | recorded in the same file (`error_lines=`) |
| Marker | `.github/.last-test-run` — `status=PASS`, `recorded_at=` recorded in the same footer |
| Freshness | 0 tracked files newer than the marker, excluding `target/` |
| Passing gate record | `raw/S-gate-run-07-command-output.txt` (**final** frozen tree, includes R6/R7/U1/U2) |
| Earlier passing runs | `raw/S-gate-run-06-command-output.txt` (before the R6/R7 repairs), `raw/S-gate-run-04-command-output.txt` (before the round-02 repairs) |
| Abandoned run | `raw/S-gate-run-05-command-output.txt` — stopped mid-run because the tree changed while it executed; marked ABANDONED in the file itself |
| Failed run preserved | `raw/S-gate-run-03-command-output.txt` (scalafmt failure) |
| Spark timeout measurement | `raw/S-spark-community-detection-focused.log` |
| Per-test timing | `modules/spark/target/test-reports/TEST-dev.scholarchain.spark.CommunityDetectionSpec.xml` |
| Work order | `work-order.md` |
| Status | `status.md` |
| Stage report | `reports/S1-runtime-agents-report.md` |
| Review round 01 | `reviews/S3-review-round-01.md` — REQUEST CHANGES |
| Review round 02 | `reviews/S3-review-round-02.md` — REQUEST CHANGES |
| Review round 03 | `reviews/S3-review-round-03.md` — APPROVE WITH CONDITIONS (R6/R7 both CLOSED) |
| Orchestrator adjudication | `reviews/orchestrator-verification-round-02.md` |
| Phase 8 provenance discrepancy | **RESOLVED** (Option A restoration) — see §8 |
| AWS requirement | Phase 8's `docs/agent-runs/phase-08/pending-aws-ingestion.md` — remains **PENDING — NOT SATISFIED** |

## 2. Final gate result

Quoted from the captured run, never from memory. The verbatim output is in
`raw/S-gate-run-07-command-output.txt`.

| Field | Value |
|---|---|
| Gate run | **07 — final frozen tree** |
| `end_utc` | `2026-11-08T23:56:11.858Z` |
| Wall time | 1,420 s |
| `git_head` | `940c84f` |
| Exit code | **0** |
| `[error]` lines | **0** |
| Marker after | `status=PASS`, `recorded_at=2026-11-08T23:56:11.843Z` |
| Freshness check | **0** tracked files newer than the marker (excluding `target/`) |
| Log size / sha256 | 50,515,614 bytes, `9d550e8e066b388afb04…` |
| `rag/Test/test` | **221 passed, 0 failed, 0 errors** |
| `sparkAnalytics` | **253 passed, 0 failed, 0 errors** |

Verbatim footer:

```
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-08T23:56:11.843Z)
EXIT_CODE=0
error_lines=0
```

Run 07 is the first gate to cover the R6/R7 evidence-integrity repairs and the U1/U2 follow-ups;
runs 03–06 all predate them.

Per-suite totals are quoted verbatim in the gate file under `[info] Passed: Total`.

**Three earlier runs were discarded rather than reported as evidence**, which is worth stating because
it is the difference between a green gate and an honest one: run 03 failed on `scalafmt`, run 05 was
abandoned because the tree changed while it was executing, and run 04 passed but describes a tree that
predates the round-02 repairs.

## 3. What is delivered

Ten runtime stages in `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/`, composed by
`CollaborationWorkflow.run(question)`:

```
question → plan → resolution → metrics / bounded graph / community / semantic
         → evidence bundle → synthesis → claim verification → final answer → audit
```

| Stage | Artifact | Purpose |
|---|---|---|
| S1 | `plan/QueryOperation`, `QueryPlan`, `RankingMetric`, `PublicationYearWindow` | Closed allow-list of 11 operations and 6 rankings; no raw Cypher or user string reaches a store |
| S2 | `plan/QueryPlannerAgent`, `plan/InjectionGuard` | Deterministic plan from natural language; 4 injection rule classes |
| S3 | `identity/ResearcherResolverAgent`, `ResolutionPolicy` | Deterministic name → stable id resolution with affiliation/coauthor disambiguation |
| S4 | `metrics/*`, `CollaborationMetricsAgent` | 14 measures behind `MetricStore`, typed `MetricRecord` |
| S5 | `graph/GraphQueryTemplate`, `BoundedGraphPort`, `PathFinderAgent` | 3 bounded templates; depth and result count are constructor bounds, not the plan's `topK` |
| S6 | `community/CommunityAnalystAgent` | Community and bridge facts, with scope caveats |
| S7 | `semantic/SemanticContextAgent` | Reuses the Phase 8 `RetrievalService`; descriptive evidence carries no numeric field |
| S8 | `evidence/*`, `EvidenceBuilderAgent` | Typed `DeclaredValue(measure, value)` evidence; omissions recorded by evidence id |
| S9 | `answer/*`, `AnswerSynthesisAgent` | Claims must name the measure they assert; `DeterministicAnswerModel` is `local-deterministic-answer-v1` |
| S10 | `verify/ClaimVerificationAgent`, `audit/*` | A claim verifies only against its declared measure; audit record persisted or the failure is surfaced |
| — | `CollaborationWorkflow`, `FinalAnswer` | Composition, abstention, verification-gated answer |

35 production sources, 6,624 LOC; 10 spec files, 3,453 lines of test code.

## 4. Defects found and repaired during this phase

These are recorded because they were real, not because the phase is otherwise clean.

| # | Defect | Found by | Repair |
|---|---|---|---|
| 1 | Planner infinite loop from a mis-escaped `split("\\s+")` regex | test | corrected the pattern |
| 2 | Name extraction never matched (capture began at the trigger word) | test | replaced with a token scan plus a `NameJoiner` set |
| 3 | `exactWeight` 0.70 < `autoResolveScore` 0.80, so **no name could ever resolve** | test | 0.90 / 0.80 |
| 4 | Evidence-id regex could not span digits (`identity-1`) | test | widened the pattern |
| 5 | `subjectOf` scanned the label while the builder writes the id in the value | test | see B2 below |
| 6 | Identifier measures (component-id, community-id) typed numeric, so validation rejected them | test | typed as identifiers |
| 7 | Path evidence did not state its hop count | test | declares `hops` |
| 8 | Ambiguity abstention not recorded in `audit.errors` | test | recorded |

Round 1 review found four blocking defects, each repaired with a regression test: a wrong number could
verify (B1), `subjectId` round-tripped to empty (B2), an audit append failure was discarded (B3), and a
descriptive claim could assert a number in its text (B4).

**Root cause of the gate blocker.** The failure was diagnosed at first as a munit timeout in
`build.sbt`. That was wrong, and `build-engineer` falsified it against the pinned `munit_2.12-1.3.6`
artifact: munit's default is 30 s, `munitTimeout` is a virtual suite method, and there is no
build-level mechanism. The real cause was **host contention**: two orphaned JVMs from a since-deleted
debug probe had been spinning in an infinite loop for **19 hours**, consuming two CPU cores. Killing
them dropped host load from 2.06 to 0.00. The test was then measured at **242.53 s** against a 300 s
budget — correct, but with only 19 % headroom — so a measured, test-local increase to 900 s was applied
by `spark-engineer`.

## 5. Open defects and residuals — disclosed, not hidden

R6, R7 and U1 were repaired in round 03 and are closed. R5, R10, R4 and R11 were repaired in earlier
rounds. The remaining rows are **not** repaired; they are disclosed so the decision is informed. Full
detail in `reviews/orchestrator-verification-round-02.md` and `reviews/S3-review-round-03.md`.

| ID | Sev | Item |
|---|---|---|
| R11 | major | `CollaborationMetricsAgent.perResearcher` applied **only the year window**, so `plan.topic`/`venue`/`institution` were ignored and a filtered question returned metrics over the whole population. **REPAIRED**: `perResearcher` now builds the same filter as `ranking(...)`; regression test `a per-researcher read honours the plan's topic filter, not the whole population` was verified to fail pre-fix. |
| R5 | major | Bridge metric records ignored the plan's filters — repaired to omit excluded researchers explicitly rather than include unfiltered rows. |
| R6 | — | **CLOSED.** Whole-line truncation with a dropped-count notice; output provably ≤ `MaxPromptChars`. Reviewer verified the binary-search predicate is monotone (prefix grows ≥ 1 char/step, notice shrinks ≤ 1 char/step). |
| R7 | — | **CLOSED.** `AnswerModel.draft(AnswerRequest(prompt, bundle))`; the double reads `request.bundle`, and `parseBundle`/`parseLine`/`ItemPattern` were deleted. |
| U1 | minor | A Path/Community/Catalogue item declaring no numeric value is now **skipped** with a recorded uncertainty, instead of aborting the whole draft. Repaired with a test. |
| U2 | minor | The rendered prompt format has no production consumer since `parseBundle` was deleted; a render-format contract test was added to preserve that coverage. Disclosed, not eliminated. |
| R8 | minor | `QueryPlan.question`'s documented contract ("no stage parses it again into work") contradicts its actual use for resolver disambiguation. |
| R9 | minor | `rankedTotal` is measured but not written into the audit record. |
| R3 | minor | B4's digit rule is duplicated in `AnswerSynthesisAgent` and `ClaimVerificationAgent` rather than shared. |
| — | minor | `InjectionGuard` covers a handful of phrasings; the structural guarantee is not demonstrated end to end. `FilterValuePolicy.Forbidden` omits quote characters. `collaborationMetricSet(ranking)` ignores its argument. `ScopeCaveat` has no consumer. Abstention text and hash formatting are untethered. |

**Defects found in the repair work itself**, recorded because they would otherwise have been presented
as closed:

- One of the R10 "regression" tests did not discriminate. The test placing a descriptive claim's digit
  in `value` was labelled the discriminating half, but the pre-fix verifier already read `value`, so it
  passed before the repair too. Only the `text`-only test discriminates. The comment was corrected and
  now says so explicitly, rather than claiming coverage that does not exist.
- **R11 was found by the orchestrator, not by the reviewer.** Review round 02 flagged the bridge path
  (R5) but not that the primary metric path ignored the same filters.

Two review findings were **refuted** by the orchestrator against the code and must not be counted as
defects: N1 (the `weighted-degree`/`degree` names are distinct measures and `declared()` is an exact
match, so there is no bypass — only inconsistent naming), and N2 (the `declared=` field is appended
before `| works=`, so the parser cannot truncate it). A third claim, that the resolver sorts tokens so
multi-word context never phrase-matches, is also **false**: `shared()` does phrase containment.

## 6. Human decision — COMPLETE BY HAND

### 6.1 Decision

- [ ] APPROVE
- [x] APPROVE WITH CONDITIONS
- [ ] REQUEST CHANGES
- [ ] REJECT

### 6.2 Conditions (if any)

```
1. R8, R9, R3 and U2 remain open; close them or carry them forward with a named owner before Phase 12 Terraform plan review.
2. >=10,000-vector live ingestion stays PENDING - NOT SATISFIED and is not waived by this approval.
3. The Phase 6 Parquet -> row-level gap must be resolved (NDJSON sibling
   export or an approved parquet-hadoop pin) before live ingestion.
4. Real Neptune and S3 Vectors runtimes and a non-disabled embedding model must exist and be reviewed before any live retrieval is reported.
5. The S3 bucket-model conflict and DERIVED_FROM resolution must be decided before Terraform is authored.
6. Review was same-family only; no cross-model validation is claimed.

```

### 6.3 Rationale

```
Gate run 07 passes on the frozen tree (exit 0, 0 error lines, rag 221,
sparkAnalytics 253, marker 2026-11-08T23:56:11Z, 0 stale files). All four round-01 blocking findings and both round-03 evidence-integrity majors are closed with regression tests that fail pre-fix. Approval is subject to the conditions above, which concern live-AWS evidence local fakes cannot supply.

```

### 6.4 Commit acceptance

- Accepted commit hash: 948a4732790af6b6836fe8c65fef1d44906cf7d0

### 6.5 Signature

Initials: MN Date:11/08/26

---

## 7. What this gate does NOT claim

- Live AWS ingestion of ≥ 10,000 vectors is **PENDING — NOT SATISFIED**. It is not accepted and not
  waived. Every metric and answer in Phase 9 was produced against local fakes and in-memory stores.
- No Bedrock model was invoked. The only answer model exercised is `local-deterministic-answer-v1`.
  `BedrockAnswerModel` is declared and disabled.
- No runtime or performance claim about a live cluster is made. The 242.53 s figure is this host.
- Review was performed in a separate session and context but with the **same `deepseek-flash` model
  family** as the implementation. This is **not** cross-model validation, and shared blind spots are
  possible.
- Nothing has been **pushed**. Phase 9 is committed locally at `948a473`; `origin/master` remains
  `940c84f`. No AWS resource was provisioned or modified. No destructive operation was performed.
- **The reviewer's Round 2 verdict remains REQUEST CHANGES.** That verdict is not overturned by this
  gate passing; the open items in §5 are what remains of it, and three of the reviewer's findings were
  refuted on evidence rather than fixed. This is recorded so the human can weigh it.

## 8. Phase 8 provenance-file discrepancy — RESOLVED

**Status: RESOLVED (Option A, restoration) — not by an agent.** `docs/agent-runs/phase-08/human-gate.md`
is **byte-identical to its committed content**: `git diff` is empty, 210 lines, and the provenance note
is present. The three previously deleted lines were restored outside this session at
`2026-11-08 20:39:08 -0600`.

The original discrepancy, recorded for the audit trail:

`git status` showed `docs/agent-runs/phase-08/human-gate.md` as modified — **3 lines deleted** from
§6.4, which is the provenance note explaining how that gate's accepted commit hash was recorded.

- This project did **not** make that change. Its file mtime was `2026-11-05 23:38:45`, about 45 minutes
  after commit `940c84f` and two days before Phase 9 began.
- `HEAD` continued to contain the deleted note while only the working tree was altered.
- Phase 8 is an **accepted** phase, so no Phase 9 agent might repair or revert it without an authorized
  amendment. It was therefore left untouched and reported instead of silently fixed.

**Resolution.** The note was restored by `git checkout -- docs/agent-runs/phase-08/human-gate.md`
(Option A), bringing the file back to its ratified content. Verified after the fact: `git diff` against
`HEAD` is empty, the file is 210 lines, and the provenance note is present. No amendment record was
needed because no content change remains to document.

---

## 9. Post-signature steps (agent record)

Recorded after the signature in §6, for the commit workflow. Sequence matters, and the Phase 8 history
shows why: its accepted hash needed a **follow-up commit** (`940c84f`) purely to record it.

| # | Step | State |
|---|---|---|
| 1 | Human completes §6.1–§6.3, §6.5 | **DONE** 11/08/26, initials MN |
| 2 | Confirm the marker still describes the tree | **DONE** — `marker=2026-11-08T23:56:11.843Z`, 0 stale files |
| 3 | Commit the signed gate together with the Phase 9 sources | **DONE** — authorized by the human architect on 2026-11-08 and executed as `948a4732790af6b6836fe8c65fef1d44906cf7d0` with the scope they specified (Phase 9 sources, the measured Spark timeout adjustment, Phase 9 documentation; `.vscode/tasks.json` and `phase-12-prep/` excluded) |
| 4 | Fill §6.4 with the resulting commit hash, then commit that record | **DONE** — entered by the human architect on 11/09/26 as `948a4732790af6b6836fe8c65fef1d44906cf7d0`, and recorded in this commit. No agent wrote the hash |
| 5 | Resolve the §8 provenance decision (Option A restore or Option B amendment) | **DONE** — resolved by Option A restoration; file now byte-identical to `HEAD` (`940c84f`) |

Step 3 required explicit authorization and was performed only after it was granted on 2026-11-08. Step 4
was completed by the human alone: §6.4 is a human-only decision field, and no agent wrote, guessed or
pre-filled it.

**Why §6.4 could not cite the commit from inside it.** A file cannot contain the hash of the commit that
contains it, so §6.4 stayed blank in `948a473` and was filled afterwards. Phase 8 hit the identical
constraint and resolved it the same way, with a follow-up commit (`940c84f`) that recorded the hash.

**Evidence integrity note for step 3.** Gate 07 remains valid for the current tree. If any source file
under `build.sbt`, `project/`, `modules/`, `tests/`, `datasets/`, `infra/`, `experiments/` or `src/`
changes between now and the commit, run `bash scripts/build/check.sh` once more and cite the new run
rather than committing against a stale marker.
