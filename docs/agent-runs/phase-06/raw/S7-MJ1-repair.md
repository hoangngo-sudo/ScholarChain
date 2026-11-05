# S7 — review round 2 (MJ-1) hybrid repair

Record for the repair applied on 2026-11-03 after the round-2 review returned
findings against `bridge/`. Written by the orchestrator; the implementation
changes are in the files named below.

**This file supersedes** the parts of `reports/S7-spark-engineer-v2.md` and
`raw/S7-repair-evidence.md` that describe the *pre-repair* code. Both are kept
unaltered, because they record accurately what was true when they were written.
Where this file disagrees with them, this file governs.

---

## 1. What round 2 found (MJ-1)

The review's major finding was that a group of the "invariants" could not fail.
Each compared two columns of the frame the bridge itself had just computed:

| Old check | Why it could not fail |
|---|---|
| `participation-member-count-matches-membership` | Grouped the **bridge table** by `communityId` and compared that count with `participation.memberCount`, which is the same grouping of the same rows one step earlier. Both sides move together. |
| `participation-defined-count-matches-membership` | Compared against S6's `nodeDegree`/`crossCommunityDegrees`, a *different* predicate from the bridge's "has at least one distinct in-scope neighbour". It therefore reported an S6 normalisation difference as a bridge defect, and no test pinned it. |
| `bridge-neighbour-communities-not-exceeding-degree` | Compared `distinctNeighbourCommunities > degree`, two columns of the same scored frame, both derived from the same grouped aggregate. |
| `meanBridgeScore` / `maxBridgeScore` | Not checked at all. |

`bridge-row-per-node` and `bridge-node-identity-matches-membership` were
correct but weak: the first compared two *counts* of the same frame, so a
dropped-and-invented pair cancelled; the second was the only set comparison.

The review asked for a **hybrid**: rewrite each meaningful invariant to read an
input the bridge layer does not produce, delete the ones that cannot fail, and
add mutation tests that require each rewritten check to fire.

## 2. What changed

### 2.1 A new carrier: `ScopedBridges.scopeEdges`

`ScopedBridges` now carries the scope's own edge table — the one
`CommunityScopeEdges.of` produced and the coefficient was scored from.
`BridgeScores.buildScope` caches it alongside the three output tables, and
`BridgeDetection.release()` unpersists it, so the cache inventory is **eight
frames across both scopes**, not six.

This is what makes the new checks falsifiable. Without it, an invariant can only
see the bridge's output; with it, an invariant can rebuild the node facts the
coefficient claims to have used and compare.

### 2.2 Checks removed

| Removed | Reason |
|---|---|
| `participation-member-count-matches-membership` (old body) | Self-comparison. **Replaced in place** with an independent version under the same name — see §2.3. |
| `participation-defined-count-matches-membership` (old body) | Compared against a differently-defined S6 predicate. **Replaced in place.** |
| `bridge-neighbour-communities-not-exceeding-degree` | Two columns of the same frame. Its property is now stated by `bridge-partitioned-neighbour-bound` against the independent fold. Removed from `CheckNames` entirely. |

### 2.3 Checks added or rewritten

The check list went from **16 to 22**. Every added check reads the independent
node-fact fold (§2.4) or the scope's edge table.

| Check | Class | What it compares |
|---|---|---|
| `bridge-degree-matches-neighbour-count` | **independent** | `bridge.degree` and `bridge.crossCommunityDegree` against the distinct-neighbour counts of the scope's edge table joined to S6's labels. A node present on one side only is also a violation. |
| `bridge-partitioned-neighbour-bound` | **independent** | `distinctNeighbourCommunities` against the independent distinct-neighbour count and the scope's community count. |
| `participation-member-count-matches-membership` | **independent** | `memberCount` against S6's `membership` row count per community. |
| `participation-defined-count-matches-membership` | **independent** | `definedMemberCount` against the count of community members with at least one distinct in-scope neighbour, measured from the edge table. This is now the *same* predicate the coefficient uses, evaluated on the input. |
| `participation-max-score-matches-membership` | **(b) definition** | `maxBridgeScore` against the max over the community's defined members. |
| `participation-mean-score-matches-membership` | **(b) definition** | `meanBridgeScore` against the mean over the community's defined members. |
| `participation-member-score-consistency` | **independent** | A community with no defined member must publish **null** scores, not `0.0`; one with a defined member must publish values in `[0, 1]`. |
| `node-aggregate-edge-count-reconciles` | **independent** | `Σ_v degree(v) = 2 × |undirected in-scope pairs with both endpoints in membership|`. |
| `node-aggregate-cross-edge-reconciles` | **independent** | `Σ_v crossCommunityDegree(v) = 2 × |undirected bridging pairs|`. |

The **(b) definition** label is the review round 3 (S3/S4) convention: the check
derives from the published definition of the aggregate rather than from a second
measurement of the same quantity. It is labelled rather than presented as
independent corroboration, so no reader mistakes it for class (c) — and as that
earlier review established, **no identity in Phase 6 is class (c)**.

`bridge-row-per-node` is retained but is no longer the only population check: the
two node-aggregate checks above and the set difference in
`bridge-node-identity-matches-membership` carry the weight.

