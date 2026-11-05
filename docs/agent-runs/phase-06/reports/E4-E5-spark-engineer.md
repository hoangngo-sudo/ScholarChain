# E4-E5 — reconciliation wording, per-node collect_set and report accuracy (spark-engineer)

Order: Phase 6 review round 3, conditions **E4** (MINOR-1), **E5** (MINOR-2), **MINOR-5**,
**NIT-3** and **NIT-1**.
Scope: scaladoc and one caveat string, plus report text. No behaviour change.

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 review round 3 — E4, E5, MINOR-5, NIT-3, NIT-1
```

---

## 1. Files changed

| File | Nature of the change |
|---|---|
| `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/ResearcherMetricsCounters.scala` | Scaladoc of `identities` only: replaced the false "each side is a different measurement over a different frame" claim with an (a)/(b)/(c) classification per identity, and stated which checks re-run the same derivation and what they can and cannot catch |
| `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentCounters.scala` | Same correction for the nine component identities, including that `ComponentsInvariants.checkScope` re-runs `counters.reconciles` on the same object |
| `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/MetricsCoverage.scala` | Caveat string only: added the mandated phrase, computed from the run's own `IdentityCoverage` values with digit grouping, plus a private `grouped` presentation helper |
| `docs/agent-runs/phase-06/reports/S3-spark-engineer.md` | Prepended `## ERRATUM (review round 3, E4)`; appended `### E5 — per-node collect_set …` to §12; body otherwise unchanged |
| `docs/agent-runs/phase-06/reports/S4-spark-engineer.md` | Prepended `## ERRATUM (review round 3, E4)`; appended the E5 item to §8's carried-forward list; appended `## Correction (review round 3, MINOR-5)`; appended a **Report contract** block |
| `docs/agent-runs/phase-06/reports/E4-E5-spark-engineer.md` | This report (new) |
| `docs/agent-runs/phase-06/raw/E4-E5-command-output.txt` | Verbatim decisive output and exit codes (new) |

No `build.sbt`, no `project/**`, no module-graph change, no new dependency, no test, and no file
under `modules/core/**`, `modules/entity-resolution/**`, `modules/hadoop/**`, `tests/**`,
`.github/**`, `.claude/**`, or any Phase 4/5 record was touched. Nothing was committed; no
`git add`, `commit`, `stash`, `checkout` or `restore` was run.

**No behaviour changed.** The only executable change is the *content* of the caveat string (which is
the point of NIT-1); no column, row, value, counter, check or type changed. The two new scaladoc
blocks are comments; `grouped` is a private presentation helper that the caveat calls.

---

## 2. E4 — identity classification (both counter objects)

### 2.1 `ResearcherMetricsCounters` (seven identities)

| # | Identity | Label |
|---|---|---|
| 1 | `researcher-nodes = resolved + provisional` | **(a)** complementary partition of one frame |
| 2 | `researcher-nodes = with-publications + without-publications` | **(a)** complementary partition of one frame |
| 3 | `nodes-with-in-window-publications = distinct-nodes-with-in-window-facts` | **(b)** theorem-derived but cross-frame |
| 4 | `publication-total-including-provisional = in-window-node-work-facts` | **(b)** |
| 5 | `publication-total-resolved-only = in-window-node-work-facts-resolved-only` | **(b)** |
| 6 | `weighted-degree-total-including-provisional = 2 x edge-weight-total` | **(b)** |
| 7 | `weighted-degree-total-resolved-only = 2 x edge-weight-total-resolved-only` | **(b)** |

**(c) genuinely independent measurement: none.** No identity in this object compares two different
actions over two different inputs.

Why 3-7 are (b), not (c): `P_r` is *defined* as the number of in-window `(node, work)` facts, so
Σ P_r must reproduce the fact count and `P_r >= 1` must select exactly the nodes with facts; and
every edge has exactly two distinct researcher endpoints, so the two endpoint sums must be twice
the edge total. The sides are computed on different frames, but the equality is a consequence of
the definitions, not a second observation.

### 2.2 `ComponentCounters` (nine identities, per scope)

| # | Identity | Label |
|---|---|---|
| 1 | `scope-nodes = resolved + provisional` | **(a)** complementary partition of one frame |
| 2 | `scope-nodes = with-edges + without-edges` | **(a)** complementary partition of one frame |
| 3 | `components = singleton + non-singleton` | **(a)** complementary partition of one frame |
| 4 | `edge-rows-considered = in-scope + excluded` | **(a)** complementary partition of one frame |
| 5 | `sum(component-size) = scope-nodes` | **(b)** theorem-derived but cross-frame |
| 6 | `singleton-members = singleton-components` | **(b)** |
| 7 | `sum(resolved-members) = resolved-nodes` | **(b)** |
| 8 | `sum(provisional-members) = provisional-nodes` | **(b)** |
| 9 | `edge-rows-in-scope = distinct + duplicate + self-loop` | **(b)** |

