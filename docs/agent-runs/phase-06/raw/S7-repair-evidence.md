# S7 — repair evidence and run ledger

This file records the `s7-gate-run-02` contamination finding, the B1–B3 repairs and
their verification, and the run ledger. It is written before `s7-gate-run-03`
completes; the gate-03 section is filled from that run's own artifacts, not from
memory.

Environment for every command:

```bash
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
```

Spark is Scala 2.12.21 only, so every Spark invocation pins `++2.12.21`.

---

## 1. Finding — `s7-gate-run-02` was contaminated and then overwritten

This must be stated before any PASS claim, because it invalidates one.

`s7-gate-run-02` was launched at `2026-11-03T18:55:43Z` and reported `PASS` with a
wrapper line stamped `18:55:43.080Z`. While inspecting its artifacts afterwards,
two independent problems were found.

### 1.1 A concurrent build overlapped the run

`ps` showed a live process:

```
2311795  ...  sbt-launch.jar check
TZ=UTC ps -o lstart= -p 2311795
Tue Nov  3 18:56:35 2026
```

Its parent was `bash scripts/build/check.sh` (PID 2311790), started at
**`18:56:35Z`** — 52 seconds after `s7-gate-run-02` began and 4 minutes before it
ended. Two `sbt check` builds therefore ran against the same target tree.

This is the exact failure the work order forbids, and it is the second
occurrence of the same class: a guard that self-matches its own command line.

### 1.2 The run id was reused and the evidence replaced

`s7-gate-run-02` no longer contains the run that stamped `18:55:43`. Its current
contents are a **later** run:

| Artifact | Value now | Value reported at the time |
|---|---|---|
| `start-utc.txt` | `2026-11-03T18:55:43Z` | `18:40:53Z` |
| `end-utc.txt` | `2026-11-03T19:00:37Z` | `18:55:43Z` |
| `full-console.lines` | `390197` | `390670` |
| `full-console.sha256` | `7f9298131d8837a54ca7c75262e907859c262cdd7805fb44590a967200653387` | `fd85cfeba3bc737b36302be84af4674aba6414805eac64e5bd1a930acd1fdd55` |
| `wrapper-lines.txt` | `PASS ... recorded_at=2026-11-03T19:00:37.092Z` | `recorded_at=18:55:43.080Z` |

The wrapper's own `mkdir -p` does not clear the directory, so a second invocation
with the same run id overwrote every artifact in place. The evidence I cited for
the first `PASS` no longer exists under that name.

**Consequence: `s7-gate-run-02` cannot be cited as evidence for anything.** It is
retained on disk unchanged, and both of its states are recorded above.

### 1.3 Both markers were rewritten by the later run

`marker-after.txt` in `s7-gate-run-02` captured four lines rather than two,
because a second marker write occurred during the run:

```
.github/.last-test-run  2026-11-03 12:55:43.073895514 -0600     1
.claude/.last-test-run  2026-11-03 12:55:43.083356447 -0600     1
.github/.last-test-run  2026-11-03 13:00:37.088342794 -0600     1
.claude/.last-test-run  2026-11-03 13:00:37.088342794 -0600     1
```

Both markers currently read `recorded_at=2026-11-03T19:00:37.092Z` and are
byte-identical. Section 1.2 explains the second pair; §1.1 explains why the first
pair is not trustworthy either way.

---

## 2. `s7-gate-run-03` — the authoritative run

Launched only after the tree was proven idle.

### 2.1 Pre-gate idle proof

Printed immediately before launch, at `2026-11-03T19:12:33Z`:

```
PRE_GATE_SBT=0
PRE_GATE_CHECK=0
```

The stray build from §1.1 was terminated first (`kill 2311795`), and
`pgrep -cf 'sbt-launch\.jar'` returned `0` before the gate started.

### 2.2 Gate result

- window `2026-11-03T19:12:40Z` → `2026-11-03T19:27:56Z`
- exit code `0`
- console `388855` lines, SHA-256
  `161d3d92f9839c36f7123e6378f109eb9b8241cfb7b504ce4af7adfc18604f8c`
- `[error]` lines `0`
- wrapper `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-03T19:27:56.370Z)`
- `wrapper-lines.count=1`, `extraction ok: rc=0`
- markers identical, both `status=PASS` at `19:27:56.370Z`
- zero sources modified after gate end

