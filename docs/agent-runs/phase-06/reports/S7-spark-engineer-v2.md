# S7 — bridge detection on the coauthorship graph (spark-engineer)

Order: **S7**, `docs/agent-runs/phase-06/work-order.md` routing table
("`bridge/`: one documented bridge measure + `ParticipationCoefficient` +
directly-connected community count; parameters and approximation recorded"),
depending on **S6**.

**STATUS: round-2 repairs applied; review round 2 is outstanding.**

> **Superseding note (2026-11-03).** After this report was written, review round 2
> returned **MJ-1**: several invariants compared two columns of the frame the
> bridge had just computed, and could not fail. That finding is repaired in
> `raw/S7-MJ1-repair.md`, which supersedes this file wherever the two disagree.
> The concrete differences a reader must know before citing this report:
>
> - the S7 suite is **46 tests**, not 29;
> - the invariant list is **22 checks**, not 16; one check was removed and
>   seven were added (§2.3 of the repair record);
> - `BridgeDetection.release()` now unpersists **eight** frames, not six,
>   because `ScopedBridges` carries the scope's edge table;
> - `isCommunityBoundaryNode` is `false`, not null, for a degree-zero node;
> - the gate of record is `s7-gate-run-06`, not run-03.
>
> The text below is retained unaltered as the record of what was true when it
> was written.

The first review of this order returned **REJECT** with three blocking findings
and five major. All three blocking findings were real, and two of them are the
exact failure modes I had claimed to avoid: an invariant that compared a
derivation with itself, and a differential test whose "hand-derived" expectations
had been read off the code under test. §4 records the repairs.

During this work a **contaminated gate run and a reused run id** were found
(§6.1). The earlier `s7-gate-run-02` PASS cannot be cited.

---

## 1. Files added

`modules/spark/src/main/scala/dev/scholarchain/spark/bridge/`:

| File | Responsibility |
|---|---|
| `BridgeSchemas.scala` | Four explicit schemas: bridge, participation, community-pair, coverage. Nothing inferred. |
| `BridgeConfig.scala` | Window, partition count, high-bridge threshold, coverage; `problems` / `requireValid`. Publishes `MeasureName`, `MeasureLimitation`, `PolicyVersion`. |
| `ParticipationCoefficient.scala` | `P_i = 1 − Σ_c (k_ic/k_i)²` from S6's membership joined to the scope's own edges. Publishes `Rule`, `UndefinedRule`, `neighbourCommunityCounts`, `scoreMembership`. |
| `BridgeScores.scala` | Builds both scopes: bridge table, participation table, community-pair table, coverage block. Runs the invariant pass before returning. |
| `ScopedBridges.scala` | `ScopedBridges`, `BridgeDetection`, scope-qualified table names, `release()`. |
| `CommunityScopeEdges.scala` | Delegates the scope predicate to `LabelPropagation.inScopeEdgeFilter`. |
| `BridgeCounters.scala` | Eight measured counters and two identities. |
| `BridgeInvariants.scala` | Fifteen named checks. |
| `BridgeDetectionSpec.scala` (test) | **29 tests** |
| `LabelPropagationTieBreak.scala` (test) | The deferred differential harness (§7) |

---

## 2. The measure, and what it is not

For each researcher node `i` in a scope:

```
P_i = 1 − Σ_c (k_ic / k_i)²
```

`k_ic` is the number of `i`'s distinct in-scope neighbours in community `c`, and
`k_i = Σ_c k_ic` is its in-scope degree. This is the participation coefficient of
Guimerà and Amaral (2005).

**The counts partition the degree.** Every neighbour of `i` lies in exactly one
community, so `Σ_c k_ic = k_i` always. A build where the sum disagrees with the
degree is arithmetically broken, and a test asserts the identity for every node in
both scopes.

**What it is not.** It does **not** test whether removing a node or edge
disconnects the graph. That would be a per-edge connectivity computation, which
this order does not perform. The distinction is recorded in
`BridgeConfig.MeasureName`, `BridgeConfig.MeasureLimitation` (asserting it is
"NOT a structural bridge test"), and the coverage table's `measureLimitation`
column. Two tests assert the constant says so.

The two notions can disagree in both directions:

- an articulation point whose neighbours all lie in one community — low `P_i`,
  genuine bridge;
- a node with neighbours spread over several communities but alternative paths
  available — high `P_i`, not a bridge.

**Degree-zero nodes are undefined, not zero.** `k_i = 0` divides by zero. Such a
node is published with `bridgeScore = null` and `bridgeDefined = false`, counted
as `bridge-undefined-degree-zero`. Writing `0.0` would claim "keeps all
collaboration inside one community", which is false for a node with none.

---

## 3. Worked arithmetic

Two fixtures, both with every neighbour-community count shown. These are the
numbers the tests assert.

### 3.1 Two-way split at degree four

Edges `hub–a1`, `hub–a2`, `hub–b1`, `hub–b2`; `a1`, `a2` in `CA`, `b1`, `b2` in
`CB`, `hub` in `CA`.

```
hub:  k_CA = 2   (neighbours a1, a2)
      k_CB = 2   (neighbours b1, b2)
      Σ k_ic = 2 + 2 = 4 = k_hub        <- the whole degree is accounted for

P_hub = 1 − ((2/4)² + (2/4)²)
      = 1 − (0.25 + 0.25)
      = 1 − 0.5
      = 0.5
```

A leaf, `a1`, has one neighbour, in `CA`:

```
a1:   k_CA = 1,  k_a1 = 1,  Σ k_ic = 1
P_a1 = 1 − (1/1)² = 0.0
```

The test asserts `communityNeighbourShareSquaredSum == 1.0` and then
`bridgeScore == 0.0`, so the zero is computed rather than written as a literal.

An isolated node, `lone`, has `k = 0`: score `null`, `bridgeDefined = false`, and
its aggregate counts are **zero, not null** — no neighbour means no neighbour
community.

### 3.2 A three-way split at degree four

Shares `2/4`, `1/4`, `1/4`:

```
Σ k_ic = 2 + 1 + 1 = 4 = k

P = 1 − ((2/4)² + (1/4)² + (1/4)²)
  = 1 − (0.25 + 0.0625 + 0.0625)
  = 1 − 0.375
  = 0.625
```

### 3.3 The correction to my earlier claim

My first report said a star fixture yields `0.5`. It does not. A hub with four
neighbours in four *distinct* communities has shares `1/4` each:

```
P = 1 − 4·(1/4)² = 1 − 4/16 = 0.75
```

`0.5` requires two equal shares of `2/4`, which is §3.1. The earlier figure was an
arithmetic error and is superseded.

---

## 4. Review round 1 — findings and repairs

### 4.1 B1 — the null-iff-zero invariant compared a derivation with itself

**Finding.** `bridge-score-null-iff-degree-zero` compared `bridgeDefined` with the
nullness of `bridgeScore`. Both come from the same
`when(degree > 0, ...).otherwise(null)` expression, so the check could only agree
with itself. It was unfalsifiable.

**Repair.** `BridgeInvariants.scala:133-138` reads the `degree` column directly:

```scala
val nullIffZero = bridge
  .filter(
    ((col("degree") === 0L) && col("bridgeScore").isNotNull) ||
      ((col("degree") > 0L) && col("bridgeScore").isNull)
  )
  .count()
```

**Verification.** Two mutation tests require the check to fire, and each also
requires the clean scope to report zero:

| Test | Corruption | Required |
|---|---|---|
| degree-only | rewrite `degree` on one node, leave its score intact | non-zero violation count |
| score-nullability-only | null a positive-degree node's score | non-zero violation count |

### 4.2 B2 — no test asserted a non-zero coefficient from production code

**Finding.** Every test used either an undefined score or a comparison of the
implementation with itself. The arithmetic was never checked against an
independently computed value.

**Repair.** `ParticipationCoefficient.scoreMembership` exposes the production path
so the test drives it directly. The fixture is §3.1, deterministic and synthetic.

**Verification.** Asserted from production output: `hub.degree = 4`,
`distinctNeighbourCommunities = 2`, `crossCommunityDegree = 2`,
`communityNeighbourShareSquaredSum = 0.5`, `bridgeScore = 0.5`; `a1` share sum
`1.0` and score `0.0`; `lone` degree `0`, score `null`, `bridgeDefined` false.
A separate test asserts `Σ k_ic = degree` for every node in both scopes.

### 4.3 B3 — the differential test derived its expectations from the code under test

**Finding.** The support table for the round-1 tie had been read off the harness's
own output, then asserted against the implementation. The tie was also described
as two-way when it is three-way.

**Repair.** `support(node, labels)` is public, the rule is stated explicitly,

```
support(n, L) = (1 if L == label(n) else 0) + |{u ∈ neighbours(n) : label(u) == L}|
```

and the vectors were re-derived independently before being written down:

| Node | Support |
|---|---|
| `m` | `{a: 1, bridge: 1, m: 1}` |
| `bridge` | `{bridge: 1, m: 1, z: 1}` |
| `z` | `{b: 1, bridge: 1, z: 1}` |
| `a` | `{a: 1, m: 1}` |
| `b` | `{b: 1, z: 1}` |

`bridge` ties across **three** labels. The test asserts the support vectors, then
the outcomes: smallest → `{m: a, a: a, z: b, b: b, bridge: bridge}`; largest →
`{m: m, a: m, z: z, b: z, bridge: z}`.

### 4.4 Major and minor

| Finding | Repair |
|---|---|
| **M2** | `distinctNeighbourCommunities` is derived from the same grouped frame as `crossCommunityDegree`; scaladoc now says so. |
| **M3** | `BridgeDetection.release()` unpersists all six cached tables plus coverage, with the S11/S12 obligation recorded. Six = three tables × two scopes. |
| **M5** | Join scaladoc said "shuffle join"; the joins use the shared `nodeId` key. Corrected. |

---

## 5. Requirements, and where each is met

**Scopes stay separate (C1).** Each scope is scored from its own membership and
edges; every row carries `identityScope`. Two tests assert no row crosses scopes,
that the resolved-only table holds zero provisional rows while the
including-provisional table holds exactly two.

**The edge set is S6's.** `CommunityScopeEdges.of` delegates to
`LabelPropagation.inScopeEdgeFilter`, so the rule is not restated.

**Bridging edges are reused.** The community-pair table derives from
`ScopedCommunities.crossEdges`; a test asserts `bridgingEdgeCount` equals its row
count, and another that the pair-frame sum equals the same figure.

**Nothing is collected.** Every step is a `DataFrame` transformation or
aggregation; the driver reads only `count()` and single-row `agg(...).take(1)`.

**Determinism.** The coefficient is integer counts over a key set, so it cannot
depend on shuffle width; a test builds at 1 and 7 partitions and compares every
node, using `Vector`s because MUnit compares `Array`s by reference.

**Configuration validated before any job runs.** `BridgeConfig.requireValid`
rejects a non-positive partition count and a threshold outside `(0, 1]`.

---

## 6. Gate evidence

### 6.1 Two runs are not citable

**`s7-gate-run-02` was contaminated and then overwritten.** A live
`sbt-launch.jar check` process started at `18:56:35Z`, 52 seconds after the run
began, so two builds shared the target tree. The run id was then reused: the
directory's artifacts now describe a later run (`18:55:43Z` → `19:00:37Z`, 390197
lines, SHA `7f929813…`) and no longer contain the run whose SHA I first reported.
Full detail in `raw/S7-repair-evidence.md` §1.

