# S8 — k-core decomposition (spark-engineer)

Order: **S8**, `docs/agent-runs/phase-06/work-order.md` routing table
("`core/KCore` (+ justified alternative if needed), tested against hand-checkable
graphs"), depending on **S2**.

**STATUS: implemented. 17/17 suite tests pass. Gate `s8-gate-run-01`.**

---

## 1. Files added

`modules/spark/src/main/scala/dev/scholarchain/spark/core/`:

| File | Responsibility |
|---|---|
| `KCoreConfig.scala` | Window, partition count, iteration bound, checkpoint directory, coverage. Publishes `PolicyVersion`, `ZeroCoreNote`, `DegeneracyRule`. |
| `KCoreSchemas.scala` | Three explicit schemas: node shell, core summary, coverage. Nothing inferred. |
| `KCoreBuilder.scala` | The public carriers `ScopeKCore` and `KCoreResult`, the node population and scope edge filter, the coverage frame. |
| `KCoreScopes.scala` | The peeling loop, the survivor measurement, and `peelForTest`. |
| `KCoreInvariants.scala` | Fifteen named checks plus the `Sources` pairing that lets the same pass run on production inputs and on a synthetic graph. |
| `KCoreSpec.scala` (test) | **17 tests** |

## 2. The measure, and what it is not

The `k`-core of a graph is the maximal subgraph in which **every vertex has degree
at least `k` within the subgraph**. A node's **core number** is the largest `k`
whose core contains it. The maximum core number is the graph's **degeneracy**.

Three limitations are published as constants rather than left to a reader's
inference, and each is asserted in the suite so a silent edit fails a test:

- `KCoreConfig.DegeneracyRule` — the maximum core number is **NOT a diameter**,
  **NOT a connectivity measure**, and **NOT a claim that a k-core is connected**.
- `KCoreConfig.ZeroCoreNote` — the **0-core is the entire node population** by
  definition, so a report must never quote its size as a finding.
- Both are carried verbatim in the one-row coverage table.

A core is not a community, not a clique, and not a component. Two nodes with the
same core number need not be adjacent.

## 3. The algorithm, and the four attempts it took to get it right

The implementation is minimum-degree peeling at threshold granularity:

```
shell := 1
repeat
  removedThisRound := {}
  repeat
    D   := { v alive : |N(v) ∩ alive| < shell }
    if D empty: stop inner
    removedThisRound := removedThisRound ∪ D
    alive := alive \ D
  until D empty
  if removedThisRound empty:
     exit outer when the survivors' minimum alive degree < shell
  else assign coreNumber = shell - 1 to removedThisRound
  shell := shell + 1
survivors' coreNumber := their measured minimum alive degree
```

Two details are load-bearing, and both were wrong in an earlier version:

1. **Peeling inside a round is transitive.** Removing a node lowers its
   neighbours' degrees, which can push them below the *same* threshold; those
   nodes must leave in the same round and take the same core number. With one
   removal pass per threshold, a node that dropped to `k` during round `k` was
   only caught in round `k + 1` and was assigned `k + 1`. **This is what the K4
   and star tests caught**: on the reference graph the two degree-3 nodes came
   out at 3 instead of 2.
2. **The survivor core number is measured, not derived.** A graph that never
   peels — a complete graph — exits after one empty round, at which point `shell`
   says nothing useful about a K4's core number of 3. The survivor's core number
   is its alive degree in the final surviving graph, which *is* the definition.
   The loop's own bookkeeping is then asserted against the measurement, so a
   future edit that makes the two disagree fails the build instead of publishing
   an unjustifiable number.

Both are recorded here rather than quietly fixed, because the first three
versions each shipped an off-by-one that the hand-worked table detected
immediately. That is the evidence that the table is doing its job.

### Termination

The outer loop exits when a round removes nothing **and** the survivors have
reached the current threshold. `KCoreConfig.maxIterations` is a safety bound
only; reaching it throws rather than returning a partially peeled graph.

## 4. Hand-worked fixtures

Every expected number is decidable by reading the graph in the test's comment.

### 4.1 The reference graph — two triangles, a bridge, two leaves, one isolated node

```
     n1 --- n2              n4 --- n5
      \     /                \     /
       \   /                  \   /
        n3 -------- n6 -------- n7
         |                        |
        n8                       n9
                                 n10   (isolated)
```

| Node | Degree | Core |
|---|---|---|
| `n10` | 0 | **0** |
| `n8` | 1 | **1** |
| `n9` | 1 | **1** |
| `n1`–`n7` | 2–3 | **2** |

Maximum core number = degeneracy = **2**. The graph's diameter is 6 (between
`n8` and `n9`), which is asserted to differ from 2 so the field cannot be
mistaken for a path length.

### 4.2 K4

Every node has degree 3, so nothing peels below 3 and nothing is above it:
every node is **core 3**, the maximum is **3**, and the node count is **4** —
three distinct numbers, which is what shows the field is not a node count.

### 4.3 A star

Centre degree 4, each leaf degree 1. Round 1 peels the leaves, at which point the
centre has degree 0 and is peeled in the same round, so **every node is core 1**
and the degeneracy is **1**.

### 4.4 Degenerate inputs

- An empty population scores **0 rows** and maximum **0**; nothing is invented.
- A single isolated node is **core 0**.

## 5. The invariant pass — fifteen checks

