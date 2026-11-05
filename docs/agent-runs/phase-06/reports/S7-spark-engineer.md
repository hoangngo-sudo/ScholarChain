# S7 — bridge detection on the coauthorship graph (spark-engineer)

Order: **S7**, `docs/agent-runs/phase-06/work-order.md` routing table
("`bridge/`: one documented bridge measure + `ParticipationCoefficient` +
directly-connected community count; parameters and approximation recorded"),
depending on **S6**.

**STATUS: COMPLETE — gate `s7-gate-run-01` PASS (exit `0`). Awaiting review.**

Four defects were found and repaired during this order (§3). All four were
latent code paths that had never executed, not carelessness in a single line.
No assertion was weakened and no expected value was invented.

---

## 1. Files added

`modules/spark/src/main/scala/dev/scholarchain/spark/bridge/`:

| File | Responsibility |
|---|---|
| `BridgeSchemas.scala` | Four explicit schemas: bridge, participation, community-pair, coverage. Nothing inferred. |
| `BridgeConfig.scala` | Window, partition count, high-bridge threshold, coverage; `problems` / `requireValid`. Publishes `MeasureName`, `MeasureLimitation`, `PolicyVersion`. |
| `ParticipationCoefficient.scala` | `P_i = 1 − Σ_c (k_ic/k_i)²` computed from S6's membership joined to the scope's own edges. Publishes `Rule` and `UndefinedRule`. |
| `BridgeScores.scala` | Builds both scopes: bridge table, participation table, community-pair table, coverage block. Runs the invariant pass before returning. |
| `ScopedBridges.scala` | `ScopedBridges`, `BridgeDetection`, scope-qualified table names. |
| `CommunityScopeEdges.scala` | Delegates the scope predicate to `LabelPropagation.inScopeEdgeFilter`. |
| `BridgeCounters.scala` | Eight measured counters and two identities. |
| `BridgeInvariants.scala` | Fifteen named checks. |

Tests:

- `modules/spark/src/test/scala/dev/scholarchain/spark/BridgeDetectionSpec.scala` — **25 tests**
- `modules/spark/src/test/scala/dev/scholarchain/spark/LabelPropagationTieBreak.scala` — the deferred differential harness (§6)

---

## 2. The measure, and what it is not

**What is computed.** For each researcher node `i` in a scope:

```
P_i = 1 − Σ_c (k_ic / k_i)²
```

`k_ic` is the number of `i`'s distinct in-scope neighbours in community `c`, and
`k_i = Σ_c k_ic` is its in-scope degree. This is the participation coefficient
of Guimerà and Amaral (2005).

**What it is not.** It does **not** test whether removing a node or an edge
disconnects the graph. That would be a per-edge connectivity computation, which
this order does not perform. The distinction is recorded in three places, so it
cannot be lost: `BridgeConfig.MeasureName`, `BridgeConfig.MeasureLimitation` (a
published constant asserting it is "NOT a structural bridge test"), and the
`measureLimitation` column of the coverage table. Two tests assert the constant
says so.

The two notions can disagree in both directions, and the scaladoc states both
cases explicitly:

- a node may be an articulation point while all its neighbours lie in one
  community — low `P_i`, genuine bridge;
- a node may have neighbours spread over several communities while alternative
  paths exist — high `P_i`, not a bridge.

**Degree-zero nodes are undefined, not zero.** A node with `k_i = 0` has no
participation coefficient: the formula divides by zero. It is published with
`bridgeScore = null` and `bridgeDefined = false`, and counted as
`bridge-undefined-degree-zero`. Writing `0.0` would claim "this node keeps all
collaboration inside one community", which is false for a node with none. The
invariant `bridge-score-null-iff-degree-zero` enforces the biconditional.

---

## 3. The four defects found, and what each actually was

### 3.1 `private[bridge]` blocked the test from the published definition

`neighbourCommunityCounts` — the function that computes `k_ic` — was
`private[bridge]`, so the spec in `dev.scholarchain.spark` could not call it.
**Repair:** made public. This is right on the merits rather than a convenience
for the test: `k_ic` *is* the definition the coefficient is built from, and a
caller reconstructing the coefficient elsewhere needs the same counts. The
scaladoc now says why it is part of the object's contract.

### 3.2 Ambiguous `nodeId` after three joins

`perNode`, `shareSquared` and `crossDegree` each carry a `nodeId`, so chaining
the joins produced `AMBIGUOUS_REFERENCE: Reference nodeId is ambiguous`.
**Repair:** drop each right-hand `nodeId` immediately after its own join, so no
two frames in scope carry the key at once. I then audited the remaining join in
`BridgeScores` — it joins on `Seq("communityId")`, which cannot be ambiguous.

### 3.3 `sum()` over an empty frame is null, and `getLong` throws

`Value at index 0 is null` at `BridgeScores.scala:131`. `sum(col(...))` returns
SQL `null` over an **empty** frame, not `0`. The resolved-only scope has no
cross-community edge at all — one community covers the whole connected
component — so the pair frame is empty and the aggregate was null.

**Repair:** read the value as `java.lang.Long` and map `null` to `0L`. This is
correct rather than merely defensive: the sum of no values is zero, so the total
is a measured zero, not a missing measurement. I audited `bridge/` for every
other driver-side scalar read and this was the only occurrence.

### 3.4 The partition-independence test compared `Array`s by reference

`assertEquals(a, b)` on two `Array`s built by `DataFrame.take` reported "arrays
have the same elements but different reference equality". **Repair:** `.toVector`
before comparing. The assertion still requires exact element equality on
`(researcherId, bridgeScore, degree)` between a 1-partition and a 7-partition
build, so nothing was relaxed.

### 3.5 The common cause

Defects 3.2 and 3.3 were both in code that had **never executed**: the builder
and its tests were written together and run only afterwards, so the first four
runs each uncovered the next latent fault in `beforeAll`. The lesson is to run a
minimal smoke test of the builder as soon as it compiles, before writing
assertions against it.

---

## 4. Requirements, and where each is met

**Scopes stay separate (C1).** Each scope is scored from its own membership and
its own edge set, and every row of every table carries `identityScope`. Two tests
assert no row of one scope appears in the other's table, and that the
resolved-only table holds zero provisional rows while the including-provisional
table holds exactly two.

**The edge set is S6's, not a restatement.** `CommunityScopeEdges.of` delegates
to `LabelPropagation.inScopeEdgeFilter`. A second copy of the scope rule would be
a second thing to keep in step, and the two would eventually diverge silently.

**Bridging edges are reused, never recomputed.** The community-pair table is
derived from `ScopedCommunities.crossEdges`, and a test asserts each scope's
`bridgingEdgeCount` equals that table's row count. A second test asserts the
pair-frame sum equals the same figure, so a dropped or duplicated pair row breaks
an identity rather than passing unnoticed.

**Nothing is collected.** Every step is a `DataFrame` transformation or
aggregation; the driver reads only `count()` and single-row `agg(...).take(1)`.

**Determinism.** The coefficient is computed from integer counts over a key set,
so it cannot depend on shuffle width; the partition-independence test builds at
1 and 7 partitions and compares every node.

**Configuration is validated before any job runs.** `BridgeConfig.requireValid`
rejects a non-positive partition count and a threshold outside `(0, 1]`; three
tests exercise rejection, including a window that disagrees with the community
result.

---

## 5. Gate evidence

**Gate `s7-gate-run-01` — `target/phase-06-spark/s7-gate-run-01/` — PASS.**

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-01` → `bash scripts/build/check.sh` (no arguments, no flags) |
| Start / end (UTC) | `2026-11-03T17:37:20Z` → `2026-11-03T18:04:23Z` |
| Exit code | **`0`** |
| Console | `388507` lines, SHA-256 `8379ebc20127d4bc3b1b344b379a56ecb0c44eab8a91663e479b37c7d704f4ce` |
| `[error]` / `==> X` | **`0`** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-03T18:04:23.521Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Markers | `.github` and `.claude` both `status=PASS`, `recorded_at=2026-11-03T18:04:23.521Z` |
| S7 suite inside the gate | `0 failed, 0 ignored, 25 total 424.687s` |
| Sources newer than gate end | `0` |

Per-project totals, all `Failed 0`; the `153` line is `sparkAnalytics`, up from
`128` because the 25 S7 tests were added.

**Sequential execution verified.** `PRE_GATE_SBT=0` was printed immediately
before the gate started, so no second sbt process was running.

**Failed runs retained, not deleted:**

| Run | Result | Cause |
|---|---|---|
| `s7-spec-01` | compile failure | `private[bridge]` |
| `s7-spec-02` | `AMBIGUOUS_REFERENCE: nodeId` | three joins each carrying `nodeId` |
| `s7-spec-03` | `Failed: Total 1` | `Value at index 0 is null` |
| `s7-spec-04` | `Failed: Total 25, Failed 1, Passed 24` | `Array` reference equality |
| `s7-spec-05` | **PASS**, `25 total` | — |

**One directory was deleted.** `target/phase-06-spark/s7-gate-run-01` was
previously created by a gate that raced a still-running spec (my queue guard
matched its own command line, so the gate started concurrently). That first
directory described no coherent tree state and was removed before this run. It is
disclosed here rather than silently cleared. This run reuses the same name and is
the only `s7-gate-run-01` that exists.

---

## 6. The deferred tie-break differential test (from review round 6c)

Review round 6b found the S6 tie-break test pinned a fixture outcome but never ran
a reversed rule; round 6c accepted that as a known limitation and deferred the
differential proof to S7. It is implemented here.

`LabelPropagationTieBreak` runs the same synchronous update rule twice — once
taking the smallest tied label, once the largest — over one graph:

```
m - a
m - bridge - z
z - b
```

`bridge` ties between `m` and `z` at round 1, so the comparator decides. The
expected divergence was worked out by hand **before** being asserted:

| Rule | After round 1 | At fixed point |
|---|---|---|
| smallest label | `m→a, a→a, z→b, b→b, bridge→bridge` | `{m,bridge,a}→a`, `{z,b}→b` |
| largest label | `m→m, a→m, z→z, b→z, bridge→z` | `{m,a}→m`, `{z,b,bridge}→z` |

Two tests assert both the divergence and its exact shape, so this is a genuine
differential test rather than a restatement. `LabelPropagationTieBreak` is a
reference implementation of the rule *family* in test scope, deliberately not the
production `LabelPropagation`, which hard-codes one rule and exposes no injection
point — a production algorithm should not take a flag that silently changes its
partition.

---

## 7. Carried forward (must appear in the S11/S12 reports)

- **C1 — resolved-only versus including-provisional scopes.** S7 scores both
  scopes separately and publishes separate tables. S11 must export them so a
  consumer cannot confuse them; S12 must report both.
- **C2 — bounded evidence and non-quadratic graph work.** S7 adds no unbounded
  collect and no all-pairs work. The coefficient needs `k_ic` per
  `(node, community)` pair, which is O(edges) in aggregation, not O(n²). S3's
  `collect_set`, S5's `collect_list` over path steps, and giant-team handling
  remain open.
- **E7 — checkpoint volume and evidence reliability.** S7 adds no iterative job
  and so no checkpoint of its own; it relies on S6's. The capture fragility is
  now fixed structurally (§5) and the runner is retained with a checksum.
- **n3 — work records are not distinct publications.** Unchanged by S7: the
  community-pair `jointPublicationCount` sums S2's per-edge counts and inherits
  S3's work-record semantics.
- **NIT-2 — negative-path coverage gaps.** S7 does exercise negative paths
  (corrupted degree, corrupted score, corrupted scope column, invalid configs,
  mismatched window), but the general gap is not closed.

**Known coverage limitation, stated rather than hidden.** In the resolved-only
fixture *every* node scores exactly `0.0`, because S6's partition puts the whole
connected component in one community — there is no boundary for the coefficient
to detect. That is the correct answer, and the spec says so. It also means the
fixture alone cannot distinguish a correct coefficient from a hard-coded zero.
The non-zero evidence is a synthetic star (`1 − (0.25 + 0.25) = 0.5`) and one
hand-worked `1 − (0.5625 + 0.0625) = 0.375`. A reviewer may reasonably judge that
insufficient; the correct remedy is a purpose-built two-community fixture, not a
weaker assertion.

---

## 8. Assumptions

- A participation coefficient is a measure of community-boundary spanning, not a
  cut test (stated in code, not implied).
- A degree-zero node's coefficient is undefined; `null` is the honest value.
- The fixture's single-community partition is a property of the fixture, not a
  defect in either S6 or S7.

## 9. Risks

- The non-zero coefficient rests on small synthetic examples (§7).
- `BridgeScores.orderAndCache` calls `.cache()` on three tables per scope without
  an explicit unpersist. At fixture scale this is irrelevant; at S11/S12 scale it
  is a memory consideration and must be revisited there.

## 10. Manual action required

None for S7.

## 11. Blocked on

`BLOCKED-ON code-reviewer` — review of S7 before S8 builds on it.

## 12. Next gate

**Review of S7** (`code-reviewer`, read-only), then **S8** (`core/KCore`), which
depends on S2 and is independent of S7.

**Phase 6 remains unapproved.** The human gate at S14 stands unchanged.