**(c) genuinely independent measurement: none.** Each of 5-8 follows from "one membership row per
scope node ⇒ exactly one component per node, and one member per singleton component"; 9 follows
from "every in-scope row is a self-loop or belongs to exactly one undirected pair group".

### 2.3 Checks that re-run the same derivation

Written into both scaladocs:

- `MetricsInvariants.check` calls `NodeWorkFacts.derive` — the builder's own derivation — and the
  two edge checks (`metric-distinct-coauthors-differ-from-edge-table`,
  `metric-weighted-degree-differs-from-edge-table`) repeat the builder's endpoint-doubling
  aggregation expressions. `metric-counter-reconciliation-failure` re-runs identities that are
  theorems.
- `ComponentsInvariants.checkScope` recomputes quantities from the membership frame and calls
  `counters.reconciles` on the same counter object.

What these checks **can** still catch: a corrupted or truncated input row, a metric column
overwritten after aggregation, a scope or window filter applied on one side only, a node dropped or
duplicated by a join, a component size disagreeing with a fresh `countDistinct` over membership
rows, node/edge counts disagreeing with the S1 node table or S2 edge table, contradictory edge
provenance, and any counter that disagrees with a recomputation.

What they **cannot** catch: a wrong derivation, or a wrong aggregation expression, that the builder
and the checker share — a mis-mapped endpoint is wrong on both sides in the same way. A passing
reconciliation therefore does not establish that either frame is correct.

---

## 3. E5 — the per-node `collect_set`, disclosed

`ResearcherMetricsBuilder` (§3 and §5 of the builder) collects the max-attaining work ids with
`sort_array(collect_set(col("workId")))` for each node and scope, and applies
`slice(…, 1, config.maxWorkIdLimit)` when the row is shaped. The cap bounds the **row**, not the
**collector**: every max-attaining id of one node is materialised inside one task first. Narrower
than C2/M3 in S2 (per node and per scope, not per coauthor pair), same residual hazard.

Bound at RR1 scale: structurally, the number of distinct in-window work ids on which that one node
attains the scope maximum — i.e. the node's in-window work degree, not the corpus or graph size. No
per-node maximum was measured in this order, so no tighter numeric claim is made; the fixture's
largest collected set is 2 with `maxWorkIdLimit = 4`.

Can the cap be applied inside the aggregation? Yes — a bounded top-k per group (for example
`row_number()` over `Window.partitionBy(researcherId).orderBy(workId)` filtered to `limit`, or an
aggregation over an already-capped set). Because the truncation flag is `size(collected) > limit`,
it needs the same bounded treatment to stay exact.

**Owner:** **S11** implements the bounded top-k (with its two M3 obligations); **S12** verifies it
on the widened input. S3 does not change the aggregation in this order.

Disclosure text added to: `S3-spark-engineer.md` §12 (new `### E5` subsection, body not rewritten)
and `S4-spark-engineer.md` §8 (new bullet naming it alongside C2 and n3).

---

## 4. MINOR-5 — the S4 coverage block, corrected

`S4-spark-engineer.md` now carries `## Correction (review round 3, MINOR-5)`, which states that §7
describes the caveat sentence a **real run** emits and not the values the **test block** holds, with
a two-column table:

| | Recorded Phase 5 figures | Synthetic fixture figures |
|---|---|---|
| carried by | `IdentityCoverage.PhaseFiveWidened` | `CoauthorshipFixture.ComponentsCoverageFigures` |
| decided-pairs rows | 1,544 | 8 |
| author pairs of which | 1,469 (396 accepted / 598 conflicted / 475 unresolved) | 6 (3 accepted / 1 conflicted / 2 unresolved) |
| work pairs | 75 | 2 |
| recorded accepted share | 26.9 | 50.0 |

The suite asserts the right-hand column on the built block (`coverageSource`,
`decidedPairRows = 8`, `acceptedAuthorPairs = 3`, `recordedAcceptedSharePercent = 50.0`, caveat
containing `"3 accepted"`). The block itself is value-agnostic: it carries whatever
`IdentityCoverage` the caller passes, verbatim.

---

## 5. NIT-3 — S4 report contract

`S4-spark-engineer.md` now ends with a `## Report contract` block in the same shape S3 uses
(`STATUS` … `NEXT GATE`), filled from the S4 report and evidence, including that the repository gate
was run by the orchestrator as **`s4-gate-run-02`** (exit 0, 392,405 lines, 0 `^[error]` lines,
`PASS … recorded_at=2026-11-02T01:27:22.251Z`), not by the S4 order itself.