Totals, verbatim from `totals.txt`:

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

S7 suite, ANSI-stripped from `full-console.log`:

```
Test run dev.scholarchain.spark.BridgeDetectionSpec finished: 0 failed, 0 ignored, 29 total 121.121s
```

### 2.3 Direct verification

| Check | Result |
|---|---|
| `.github` vs `.claude` marker | `IDENTICAL` |
| sources newer than `2026-11-03T19:27:56` | `0` |
| `sbt-launch.jar` processes after the run | `0` |

---

## 3. B1 — the invariant compared a derivation with itself

### 3.1 Defect

`bridge-score-null-iff-degree-zero` was written as a comparison between
`bridgeDefined` and the nullness of `bridgeScore`. Both are produced by the same
`when(degree > 0, ...).otherwise(null)` expression in
`ParticipationCoefficient`, so the check could only ever agree with itself. It
could not fail, and a corrupted `degree` alone would not have been detected.

This was the third occurrence of the shape in Phase 6, and it appeared in the
very check written to prevent it.

### 3.2 Repair

`BridgeInvariants.scala:133-138` now reads the `degree` column directly and
compares it against the score's null status:

```scala
val nullIffZero = bridge
  .filter(
    ((col("degree") === 0L) && col("bridgeScore").isNotNull) ||
      ((col("degree") > 0L) && col("bridgeScore").isNull)
  )
  .count()
```

Neither side is derived from the other: `degree` is an aggregate over neighbour
counts, and the score's nullness is the branch taken by the scoring expression.

### 3.3 Mutation tests

Two tests in `BridgeDetectionSpec` require the check to fire, so a regression
makes the suite fail rather than pass:

| Test | Corruption | Required outcome |
|---|---|---|
| degree-only | rewrite `degree` on one node, leaving its score intact | `bridge-score-null-iff-degree-zero` returns a non-zero count |
| score-nullability-only | null a positive-degree node's `bridgeScore` | the same check returns a non-zero count |

Each also asserts that the uncorrupted scope reports zero violations, so the
check is not simply always-firing.

---

## 4. B2 — no test asserted a non-zero coefficient from production code

### 4.1 Defect

Every bridge test either used an undefined score or compared the implementation
with itself. No test required production code to return a non-zero participation
coefficient, so the arithmetic was never exercised against an independently
computed value.

My earlier report also stated a star fixture yields `0.5`. It does not:
`1 − ((1/4)² + (1/4)² + (1/4)² + (1/4)²)` is `1 − 4/16 = 0.75` for four equal
single-neighbour communities, and a node with shares `1/4` and `1/4` leaves
`1 − (1/16 + 1/16) = 0.875`. `0.5` requires two equal shares of `2/4`.

### 4.2 Repair

`ParticipationCoefficient.scoreMembership` was added so tests drive the
production scoring path rather than a reimplementation.

### 4.3 The deterministic two-community fixture

Membership and edges are both synthetic and fixed:

| Node | Community | Neighbours | `k_i` |
|---|---|---|---|
| `hub` | `CA` | `a1`, `a2`, `b1`, `b2` | 4 |
| `a1` | `CA` | `hub` | 1 |
| `a2` | `CA` | `hub` | 1 |
| `b1` | `CB` | `hub` | 1 |
| `b2` | `CB` | `hub` | 1 |
| `lone` | `CL` | none | 0 |

Edges: `hub–a1`, `hub–a2`, `hub–b1`, `hub–b2`.

**Every neighbour-community count is accounted for.** For `hub` the two
communities partition its four neighbours exactly:

```
k_CA = 2   (a1, a2)
k_CB = 2   (b1, b2)
k_CA + k_CB = 4 = k_hub      <- sum of k_ic equals the degree
```

so the shares are `2/4` and `2/4`, and:

```
P_hub = 1 − ((2/4)² + (2/4)²)
      = 1 − (0.25 + 0.25)
      = 1 − 0.5
      = 0.5
```

For a leaf such as `a1`, all of its single neighbour lies in one community,
`k_CA = 1`, `k_i = 1`, so:

```
P_a1 = 1 − (1/1)² = 1 − 1 = 0.0
```

