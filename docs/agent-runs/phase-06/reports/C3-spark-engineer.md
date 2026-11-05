# C3 — single provenance definition, corrected S1 scaladoc, measured counter partitions (spark-engineer)

Order: review round 2 findings **MINOR-2**, **MINOR-3**, **NIT-1**; condition **C3**;
`decisions.md` **D1**. This is a consistency repair only: no feature, no S3 work, no change to
coauthorship semantics, no Phase 5 record rewritten.

**STATUS: COMPLETE**

---

## 1. The three fixes

### Fix 1 — MINOR-2, one definition of identity provenance

**Chosen approach: make the two call sites share one definition.** The alternative — correcting
the scaladoc and the R1b report — would leave two expressions able to drift; sharing removes the
defect class instead of documenting it. The shared definition is a truth table; both a string
function and a Spark column are views of it.

| File:line | Change |
|---|---|
| `CoauthorshipGraph.scala:56` | `IdentityProvenance.derivation`: the single table of `(statusA, statusB) -> provenance` for all four legal pairs |
| `CoauthorshipGraph.scala:67` | `IdentityProvenance.of` answers `derivation` for two status strings (no second `if`/`else` chain) |
| `CoauthorshipGraph.scala:79` | `IdentityProvenance.columnOf` compiles the same `derivation` into one Spark `Column` expression |
| `CoauthorshipGraphBuilder.scala:360` | the builder writes `IdentityProvenance.columnOf(col("statusA"), col("statusB"))`; the private `provenanceOf` column builder is deleted |
| `CoauthorshipInvariants.scala:113` | `pair-identity-provenance-mismatch` compares against the same `columnOf`; the private `expectedProvenance` column builder is deleted |

Why this shape: the builder and the invariants both call **one** function, `columnOf`, and that
function is a fold over `derivation`; `of` (used by the test suite) is the same table read as
strings. There is no second expression of the rule anywhere. The behaviour on every legal status
pair is unchanged (all four pairs are in the table). For a pair outside the table the column is
null and `of` is `None`; both call sites restrict their input to `IdentityStatus.values` first, so
an unknown status is reported by `pair-endpoint-status-invalid` rather than guessed as `mixed`.

R1b §2 names `IdentityProvenance.of` as the "single definition". After C3 the single definition is
`IdentityProvenance.derivation`, of which `of` and `columnOf` are the two views. The historical
R1b report was **not** rewritten (it is evidence of that order); the claim it makes — one
definition, not two restatements — now holds.

### Fix 2 — NIT-1, stale S1 scaladoc

`CanonicalTables.scala:74` (`@param authoredEdgesUnresolvedAuthor`) no longer says a provisional
node "is not an endpoint yet (interim behaviour, repaired in R1b)". It now states exactly what
R1b did:

> R1b deliberately left this table unchanged: a member of a `conflicted = true` cluster still
> appears here as an unresolved mention, and provisional participation happens in the
> coauthorship graph (`CoauthorshipGraphBuilder`), which maps that mention to the provisional
> node S1 created for it.

`CanonicalTables.scala:63` also states that `unresolvedMentions` is measured, not a remainder.

**Consequential doc correction (same defect, already-owned file):** the `CanonicalTablesBuilder`
class scaladoc (`CanonicalTablesBuilder.scala:49`) carried the same stale claim — "no
coauthorship edge is drawn from a provisional node yet". It now states that `AUTHORED` endpoints
are unchanged, conflicted-cluster members remain unresolved mentions, and
`CoauthorshipGraphBuilder` realises provisional participation one layer up. Doc-only, no
behaviour change.

### Fix 3 — MINOR-3, measure instead of subtract

Each counter now has its own predicate over the same frame:

| Counter | Predicate | File:line |
|---|---|---|
| `unresolvedMentions` | `!mention.isResolved` | `CanonicalTablesBuilder.scala:310` |
| `authoredEdgesUnresolvedAuthor` | `edge.authorKind == AuthorKind.UnresolvedMention` | `CanonicalTablesBuilder.scala:321` |
| validator `authored-edge-unresolved-author` | `col("authorKind") === AuthorKind.UnresolvedMention` | `AuthorshipValidator.scala:280` |

The builder now **asserts** the two partitions before returning:
`CanonicalTablesBuilder.scala:354` calls `counters.requirePartitioned()`.

Implemented in `CanonicalTables.scala`:

- `:119` `partitionIdentities`:
  - `author-mentions = resolved + unresolved`
  - `authored-edges = resolved-author + unresolved-author`
- `:134` `partitionFailures` — one line per failed identity
- `:141` `partitionsHold` — true only when both hold
- `:148` `requirePartitioned()` — throws `IllegalStateException` with the failed identity and
  the full counter render

The two identities are real checks, not algebra: each member is counted by a different predicate
over the same frame. A predicate that is mis-specified, overlapping, or applied to a different
frame leaves a row counted twice or not at all.

### The test that proves a failed identity is caught

`CanonicalTablesBuilderSpec.scala:270` — "the counter partitions are measured, and a broken
partition cannot hide":

1. asserts the built counters satisfy `partitionFailures.isEmpty`;
2. cross-checks both counters against direct table predicates
   (`resolutionStatus = UNRESOLVED` and `authorKind = UNRESOLVED_MENTION`);
3. copies the counters with one member of each identity perturbed, asserts exactly one failure is
   reported and named, and asserts `requirePartitioned()` throws `IllegalStateException`.

**Why the builder cannot be fed a broken input:** both mention counters are filters over the same
`mentionIndex` with exact complements (`isResolved` / `!isResolved`), and `AuthorKind` has exactly
two values, both written by this builder. No input record can make the built counters violate the
identity; a violation can only come from a code defect (different frames, wrong field). The order
allows testing the identity function directly in that case, which is what the test does.

