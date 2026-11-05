# Phase 6 review findings — round 1 (S2)

Reviewer: `code-reviewer` (read-only; no write, edit, execute, terminal, MCP or
delegation tool). Recorded verbatim in substance by the orchestrator from the
reviewer's returned report; no finding was added, removed or re-worded.

Scope: Phase 6 Order **S2** — temporal weighted coauthorship graph.
Reviewed: `modules/spark/src/main/scala/dev/scholarchain/spark/graph/Coauthorship{Graph,Schemas,GraphBuilder,Invariants}.scala`,
`CoauthorshipGraphBuilderSpec.scala`, `CoauthorshipFixture.scala`, the S1 contracts
they consume, and the S2 evidence under `reports/` and `raw/`.

Model disclosure (reviewer's own): the review ran in a separate session and context
but on the same `deepseek-flash` family as the implementation. It is **not**
cross-model validation; shared blind spots are possible.

## Verdict

**REQUEST CHANGES.**

Small, coherent, Scala-2.12-clean, genuinely distributed code with no full-graph
collection and deterministic edge content — but two central evidentiary statements in
the report are false or unsupported, and one identity rule in the work order is
contradicted by the implementation and needs a human ruling.

## Findings

### BLOCKING

**B1 — The report's "No S1 file was touched" claim is contradicted by the phase's own
record, and no change inventory exists.**
`reports/S2-spark-engineer.md` states "Nothing else was created or modified. No S1 file
was touched — not additively, not otherwise." The phase's verification record lists ten
S1 files edited in the same window (`model/Authorship.scala`,
`model/ProvenanceRef.scala`, `graph/CanonicalSchemas.scala`,
`graph/CanonicalTablesBuilder.scala`, `graph/AuthorshipValidator.scala`,
`io/Phase5Decoders.scala`, `io/JsonLines.scala`, `io/JsonFields.scala`,
`io/Phase4ExportReader.scala`, `test/.../CanonicalTablesBuilderSpec.scala`).
Corroboration in the tree: `modules/spark/src/main/scala/dev/scholarchain/spark/model/Authorship.scala`
already carries S2-era text. Because `modules/spark/**` is untracked, git cannot
recover the diff, so the tree S2 consumes cannot be certified.
Owner: **spark-engineer** (correct the report) + **orchestrator** (record the inventory).

### MAJOR

**M1 — The counter "reconciliation identity" is algebraically guaranteed, but code and
report present it as an independent no-loss guarantee.**
`CoauthorshipGraphBuilder.scala` derives `outOfWindowDropped` and `pairsDeduplicated` by
subtraction, so the identity holds for any input. A mis-specified in-window predicate
silently inflates `out-of-window-dropped` and `reconciles` still returns true. The
scaladoc claims it is "not a tautology". The identity is asserted only in a test, never
by `build` or `CoauthorshipInvariants`, so work-order rule 12 is met by a test rather
than by the job.
Owner: **spark-engineer** — measure out-of-window with its own filter, enforce the
identity in the job, correct the scaladoc and the report.

**M2 — Conflicted-cluster suppression contradicts work-order identity rule 1, and the
report overstates its authority.**
Rule 1 says conflicted-cluster members "stay distinct researcher nodes"; S1 creates no
node for them, so S2 emits no edge. Two sentences of the deviation defence are false:
"S2 rule 3 prohibits an edge with an unresolved endpoint" (there is no such rule; rule 3
is "No threshold movement") and "The order explicitly permits this choice if it is
stated and tested" (it does not; it requires the opposite node behaviour). RR3 measures
598 conflicted author pairs — 40.7% — so this decides whether a large population can
ever become edges.
Owner: **human architect** (requirement ruling), then orchestrator (work-order wording)
and **spark-engineer** (code, only if the ruling changes behaviour).

**M3 — Two unbounded per-group costs on the path to EMR: `collect_set`, and an
undisclosed quadratic per-work self-join.**
`collect_set(workIdA)` and `collect_set(snapshotIdA)` plus a separate `countDistinct`
materialise per-group sets with peak memory `Θ(distinct works)`. Separate and
undisclosed: the pair derivation self-joins all authorship facts of one work, `Θ(n²)` per
work, with no per-work cap and no giant-team counter — although this repository already
treats giant teams as adversarial (`tests/.../AdversarialGiantTeamSpec`).
Disposition: not blocking S2 or S12 at RR1 scale (41 files / 238,260 B), but both must be
closed before the deferred EMR run (H2). Owner: **spark-engineer**, scheduled in **S11**,
verified in **S12**.

### MINOR

**m1 — `edgeIdA < edgeIdB` silently excludes observations.** `AuthoredEdge.edgeId` is
derived from `(mentionId, workId)`, so two facts with the same pair have equal ids and
are never paired — not classified and not counted by any counter, contradicting the
scaladoc's "no observation is silently lost". S1's validator detects the condition
(`authored-edge-duplicate-key`) but S2 never runs it. Owner: **spark-engineer**.

**m2 — Several behaviours untested, and no invariant check is shown ever to fire.**
Untested: the `require` guards, the invalid-window throw, `authoredEdgesWithoutWorkNode > 0`,
snapshot-id truncation, the `Left` branches of the row/key conversion, the empty edge set,
and the promised **global** `pairKey` ordering (only per-row ordering is asserted).
`CoauthorshipInvariants` is exercised only in its all-zero state, so none of its twelve
checks is proven able to detect a violation. Owner: **spark-engineer**.

**m3 — `pairs-deduplicated` measures observation collapse, not deduplicated pairs.** The
semantics are documented, but the name will be frozen into S11 manifests and S12 reports.
Rename before S11 or state the definition wherever it is quoted. Owner: **spark-engineer**.

**m4 — M2 rule 2 breach in the letter.** The report contains the literal string `1.0/1.0`
without the mandated "definitional consistency identity — non-compliant" label. The
substance is compliant: no precision/recall/F1/matcher-quality figure exists anywhere in
S2 source, tests or evidence. Owner: **spark-engineer**.

**m5 — Two different line counts for the same capture** in `raw/S2-command-output.txt`.
Owner: **spark-engineer**.

**m6 — The reconciliation record under-counts the uncaptured wrapper runs.** It narrates
one gap but its own marker table shows two (07:50:51Z and 08:02:54Z). Owner:
**orchestrator** — corrected in this round.

### NIT

**n1** `target/.../S2-raw-failed-compile.log` contains no compilation and
`S2-raw-failed-tests.log` contains a passing 28-test run; the names are misleading
(git-ignored, harmless).
**n2** The key-symmetry test re-derives the expected key with the same production
function, so it cannot detect a defect in the id formula; one assertion pins the test
session's shuffle width.
**n3** `jointPublicationCount` counts distinct work **records**, so one publication
supplied by two sources counts twice; S12 should state the over-count risk explicitly.
**n4** `evidenceSnapshotIds` is nearly constant within a run, and one `evidenceTruncated`
flag combines two lists of very different cardinality.

## What the review confirmed

- **No full-graph collection.** No `collect()`, `collectAsList` or `toLocalIterator`
  anywhere in `modules/spark/src/**`. Driver-side actions are `count()`, one `take(1)` on a
  single-row aggregate, and `getNumPartitions` (which plans but runs no job). Row
  construction runs inside `mapPartitions`, i.e. on executors.
- **Determinism of row set and global order.** `repartitionByRange(partitionCount, pairKey)`
  + `sortWithinPartitions` is sound: partitions are key-range ordered, concatenation is
  globally ordered, and `pairKey` is unique so ties cannot reorder rows. Residual
  nondeterminism is confined to range-partitioner sampling (partition *boundaries* only)
  and the recorded `shuffle-partitions`.
- **Scala 2.12 and module boundary clean.** No Scala 3 construct, no 2.13-only API, no
  import of `hadoop`/`services`/`rag`/`storage`/`tests`, no new dependency; the run's
  `scala212Evidence` line confirms 23 compiled sources.
- **The 28 tests are real.** Five suites — 12 + 6 + 3 + 3 + 4 — confirmed from the capture,
  and nine of the twelve S2 tests constrain behaviour rather than implementation.
- **The gate.** `exit_code=0`, zero `^[error]` lines in the 391,654-line capture,
  `Passed: Total 28`, and both markers re-stamped at `2026-11-01T22:08:04.889Z`. The run-01
  provenance gap is **adequately closed** and remains open only as MINOR m6.
- **M2 / RR5 / RR6 substance.** No gold-set artefact is read; no matcher-quality figure is
  computed, quoted or implied; the Phase 5 interval is untouched.
- **No S3 blockers on the API surface.**

## Carried into S3 regardless of the repairs

1. The graph omits every pair inside a conflicted cluster (M2), so per-researcher metrics
   inherit that loss and need identity rule 9's coverage caveat.
2. `edges` is not persisted after the range shuffle, so each metrics pass re-runs the row
   conversion and the `pairKey` shuffle — a cost, not a blocker.

## Open questions for the human architect

1. Work-order identity rule 1 intent: must S1 create distinct researcher nodes for
   conflicted-cluster members (making S2's suppression a bug), or was the sentence written
   without S1's no-node design in mind?
2. Who edited the ten S1 files, and when? Git cannot answer: `modules/spark/**` is
   untracked.