---

## 6. NIT-1 — the mandated phrase, verbatim, inside the caveat

`MetricsCoverage.caveat` now contains, assembled from the run's own values (digit-grouped for
display only):

```text
The recorded coverage statement is "396 accepted / 1,544 pairs; 26.9%" — the accepted share of
the decided-pairs rows exactly as the run recorded it, quoted here and not recomputed from the
counts.
```

with `IdentityCoverage.PhaseFiveWidened` as the input. The numbers are interpolated
(`acceptedAuthorPairs`, `decidedPairRows`, `recordedAcceptedSharePercent`), never hard-coded, so a
run with other coverage figures gets its own correct sentence.

**Exact caveat sentence after the edit**, with the recorded Phase 5 figures and the metrics fixture's
measured node counts (5 resolved + 2 provisional = 7); the only run-dependent slots are the three
node counts at "Researcher nodes measured here":

```text
Identity coverage (RR3 figures as recorded, quoted not recomputed; not a matcher-quality measure):
396 accepted, 598 conflicted, 475 unresolved author candidate pairs of 1469; the decided-pairs
output holds 1544 rows, of which 75 are work candidate pairs (RR4: no work merge exists). The
recorded coverage statement is "396 accepted / 1,544 pairs; 26.9%" — the accepted share of the
decided-pairs rows exactly as the run recorded it, quoted here and not recomputed from the counts.
Researcher nodes measured here: 5 resolved + 2 provisional = 7. A provisional node is a disputed
mention, never a distinct real-world researcher, and a provisional or mixed coauthorship
relationship is never a verified researcher-level match. P_r counts work records, not merged
publications: one publication supplied by two sources counts twice (RR4, review n3). Resolved-only
columns exclude provisional nodes entirely and are null for a provisional row.
```

With the suite's synthetic figures (`CoauthorshipFixture.MetricsCoverage`) the same sentence reads
`3 accepted, 4 conflicted, 1 unresolved author candidate pairs of 8`, `10 rows`, `2 work candidate
pairs`, and `The recorded coverage statement is "3 accepted / 10 pairs; 37.5%"`. No measured value
was changed and no figure's meaning was altered: the denominator of the mandated statement is the
decided-pairs population, exactly as the review's wording requires, and it sits next to the
author-pair population rather than replacing it.

---

## 7. What remains owned by S11 / S12

- **S11** — bounded evidence top-k for S2's edge evidence, the per-work giant-team cap with a
  counter, and the same bounded top-k for S3's per-node max-work-id lists (E5). **S12** verifies all
  three on the widened input and states any residual M3 cost.
- **S12** — must state the n3 work-record convention for provisional edges, and print both identity
  scopes for every count and distribution.
- Nothing in E4 is a pending fix: it is a wording and classification correction, complete in this
  order.

---

## 8. Verification

Environment: `export PATH="$HOME/.local/bin:$PATH"; export
JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"`, repository root, uncommitted tree.

```text
$ sbt "++2.12.21" "sparkAnalytics/Test/test"
48:[info] Passed: Total 72, Failed 0, Errors 0, Passed 72
49:[success] Total time: 181 s (0:03:01.0), completed Nov 1, 2026, 7:49:29 PM
TEST_EXIT=0
```

Total **72**, unchanged from the current baseline (no test added).

```text
$ sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"
[info] scalafmt: Reformatted 2 Scala sources
[success] Total time: 3 s, completed Nov 1, 2026, 7:46:01 PM
SCALAFMT_EXIT=0
```

Second pass reformatted nothing (`SCALAFMT_SECOND_EXIT=0`).

The repository gate (`bash scripts/build/check.sh`) result and the `PASS` line are recorded in
§9 below, verbatim from its redirected log.

---

## 9. Repository gate

```text
$ bash scripts/build/check.sh > target/phase-06-spark/e4e5-local-001/e4e5-check-output.log 2>&1
CHECK_EXIT=0

389810:scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-02T01:56:38.133Z)
107:[info] Passed: Total 72, Failed 0, Errors 0, Passed 72
108:[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=7,contract=0
```

Measured log size **389,810 lines** (`wc -l`); `^[error]` count **0** (`grep -c`). The Scala 3
module suites in the same run are green (10, 6, 52, 88, 350, 68, 332). The marker was written only by
`scripts/build/check.sh`; nothing in the raw file or this report was hand-written. See
`docs/agent-runs/phase-06/raw/E4-E5-command-output.txt` §3 for the verbatim block.