---

## 2. Files changed

Main (`modules/spark/src/main/scala/dev/scholarchain/spark/graph/`):

```
CoauthorshipGraph.scala          EDIT  IdentityProvenance.derivation + of + columnOf
CoauthorshipGraphBuilder.scala   EDIT  calls IdentityProvenance.columnOf; private
                                       provenanceOf removed; measured unresolved counters;
                                       requirePartitioned() in build; scaladoc corrected
CoauthorshipInvariants.scala     EDIT  expected provenance from IdentityProvenance.columnOf;
                                       private expectedProvenance removed
CanonicalTables.scala            EDIT  partitionIdentities / partitionFailures /
                                       partitionsHold / requirePartitioned; scaladoc corrected
CanonicalTablesBuilder.scala     EDIT  own predicates for unresolved mentions and edges;
                                       requirePartitioned(); scaladoc corrected
AuthorshipValidator.scala        EDIT  own predicate for unresolved-author edges
```

Test (`modules/spark/src/test/scala/dev/scholarchain/spark/`):

```
CanonicalTablesBuilderSpec.scala EDIT  8 -> 9 tests; partition-identity test
```

`AuthorshipValidatorSpec.scala` and `CoauthorshipGraphBuilderSpec.scala` are unchanged: fix 1
preserves behaviour on every legal status pair, and the existing invariant test
("every invariant check detects a violation") plus the `IdentityProvenance.of` cross-check already
exercise the shared derivation.

No file outside the C3 scope was edited. `build.sbt`, `project/**`, `modules/core/**`,
`modules/entity-resolution/**`, `modules/hadoop/**`, `tests/**`, `.github/**` and `.claude/**`
are untouched.

---

## 3. Verification

### Scala 2.12 Spark tests

```
$ sbt "++2.12.21" "sparkAnalytics/Test/test"
[info] Passed: Total 40, Failed 0, Errors 0, Passed 40
[success] Total time: 78 s (0:01:18.0), completed Nov 1, 2026, 5:16:05 PM
```

Previous total 39; new total **40** (19 + 9 + 5 + 4 + 3). The new test is the ninth in
`CanonicalTablesBuilderSpec`.

### Formatting

```
$ sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"
[info] scalafmt: Reformatted 1 Scala sources
[success] ...
```

### Repository gate

```
$ bash scripts/build/check.sh
CHECK_EXIT=0
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T23:23:45.981Z)
```

Gate log: 392,345 lines, zero `^[error]` lines, 29 `[success]` lines. Marker
`recorded_at=2026-11-01T23:23:45.981Z`. The marker was written only by
`scripts/build/check.sh`; no marker was hand-written.

Raw commands and decisive output: `docs/agent-runs/phase-06/raw/C3-command-output.txt`.
Full gate log: `docs/agent-runs/phase-06/raw/C3-check-output.log`; exit code:
`docs/agent-runs/phase-06/raw/C3-check-exit.txt`.

---

## 4. Deviations and open items

- **R1b report wording (not edited).** R1b §2 calls `IdentityProvenance.of` the single definition;
  the single definition is now `IdentityProvenance.derivation`, with `of` and `columnOf` as views.
  The report was left untouched as historical evidence. If the reviewer requires the sentence to
  name `derivation`, that is a one-line erratum for the orchestrator, not a code change.
- **First gate attempt aborted, preserved.** An unused `Column` import was removed from
  `CoauthorshipInvariants.scala` while the first `check.sh` run was past its Scala 2.12 block, so
  that run no longer covered the final tree. It was stopped; its log is preserved as
  `raw/C3-check-output-aborted-01.log`, and the gate below is the second run on the unchanged
  final source state.
- **Minor-2 behaviour edge.** A status pair outside `derivation` now produces a null provenance
  column instead of the previous `mixed` fallback. No legal input reaches that branch; the
  invariants report the status itself through `pair-endpoint-status-invalid`, so nothing is
  silently relabelled.
- Nothing was committed. The working tree contains the C3 edits only (the Phase 6 sources are
  untracked in this repository state).

---

## Report contract

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 review round 2, condition C3 (MINOR-2, MINOR-3, NIT-1)
FILES CREATED: docs/agent-runs/phase-06/reports/C3-spark-engineer.md
               docs/agent-runs/phase-06/raw/C3-command-output.txt
               docs/agent-runs/phase-06/raw/C3-check-output.log
               docs/agent-runs/phase-06/raw/C3-check-output-aborted-01.log
               docs/agent-runs/phase-06/raw/C3-check-exit.txt
FILES MODIFIED: modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraph.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraphBuilder.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipInvariants.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTables.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTablesBuilder.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/AuthorshipValidator.scala
                modules/spark/src/test/scala/dev/scholarchain/spark/CanonicalTablesBuilderSpec.scala
COMMANDS RUN: sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"
              sbt "++2.12.21" "sparkAnalytics/Test/test"
              bash scripts/build/check.sh (attempt 1 aborted after a doc-neutral import cleanup;
              attempt 2 PASS on the final tree)
TEST RESULTS: Passed: Total 40, Failed 0, Errors 0, Passed 40 (was 39)
VALIDATION RESULTS: CHECK_EXIT=0; scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T23:23:45.981Z);
                    392345 log lines, 0 ^[error] lines
ASSUMPTIONS: the two unresolved counters are filters over the same frames as their totals;
             fix 1 is behaviour-preserving for every legal status pair; the final gate ran on
             the unchanged final source state
RISKS: R1b §2 still names `of` rather than `derivation` (historical report, not rewritten);
       a status pair outside the derivation now yields null instead of `mixed` (unreachable for
       legal inputs; invalid statuses are reported separately)
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: S3 may quote the S1 counters; C1 applies to S3/S4/S12
```
