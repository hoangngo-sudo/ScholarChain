# R1a — provisional researcher nodes for conflicted clusters (spark-engineer)

Order: `docs/agent-runs/phase-06/work-order.md`, routing row **R1a**
(`spark-engineer`, S1 change for human decision **D1(b)**).
Binding inputs: `docs/agent-runs/phase-06/decisions.md` **D1**, work-order
identity rules **1, 1a, 8, 9**, and `review-findings.md` finding **M2**.

STATUS: **COMPLETE**

## 1. What this order changed

A Phase 5 `identity-cluster` record with `conflicted = true` no longer means
"no node". Each member mention of such a cluster is now represented by exactly
one **provisional** researcher node, and every researcher node row carries an
explicit `identityStatus` from the closed set `resolved | provisional`. The
nodes are never merged with each other, never share an identity id, and their
ids derive from the mention they represent, so no new identity claim is
invented.

The two new counters required by the order are measured with Spark actions:

| Report name (work order) | Counter | Unit |
|---|---|---|
| `conflicted-cluster-no-claim` | `CanonicalCounters.conflictedClusterNoClaim` | clusters |
| `provisional-nodes-created` | `CanonicalCounters.provisionalNodesCreated` | nodes |
| — (added, per-status split) | `resolvedResearcherNodes` | nodes |
| — (added, total) | `researcherNodes` | nodes |
| — (added, exclusion) | `provisionalNodesSuppressedByResolvedClaim` | mentions |

The counter table in this module uses camelCase keys; the kebab-case names in
the work order are its report aliases, and `CanonicalCounters.asMap` documents
the mapping. The same convention already covers `conflictedClusterNoClaim`.

## 2. Files changed

Main (all under `modules/spark/src/main/scala/dev/scholarchain/spark/`):

```
model/IdentityStatus.scala           NEW   closed status set, plain vals (2.12)
model/Researcher.scala               EDIT  identityStatus field; companion with
                                           provisionalIdFor / provisional
graph/CanonicalSchemas.scala         EDIT  explicit non-nullable identityStatus
                                           column + row converter
graph/CanonicalTables.scala          EDIT  counters; provisionalResearchers and
                                           researcherNodes tables; frames
graph/CanonicalTablesBuilder.scala   EDIT  provisional-node construction,
                                           exclusion, counters
graph/AuthorshipValidator.scala      EDIT  three new checks, per-status counters,
                                           endpoint check widened to node table
```

Test (under `modules/spark/src/test/scala/dev/scholarchain/spark/`):

```
CanonicalTablesBuilderSpec.scala     EDIT  6 -> 8 tests (2 new, 4 updated)
AuthorshipValidatorSpec.scala        EDIT  3 -> 5 tests (2 new, 1 updated)
```

Nothing else was touched. Not edited: `CoauthorshipGraph.scala`,
`CoauthorshipSchemas.scala`, `CoauthorshipGraphBuilder.scala`,
`CoauthorshipInvariants.scala`, `CoauthorshipGraphBuilderSpec.scala`,
`CoauthorshipFixture.scala`, `Phase6Fixture.scala`, `build.sbt`, `project/**`,
`modules/core/**`, `modules/entity-resolution/**`, `modules/hadoop/**`,
`tests/**`, `.github/**`, `.claude/**`. The formatter touched only the seven
files listed above (evidence: mtime listing in
`raw/R1a-command-output.txt` §4).

## 3. Derivations (the two things a reader must be able to re-do by hand)

### 3.1 `identityStatus`

```
cluster.claimsIdentity  ==  !cluster.conflicted && cluster.identityId.isDefined
```

- `claimsIdentity` → **one** node, `identityStatus = "resolved"`, with
  `identityId` copied verbatim from the cluster. Unchanged from S1.
- `cluster.conflicted` → the cluster claims nothing; **each distinct member
  mention** becomes one node with `identityStatus = "provisional"`.
  `identityId` is the derived id of §3.2, `memberMentionIds = [thatMention]`,
  `memberCount = 1`, and `clusterId` records which conflicted cluster named the
  mention (provenance for a disputed mention, **not** an identity claim).
- A conflicted cluster that also carries an `identityId` is still treated as
  conflicted, because `claimsIdentity` requires `!conflicted`. No identity id
  from a conflicted cluster ever reaches a node.
- A mention already resolved by a single non-conflicted claim gets **no**
  provisional node (one mention must never have two nodes); it is counted in
  `provisionalNodesSuppressedByResolvedClaim`.
- A mention named by two conflicted clusters gets **one** node; the recorded
  `clusterId` is the lexicographically smallest naming cluster id, so the
  surviving row cannot depend on partition order.

No status is inferred from data: the column is written from the branch above and
is declared non-nullable in `CanonicalSchemas.Researcher`.

### 3.2 Provisional node id

