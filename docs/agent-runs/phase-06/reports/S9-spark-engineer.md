# S9 — temporal windowed analysis (spark-engineer)

Order: **S9**, `docs/agent-runs/phase-06/work-order.md` routing table
("`temporal/`: recompute selected metrics per window, measure deltas, state
inclusion-rule comparability"), depending on **S3–S8**.

**STATUS: implemented. 14/14 `TemporalSpec` tests pass on 2.12.21. Gate
`s11-gate-run-01` covers this order together with S10 and S11.**

> **Gate-citation correction (2026-11-04).** This report originally cited
> `s10-gate-run-01`. That run is **invalidated and must not be cited**: S11 source
> files were written while it was executing, so it compiled a tree that did not
> exist when it started, and it exited non-zero. The evidence in this report was
> not affected — the tree it describes is the one `s11-gate-run-01` compiled — but
> the run id was wrong and is corrected here rather than quietly replaced.

---

## 1. Files added

`modules/spark/src/main/scala/dev/scholarchain/spark/temporal/`:

| File | Responsibility |
|---|---|
| `TemporalConfig.scala` | The window list, partition count and coverage. Publishes `PolicyVersion`, `ComparabilityRule`, `InclusionRule`, `DeltaRule`. Rejects overlapping windows. |
| `TemporalSchemas.scala` | Three explicit schemas: window metrics, window deltas, coverage. |
| `TemporalBuilder.scala` | `inclusionFilter`, the per-window recomputation, the delta arithmetic. |
| `TemporalInvariants.scala` | Eleven named checks. |
| `TemporalSpec.scala` (test) | **14 tests** |

## 2. Why each window is rebuilt

A metric computed on the full range and then filtered to a sub-range is **not**
the metric of that sub-range. Mean degree over `[2000, 2026]` restricted to
`[2000, 2010]` counts later years in the population but not in the numerator.
Every window is therefore obtained by filtering the edge table by that window's
own predicate and recomputing the aggregates from scratch.

The predicate is defined once and used by both the build and the invariants:

```scala
firstCollaborationYear <= window.endYear && lastCollaborationYear >= window.startYear
```

## 3. Inclusion, stated as a fact rather than an assumption

An edge whose observations straddle a window boundary appears in **both**
adjacent windows. That is the inclusion rule, and it is asserted directly on a
five-edge fixture rather than left implicit:

| Edge | Span | `[2000,2005]` | `[2006,2010]` |
|---|---|---|---|
| `e1` | 2001–2003 | in | out |
| `e2` | 2004–2008 | **in** | **in** |
| `e3` | 2006–2009 | out | in |
| `e4` | 1995–1999 | out | out |
| `e5` | 2011–2013 | out | out |

The suite asserts both counts (`2` and `2`) *and* that the intersection of the
two windows' edge sets is exactly `{e2}`. The second assertion is what
distinguishes "appears in two windows" from "counted twice".

## 4. Comparability — the claim this order must not overstate

The windows are **separate populations**. A mean degree can rise because
researchers joined, not because existing researchers collaborated more. Three
things therefore hold, and each is published as a constant and checked:

1. **Every delta row carries both populations.** `earlierNodeCount` and
   `laterNodeCount` sit beside every delta.
2. **`populationComparable`** states whether the two populations are equal. It is
   compared against the two counts it summarises, so it cannot drift.
3. **`relativeDeltaMeanDegree` is null** when the earlier mean is not a positive
   number. A ratio from zero or from an undefined value has no meaning, and
   writing `0.0` or `Infinity` would be a fabricated claim.

`TemporalConfig.ComparabilityRule` states in words that a population change is
reported as a population change, never as metric growth.

## 5. Hand-worked fixture

| Window | Edges included | Nodes | Mean degree |
|---|---|---|---|
| `[2000, 2005]` | `a–b`, `b–c` | 3 (`a`,`b`,`c`) | 4/3 ≈ 1.3333 |
| `[2006, 2010]` | `b–c`, `c–d` | 3 (`b`,`c`,`d`) | 4/3 ≈ 1.3333 |

Degree sums are 4 in both (degrees 1, 2, 1). The delta row therefore reports
`deltaEdgeCount = 0`, `deltaNodeCount = 0`, `deltaMeanDegree = 0.0`,
`populationComparable = true`, `relativeDeltaMeanDegree = 0.0`. A second test
uses `[1990,1994]` (empty → null mean) against `[1995,1999]`, and requires the
relative delta to be **null**, not zero and not infinite.

## 6. The eleven checks

> **Corrected by review round S14 (MJ-2).** The first version of this table
> labelled seven checks `independent` and closed with the claim that *no check
> compares two columns of the same computed frame*. Two of those labels were
> wrong, so the claim was false. The classes below are now the same labels the
> code carries in `TemporalInvariants.CheckClasses`, and
> `classesAreComplete` fails if a check is added unlabelled.

| Check | Class | What it compares |
|---|---|---|
| `temporal-one-row-per-window` | b | Row count against the configured window count |
| `temporal-window-bounds-match-config` | b | The published bounds against the configuration, **in order** |
| `temporal-node-count-matches-edges` | **independent** | Distinct endpoints of the in-window edges, recomputed from the edge table |
| `temporal-edge-count-matches-inclusion` | **independent** | In-window edge count, recomputed from the edge table |
| `temporal-mean-degree-matches-edges` | **independent** | Degree sum over node count, recomputed from the edge table |
| `temporal-max-degree-matches-edges` | **independent** | Max degree, recomputed from the edge table |
| `temporal-delta-row-per-adjacent-pair` | b | `windows.size - 1` rows |
| `temporal-delta-arithmetic` | **a (tautology)** | Both sides of each delta against the same in-memory `windowRows` tuples that produced them. It can only fail if the `zip`/`drop(1)` corrupts, which the row-count check already catches. **Previously reported as independent.** |
| `temporal-relative-delta-defined-only-from-positive-base` | b | Exists exactly when the earlier mean is positive and the later is defined |
| `temporal-population-flag-matches-counts` | **b** | Recomputes `earlierNodeCount == laterNodeCount`, the same equality the builder used to set the flag. **Previously reported as independent.** |
| `temporal-coverage-states-rules` | b | All three rule constants verbatim, plus the window count |

**Four checks are independent; the rest are definitional or tautological.** The
independent four recompute counts from the caller-supplied edge table, so a
builder that sliced a wider result instead of rebuilding fails them — and the
mutation test in §7 shows one of them firing. The two mislabelled checks do not
corroborate anything, and saying so is the point: a check that cannot fail is
not evidence, and calling it independent is what this round corrected.

## 7. Mutation test

`a corrupted edge count makes the inclusion check fire` removes the edge
`b–c` from the independent side while the published row still claims 2, and
requires `temporal-edge-count-matches-inclusion > 0`.

The first version of this test removed an arbitrary row and **passed when it
should have failed** — the fixture also contains edges outside every configured
window, and dropping one of those changes no window's count, which is the correct
behaviour. The test now removes a row that is inside a configured window, and the
reason is recorded in the test body. This is worth noting because a mutation test
that cannot fail is the same defect as an invariant that cannot fail.

## 8. A note on the test scaffold

`TemporalSpec.syntheticGraph()` constructs a `CoauthorshipGraph` directly from a
bare edge frame with **zeroed counters**, because only `window` and `edges` are
read by the temporal layer. That is a test carrier, not a graph build: no
counter in it is ever cited, and the fixture is never presented as a Phase 6 run.
The alternative — building a full S1/S2 fixture on disk for a five-edge graph —
would have added a fixture for no additional evidence.

## 9. Requirements, and where each is met

**Scope.** `build` takes an explicit scope and rejects any name outside
`IdentityScope.values`. It uses the shared `inScopeEdgeFilter`, so the temporal
layer cannot disagree with S6–S8 about which edges are in scope.

**Window bounds are configuration.** No year literal appears at a call site; the
predicate reads the row's years and the configured bounds.

**A window outside the graph's window is rejected**, because the graph holds no
edges outside its own bounds and the analysis would silently cover fewer years
than it names.

**Nothing is collected except the aggregates.** The per-window aggregates are a
small number of scalar rows (≤ 8 per window) and the delta table is at most
`windows.size - 1` rows by construction. No node or edge set reaches the driver.

## 10. RR compliance

| Risk | How S9 is affected |
|---|---|
| **RR1** | No scale claim. The fixture is five synthetic edges; the real run is S12. |
| **RR9** | The fixture is hand-drawn in the test process and is **not data**. |
| **RR3/RR5/RR6/RR8** | No identity-coverage, matcher-quality or gold-set figure is computed or implied. |
| **RR7** | The two CONFLICT numbers are never added or compared; neither appears here. |
| **M2** | No `1.0/1.0` appears anywhere in the S9 artefacts. |

## 11. What a passing run does not establish

It does not establish that the real corpus's metrics trend upward or downward;
that is S12's local run over the widened inputs. It does not establish that
"window A vs window B" is a comparison of the same researchers — the whole point
of §4 is that it usually is not, and the output says so per row.

**Not cross-model validation.** Implementer and reviewer are the same
`deepseek-flash` family.
