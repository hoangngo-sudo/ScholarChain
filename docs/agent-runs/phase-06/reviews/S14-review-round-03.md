# S14 review round 3 — confirmation

**Verdict: CONFIRMED WITH CONDITIONS.**

All five claims upheld; **no defect introduced by the repairs themselves**. The
reviewer independently re-derived the mutation evidence rather than accepting it
on the report's word, and found one substantive **pre-existing** defect that no
earlier round caught.

- Reviewer: `code-reviewer` (read-only; no edit, execute or delegate)
- Model: `deepseek-flash` — same family, **not** cross-model validation

## Claims, all upheld

| # | Claim | Basis |
|---|---|---|
| 1 | MJ-R1 cap population split repaired | `duplicateFactGroups` groups from `cappedFacts`; the test is non-vacuous — reviewer read the mutation log itself (`2 != 3`) and confirmed the fixture has 3 facts on `P2` so the cap fires |
| 2 | MJ-R2 M3 status measured | Reads `truncatedPairs` and `giantTeamWorksExcluded`; `m3Verdict` handles the third value; comment and code now agree |
| 3 | `CanonicalSchemas.Work` collision gone | `sourceRecordId` once; row width 19 = schema width 19; **only `Work` had the latent collision** among all six `provenanceFields` users |
| 4 | `s12-local-006` valid run of record | 18 manifest rows all `not-loaded`, `works-all` = 85 rows / 4 files, 634 rows, 69 files, `RUN STATUS=OK` |
| 5 | S13 re-pinned correctly | 18 tests, **0 ignored** — the `assumeRun` skip did not silently swallow them |

## New defect found — N-1 (major, pre-existing)

**`semantic-researcher-profile` was exported with 0 rows.** The exporter writes the
profile frame under scope `"all"`, then filters it by `identityScope === scope`; the
frame's own values are `resolved-only` and `including-provisional`, so the filter
matched nothing and **all 40 rows were silently written away**. Present in
`s12-local-005` too.

Nothing caught it. `ExportInvariants` allows a manifest row count of 0, and S13 had
no empty-table assertion. The "18 tables, 0 absent" claim was true and compatible
with an empty table.

This is the phase's recurring failure mode in a new place: a defect that every
existing check was structurally unable to see.

## Conditions

- N-1 fixed and the run of record regenerated — **done**, `s12-local-007`.
- Gate must cover the repaired tree — `s14-gate-run-05`.
- `human-gate.md` updated; it named the schema blocker as still open and cited the
  wrong S13 pin and gate — **done**.

## Other findings dispositioned

| # | Finding | Disposition |
|---|---|---|
| N-2 | `human-gate.md` stale in three places | **Fixed** — the document the human signs was false |
| N-3 | `GraphExporter` cited a `CanonicalSchemasSpec` that does not exist | **Fixed** — comment now names `CanonicalTablesBuilderSpec`. Phantom evidence reference, the same failure mode as earlier rounds |
| N-4 | `count <= 1` schema test is one-sided; fixture forces the two values equal | **Accepted** — the fixture cannot distinguish top-level from provenance copy. Disclosed. |
| N-5 | `workAuthorPairObservations` scaladoc still said "uncapped" | **Fixed** |
| N-6 | `s12-local-006` had no `exit-code.txt`/`run.log` | **Closed by regeneration** — `s12-local-007` is produced by the same CLI run whose exit code is recorded, and gate-05 covers the tree |
| N-7 | The `CanonicalSchemas.Work` change is unattributed | **Disclosed** — recorded in `reports/S14-acceptance-readiness.md` as made by the orchestrator under the human's explicit instruction, in `modules/spark/**` (the spark owner's artifact), not by `domain-engineer`. The blocker file's original routing named the wrong owner. |

## Residual question the reviewer raised, kept honest

`truncatedPairs` is computed from the `groupTotals` total, not from
`BoundedEvidence.topK` itself. So `CLOSED` is a measurement that truncation
*occurred*, not proof that collection was bounded. If `topK` were reverted to
collect-then-`slice`, a truncating corpus would still report `CLOSED`.

The status is therefore a firing measurement, **not** a structural proof. Stated
this way in the acceptance report rather than claiming more than it shows.

## Could not verify

No completed gate covered the round-3 tree at review time (`s14-gate-run-04` was
abandoned mid-flight; see its `ABANDONED.md`). Whether real Phase 4 data ever has
`work.sourceRecordId != work.provenance.sourceRecordId` — the export drops the
provenance copy, and the Parquet inputs are not readable by the reviewer's tools.