```scala
Researcher.provisionalIdFor(mentionId) =
  StableId.of("provisional-researcher", Vector(mentionId))
```

The repository stable-id formula (`sch1:` + SHA-256 over a kind-prefixed,
length-prefixed field list) applied to the **mention id alone**. Consequences
that the tests rely on:

- the id can only encode the mention, so it cannot assert sameness with any other
  node — the only identity statement a provisional node makes is "this mention
  exists";
- the id kind is `provisional-researcher`, not `researcher`, and the idle kind is
  part of the hashed payload, so a derived id can never collide with a Phase 5
  identity id;
- the id is a pure function of the mention, so two rows derived from the same
  mention are identical — which is how duplicates are prevented in the builder
  and detected in the validator.

## 4. Fixture counts (exact, asserted)

| Fixture | clusters | conflicted | `provisional-nodes-created` | resolved nodes | survivor excludes |
|---|---|---|---|---|---|
| `Phase6Fixture` (disk, committed) | 2 | 1 (1 member) | **1** | 1 | — |
| in-memory A: one conflicted cluster, 3 members | 1 | 1 | **3** | 0 | — |
| in-memory B: `m1` in two conflicted clusters, `m2` conflicted + resolved | 3 | 2 | **1** | 1 | 1 suppressed |

On `Phase6Fixture` the node table therefore holds **2** rows
(`resolvedResearcherNodes=1`, `provisionalNodesCreated=1`,
`researcherNodes=2`), and `MentionFour` is represented by
`Researcher.provisionalIdFor(MentionFour)` with `clusterId = ClusterTwo`.

The two in-memory scenarios are built by `CanonicalTablesBuilderSpec` from
records constructed in the test process (RR9: synthetic, never counted as data).
They exist because the committed disk fixture carries a single-member conflicted
cluster and a signed Phase 5 record may not be rewritten to widen it.

## 5. Validator checks added

`AuthorshipValidator.validate` still **reports** and never throws. Three checks
are new and two existing checks were widened:

| # | Check | Assertion |
|---|---|---|
| 7 (new) | `researcher-identity-status-invalid` | every node row's `identityStatus` is non-null and in `IdentityStatus.values`; the detail prints the offending value and the closed set |
| 8 (new) | `provisional-node-mention-missing` | every provisional node's member mention exists in the mention table (`explode` on `memberMentionIds` then `left_anti` join) |
| 9 (new) | `provisional-node-duplicate-mention` | no mention is represented by more than one provisional node (`countDistinct(identityId) > 1` per mention) |
| 1 (widened) | `authored-edge-researcher-endpoint-missing` | a `RESEARCHER` endpoint must exist in `researcherNodes`, not in the resolved-only slice — so the check stays correct when R1b points edges at provisional nodes |
| 6 (widened) | `blank-stable-id` | now also covers `provisionalResearchers.identityId` |

Counters gained `researcher-resolved` and `researcher-provisional`;
`researcher` counts every node row, so the total is always reported next to its
split (identity rule 1a). `CounterNames` is updated to the same order.

Tests: `AuthorshipValidatorSpec."a provisional node whose mention is missing is
reported as a failure, not thrown"` and `…"an identity status outside the closed
set is reported as a failure, not thrown"`. Both assert the check name, a
`1 row(s)` detail with the offending id, and the counter movement; both call
`validate` and require it to return normally.

## 6. The seam (interim behaviour — read this before reading any S1 result)

**S1 now represents conflicted-cluster members as nodes; S2 still drops every
pair between them.** `AUTHORED` edges are unchanged by this order: a mention
belonging to a conflicted cluster keeps `authorKind = UNRESOLVED_MENTION` and
`authorId = mentionId`. Therefore:

- S2's rule "both endpoints must be resolved" still holds, `unresolvedEndpointDropped`
  is still 2 on the S2 fixture, and **no coauthorship edge is drawn from a
  provisional node yet**;
- S2's 12 tests pass **unchanged**, including `tables.researchers.count() == 4L`
  and `graph.counters.unresolvedEndpointDropped == 2L`. No S2 test file was
  edited (verified: `CoauthorshipGraphBuilderSpec.scala` still carries its
  01:26:43 mtime);
- consequently the 598 conflicted author pairs (RR3) are still absent from the
  graph. **S1 is not finished while S2 drops those pairs.**

R1b must: map provisional nodes into the coauthorship graph, mark
`identity-provenance = provisional | mixed` on such edges, keep "never from a
candidate pair alone", and report resolved-only and resolved+provisional values
separately (rule 1a). Until then no report may describe the coauthorship graph as
identity-complete, and no metric may be quoted as if provisional nodes were
already counted.

## 7. How D1 and rules 1 / 1a / 8 / 9 are now satisfied, and what is R1b's

