# R1b — provisional endpoints, identity provenance, and the round-1 repairs (spark-engineer)

Order: `docs/agent-runs/phase-06/work-order.md`, routing row **R1b**.
Binding inputs: `decisions.md` **D1** (option (b), verbatim), work-order identity rules **1,
1a, 8, 9**, the "Review round 1 (S2) — disposition" table, and `review-findings.md` findings
**B1, M1, m1, m2, m3, m4, m5**. `M2` is decided (D1(b)); `M3` is scheduled for S11/S12 and is
out of scope here.

**STATUS: COMPLETE**

Every file was read from disk before its signatures were relied on. R1a's S1 node layer was
not rebuilt: the status column, the id derivation, the counters and the validator checks are
untouched.

---

## 1. Files changed

Main (`modules/spark/src/main/scala/dev/scholarchain/spark/graph/`):

```
CoauthorshipGraph.scala        EDIT  IdentityProvenance object; CoauthorEdge + 3 columns;
                                     CoauthorshipCounters rebuilt (measured pool, classes,
                                     provenance split, six identities, requireReconciled)
CoauthorshipSchemas.scala      EDIT  researcherAStatus, researcherBStatus,
                                     identityProvenance in the explicit schema and the row
CoauthorshipGraphBuilder.scala EDIT  endpoint mapping (resolved | provisional | none),
                                     provenance, measured pool, equal-edgeId counting,
                                     per-class predicates, loud identity enforcement
CoauthorshipInvariants.scala   EDIT  18 checks (was 12), endpoint check widened to the node
                                     table, provenance checks, counter-reconciliation check
```

Test (`modules/spark/src/test/scala/dev/scholarchain/spark/`):

```
CoauthorshipFixture.scala          EDIT  scenario doc, id-based line builders, a
                                         decided-pairs artefact, `createProvenance`,
                                         `createEmpty`
CoauthorshipGraphBuilderSpec.scala EDIT  12 -> 19 tests (7 new, 4 expectations moved)
```