Each check is labelled by what it compares against, and **no check compares two
columns of the same computed frame**. That rule exists because Phase 6 has four
times shipped a self-comparing check (S5 M-3, S7 B1, and twice in S7's
participation aggregates); the S7 repair record documents the pattern.

| Check | Class | What it compares |
|---|---|---|
| `k-core-one-row-per-node` | independent | The shell ids against the scope population, as a **set** (missing + extra + duplicates), not only a count |
| `k-core-scope-column-constant` | independent | `identityScope` against the scope being checked |
| `k-core-window-matches` | independent | The window columns against the configuration |
| `k-core-node-identity-matches-population` | independent | Each row's `identityStatus` against the status the **node table** assigns |
| `k-core-number-non-negative` | definition | `coreNumber >= 0` |
| `k-core-max-consistent-with-rows` | (b) definition | The published maximum against the maximum of the rows |
| `k-core-minimum-degree` | **definition, evaluated on the graph** | For every node of core `k`, the number of its neighbours of core `>= k` must be at least `k`; plus `coreNumber <= degree` measured from the edge table |
| `k-core-surviving-degree-monotone` | definition | `aliveNodeCount` must not grow as `coreNumber` grows (nested cores) |
| `k-core-shell-size-matches-node-table` | independent | `shellSize` against a recount of the node table |
| `k-core-shell-share-in-range` | definition | Share in `[0, 1]` |
| `k-core-summary-core-set-matches` | independent | The summary's core set against the node table's, as a set difference both ways |
| `k-core-summary-counts-match` | independent | Each summary row's `nodeCount` against a recount |
| `k-core-alive-count-matches-definition` | independent | `aliveNodeCount` against the number of nodes with `coreNumber >= k`, recomputed from the node table |
| `k-core-iterations-positive` | measurement | The iteration count is at least 1 |
| `k-core-coverage-matches-scopes` | (b) definition | The coverage row's counts and maxima against the scopes they describe |

As the S3/S4 review established, **no identity in Phase 6 is class (c)**. The
"definition" label is used rather than presenting a definition as independent
corroboration.

### Mutation tests

Six tests require checks to fire. Each corrupts the output in the direction the
check claims to detect and pins the specific check's count:

| Test | Corruption | Required |
|---|---|---|
| a corrupted core number breaks the minimum-degree check | raise one node's core by 5 | `k-core-minimum-degree > 0` |
| a dropped node breaks the one-row-per-node check | remove one row | `k-core-one-row-per-node > 0` |
| a wrong shell size breaks the shell-size check | `shellSize + 1` | `k-core-shell-size-matches-node-table > 0` |
| a corrupted alive count breaks the definition check | `aliveNodeCount + 1` | `k-core-alive-count-matches-definition > 0` |
| a scope column that names the wrong scope is detected | rewrite `identityScope` | `k-core-scope-column-constant > 0` |
| the invariant pass reports zero violations on a clean build | none | all fifteen zero, list matches `CheckNames` |

The clean-build test is the counterpart: a check that always fires is as useless
as one that never fires.

## 6. Requirements, and where each is met

**Scopes stay separate (C1).** Both scopes read `CanonicalTables.researcherNodes`
— every resolved **and** provisional node — via `KCoreBuilder.nodePopulation`,
never the resolved-only slice. The resolved-only scope filters *that* population
by status and keeps edges whose endpoints are both resolved; the
including-provisional scope keeps everything. Neither result derives from the
other.

**An edge to a node outside the population is dropped** before degree counting,
because such an edge cannot contribute degree inside the scope.

**Nothing is collected.** The only driver reads are `count()` actions, min/max
aggregations, and one `take(1)` per scope for the maximum core number.

**Determinism.** The decomposition is a set operation at each threshold, so it
does not depend on partition count; a test builds at 1 and 7 partitions and
compares every node.

**Configuration validated before any job runs.** A non-positive partition count,
a non-positive iteration bound, and a blank checkpoint directory are each
rejected, with a test apiece.

## 7. RR compliance

| Risk | How S8 is affected |
|---|---|
| **RR1** | Every figure in this report is from a synthetic fixture or from the local fixture set. No scale, cluster or "at scale" claim is made. |
| **RR9** | The three graphs here are hand-drawn in the test process and are **not data**. They are never counted and never cited as a run. |
| **RR3/RR5/RR6/RR8** | No identity-coverage, matcher-quality or gold-set number is computed, quoted or implied. The coverage block carries `coverage.source` and the Phase 5 pair counts unchanged so a reader can see which population it describes. |
| **RR4** | Work identity is untouched: S8 consumes researcher nodes and coauthorship edges only. |
| **M2** | No `1.0/1.0` appears anywhere in the S8 artefacts. |

## 8. What a passing run does and does not establish

It establishes that the peeling is exact on four graphs whose answers are
computable by hand, that the survivor bookkeeping is asserted against a
measurement, and that the fifteen checks can both pass and fail.

It does **not** establish anything about the real Phase 6 graph's core structure:
that is S12's local run. It does **not** establish that a core number means
anything about collaboration quality — it does not, and §2 says so.

## 9. Gate evidence

`docs/agent-runs/phase-06/raw/S8-gate-run-01-markers.md`, filled from the run's
own artifacts.

**This is not cross-model validation.** Implementer and reviewer are the same
`deepseek-flash` family.
