# Phase 6 acceptance readiness

Prepared for the human architect's decision. **This is not a gate and does not
approve anything.** The decision fields in `docs/agent-runs/phase-06/human-gate.md`
are blank and must be filled by the human.

- Date: 2026-11-05
- Baseline HEAD: `971be0e` — **nothing committed**
- Authoritative gate: **`s14-gate-run-05` — PASS, exit 0, 0 errors**
  (`raw/S14-gate-run-05-markers.md`; 0 sources newer than the marker)
- Run of record: `target/phase-06-spark/s12-local-007`

### Gate totals

```
sparkAnalytics 253 | hadoop 350 | storage 332 | core 88 | tests 87
entityResolution 10 | core contract 6 | entityResolution contract 52
```

`sparkAnalytics` 238 → 247 → 248 → **253** and `tests` 83 → **87** across the S14
repairs. Every new test pins a specific repair.

---

## 1. Exact source-tree state

The working tree is **dirty by design**. Not committed, per instruction.

Source files changed in this session (Phases 6 deliverable, S7–S14):

```
modules/spark/src/main/scala/dev/scholarchain/spark/
  graph/CoauthorshipGraph.scala          counters: cap fields + accounting identity
  graph/CoauthorshipGraphBuilder.scala   §2a giant-team cap, §4a bounded evidence
  graph/CanonicalSchemas.scala           Work sourceRecordId de-duplicated
  export/BoundedEvidence.scala           keyColumns; call sites named
  export/ExportInvariants.scala          disk check replaces self-comparison; classes
  export/GraphExporter.scala             works exported; writeUnscoped; empty-table guard
  cli/RunEvidence.scala                  check counts from CheckNames.size; 3-valued M3
  cli/RunEvidenceRenderer.scala          (unchanged this round)
  core/KCoreInvariants.scala             CheckClasses
  temporal/TemporalInvariants.scala      CheckClasses; 2 corrected labels
  semantic/SemanticInvariants.scala      CheckClasses
  bridge/BridgeInvariants.scala          CheckClasses
tests/src/test/scala/dev/scholarchain/tests/phase06/ExportArtifactSpec.scala
```

Spark test files changed: `CoauthorshipGraphBuilderSpec`, `ExportSpec`,
`TemporalSpec`, `CanonicalTablesBuilderSpec`, `KCoreSpec`, `SemanticSpec`,
`BridgeDetectionSpec`.

Two `target/` directories hold superseded run evidence and are summarised in §6.

## 2. Verification for each instruction
| # | Instruction | Outcome |
|---|---|---|
| 1 | Verify and repair the `CanonicalSchemas.Work` duplicate | **Confirmed and repaired.** `sourceRecordId` was declared twice — own field plus the shared provenance block — and Spark rejected the write with `COLUMN_ALREADY_EXISTS`. Repaired by dropping the **provenance** copy and keeping the work's own top-level identifier, which is the field `WorkRecord` documents. Uniqueness is now asserted across **every** canonical schema, not just `Work`. |
| 2 | Regenerate S12 against the corrected code | **Done — three times, for three different reasons.** `s12-local-006` (after the schema repair) exposed a further defect, so the run of record is `s12-local-007`. `s12-local-005` and `-006` are preserved. |
| 3 | Update S13 references and verify the works export | **Done.** S13 re-pinned to `s12-local-007`, 19 tests, 0 ignored, including: works table written, no table declared absent, no table written empty, manifest file count matches disk. `works-all` = 85 rows / 4 files. |
| 4 | Exercise the cap and bounded top-k | **Exercised, with a stated limitation.** See §4. |
| 5 | Final gate only after source changes are complete | **Done.** `s14-gate-run-04` was **abandoned mid-flight** because a source change landed during it; it is marked and must not be cited. `s14-gate-run-05` is authoritative. |
| 6 | Round-3 confirmation | **Obtained** — `reviews/S14-review-round-03.md`, **CONFIRMED WITH CONDITIONS**, 5/5 claims upheld. Reviewer diversity **was not available**: every round used `deepseek-flash` in a separate session. This is not cross-model validation. |
| 7 | This report | — |

## 3. What the reviews found

Four rounds, each of which found something the implementer had reported closed.

| Round | Verdict | Found |
|---|---|---|
| 1 | REQUEST CHANGES | B-1, B-2: `BoundedEvidence` helpers had **zero production callers**; S12 reported both M3 obligations `CLOSED`. Plus MJ-1 (a self-comparing export check), MJ-2 (mislabelled check classes, one true tautology), MJ-3 (hard-coded check counts reporting `0` for layers running 32/29/32), MJ-4 (RR2 uncited). |
| 2 | APPROVE WITH CONDITIONS | MJ-R1: round 1's cap fix left `duplicateFactGroups` on the uncapped table, so identities mixed populations and would have **thrown in a production run**. MJ-R2: the replacement M3 predicates were true by construction, and the comment beside them described code that did not exist. |
| 3 | CONFIRMED WITH CONDITIONS | N-1: `semantic-researcher-profile` exported with **0 rows** — 40 rows silently discarded since S11, invisible to every existing check. |

The pattern is not the individual defects. It is that **the report about a repair
has been less reliable than the repair**. The only counter-measure that has
demonstrably worked is mutation-testing a new test before claiming it guards
anything; that was applied to MJ-R1 and to the N-1 guard.

## 4. Cap and bounded top-k: exercised, and what is not proven

