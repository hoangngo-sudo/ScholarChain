# Phase 6 human gate

> An agent must not author the decision below.
> The human architect fills the decision section by hand after reviewing the
> complete Phase 6 evidence. Until then, Phase 6 is NOT complete.
>
> Per `work-order.md` §"Remaining human action": *"No gate field may be
> pre-filled or signed by an agent. After S14, the human architect reviews
> `reports/`, `raw/` and `review-findings.md`, and authors
> `docs/agent-runs/phase-06/human-gate.md` — or returns the phase for repair."*

## Decision (human fills by hand)

- Human of record: Minh Ngo
- Date / time: 11/4/26
- Reviews I read (rounds, paths):
  round 1 reviews/S14-review-round-01.md (REQUEST CHANGES, 2 blocking);
  round 2 reviews/S14-review-round-02.md (APPROVE WITH CONDITIONS, 2 new major);
  round 3 reviews/S14-review-round-03.md (CONFIRMED WITH CONDITIONS, 5/5 upheld);
  repairs reports/S14-spark-engineer-repairs.md and -repairs-2.md;
  gate raw/S14-gate-run-05-markers.md; summary reports/S14-acceptance-readiness.md
- Review findings I ACCEPT / REJECT / DEFER: ACCEPT all
  - ACCEPT, repaired and verified: B-1, B-2, MJ-1, MJ-2, MJ-3, MJ-4, MJ-R1, MJ-R2, N-1
  - ACCEPT, repaired: N-2, N-3, N-5 (documentation/comment corrections)
  - ACCEPT, closed by regeneration: N-6
  - ACCEPT as recorded deviation: N-7 (ownership of the schema fix)
  - DEFER: MJ-5 (path layer not driven by the run — disclosed, not repaired)
  - DEFER: N-4 (canonical-schema test is one-sided; fixture forces the two
    sourceRecordId values equal, so the test cannot distinguish them) 
- Open obligations I accept as carried out of Phase 6:
  E7 (S3/S4 expose no release(); needs two layers these orders do not own);
  M3 per-work-self-join-disclosure (OPEN — the cap bounds the quadratic, it does
  not remove it); M3 bounded-evidence-top-k (APPLIED, NOT EXERCISED);
  M3 giant-team-cap (APPLIED, NOT EXERCISED); n3 work-record semantics (OPEN,
  RR4); and the unasserted equality of work.sourceRecordId against
  provenance.sourceRecordId, the provenance copy being dropped from the export.
- Stale artifacts I accept as disclosed rather than regenerated:
  s12-local-005 (schema collision + false M3 statuses) and s12-local-006 (empty
  profile table), both preserved with superseding notes; s14-gate-run-01..03
  retained as history; s14-gate-run-04 abandoned mid-flight and marked so.
- Recorded deviations I accept:
  1. The CanonicalSchemas.Work repair was made in modules/spark (spark-engineer's
     artifact) by the orchestrator, not by domain-engineer as the blocker file
     routed it; the routing named the wrong owner.
  2. Three S12 runs were produced (005 -> 006 -> 007) because each exposed a
     different defect; all three are retained.
  3. s14-gate-run-04 was abandoned because a source change landed during it.
  4. No reviewer diversity was available; all four rounds ran on deepseek-flash.
- Residual risks I accept:
  1. Same-model-family review — not cross-model validation; shared blind spots
     are expected. Four rounds each found defects in work reported closed.
  2. The giant-team cap and the evidence bound never fired at their production
     settings (50 authors / k=8) on this corpus. Both are exercised end to end
     at cap 2 and k=1, but behaviour at production settings is untested.
  3. CLOSED for the evidence bound measures truncation occurring, not collection
     being bounded.
  4. The exported work.sourceRecordId is the top-level value; the provenance copy
     is dropped and no check asserts the two agree.
  5. EMR was not exercised (deferred as H2); all evidence is local/standalone.
  6. Phase 4/5 inputs are consumed as-is; no Phase 4/5 record was re-run.