The test asserts `communityNeighbourShareSquaredSum == 1.0` for the leaf and then
`bridgeScore == 0.0`, so the `0.0` is computed from the sum rather than written
down as a literal.

For `lone`, `k_i = 0`, so the score is `null` and `bridgeDefined` is false. The
aggregate counts for this node are zero, not null: no neighbour means no
neighbour-community, so `distinctNeighbourCommunities = 0` and
`crossCommunityDegree = 0`.

### 4.4 Assertions

| Assertion | Value |
|---|---|
| `hub.degree` | `4` |
| `hub.distinctNeighbourCommunities` | `2` |
| `hub.crossCommunityDegree` | `2` |
| `hub.communityNeighbourShareSquaredSum` | `0.5` |
| `hub.bridgeScore` | `0.5` (`1e-9`) |
| `a1.communityNeighbourShareSquaredSum` | `1.0` |
| `a1.bridgeScore` | `0.0` (`1e-9`) |
| `lone.degree` | `0` |
| `lone.bridgeScore` | `null` |
| `lone.bridgeDefined` | `false` |

A separate test asserts `Σ_c k_ic == degree` for every node in both scopes, so
the partition identity holds under the real Phase 6 input as well as the fixture.

---

## 5. B3 — the tie-break differential test derived its expectations from the code under test

### 5.1 Defect

The `LabelPropagationTieBreak` harness documented a support table that had been
read off the harness's own output, then asserted the implementation matched it.
That is a tautology. The tie was also described as two-way when it is three-way.

### 5.2 Repair

`support(node, labels)` is public and the rule is stated explicitly:

```
support(n, L) = (1 if L == label(n) else 0) + |{u ∈ neighbours(n) : label(u) == L}|
```

The round-1 support vectors were re-derived independently in Python for the same
fixture and then written into the table:

| Node | Support |
|---|---|
| `m` | `{a: 1, bridge: 1, m: 1}` |
| `bridge` | `{bridge: 1, m: 1, z: 1}` |
| `z` | `{b: 1, bridge: 1, z: 1}` |
| `a` | `{a: 1, m: 1}` |
| `b` | `{b: 1, z: 1}` |

`bridge` ties across three labels, not two — this is the correction. The test
asserts the support vectors themselves, and then asserts the two update rules
produce:

```
smallest -> {m: a, a: a, z: b, b: b, bridge: bridge}
largest  -> {m: m, a: m, z: z, b: z, bridge: z}
```

---

## 6. M2, M3, M5

| Finding | Repair |
|---|---|
| **M2** | `distinctNeighbourCommunities` is derived from the same grouped frame as `crossCommunityDegree`; the scaladoc now says so instead of implying independence. |
| **M3** | `BridgeDetection.release()` unpersists all six cached tables plus coverage, with scaladoc recording the S11/S12 obligation to call it. Six tables: three per scope (bridge, participation, community pairs) across two scopes. |
| **M5** | The join scaladoc said "shuffle join"; the joins use the shared `nodeId` key. Corrected. |

---

## 7. Run ledger

Retained, nothing deleted.

| Run | Window (UTC) | Result | Status |
|---|---|---|---|
| `s7-spec-01` | — | compile failure, `private[bridge]` | historical |
| `s7-spec-02` | — | `AMBIGUOUS_REFERENCE: nodeId` | historical |
| `s7-spec-03` | — | `Failed: Total 1`, null aggregate | historical |
| `s7-spec-04` | — | `Failed: Total 25, Failed 1` | historical |
| `s7-spec-05` | — | PASS, 25 tests | superseded by the repairs |
| `s7-spec-06` | — | compile failure, missing `CommunityScopeEdges` import | historical |
| `s7-spec-07` | — | PASS, 29 tests | focused, not a gate |
| `s7-gate-run-01` | `17:37:20` → `18:04:23` | PASS, 153 tests, S7 suite 25 | **superseded** (predates B1–B3) |
| `s7-gate-run-02` | overwritten; see §1 | contaminated, then replaced | **not citable** |
| `s7-gate-run-03` | `19:12:40` → `19:27:56` | PASS, 157 tests, S7 suite 29 | **authoritative** |

A focused `s7-spec-07` pass is not a gate. Only `scripts/build/check.sh` may write
the markers, and only a clean gate run supports a PASS claim.
