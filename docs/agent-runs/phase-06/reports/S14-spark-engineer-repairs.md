# S14 review round 1 — repairs

Owner: `spark-engineer`. Finding source: `reviews/S14-review-round-01.md`.

The review returned **REQUEST CHANGES** with two blocking findings. Both were
real, and both were in code I had already reported as closed. This file records
what was wrong, what changed, and the test that now pins each repair.

## The failure this round is about

B-1 and B-2 share one shape: **a rule implemented as a helper, tested as a
helper, and reported closed, while the running code never called it.**

`BoundedEvidence.topK` and `BoundedEvidence.teamClass` had **no production
caller**. `grep -rn "BoundedEvidence\." src/main` returned nothing. The live
paths were:

- pair generation: `leftSide.join(rightSide, workIdA === workIdB && edgeIdA < edgeIdB)`
  with no author cap — the quadratic M3 named;
- evidence arrays: `sort_array(collect_set(col("workIdA")))` followed by
  `slice(...)` — the unbounded collect M3 named.

`ExportSpec` exercised both helpers and passed. That verifies the helper. It
does not verify the obligation, and I reported it as though it did. This is the
third time in this phase a self-comparison or a non-firing test has been
presented as a passed check; the pattern, not the instance, is the finding.

## B-1 — giant-team cap now applied before the join

**Where:** `CoauthorshipGraphBuilder.build` §2a.

`CoauthorshipConfig` gained `giantTeamAuthorCap` (default 50) and is validated at
`>= 2`. Works whose authorship-fact count exceeds the cap are removed from the
fact table with a `left_anti` join **before** the pair self-join, so the
quadratic expansion never happens — not merely its output.

**Counters added:** `giant-team-author-cap`, `giant-team-works-excluded`,
`giant-team-pair-observations-excluded`, `work-author-pair-observations-uncapped`.

**The invariant that caught my first attempt.** I first applied the cap after
measuring the pool. `requireReconciled` failed with
`pool = classified + equal-edge-id-excluded: 11 != 5`, because the pool still
described the uncapped population while the classes described the capped one.
The fix was to measure the pool *from the capped fact table*, so every identity
closes over one population. A new identity makes the omission itself checked:

```
capped pool + giant-team excluded = uncapped pool
```

This is why the cap can no longer be applied to the output alone: it would break
the identity.

**Tests:** `CoauthorshipGraphBuilderSpec`

- cap 2 fires: excludes works, counts the excluded observations, and satisfies
  the accounting identity;
- cap 1000 does not fire: nothing excluded and pairs still emitted — the mirror
  case, without which a build that emitted nothing would pass the first test.

## B-2 — evidence arrays bounded before collection

**Where:** `CoauthorshipGraphBuilder.build` §4a.

`BoundedEvidence.topK` now ranks each pair's `(workId, snapshotId)` facts with a
window function and keeps the first `limit`; `groupTotals` supplies the true
per-pair total from the same frame, so `evidenceTruncated` compares a real total
with a real limit rather than inferring truncation from the exported array.
Both helpers gained an optional `keyColumns` so a two-column pair key can be
grouped without a synthetic key column.

**Dead configuration removed.** `ExportConfig.evidenceTopK` and
`ExportConfig.giantTeamCap` are gone. They were validated and never read — worse
than absent, because a report could cite them. The two limits also disagreed
(`evidenceWorkIdLimit = 8` enforced, `evidenceTopK = 16` quoted in the report);
only the enforced one remains.

**Tests:** `CoauthorshipGraphBuilderSpec`

- a configured limit of 1 caps every evidence array at 1;
- at least one edge reports `evidenceTruncated`, so the flag is observed firing
  rather than merely possible;
- `ExportSpec` asserts `ExportConfig` carries neither field, so they cannot
  quietly return.

## MJ-1 — the self-comparing export check

`export-neptune-and-s3-agree-on-row-counts` compared two manifests that
`GraphExporter` builds from the same `exported` vector. It could only fail if one
projection were edited to break. Replaced by
`export-row-counts-match-files-on-disk`, which lists each table's directory and
requires that a non-zero row count be backed by a non-empty `part-*.parquet`
file. That is a measurement of disk, not of a second projection.

## MJ-2 — check classes now live in code

`CheckClasses` tables added to `KCoreInvariants`, `TemporalInvariants`,
`SemanticInvariants`, `BridgeInvariants` and `ExportInvariants`, each paired with
a `classesAreComplete` guard that fails when a check is unlabelled, duplicated or
given an unknown class. Five tests assert the guard.

Corrections the review required, now labelled in code rather than prose:

| Check | Was reported | Is |
|---|---|---|
| `temporal-delta-arithmetic` | independent | **a** — both sides read the same in-memory tuples |
| `temporal-population-flag-matches-counts` | independent | **b** — recomputes the builder's own equality |
| `participation-max-score-matches-membership` | (unlabelled) | **b** — compares the frame with a summary of itself |
| `participation-mean-score-matches-membership` | (unlabelled) | **b** |
| `participation-member-score-consistency` | (unlabelled) | **b** — range assertion |
| `semantic-profile-sentence-matches-numbers` | (unlabelled) | **a** — reuses the builder's expression |
| `semantic-coverage-counts-match-tables` | (unlabelled) | **b** |
| `export-manifest-names-every-written-table` | (unlabelled) | **a** |
| `export-manifest-has-no-unwritten-table` | (unlabelled) | **a** |
| `export-absent-tables-are-declared` | (unlabelled) | **a** |

## MJ-3 — check counts read from the object, not typed

`RunEvidence.integrityFacts` hard-coded per-layer counts and reported `0` for
`metrics`, `components` and `communities`, which run 32, 29 and 32 checks. It now
reads `CheckNames.size` from each invariant object, and throws if any layer
declares zero — so the section the run is required to produce cannot carry a
count that disagrees with the object it describes.

## MJ-4 — RR2 and the full RR table

`S12-spark-local-run.md` now cites the durable artefact
`dblp-widened-2026-10-31.xml`, sha256
`fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41`, and states
that it is a first-1,048,576-byte slice, not the full dump. `S13-test-engineer.md`
§6 now states all nine rules instead of six.

## MJ-5 — corrected, not repaired

`paths` is still not driven by this run. The report says so; it does not claim
the behaviour was exercised. This is a scope limitation, not a defect, and it is
left honest rather than papered over.

## The S12 report was false and now says so

§5 of `S12-spark-local-run.md` reported both M3 obligations `CLOSED`. That was
wrong. The section now opens by saying it was wrong, names the cause, and derives
each status from a counter the build increments. Rewriting a wrong report into a
right one without recording that it was wrong would destroy the evidence that
the review worked.

## What remains open

- **E7** — S3 and S4 expose no `release()`. Unchanged; needs two layers this
  order does not own.
- **`per-work-self-join-disclosure`** — remains **OPEN**. The cap bounds the
  quadratic; it does not remove it.
- **n3** — work-record semantics. Unchanged.
- **`CanonicalSchemas.Work` duplicate column** — `domain-engineer`'s defect,
  still unresolved. The export declares `works` absent because of it.

## Disclosure

Repairs and review share the `deepseek-flash` family. This is not cross-model
validation. The specific blind spot this round exposed is that I repeatedly
treat a passing test of a helper as evidence about production; the
`classesAreComplete` guards and the counters identities are the structural answer
to that, not an assurance that it will not recur elsewhere.