| Requirement | R1a (this order) | Remaining (R1b) |
|---|---|---|
| Rule 1 — conflicted members are distinct nodes; no claim; ids from the mention; counters `conflicted-cluster-no-claim` + `provisional-nodes-created` | **Done.** k members → k nodes, never merged, ids derived from the mention, both counters measured by Spark actions | — |
| Rule 1a — explicit status on every node row; statuses never conflated in a node table, metric or ranking | **Done for the node layer**: non-nullable `identityStatus`, resolved / provisional / total counters reported together, export table = node table | Edges must carry both endpoint statuses, and metrics/rankings must report resolved-only and resolved+provisional separately (S3 and later) |
| Rule 8 — conflicts are not merges; equal-do-not-merge is not an edge veto; provisional edges need real `AUTHORED` evidence | **Done for "not merges"**: nothing is merged, no provisional node shares an identity id, and no provisional node is described as a real person | Provisional nodes must be *eligible* endpoints of an edge backed by a real work, marked `identity-provenance = provisional`, never from a candidate pair |
| Rule 9 — per-node counts with the coverage caveat and provisional nodes reported separately | **Done for the node layer**: the split is in the counters and the schema | Metrics must print the caveat and quote both values; S12/S14 must repeat it |
| D1 safeguard "do not present provisional relationships as verified matches" | **Done in code and comments**: `IdentityStatus`, `Researcher`, the builder and the validator all state that a provisional node says only "this mention exists and its identity is disputed" | Same obligation in the graph, in metrics and in the run report |
| D1 safeguard "keep resolved and provisional distinguishable in graph outputs and metrics" | **Node tables yes** | Edges, metrics, rankings — R1b and S3+ |
| D1 "report how unresolved identities affect counts/connectivity/rankings" | Not measurable yet: no provisional node reaches the graph | R1b measurement + S12 report |

## 8. Verification

| Command | Result |
|---|---|
| `sbt "++2.12.21" "sparkAnalytics/Test/test"` | **exit 0**, `Passed: Total 32, Failed 0, Errors 0, Passed 32` (S2 12 unchanged + `CanonicalTablesBuilderSpec` 8 + `AuthorshipValidatorSpec` 5 + `SparkSessionSmokeSpec` 3 + `Phase6WireFixtureSpec` 4) |
| `sbt "++2.12.21" "sparkAnalytics/Contract/test"` | **exit 0**; `modules/spark/src/contract/scala/` has no sources, so nothing was compiled or run — this is not evidence of a contract check passing |
| `sbt "sparkAnalytics/{Compile,Test,Contract}/scalafmt"` | exit 0; second pass after the counter rename; only the seven files of §2 were modified |
| `bash scripts/build/check.sh` | **exit 0**, `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T22:32:48.414Z)`; `verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=5,contract=0`; markers recorded by the wrapper, no source newer than the marker |

Raw output with exit codes, filters and the files-affected measurement:
`docs/agent-runs/phase-06/raw/R1a-command-output.txt`.

## 9. Deviations

1. **`CanonicalTables.researchers` stays the resolved-only slice.**
   `CanonicalTables` now exposes three researcher tables: `researchers`
   (`identityStatus = resolved` only, retained because S2's committed test reads
   `tables.researchers.count()` and this order may not edit an S2 test),
   `provisionalResearchers`, and `researcherNodes` — the union, which is **the**
   node table, is what `frames` exports, what the validator counts, and what
   every downstream order must read. `resolvedResearchers` is a documented alias
   of the narrow slice so the meaning is visible at a call site.
   *No other design satisfied both D1 and "all 28 existing tests pass without
   editing an S2 test".*
2. **A conflicted member that is also resolved gets no provisional node**, and
   the exclusion is counted (`provisionalNodesSuppressedByResolvedClaim`) rather
   than silent. One mention must not become two nodes; the resolved claim wins
   because it is the only thing that may create a person node.
3. **A member named by two conflicted clusters yields one node**, with the
   lexicographically smallest naming `clusterId`. The order allows either
   behaviour if stated and tested; the collapse is the one consistent with the
   id derivation, and it is tested.
4. **New fixtures live in the spec, not in `Phase6Fixture`.** `Phase6Fixture.scala`
   is outside this order's write scope, so the three-member and
   duplicate-member scenarios build `CanonicalInputs` from records constructed in
   the test process. No signed Phase 5 record was touched.
5. **Counter naming.** `provisionalNodesCreated` / `conflictedClusterNoClaim` are
   the camelCase counter keys; the kebab-case names in the work order are report
   aliases, documented on `CanonicalCounters.asMap`. The order's counter
   `provisional-nodes-created` therefore exists under its own name in `asMap`.
6. **Interim behaviour, not a defect:** authorship facts for provisional members
   keep `authorKind = UNRESOLVED_MENTION` (see §6). This is deliberate, to keep
   S2 green without editing it.

