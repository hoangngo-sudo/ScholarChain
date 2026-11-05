# Phase 6 review findings — round 2 (repaired S1/S2)

Reviewer: `code-reviewer` (read-only). Recorded by the orchestrator from the
reviewer's returned report; no finding added, removed or re-worded.

Scope: the S1/S2 scope after **D1(b)**, **R1a** and **R1b**. Round 1 is preserved
unchanged in `review-findings.md`.

Model disclosure (reviewer's own): separate session and context, same `deepseek-flash`
family — **not** cross-model validation; shared blind spots possible.

## Verdict

**APPROVE WITH CONDITIONS.** No BLOCKING, no MAJOR finding. The repairs are sound;
D1(b) is implemented at the node and edge level; B1 and M1 are genuinely closed;
m1, m2, m3 are closed; the 39-test and gate evidence is what it claims to be. The
conditions are downstream obligations, not reasons to re-open S1/S2.

## Round-1 disposition

| Finding | Disposition |
|---|---|
| B1 report claimed no S1 file was touched | **Closed** — erratum accurate, inventory sufficient as a change-detection snapshot, "six of ten uncertified" is the honest reading |
| M2 conflicted-cluster suppression | **Decided D1(b)** and implemented; the metrics/rankings clause remains as condition C1 |
| M1 counter identity algebraic | **Closed** — `out-of-window-dropped` has its own predicate; `requireReconciled()` runs inside `build` |
| M3 unbounded costs | **Open by design** — conditions C2 (S11/S12) |
| m1 equal-`edgeId` pairs silent | **Closed** — counted and split; the count is a pair-observation count and named as such |
| m2 untested behaviour | **Closed** — all 18 invariants shown to fire; global `pairKey` ordering asserted across partitions |
| m3 `pairs-deduplicated` | **Closed** — the counter is removed and replaced by two precisely defined counters |
| m4 unlabelled `1.0/1.0` | **Closed** — erratum carries the mandated label |
| m5 inconsistent line counts | **Closed** — measured 390,476 |
| m6 reconciliation record | **Closed** by the round-1 correction |
| n1-n4 | Unchanged, non-blocking; n3 (`jointPublicationCount` counts work records) must be stated in S12 |

## D1 compliance (reviewer's table, condensed)

| Clause | Status |
|---|---|
| Preserve rule 1, do not weaken it | Implemented |
| Distinct provisional nodes, no claim of distinct real researchers | Implemented, with one counted exception (a member already resolved elsewhere gets no provisional node; counted as `provisionalNodesSuppressedByResolvedClaim`) |
| Edges only on real authorship evidence, with provenance marked | Implemented |
| No edge from a candidate pair alone | Implemented and tested |
| Resolved vs provisional distinguishable in outputs **and metrics** | Outputs implemented; metrics deferred to S3 (condition C1) |
| Report effect on counts, connectivity, rankings | Counts measured; connectivity (S4) and rankings (S12) deferred (C1) |
| Rerun tests, document, human review, no Phase 5 rewrite | Implemented to the agent boundary |
| No presentation as verified matches | Implemented in code, scaladoc and report |

## New findings (all MINOR / NIT)

**MINOR-1 — the resolved-only `researchers` table is a live misuse hazard.**
`CanonicalTables` exposes `researchers` (resolved-only), `provisionalResearchers` and
`researcherNodes`. Every consumer today is correct, but an S3 metric that writes
`tables.researchers.count()` silently under-reports and violates rule 1a. Owner:
`spark-engineer` (condition C1).

**MINOR-2 — "the only definition" of identity provenance is not the only definition.**
The builder writes it, and `CoauthorshipInvariants` writes a second, restated expression;
the scaladoc and R1b §2 claim a single definition. Owner: `spark-engineer` (condition C3).

**MINOR-3 — S1 counters still derived by subtraction.**
`unresolvedMentions` and `authoredEdgesUnresolvedAuthor` are remainders with no asserted
identity, the same diagnostic failure mode M1 removed from S2. S2 does not read them; S3
might. Owner: `spark-engineer` (condition C3).

**NIT-1 — stale S1 scaladoc** claiming a provisional node "is not an endpoint yet
(repaired in R1b)"; R1b deliberately left the `AUTHORED` table unchanged. Owner:
`spark-engineer` (condition C3).

**NIT-2 — the erratum's "byte-for-byte" claim is unverifiable** because the inventory
hashes only `modules/spark/src/**`. Owner: `orchestrator` (condition C4).

## Conditions

**C1 — D1's metrics/rankings clause.** Owner `spark-engineer`; checkable at S3/S4/S12.
S3, S4 and S12 must read `tables.researcherNodes` (never `tables.researchers`) and report
resolved-only and resolved+provisional values separately for every metric and ranking,
with the measured coverage caveat (396 accepted / 1,544 pairs; 26.9%) and an explicit
statement of how provisional inclusion changes researcher counts, connectivity and
rankings. Check: no production use of `tables.researchers`; both values plus the caveat in
the S3/S4/S12 reports.

**C2 — M3 closure.** Owner `spark-engineer`; verified at S11/S12. S11 implements bounded
top-k and a per-work giant-team cap with a counter, applied to the endpoint population
**after** provisional mapping; S12 verifies both, states the cap's effect on provisional
edges separately, and states any residual M3 cost and the n3 work-record over-count risk.

**C3 — documentation and counter consistency.** Owner `spark-engineer`; before S11 freezes
manifests and before S3 quotes the S1 counters: (i) make `provenanceOf` and
`expectedProvenance` share one definition, or correct the "only definition" claim;
(ii) correct the stale `authoredEdgesUnresolvedAuthor` comment; (iii) measure
`unresolvedMentions` and `authoredEdgesUnresolvedAuthor` by their own predicates and assert
`total = resolved + unresolved` before S3 quotes them.

**C4 — evidence bookkeeping.** Owner orchestrator; S14/human gate. Either hash
`docs/agent-runs/phase-06/reports/**` in the change inventory or drop the "byte-for-byte"
claim, and at S14 re-hash `modules/spark/src/**` against `raw/S2-change-inventory.txt` to
show the only changes since the inventory are the R1a/R1b files.

## What the review re-verified on the changed files

- **No regression** from provisional endpoints: no self-loop (pairing requires
  `distinctNodes`; provisional ids hash a different `StableId` kind so they cannot collide
  with an identity id), one row per pair with a unique `pairKey`, `PolicyVersion` bumped to
  `phase-06-r1b-coauthorship-2` and included in the key.
- **Determinism, no collection, Scala 2.12 and module boundary** all hold on the changed
  files. Driver reads are `count()`, `take(1)` on single-row aggregates and
  `getNumPartitions`.
- **Evidence:** 39 tests (19 + 8 + 3 + 5 + 4) `Passed: Total 39, Failed 0`; contract scope
  has no sources; gate `CHECK_EXIT=0`, 390,986 lines, zero `^[error]` lines, PASS at
  `2026-11-01T22:58:26.621Z`.

## Carried forward

- M3's EMR risk **grows** under D1(b): provisional pairs now survive into the pair
  aggregation, so S11's giant-team cap must be applied after provisional mapping and S12
  must report the cap's effect on provisional edges separately.
- n3: `jointPublicationCount` counts distinct work **records**, so one publication supplied
  by two sources counts twice; S12 must state it, especially for provisional edges.