- **Decision (RATIFIED / RETURNED FOR REPAIR):** RATIFIED
- Commit hash accepted: 137fd115da208d2b07291f116875c6260197f0a9
- Conditions attached to ratification (if any):
- Signature / initials: MN

### Reviewer confirmation (human completes or waives)

Round 2 returned **APPROVE WITH CONDITIONS**. Round 3, a narrow confirmation round,
returned **CONFIRMED WITH CONDITIONS** and upheld all five claims, finding no defect
introduced by the repairs. Round 3 also found one substantive **pre-existing** defect
(an exported table written empty) which has since been repaired.

- Round-3 confirmation obtained: **yes** (`reviews/S14-review-round-03.md`)
- Reviewer diversity: **none available.** All rounds used the same `deepseek-flash`
  family in separate sessions. This is not cross-model validation.
- If you consider the remaining conditions unmet, reason you accept proceeding: Round 3 upheld all five claims and found no defect introduced by the repairs. It also found N-1, repaired and covered by gate-05.

---

## Agent-assembled factual record (not approval)

### Scope and baseline

- Phase: Phase 6 — temporal coauthorship graph and Graph-RAG query workflow.
- Work order: `docs/agent-runs/phase-06/work-order.md` (signed 2026-11-01).
- Baseline at assembly: HEAD `971be0e` ("phase-06 evidence: record human gate
  commit hash"). **Nothing in Phase 6 is committed.**
- Orders delivered this session: S7 (repair), S8, S9, S10, S11, S12, S13, S14.

### Review record

| Round | Path | Verdict |
|---|---|---|
| S14 round 1 | `reviews/S14-review-round-01.md` | **REQUEST CHANGES** — 2 blocking, 5 major, 10 minor |
| S14 round 2 | `reviews/S14-review-round-02.md` | **APPROVE WITH CONDITIONS** — 0 blocking, 2 new major, 5 minor |
| S14 round 3 | `reviews/S14-review-round-03.md` | **CONFIRMED WITH CONDITIONS** — 5/5 claims upheld, 1 new pre-existing major |
| S14 round 2, repair request | `reviews/S14-review-round-02-request.md` | the two questions put to the reviewer |

Earlier Phase 6 rounds (S2 scope) are in `review-findings.md` and
`review-findings-round-2.md` … `-round-6c.md`. The `reviews/` directory was
introduced for S14; both conventions exist and neither supersedes the other.

**Round-3 confirmation was obtained** and upheld all five claims. It also found the
severe pre-existing defect described as N-1 below, which no other round caught.
Across four rounds every review found something the implementer had reported closed,
so the residual risk is real rather than formal.

### Findings and their state

Round 1's blocking findings shared one shape: a rule implemented as a helper,
tested as a helper, and reported closed while `src/main` never called it.

| Finding | Substance | State |
|---|---|---|
| **B-1** | Giant-team cap had no production caller; the pair self-join had no author cap at all. S12 reported it `CLOSED`. | Fixed: `left_anti` join before the self-join. |
| **B-2** | Bounded top-k had no production caller; live code did `sort_array(collect_set(...))` then `slice(...)`. S12 reported it `CLOSED`. | Fixed: `topK` before collection; dead `ExportConfig` fields deleted. |
| **MJ-1** | `export-neptune-and-s3-agree-on-row-counts` compared two projections of one vector — could not fail. | Replaced with a filesystem check. |
| **MJ-2** | Three checks labelled independent were not; `temporal-delta-arithmetic` was a true tautology. | `CheckClasses` added to all five invariant objects, guarded by `classesAreComplete`. |
| **MJ-3** | `RunEvidence` hard-coded check counts, reporting `0` for layers that run 32/29/32. | Now reads `CheckNames.size`; throws if a layer declares zero. |
| **MJ-4** | RR2 not satisfied; S13's RR table covered six of nine rules. | S12 cites the DBLP artefact + checksum; all nine stated. |
| **MJ-5** | "All eleven report sections" verified by heading only; `paths` not driven. | Disclosed, not repaired. |
| **MJ-R1** | Round 1's cap fix left `duplicateFactGroups` on the uncapped table, so identities 1 and 2 mixed populations — would have **thrown `requireReconciled` in a production run**. | Fixed; test mutation-verified (`2 != 3` when reverted). |
| **MJ-R2** | The M3 status predicates were `longest <= k` and `cap >= 2` — true by construction. The comment beside them described the correct behaviour; the code did not. | Three-valued status derived from firing counters. |
| **N-1** (round 3) | `semantic-researcher-profile` was exported with **0 rows**: the frame carries `resolved-only`/`including-provisional` but was written under the label `all`, so the scope filter matched nothing and all 40 rows were discarded. Present since S11; every existing check was structurally unable to see it. | Fixed: written unscoped; the exporter now refuses any scope-filtered table that would be written empty, and S13 asserts no exported table is empty. |

### Gate evidence

| Run | Exit | sparkAnalytics | Notes |
|---|---|---|---|
| `s14-gate-run-01` | 1 | — | Failed in 10 s on `scalafmtCheck`. Retained as evidence. |
| `s14-gate-run-02` | 0 | 247 | Valid for the round-1 repair tree. Retained; round 2 then found MJ-R1/MJ-R2 in it. |
| `s14-gate-run-03` | 0 | 248 | Valid for the round-2 repair tree. Retained; round 3 then found N-1 in it. |
| `s14-gate-run-04` | — | — | **ABANDONED** before completion: a source change landed while it was in flight, so the tree it compiled is not a tree under review. Marked `ABANDONED.md`; do not cite. |
| **`s14-gate-run-05`** | **0** | **253** | **Authoritative.** Covers the N-1 repair, `s12-local-007` and the S13 re-pin. |

`s14-gate-run-05`: `2026-11-05T04:48:41Z` → `2026-11-05T05:20:50Z`, 0 `[error]`
lines, wrapper `PASS (sbt exit 0)`, both markers re-stamped by the approved
wrapper, **0 sources newer than marker**. Console SHA-256
`b56740f6e0e610928b43d39f832d6da5cd0006e81df2fd8acd4b483df098b10b`.
Marker record: `raw/S14-gate-run-05-markers.md`.

```
sparkAnalytics 253 | hadoop 350 | storage 332 | core 88 | tests 87
entityResolution 10 | core contract 6 | entityResolution contract 52
```

`sparkAnalytics` moved 238 (at `s13-gate-run-01`) → 247 → 248 → 253, and `tests`
83 → 87, across the S14 repairs. Each new test pins a specific repair; the MJ-R1
test is the only one in this phase verified by mutation *before* being claimed.

### Reports added or corrected this session

New: `reports/S7-spark-engineer-v2.md`, `S8`, `S9`, `S10`, `S11`,
`S12-spark-local-run.md`, `S13-test-engineer.md`, `S14-spark-engineer-repairs.md`,
`S14-spark-engineer-repairs-2.md`.

Corrected with superseding notes that say the earlier version was wrong (not
silently overwritten): `S9` §6, `S10` §4, `S11` §1/§2/§3, `S12` §5.

### Open obligations carried out of Phase 6

| Obligation | State | Why it is not closed |
|---|---|---|
| **E7** — S3/S4 expose no `release()` | Open | Needs `metrics` and `components` carriers; not owned by these orders. |
| **M3 `per-work-self-join-disclosure`** | **Open** | The cap bounds the per-work quadratic; it does not remove it. |
| **M3 `bounded-evidence-top-k`** | `APPLIED, NOT EXERCISED` | Mechanism wired and tested at `k=1`; no pair in the S12 corpus exceeded the limit. |
| **M3 `giant-team-cap`** | `APPLIED, NOT EXERCISED` | Mechanism wired and tested at cap 2; no work in the S12 corpus reached 50 authors. |
| **n3** — work-record semantics | Open | Work nodes remain per source record (RR4). |
| **`CanonicalSchemas.Work` duplicate column** | **REPAIRED** | `sourceRecordId` projected twice → Spark `COLUMN_ALREADY_EXISTS`. Fixed at the schema; the provenance copy is dropped and the work's own top-level identifier kept. Uniqueness now asserted across every canonical schema. `absent` went `1 → 0`; the `works` node table is exported. |

### Known stale artifacts, disclosed rather than regenerated

Three runs exist and the **third is authoritative**:

| Run | State |
|---|---|
| `s12-local-005` | **Superseded.** Generated before the work-schema repair: 17 tables, `works` absent, and M3 statuses reading `CLOSED` under a derivation later found to be a non-measurement. `SUPERSEDED-M3-STATUS.md` beside it. |
| `s12-local-006` | **Superseded.** Generated after the schema repair (18 tables, `works` present) but before the N-1 repair: its `semantic-researcher-profile` table was written with **0 rows** while the run reported 40 profiles. |
| **`s12-local-007`** | **Run of record.** `RUN STATUS=OK`, 18 tables, **0 absent**, **674 rows**, 72 Parquet files, four manifests each with 18 rows all `not-loaded`. |

Both superseded runs are **preserved unmodified**, because each is evidence for a
defect that would otherwise be invisible: 005 proves the schema collision and the
false M3 derivation, 006 proves the empty-table defect. Overwriting them would
destroy the record that the reviews found real problems.

A deviation worth naming: `s12-local-007` drops the **provenance** copy of
`sourceRecordId` and keeps the work's own top-level identifier, which is the field
`WorkRecord` documents. The two are decoded from different JSON fields and are not
guaranteed equal, so if real Phase 4 data ever has them disagree, the exported
column carries the top-level value. Nothing asserts they agree — stated as a
limitation rather than a guarantee.

### Disclosures the human should weigh

- **Same model family.** Every role binds `deepseek-flash`. Reviews ran in
  separate sessions and contexts but on the same family. This is **not**
  cross-model validation, and shared blind spots are expected.
- **Three rounds, three findings in work reported closed.** The pattern is not
  the individual defects; it is that the *report about a repair* has been less
  reliable than the repair. Mutation testing is the only counter-measure that
  has demonstrably worked.
- **No AWS resource was created, changed or destroyed.** No `terraform apply` or
  `destroy` was run. All work is local.

### Post-commit record (orchestrator, 2026-11-04)

This section is agent-assembled and is **not** part of the decision.

- Gate signed **RATIFIED** by Minh Ngo on 11/4/26, initials MN, accepting commit
  `137fd115da208d2b07291f116875c6260197f0a9`.
- The accepted commit `137fd11` carries the Phase 6 deliverable: 198 files,
  47,389 insertions, 2 deletions — S7–S14 plus the S0 forked-test JVM policy.
- The two raw C3 gate logs cited by `reports/C3-spark-engineer.md` were committed
  separately at `cf3b7b1` (543,174 lines; ~5.7 MB packed).
- **This gate file was committed at `a530dcf`.** A file cannot contain the hash
  of the commit that introduces it, so that hash is recorded here, one commit
  later, exactly as Phase 1 recorded its ratification commit.
- Branch `master`, ahead of `origin/master` and **not pushed**. Nothing has been
  provisioned or deployed.
- Working tree at the close of this record: one untracked file,
  `.vscode/tasks.json`, which holds agent-session task definitions and
  machine-specific absolute paths. Deliberately left out of every commit.
- The deviations in the decision section remain accurate as recorded: nothing in
  Phase 6 was committed *at the time of the decision*; the commits above follow it.
- A stale bullet reading "Nothing committed. The tree is dirty by design" was left
  at the end of this file by the edit that inserted this record. It was true when
  the decision was taken and false one commit later, so it has been removed rather
  than left to contradict the lines above it.