**`s7-gate-run-01` is superseded.** It passed with 153 tests and a 25-test S7
suite, but predates the B1–B3 repairs, so it says nothing about the repaired code.

### 6.2 Authoritative run — `s7-gate-run-03` PASS

Launched `2026-11-03T19:12:40Z` after printing `PRE_GATE_SBT=0` and
`PRE_GATE_CHECK=0`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-03` → `bash scripts/build/check.sh` (no arguments, no flags) |
| Window (UTC) | `2026-11-03T19:12:40Z` → `2026-11-03T19:27:56Z` |
| Exit code | **`0`** |
| Console | `388855` lines, SHA-256 `161d3d92f9839c36f7123e6378f109eb9b8241cfb7b504ce4af7adfc18604f8c` |
| `[error]` / `==> X` | **`0`** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-03T19:27:56.370Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Markers | `.github` and `.claude` identical, both `status=PASS`, `recorded_at=2026-11-03T19:27:56.370Z` |
| S7 suite inside the gate | `0 failed, 0 ignored, 29 total 121.121s` |
| Sources newer than gate end | **`0`** |
| Concurrent build | **none** (one `sbt-launch.jar` process, `sbt=0` after) |

Per-project totals, verbatim from `totals.txt`, all `Failed 0`:

```
[info] Passed: Total 157, Failed 0, Errors 0, Passed 157
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
```

`157` is `sparkAnalytics`, up from `128` at S6 because the S7 suites were added.

The four tests added by the review repairs executed inside this gate — the count
is `29`, not the `25` of `s7-gate-run-01`. That is the evidence that the B1
mutation tests and the B2 end-to-end test are real and run, not merely present.

A green gate is **not** reviewer approval. Review round 2 remains outstanding, and
S8 stays blocked until it clears.