Docs (this order's output):

```
docs/agent-runs/phase-06/reports/R1b-spark-engineer.md              NEW
docs/agent-runs/phase-06/raw/R1b-command-output.txt                 NEW
docs/agent-runs/phase-06/reports/S2-spark-engineer.md               PREPENDED erratum only
```

Not touched: `model/**`, `graph/CanonicalTables*.scala`, `graph/AuthorshipValidator.scala`,
`io/**`, `build.sbt`, `project/**`, `modules/core/**`, `modules/entity-resolution/**`,
`modules/hadoop/**`, `tests/**`, `.github/**`, `.claude/**`, any `target/phase-04*` or
`target/phase-05*` input, and `metrics.json` (never read).

## 2. Edge-row schema

`CoauthorshipSchemas.CoauthorEdge`, explicit and non-inferred; every column non-nullable.

| # | column | type | meaning |
|---|---|---|---|
| 1 | `pairKey` | string | `coauthor-edge` stable id over the canonical pair, window, policy |
| 2 | `researcherA` | string | lexicographically smaller endpoint id |
| 3 | `researcherB` | string | lexicographically larger endpoint id |
| 4 | **`researcherAStatus`** | string | `resolved` or `provisional` (identity rule 1a) |
| 5 | **`researcherBStatus`** | string | `resolved` or `provisional` |
| 6 | **`identityProvenance`** | string | `resolved` \| `provisional` \| `mixed` |
| 7 | `jointPublicationCount` | long | distinct supporting work ids inside the window |
| 8 | `firstCollaborationYear` | int | smallest supporting work year in the window |
| 9 | `lastCollaborationYear` | int | largest supporting work year in the window |
| 10 | `evidenceWorkIds` | array<string> | sorted, distinct, capped at `evidenceWorkIdLimit` |
| 11 | `evidenceSnapshotIds` | array<string> | sorted, distinct, capped at the same limit |
| 12 | `evidenceTruncated` | boolean | true when a cap was applied to either list |
| 13 | `observationCount` | long | in-window pair observations folded into the row |
| 14 | `policyVersion` | string | `phase-06-r1b-coauthorship-2` |
| 15 | `windowStartYear` | int | inclusive bound actually used |
| 16 | `windowEndYear` | int | inclusive bound actually used |

`IdentityProvenance` is a closed set in `CoauthorshipGraph.scala`:

```
resolved     both endpoints are resolved nodes: two Phase 5 identity claims
provisional  both endpoints are provisional nodes: two disputed mentions, NOT two researchers
mixed        exactly one resolved and one provisional endpoint
```

`IdentityProvenance.of(statusA, statusB)` is the single definition; the builder writes it and
`CoauthorshipInvariants` recomputes it from the two status columns and reports any disagreement
(`pair-identity-provenance-mismatch`). A `provisional` or `mixed` edge is **never** a verified
researcher-level match: it states that a real work shows those mentions authoring together,
which is a different and weaker statement. That sentence is in the `CoauthorshipGraph`
scaladoc, in `IdentityProvenance`, and in the fixture contract; no comment, scaladoc, report
line or test name in this order calls a provisional node a distinct real researcher.

**Endpoint mapping** (in `CoauthorshipGraphBuilder.build`), three cases and nothing else:

```
authorKind = RESEARCHER                                  -> authorId,      status resolved
authorKind = UNRESOLVED_MENTION and a provisional node
  for that mention exists in tables.provisionalResearchers -> that id,    status provisional
otherwise                                                -> no endpoint,   the fact is inert
```

S2 reads the provisional node from S1's table (`explode(memberMentionIds)` → `identityId`)
rather than re-deriving the id, so S1 remains the only owner of the derivation. An `AUTHORED`
fact with no endpoint can never contribute a pair; it is counted
(`authored-edges-without-endpoint-node`), never silently dropped.

**No edge from a candidate pair.** The builder never reads `decided-pairs`; `CanonicalInputs`
does not carry it. The suite proves it rather than asserting it: the provenance fixture writes
a real, decodable `decided-pairs` record for two mentions that share no work, reads it back
with `Phase5DecisionReader` (1 record, `UNRESOLVED`), and asserts the edge count is 3 and that
the candidate pair contributes 0 edges.

## 3. Counters, and the resolved / resolved+provisional split

Every counter is measured (`filter(predicate).count()` or `agg(sum(...))`); none is a
subtraction of others. Names are the kebab-case keys of `CoauthorshipCounters.asMap`, which is
sorted, so a manifest built from it is byte-stable.

**Main fixture**, window 2000-2026, `partitionCount = 3`, `evidenceWorkIdLimit = 4` — asserted
verbatim against `CoauthorshipCounters.render`:

```
additional-pair-work-facts=1
authored-edges-provisional-endpoint=2
authored-edges-read=16
authored-edges-without-endpoint-node=1
authored-edges-without-work-node=0
classified-pair-observations=11
conflicted-cluster-no-claim=1
distinct-pair-work-facts=6
equal-edge-id-pair-observations=0
equal-edge-id-self-pairs=0
equal-edge-id-unresolved-pairs=0
evidence-work-id-limit=4
identity-provenance-conflicts=0
in-window-pair-observations=7
out-of-window-dropped=0
output-partitions=3
pairs-emitted=5
pairs-emitted-mixed=0
pairs-emitted-provisional-only=1
pairs-emitted-resolved-only=4
repeat-pair-work-observations=1
self-pairs-dropped=2
shuffle-partitions=4
unresolved-endpoint-dropped=1
window-end-year=2026
window-start-year=2000
work-author-pair-observations=11
works-considered=7
year-unknown-dropped=1
```

**Narrow window 2001-2003** on the same tables: `unresolved-endpoint-dropped=1`,
`self-pairs-dropped=2`, `year-unknown-dropped=1`, `out-of-window-dropped=6`,
`in-window-pair-observations=1`, `distinct-pair-work-facts=1`,
`repeat-pair-work-observations=0`, `additional-pair-work-facts=0`, `pairs-emitted=1`
(resolved 1, provisional 0, mixed 0).

**Provenance fixture** (one work per provenance value): `authored-edges-read=7`,
`authored-edges-provisional-endpoint=4`, `works-considered=3`,
`work-author-pair-observations=5`, `equal-edge-id-pair-observations=1`,
`equal-edge-id-self-pairs=1`, `classified-pair-observations=4`, `self-pairs-dropped=1`,
`in-window-pair-observations=4`, `distinct-pair-work-facts=3`,
`repeat-pair-work-observations=1`, `additional-pair-work-facts=0`, `pairs-emitted=3`
(resolved 1, provisional 1, **mixed 1**).

**Resolved-only and resolved+provisional are both directly readable.** On the main fixture:

| figure | resolved-only | resolved + provisional |
|---|---|---|
| researcher nodes (S1 counters, asserted equal in the suite) | `resolvedResearcherNodes=4` | `researcherNodes=6` (`provisionalNodesCreated=2`) |
| emitted edges | `pairs-emitted-resolved-only=4` | `pairs-emitted=5` |
| edges touching a disputed mention | — | `pairs-emitted-provisional-only=1` + `pairs-emitted-mixed=0` = 1 |

No figure is offered only as a total: `pairs-emitted` is always printable next to its three
measured parts and `researcherNodes` next to `resolvedResearcherNodes` /
`provisionalNodesCreated`. `pairsEmittedWithProvisional` is a named *sum of two measured
counters* for reporting convenience, documented as such.

## 4. M1 — `out-of-window-dropped` is measured, and the identities can fail

What S2 did: `outOfWindowDropped = coauthorObservations - yearUnknownDropped -
inWindowObservations` and `pairsDeduplicated = inWindowObservations - pairsEmitted`. Both were
remainders, so the reconciliation identity was true for any input and a mis-specified in-window
predicate inflated `out-of-window-dropped` invisibly. The scaladoc claim "not a tautology" was
false.

What R1b does:

1. **A measured pool.** `work-author-pair-observations` = `Σ n(n−1)/2` over the authorship
   facts per work, computed by `groupBy(workId).agg(sum(factCount*(factCount−1)/2))` — from the
   facts, never from the pair join.
2. **One predicate per class, each its own count**, over the same classified frame:
   `unresolved-endpoint-dropped`, `self-pairs-dropped`, `year-unknown-dropped`,
   `out-of-window-dropped` (`year < start || year > end`), `in-window-pair-observations`
   (`year >= start && year <= end`). No class is the remainder of another.
3. **The collapse is measured too.** `repeat-pair-work-observations` = `Σ(occurrences−1)` over
   `(pair, work)` groups; `additional-pair-work-facts` = `Σ(jointPublicationCount−1)` over the
   emitted pairs. These replace `pairs-deduplicated`.
4. **Six identities are checked by the job.** `CoauthorshipCounters.identities` returns
   `(name, left, right)` for:

   ```
   pool                = classified + equal-edge-id-excluded
   pool                = unresolved + self + year-unknown + out-of-window + in-window
   in-window           = repeat + distinct-pair-work
   distinct-pair-work  = additional + emitted
   emitted             = resolved-only + provisional-only + mixed
   equal-edge-id       = self-excluded + unresolved-excluded
   ```

   Each side is a different measurement, so a disagreement is evidence. `build` calls
   `counters.requireReconciled()` before returning and throws `IllegalStateException` naming the
   broken identity and printing the whole counter line. It is no longer possible for a
   mis-classified build to be reported as a success.
5. **Why it is no longer algebraic.** With per-class predicates, a row that satisfies two
   predicates is counted twice and a row that satisfies none is counted nowhere; either way the
   pool identity breaks. That is precisely the failure S2 could not see. Two further checks are
   now proven able to fail: the suite copies `graph.counters` with `pairsEmitted + 1` and with
   `outOfWindowDropped + 3`, asserts `reconciles == false` with the identity named, and asserts
   `requireReconciled()` throws.
6. **Invariants cross-check.** `pair-observation-total-mismatch` compares `Σ observationCount`
   on the edge table with `in-window-pair-observations`, and
   `pair-counter-reconciliation-failure` re-runs all six identities on the graph it is given.

The scaladoc no longer calls anything "not a tautology"; it states which six equations hold and
why each side is a separate measurement.

## 5. m1 — equal `edgeId` pairs are counted, not lost

`AuthoredEdge.edgeId` is derived from `(mentionId, workId)`, so two authorship facts that share
an `edgeId` are one mention recorded twice on the same work. The `edgeIdA < edgeIdB` pairing
rule can never see that pair.

R1b measures them: `groupBy(edgeId)` with `count(*) > 1`, then
`Σ k(k−1)/2` per group, split by whether the mention has a node:

- `equal-edge-id-pair-observations` — the total, counted by its own predicate;
- `equal-edge-id-self-pairs` — the mention has an endpoint node (resolved **or** provisional);
  these are folded into `self-pairs-dropped`;
- `equal-edge-id-unresolved-pairs` — the mention has no node; these are folded into
  `unresolved-endpoint-dropped`.

A fourth number, `equal-edge-id-endpoint-conflicts`, must be `0`; a non-zero value means the
endpoint is not a function of the mention and `build` throws rather than continuing. The suite
proves the provisional half: the provenance fixture records `m3` twice on `P2`, and the test
asserts `equal-edge-id-pair-observations=1`, `equal-edge-id-self-pairs=1`,
`self-pairs-dropped=1`, and that the graph still contains no self-loop. **`self-pairs-dropped`
therefore still means "the same node twice on one work", and now covers a provisional node
listed twice** — it is a sum of two independent counts, both documented at first use.

## 6. m3 — `pairs-deduplicated` is gone, not renamed around

`pairs-deduplicated` measured two unrelated things at once ("repeat observations of one
`(pair, work)`" plus "extra works supporting an already-emitted pair"), which is exactly the
name that would have been frozen into S11 manifests. It is removed and replaced by two counters,
each defined where it is first declared in `CoauthorshipCounters`:

- `repeat-pair-work-observations` — in-window observations repeating an already-counted
  `(pair, work)` fact; measured as `Σ(occurrences−1)`.
- `additional-pair-work-facts` — `(pair, work)` facts beyond the first work of an emitted pair;
  measured as `Σ(jointPublicationCount−1)`.

Their sum plus `pairs-emitted` is `distinct-pair-work-facts` plus `pairs-emitted`, which is
`in-window-pair-observations` — and every one of those four numbers is measured separately, so
the identity can fail.

## 7. m2 — the new tests and what each would catch

The suite grows 12 → 19. The seven new tests:

| test | what it would catch |
|---|---|
| `the edge rows are globally ordered by pairKey across partitions, not only inside one` | a per-partition sort presented as a global order: asserts 5 rows, `pairKeys == pairKeys.sorted`, `pairKeys.distinct.length == 5`, `getNumPartitions == 3`, per-partition row counts summing to 5 with at least two non-empty partitions (`take(4)` of one int per partition — a bounded read, stated) |
| `a resolved, a provisional and a mixed pair each carry their own identity provenance` | a provenance that is derived from the wrong thing, or a provisional edge silently labelled `resolved`; asserts all three classes on one fixture plus the full counter set, `reconciles`, and `invariants.ok` |
| `a pair that exists only in the Phase 5 decision file produces no edge` | an edge created from a candidate pair: the fixture writes a real `decided-pairs` line, the test decodes it (1 record) and asserts **0** edges for it while Frank's node has exactly 1 edge from the work that supports it |
| `the configuration guards refuse a bad config before any Spark job runs` | a removed or weakened guard: `partitionCount = 0`, `evidenceWorkIdLimit = 0` and an inverted window each throw `IllegalArgumentException` with the expected message |
| `an authorship table with no facts yields an empty graph with zeroed counters` | the empty path returning nulls or failing a `.head`: 0 rows, every counter 0, `reconciles` true, invariants clean |
| `every invariant check detects a violation, so none of them is vacuous` | a check that can never fire: 14 hand-built rows violate all 18 checks; the test asserts `ok == false` **and** that no check reports 0 |
| `the reconciliation identity is enforced by the builder and can actually fail` | a `reconciles` that is a tautology: two independent breakages (`pairsEmitted + 1`, `outOfWindowDropped + 3`) each make it false, each names its identity, and `requireReconciled()` throws |

Also covered by the moved expectations, not by new tests: `evidenceTruncated` becoming true
(`limit = 1` truncates the two-work pair and not the one-work pairs), and the previously untested
`require`/window guards are now exercised directly.

## 8. D1 and rules 1 / 1a / 8 / 9

| requirement | how it is satisfied |
|---|---|
| **D1** "retain coauthorship edges supported by actual publication authorship evidence, while marking unresolved identity provenance" | an edge exists only for a pair of authorship facts on one real work; a conflicted-cluster member becomes an endpoint only through S1's provisional node for that mention; the row carries `provisional` or `mixed` |
| **D1** "do not create edges solely from entity-resolution candidate pairs" | the builder does not read `decided-pairs`; the test proves a decodable candidate pair yields 0 edges |
| **D1** "keep resolved and provisional identities distinguishable in graph outputs and metrics" | two status columns + `identityProvenance` on every row, three measured provenance counters, node counters split in S1; S3 inherits the columns and the counters |
| **D1** "report how unresolved identities affect researcher counts, connectivity and collaboration rankings" | measurable now for counts (4 resolved vs 6 nodes on the fixture; 4 resolved-only edges vs 5 emitted); connectivity and ranking effects are S3/S4/S12 work and must quote both values (rule 1a) |
| **rule 1** conflicted members are distinct nodes, never merged, ids from the mention | S1 creates them (R1a, unchanged); S2 maps each to an endpoint by its own mention and can never conflate two, because the mapping is one mention → one id |
| **rule 1a** never conflate resolved and provisional | statuses on every edge row, `mixed` as a first-class value, no rank/count that mixes silently, provenance split measured not derived |
| **rule 8** conflicts are not merges; equal-do-not-merge is not an edge veto | nothing is merged; the pair inside one conflicted cluster yields an edge between two **distinct** provisional nodes, marked `provisional`, and the suite asserts it is not a self-loop |
| **rule 9** per-node counts with the coverage caveat | the suite asserts the S1 split next to the edge split; the run manifest and every report must print 396/1,544 (26.9%) when quoting a person count. This report makes **no** researcher-count claim about real data — every figure above is a synthetic fixture |

## 9. B1 — corrected provenance statement

**What this order says now, in place of S2's "No S1 file was touched":**

> S2's report asserted that no S1 file was created or modified. That assertion is withdrawn. The
> orchestrator's change inventory (`raw/S2-change-inventory.txt`, recorded 2026-11-01T22:14:36Z)
> records the sha256 and mtime of every file under `modules/spark/src` at review time, and it
> shows ten S1 files carrying mtimes inside the S1/S2 window. What is known and what is not is
> set out below; nothing here is inferred beyond the recorded facts.

**Known.**

1. `modules/spark/**` is **untracked** in this repository, so git has no pre-S2 blob for any of
   these files. There is no diff, and no recovery of the previous content is possible.
2. The inventory lists, per file, a sha256 and an mtime in epoch seconds. Six of the ten files
   share the **same epoch second** `1793514172` — `model/Authorship.scala` and
   `model/ProvenanceRef.scala` at `…172.7354275990`, and `io/JsonFields.scala`,
   `io/JsonLines.scala`, `io/Phase4ExportReader.scala`, `io/Phase5Decoders.scala` at
   `…172.7448926650`. That is two writes about 9 ms apart inside one second, which looks like a
   single batch pass (a formatter run is the most likely candidate) rather than six independent
   edits, though no record proves which process did it and the seconds alone cannot prove the
   content did not change. The other four carry distinct instants:
   `graph/AuthorshipValidator.scala` `1793514232`, `graph/CanonicalSchemas.scala` `1793514443`,
   `test/.../CanonicalTablesBuilderSpec.scala` `1793514606`,
   `graph/CanonicalTablesBuilder.scala` `1793515420`. For orientation only (derived here, not
   recorded in the inventory): `1793491200` is 2026-11-01T00:00:00Z, so the batch is about
   06:22:52Z and the last S1 mtime about 06:43:40Z — all before the S2 sources, whose mtimes run
   to `1793518857` ≈ 07:40:57Z.
3. Part of that delta is **accounted for and reviewed**: R1a edited seven files, four of which
   are in the reviewer's ten (`graph/CanonicalSchemas.scala`, `graph/CanonicalTablesBuilder.scala`,
   `graph/AuthorshipValidator.scala`, `test/.../CanonicalTablesBuilderSpec.scala`; the other three
   are `model/Researcher.scala`, `graph/CanonicalTables.scala`,
   `test/.../AuthorshipValidatorSpec.scala`). All seven are listed in
   `reports/R1a-spark-engineer.md` §2 and are not in question. The remaining six of the ten
   (`model/Authorship.scala`, `model/ProvenanceRef.scala` and the four `io/**` files) are the
   uncertified part.
4. The current content of all ten files compiles and passes their suites: 8
   `CanonicalTablesBuilderSpec` tests and 5 `AuthorshipValidatorSpec` tests, inside the 39-test
   run recorded in `raw/R1b-command-output.txt`.

**Not known.**

5. **Who** made the S2-era changes, **when** in wall-clock terms beyond the mtimes, and
   **whether** any of them was semantic rather than formatting. The reviewer's claim that
   `model/Authorship.scala` "already carries S2-era text" is consistent with the mtime grouping
   and is not contradicted by anything found here, but it is not proof of a semantic edit.
6. Whether the tree S2 consumed at its own gate run differs from the tree recorded in the
   inventory. The inventory is a single snapshot; no earlier snapshot exists.

**What would close it.** A reviewer reading the current S1 sources against `reports/S1` and
`reports/R1a` and confirming that every behaviour they document is present, which is a
round-2 review activity. This order cannot manufacture the missing baseline, and does not
pretend to.

## 10. m4 and m5 corrections

**m4 — the unlabelled `1.0/1.0`.** S2's RR5 row printed the literal without the mandated label.
Corrected wording, now also appended to the S2 report as an erratum: *"`1.0/1.0` —
**definitional consistency identity — non-compliant**. It is not precision, recall, F1 or matcher
quality; Phase 6 never reads or recomputes it; the Phase 5 population recall interval
`[0.003771, 1.000000]` stands unmodified."* No Phase 5 evaluation artefact is read by this
order, and `metrics.json` was never opened.

**m5 — inconsistent capture line counts.** S2 quoted the same gate capture as 391,511 lines in
one place and 390,476 lines in another. The measured value is **390,476 lines / 50,569,080 B**
(`wc -lc` on `target/phase-06-spark/s2-local-001/S2-raw-final-check.log`, re-measured during this
order); 391,511 is withdrawn. The habit that produced the error is fixed the same way in this
order's own evidence: **every count is attached to the exact file it was measured on**, and the
two R1b gate captures are reported separately —

```
target/phase-06-spark/r1b-local-001/R1b-gate-run-01-check.log   391,403 lines / 50,715,481 B
target/phase-06-spark/r1b-local-001/R1b-raw-final-check.log     390,986 lines / 50,591,060 B
```

They are two different runs on two different trees (see §12), and the raw document says which
is authoritative.

## 11. Deviations

1. **The edge schema grew and `PolicyVersion` was bumped** (`phase-06-s2-coauthorship-1` →
   `phase-06-r1b-coauthorship-2`). A row now carries two endpoint statuses and a provenance, and
   a provisional node can be an endpoint, so the derivation changed. Because the policy version
   is part of every `pairKey`, S2-era keys are not silently reused for rows that mean something
   different.
2. **The endpoint is derived in S2, not in S1.** R1a suggested optionally adding an `AuthorKind`
   value for provisional endpoints. `CanonicalTablesBuilder` and `model/**` are outside this
   order's write scope and R1a's node layer is final, so S2 joins the authorship facts to
   `tables.provisionalResearchers` and derives `endpointId`/`endpointStatus` there. The
   consequence must be stated: in S1's `AUTHORED` table a provisional member still has
   `authorKind = UNRESOLVED_MENTION`. S2 no longer treats that as "unresolved"; it resolves it
   through the provisional node. `CanonicalCounters.authoredEdgesUnresolvedAuthor` therefore
   keeps its S1 meaning and is **not** the S2 counter to read —
   `authored-edges-provisional-endpoint` is.
3. **`self-pairs-dropped` is a sum of two measured counts** (classified same-node pairs plus
   equal-`edgeId` self pairs). Required by the m1/provisional-listing behaviour; both parts are
   counted by their own predicate and both are reported separately, so the sum is auditable.
4. **`conflicted-cluster-no-claim` is still carried from S1**, not recounted: the canonical table
   layer has no cluster input by construction. The suite asserts equality with
   `tables.counters.conflictedClusterNoClaim` so the carry-through is checked, not assumed.
5. **`CoauthorshipFixture` gained a `decided-pairs` artefact and a deliberately duplicated
   `author-paper` record.** Both are synthetic, written in the test process, and only exist so
   the "no edge from a candidate pair" and "same provisional mention twice" behaviours are
   tested rather than asserted. No committed Phase 4/5 record was touched.
6. **`craftedEdge`/`craftedGraph` in the spec build rows the builder would never emit.** They
   exist only to prove the invariant checks can fire; they are not a graph the builder produced
   and no report quotes them as a result.
7. **One intermediate test run failed and is preserved** (`/tmp/r1b-test1.log`, quoted in
   `raw/R1b-command-output.txt` §5). Both failures were in test expectations — a hand-count
   (`distinct-pair-work-facts` is 6, not 5) and an unterminated JSON array in the new fixture
   line. The builder and the decoder were not changed to accommodate them.

## 12. Verification

All commands run in the documented environment, all output in
`docs/agent-runs/phase-06/raw/R1b-command-output.txt`.

| command | result |
|---|---|
| `sbt "++2.12.21" "sparkAnalytics/Test/test"` | **exit 0**, `Passed: Total 39, Failed 0, Errors 0, Passed 39` (R1a left 32). Suites: 19 + 8 + 3 + 5 + 4 |
| `sbt "++2.12.21" "sparkAnalytics/Contract/test"` | **exit 0**; no contract sources exist, so nothing was compiled or run — not evidence of a passing contract check |
| `sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"` | **exit 0**; 4 main + 2 test sources reformatted, exactly the files of §1 |
| `bash scripts/build/check.sh` | **exit 0**; `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T22:58:26.621Z)`; capture 390,986 lines / 50,591,060 B with **0** `^[error]` lines; `scala212Evidence: sparkAnalytics scala=2.12.21 sources=compile:24,test:8,contract:0 tests=unit:5,contract:0`; formatter in CHECK mode reported no `Reformatted` line |

Two gate captures are preserved because the tree changed once between them (a local variable
rename in one test, no behaviour change). Both exited 0; `R1b-raw-final-check.log` is the
authoritative one, and it is the run quoted above.

## 13. Residual risks (RR1-RR9) and M2

- **RR1**: every figure in this report comes from local, standalone `master=local[2]` runs over
  synthetic fixtures generated in the test process. No snapshot, corpus, cluster or EMR claim.
- **RR3 / RR5 / RR6 / RR8**: no Phase 5 artefact is read, no threshold moves, no label is used,
  no matcher-quality figure is computed. The `1.0/1.0` literal appears in this order only inside
  the corrected, labelled quotation of §10.
- **RR4**: work nodes remain per source record; `jointPublicationCount` counts distinct work ids
  and no work merge is claimed.
- **RR7**: Phase 4 `CONFLICT_RECORDS` and Phase 5 `CONFLICT` are neither quoted nor combined.
- **RR9**: all fixtures are synthetic and generated in the test process; the repository's
  synthetic DBLP fixture is not read.
- **M2**: no gold-set artefact is read; `metrics.json` was never opened; work precision/recall
  remain undefined; nothing here states or implies that the Phase 5 review criteria were met.
- **Carried into S3**: metrics must report resolved-only and resolved+provisional values
  separately (rule 1a) and carry the 26.9% coverage caveat; `graph.edges` now has the three
  provenance columns to do it with.
- **Carried into S11/S12 (M3, not this order)**: the unbounded `collect_set` per pair and the
  undisclosed per-work `Θ(n²)` self-join are still open. R1b made the self-join's exclusions
  visible but did not bound either cost.

## 14. Report-contract fields

```text
STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 6 R1b (S2 provisional endpoints + review round-1 repairs B1, M1, m1-m5)
FILES CREATED: docs/agent-runs/phase-06/reports/R1b-spark-engineer.md
               docs/agent-runs/phase-06/raw/R1b-command-output.txt
FILES MODIFIED: modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraph.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipSchemas.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraphBuilder.scala
                modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipInvariants.scala
                modules/spark/src/test/scala/dev/scholarchain/spark/CoauthorshipFixture.scala
                modules/spark/src/test/scala/dev/scholarchain/spark/CoauthorshipGraphBuilderSpec.scala
                docs/agent-runs/phase-06/reports/S2-spark-engineer.md (erratum prepended only)
COMMANDS RUN: sbt "++2.12.21" "sparkAnalytics/Test/compile"
              sbt "++2.12.21" "sparkAnalytics/Test/test"
              sbt "++2.12.21" "sparkAnalytics/Contract/test"
              sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"
              bash scripts/build/check.sh (twice; both exit 0)
TEST RESULTS: Passed: Total 39, Failed 0, Errors 0 (sparkAnalytics, 2.12.21); 19 + 8 + 3 + 5 + 4
VALIDATION RESULTS: check.sh PASS (sbt exit 0, 2026-11-01T22:58:26.621Z); 0 [error] lines;
                    invariants 18/18 zero violations on the fixture, 18/18 proven able to fire
ASSUMPTIONS: S1 stays the owner of the provisional-node derivation, so S2 consumes
             tables.provisionalResearchers instead of re-deriving an id. A mention that no
             conflicted cluster names has no endpoint and can never be an edge endpoint.
RISKS: The equal-edgeId work is counted but not eliminated; the per-work self-join and the
       collect_set remain unbounded (M3, S11/S12). Provisional edges raise the emitted-pair
       count, so every S3+ metric must quote the resolved-only value beside it.
MANUAL ACTION REQUIRED: human review and approval of the repaired S1/S2 scope before S3.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: review round 2 over the repaired S1/S2 scope
```