Both mechanisms are enforced where the data is produced, not at the export:

- **giant-team cap** — `CoauthorshipGraphBuilder` §2a excludes works above
  `giantTeamAuthorCap` (default 50) with a `left_anti` join **before** the pair
  self-join, and counts the excluded works and the observations they would have
  contributed. The counters identity `capped pool + excluded = uncapped pool`
  makes the omission itself checked.
- **bounded top-k** — §4a ranks each pair's `(workId, snapshotId)` facts with
  `BoundedEvidence.topK` **before** any array is materialised, and carries the
  true total from `groupTotals`.

**Exercised end to end through the real build path** (`CoauthorshipGraphBuilderSpec`):
cap fires at cap 2 and does not fire at cap 1000; evidence limit at `k = 1` with
`evidenceTruncated` observed firing; and the MJ-R1 test, verified by mutation.

**Acceptance limitation, stated plainly.** Neither mechanism fires at its
production setting on this corpus: no work reaches 50 authors and no pair shares
more than 8 works. So the S12 run reports both as **`APPLIED, NOT EXERCISED`**,
not `CLOSED`. What is untested is their behaviour on a corpus large enough to
trigger them at 50 authors / 8 shared works — not the code path.

**A further honesty point the round-3 reviewer raised and I accept.**
`truncatedPairs` is computed from the `groupTotals` total, not from `topK`
itself. So `CLOSED` would mean "truncation occurred", not "collection was
bounded". If `topK` were reverted to collect-then-`slice`, a truncating corpus
would still report `CLOSED`. The status is a firing measurement, not a
structural proof, and is not quoted as one.

## 5. Open obligations carried out of Phase 6

| Obligation | State | Consequence |
|---|---|---|
| **E7** — S3/S4 expose no `release()` | **Open** | `ResearcherMetrics` and `ConnectedComponents` carriers hold cached frames with no public release. Needs two layers these orders do not own. |
| **M3 `per-work-self-join-disclosure`** | **Open** | The cap bounds the per-work quadratic; it does not remove it. Stated in the report and in the run report. |
| **M3 `bounded-evidence-top-k`** | `APPLIED, NOT EXERCISED` | See §4. |
| **M3 `giant-team-cap`** | `APPLIED, NOT EXERCISED` | See §4. |
| **n3** — work-record semantics | **Open** | Work nodes remain per source record (RR4). |
| ~~`CanonicalSchemas.Work` duplicate column~~ | **Closed** | Repaired; uniqueness asserted across all schemas. |
| **`work.sourceRecordId` vs `provenance.sourceRecordId`** | **Not asserted** | The export keeps the top-level value and drops the provenance copy. They are decoded from different JSON fields and nothing checks they agree. If real data ever has them disagree, the exported column carries the top-level value. Flagged by round 3. |

## 6. Evidence index

**Reviews** — `reviews/S14-review-round-01.md`, `-round-02.md`,
`-round-02-request.md`, `-round-03.md`. Earlier S2-scope rounds are
`review-findings.md` … `-round-6c.md` at the phase root.

**Repair reports** — `reports/S14-spark-engineer-repairs.md`,
`reports/S14-spark-engineer-repairs-2.md`.

**Gates** — `raw/S14-gate-run-03-markers.md` (round-2 tree),
`raw/S14-gate-run-05-markers.md` (**authoritative**).
`s14-gate-run-01` failed on formatting; `-02` and `-03` are superseded;
`-04` is abandoned and marked.

**Runs** —

| Run | State |
|---|---|
| `s12-local-005` | Superseded: 17 tables, `works` absent, M3 statuses false. Kept as evidence of the schema collision. |
| `s12-local-006` | Superseded: 18 tables, `works` present, profile table empty. Kept as evidence of N-1. |
| **`s12-local-007`** | **Run of record:** `RUN STATUS=OK`, 18 tables, 0 absent, 674 rows, 72 Parquet files, four manifests × 18 rows, all `not-loaded`. |

## 7. Deviations recorded

1. **Ownership.** The `CanonicalSchemas.Work` repair is in `modules/spark/**`,
   which is `spark-engineer`'s artifact, while the blocker file originally routed
   it to `domain-engineer`. The change was made by the orchestrator under the
   human's explicit instruction. The routing in the blocker file named the wrong
   owner; `domain-engineer` owns `modules/core` only.
2. **Run-of-record churn.** Three runs were produced because each exposed a
   different defect. All three are retained.
3. **`s14-gate-run-04` abandoned.** A source change landed while it was in
   flight, which invalidates a gate. Recorded rather than deleted.
4. **Reviewer diversity unavailable.** All rounds on one model family.

## 8. What remains outside this phase's authority

- **The human gate is unsigned.** Phase 6 is not approved.
- **Nothing is committed.** Any commit needs explicit authorization.
- **No AWS resource was created, changed or destroyed.** No `terraform apply`,
  `plan` against live state, or `destroy` was run. All work is local.
- **EMR was not exercised** (deferred as H2).

## 9. What the human is being asked to decide

Three things, and they are separable:

1. **Accept Phase 6 as it stands**, with the open obligations in §5 carried
   forward and the §4 limitation accepted.
2. **Require the §4 limitation be closed** by building a corpus that triggers the
   cap and the bound at their production settings — a real test, more work than
   the current evidence.
3. **Return the phase for repair** on any of §5.

Whichever is chosen, the decision fields in `human-gate.md` are the human's to
write, and no agent may pre-fill them.