## 10. Residual risks (RR1-RR9) and M2

- **RR1**: every figure above comes from a local/standalone run over synthetic
  fixtures (Spark 3.5.8, `master=local[2]`, `shuffle.partitions=4`). No snapshot,
  corpus-scale or EMR claim is made.
- **RR3 / RR5 / RR6 / RR8**: untouched. No Phase 5 artefact is read, no
  threshold moves, no label is used, no matcher-quality number is computed. The
  396 accepted / 598 conflict / 475 unresolved coverage is quoted only as
  context for the phase, never re-derived.
- **RR4**: work nodes are still per source record; nothing here touches works.
- **RR7**: Phase 4 `CONFLICT_RECORDS` is not mentioned or combined with the
  Phase 5 conflict count.
- **RR9**: the new fixtures are synthetic and generated in the test process.
- **M2**: no gold-set artefact is read; `1.0/1.0` appears nowhere in this order's
  code, tests or evidence.

## 11. What remains for R1b

1. **Edges over provisional nodes.** Accept a provisional node as an endpoint
   when, and only when, a real work supports that authorship pair; mark the edge
   `identity-provenance = resolved | provisional | mixed` (both endpoint
   statuses), and never create an edge from an entity-resolution candidate pair.
   This is the change that will move `unresolvedEndpointDropped` and the emitted
   pair count on the S2 fixture, and it will therefore need updated S2
   expectations.
2. **Point `AUTHORED` author endpoints at provisional nodes** (a new
   `AuthorKind` value, decided in R1b), or derive the endpoint status in S2 —
   either way S1's `authorKind = UNRESOLVED_MENTION` interim must be replaced.
3. **Identity-provenance counters**: provisional-only and mixed pair counts,
   reported beside the resolved-only values (rule 1a).
4. **The review round-1 repairs that belong to R1b**, not to this order:
   **B1** (change inventory and report correction), **M1** (independent
   out-of-window measurement, job-level enforcement of the reconciliation
   identity, scaladoc/report correction), **m1** (equal-`edgeId` exclusion
   counted), **m2** (focused test additions: `require` guards, invalid window,
   `authoredEdgesWithoutWorkNode > 0`, snapshot-id truncation, `Left` branches,
   empty edge set, global `pairKey` ordering, invariants actually firing),
   **m3** (counter naming), **m4** (`1.0/1.0` labelling in the S2 report),
   **m5** (capture line counts).
5. **Do not** rebuild the node layer: the status column, the derivation, the
   counters and the validator checks are final for this scope.

## 12. Report-contract fields

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 R1a (S1 provisional nodes for human decision D1(b))
FILES CREATED: modules/spark/src/main/scala/dev/scholarchain/spark/model/IdentityStatus.scala
               docs/agent-runs/phase-06/reports/R1a-spark-engineer.md
               docs/agent-runs/phase-06/raw/R1a-command-output.txt
FILES MODIFIED: modules/spark/src/main/scala/dev/scholarchain/spark/model/Researcher.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalSchemas.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTables.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTablesBuilder.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/AuthorshipValidator.scala
                modules/spark/src/test/scala/dev/scholarchain/spark/CanonicalTablesBuilderSpec.scala
                modules/spark/src/test/scala/dev/scholarchain/spark/AuthorshipValidatorSpec.scala
COMMANDS RUN: sbt "++2.12.21" "sparkAnalytics/Test/compile"
              sbt "++2.12.21" "sparkAnalytics/Test/test"
              sbt "++2.12.21" "sparkAnalytics/Contract/test"
              sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"
              bash scripts/build/check.sh
TEST RESULTS: Passed: Total 32, Failed 0, Errors 0 (sparkAnalytics, 2.12.21);
              S2 suite unchanged at 12; no S2 test file edited
VALIDATION RESULTS: check.sh PASS (sbt exit 0, 2026-11-01T22:32:48.414Z);
                    no source newer than .github/.last-test-run;
                    contract scope exit 0 with no sources
ASSUMPTIONS: Counter keys are camelCase with kebab-case report aliases (existing
             convention). `researchers` is the resolved-only slice for the S2 seam;
             `researcherNodes` is the node table. A conflicted member already resolved
             by a non-conflicted cluster gets no provisional node.
RISKS: Conflicted pairs still produce no coauthorship edge until R1b, so the graph
       remains identity-incomplete (598 conflicted pairs, RR3). Metrics that read
       `researcherNodes` will see +1 provisional node on the S1 fixture and +2 on the
       S2 fixture; S3 must split by status.
MANUAL ACTION REQUIRED: none for this order; human review of the repaired S1/S2 scope
                       is required before S3 (work-order "Remaining human action").
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: R1b, then the re-verification gate run and review round 2
```