### 2.4 The independent node-fact fold

```text
scopeEdges                        the scope's undirected edge table (S6's predicate)
  -> directed                     both orientations, `distinct`
  -> x membership lookup          each neighbour's community
  -> x membership own             the node's own community
  -> groupBy(node)
       independentDegree          countDistinct(neighbour)
       independentCrossDegree     sum(neighbour community != own community)
       independentNeighbourCommunities  countDistinct(neighbour community)
  -> left join onto membership    ONE ROW PER MEMBERSHIP NODE, zeros filled
```

## 3. Two defects this repair surfaced in the production code

Both were found because the new checks fired on a build the old checks passed.
Neither is a test artefact.

### 3.1 `isCommunityBoundaryNode` was SQL-null for every degree-zero node

`(bridgeScore >= threshold)` evaluated a null score to **SQL null**, not
`false`. Every isolated node therefore carried a three-valued flag, and any
consumer doing `where(isCommunityBoundaryNode)` would silently drop it while
`where(!isCommunityBoundaryNode)` would also drop it.

Fixed in `ParticipationCoefficient.scoreMembership`:

```scala
when(col("degree") > lit(0L) && col("bridgeScore") >= lit(config.highBridgeThreshold), lit(true))
  .otherwise(lit(false))
```

A null coefficient cannot meet a threshold, so the flag is `false`. This is a
behaviour change, and the lone-node test asserts it directly.

### 3.2 The isolated node was absent from the independent fold

The directed edge fold produces a row only for a node that appears in at least
one edge. `hhh` has none, so it had no independent row, and the full outer join
reported it as **mismatched on both sides** — one violation per scope, which is
exactly the `...=2` the first run of the new checks printed.

Fixed by re-indexing the fold onto `membershipKeys` and coalescing the three
aggregates to `0`. "No edges" is `degree 0`, not "node absent".

The related trap, recorded because it cost a run: `sum(when(pred, 1).otherwise(0))`
over a group where `pred` never holds is **SQL null**, not `0`. Both aggregates
that can meet that case are coalesced at the point they leave the group.

## 4. Mutation tests

Each new check has a test that corrupts the input in the direction the check
claims to detect and requires the specific check to be non-zero. The corruption
is applied to the *input* side (the edge table) wherever the check reads the
input, so the test proves the check depends on the input rather than on the
output.

| Test | Corruption | Required |
|---|---|---|
| a dropped edge makes the degree-vs-neighbour-count check fire | remove one row from `scopeEdges` | `bridge-degree-matches-neighbour-count > 0` |
| a dropped edge breaks the node-aggregate edge count | same | `node-aggregate-edge-count-reconciles > 0` |
| an inflated neighbour-community count violates the partitioned bound | `distinctNeighbourCommunities = degree + 5` | `bridge-partitioned-neighbour-bound > 0` |
| a corrupted max score makes the max-aggregate check fire | rewrite one max | `participation-max-score-matches-membership > 0` |
| a corrupted mean score makes the mean-aggregate check fire | rewrite one mean | `participation-mean-score-matches-membership > 0` |
| a fabricated zero mean must be detected | `0.0` on a community with no defined member | consistency or mean check `> 0` |

The pre-existing mutation tests for the identity, scope, window, range,
null-iff-zero, flag-population, member-count, defined-count and cross-count
checks are retained and still pass.

## 5. Lone-node and empty-aggregate coverage

Round 2 asked for the missing lone-node assertions and empty-aggregate coverage.
Both are now explicit tests:

- **`an isolated node inside a populated scope keeps zero aggregates and a null score`**
  drives the real fixture in **both scopes** and asserts, for every degree-zero
  node: null score, `bridgeDefined = false`, `distinctNeighbourCommunities = 0`
  (integer zero, not null), share sum `0.0`, `crossCommunityDegree = 0`, and
  `isCommunityBoundaryNode = false`.
- **`the partition is empty exactly when the node population is empty`** asserts
  that an empty membership scores no nodes and that `sum()` over an empty frame is
  SQL null, which is the fact that forced the `coalesce` in the counters read.

## 6. Tie-break claim

Round 6c confirmed that the S6 tie-break test no longer claims to be a
differential test. **No claim about the tie-break is made in S7.** The two
`LabelPropagationTieBreak` tests in `BridgeDetectionSpec` exercise the harness
against independently derived support vectors and assert the fixed points; they
do not claim that the production rule was differentially compared, because it was
not. The S6 limitation stands: `LabelPropagation` exposes no injection point, and
a true differential proof of the production label propagation remains open.

## 7. What a passing run does and does not establish

A green `sparkAnalytics/Test/test` and a green `scripts/build/check.sh` establish
that the repaired code compiles, that the 46 S7 tests pass, and that the
invariants hold on the fixture. They do **not** establish that the checks are
exhaustive, and they do not establish that the coefficient is a structural bridge
measure — it is not, and both `BridgeConfig.MeasureLimitation` and the coverage
table say so.

**This is still not cross-model validation.** The implementer, the reviewer and
this repair are the same model family.
