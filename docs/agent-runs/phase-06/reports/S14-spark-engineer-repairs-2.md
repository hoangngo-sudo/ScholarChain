# S14 review round 2 — repairs

Finding source: `reviews/S14-review-round-02.md`. Owner: `spark-engineer`.

Round 2 returned **APPROVE WITH CONDITIONS**: no blocking findings, two new
majors. Both were mine, and both were introduced *by* the round-1 repair.

## MJ-R1 — the cap left one class on the uncapped population

**The defect.** Round 1's fix partitioned the fact table: the pool became
`cappedPoolObservations` and `classified` is counted on `cappedFacts`. But
`duplicateFactGroups` was still grouped from `factsWithWork`. Identities 1 and 2
then added a count from the capped population to a count from the uncapped one:

```
pool = classified + equal-edge-id-excluded
```

On any input where an excluded giant work holds two facts sharing an `edgeId` — a
mention recorded twice on one work, which is a legitimate input — the right side
exceeds the left and `requireReconciled` throws **during a production run**.

The gate passed because the fixture's giant works happen to have distinct
`edgeId`s.

**The fix.** `duplicateFactGroups` is grouped from `cappedFacts`.

**The test, and the proof it is not vacuous.**
`CoauthorshipGraphBuilderSpec` — *"a firing cap reconciles on a fixture that
contains a duplicate edgeId"* — uses the provenance fixture, which has a genuine
duplicate `edgeId`, and builds it at `giantTeamAuthorCap = 2` so the cap fires.

The test was **mutation-verified**: with `duplicateFactGroups` reverted to
`factsWithWork`, it fails with

```
IllegalStateException: coauthorship counters do not reconcile:
  pool = classified + equal-edge-id-excluded: 2 != 3;
  pool = unresolved + self + year-unknown + out-of-window + in-window: 2 != 3
  ... giant-team-works-excluded=1 giant-team-pair-observations-excluded=3
      work-author-pair-observations=2 work-author-pair-observations-uncapped=5
```

With the fix, 23/23 pass. This is the first test in Phase 6 verified by mutation
*before* being reported, rather than after a reviewer asked.

## MJ-R2 — the M3 statuses were predicates over configuration, not measurements

Two separate errors, both of which I wrote and then described in the report as
counter-derived:

| Obligation | Was | Is |
|---|---|---|
| `bounded-evidence-top-k` | `configuredK > 0 && longest <= configuredK` — the exact criterion round 1 falsified; `truncatedPairs` computed but unused | `CLOSED` only if `truncatedPairs > 0`; `APPLIED, NOT EXERCISED` if the limit was never reached |
| `giant-team-cap` | `if (giantTeamAuthorCap >= 2) "CLOSED"` — always true, since the builder rejects a cap below 2; both exclusion counters ignored | `CLOSED` only if `giantTeamWorksExcluded > 0`; `APPLIED, NOT EXERCISED` otherwise |

The code also contradicted its own comment, which already said that a run where
the cap excluded nothing measured nothing.

**The status is now three-valued, deliberately.** `APPLIED, NOT EXERCISED` is the
honest state for a mechanism that is correct in the code path but not triggered by
this corpus. Collapsing that into `CLOSED` is what both review rounds objected to;
collapsing it into `OPEN` would understate the repair. `m3Verdict` already treats
every non-`CLOSED` value as unresolved, so a two-way reader cannot misread it.

**Consequence for the S12 run of record.** On that corpus neither mechanism
fired, so both obligations now report `APPLIED, NOT EXERCISED` — not `CLOSED`.
That is the correct result and it is a **downgrade** of my earlier claim.

## MN-1 — `worksConsidered` population

Documented in the builder: it is measured on the uncapped fact table, so it counts
works the job looked at, not works that contributed pairs. Relating it to the pool
requires `giantTeamWorksExcluded`.

## MN-2 — `BoundedEvidence` had no production caller *still*

Round 1 made this exact point about `topK`/`teamClass`. My repair wired `topK` but
left `teamClass`, `candidatePairs` and `suppressionCounters` called only from
`ExportSpec`, and re-implemented the cap inline as `factCount > cap`.

`teamClass` is now the cap predicate in the builder:

```scala
val giantTeamWorks: DataFrame = factsPerWork
  .withColumn("teamClass", BoundedEvidence.teamClass("factCount", config.giantTeamAuthorCap))
  .filter(col("teamClass") === lit("giant-suppressed"))
```

`candidatePairs` and `suppressionCounters` remain test-only. That is left explicit
rather than claimed as wired: the builder computes the equivalent quantity as
`Σ a(a-1)/2` over the same filtered frame, which identity 7 checks.

## MN-3 — check name overstated its power

Renamed `export-row-counts-match-files-on-disk` →
`export-row-count-presence-matches-files`, because it compares *emptiness*, not
row counts. A table claiming 100 rows over a 1-row part file still passes; parsing
the Parquet footer is the work that would fix that, and it is not in this order.

The zero-row clause was also **wrong** and is deleted: Spark writes a non-empty
footer even for an empty DataFrame, so `rowCount == 0 && some file is non-empty`
fired on a legitimately empty table.

## MN-4, MN-5 — documentation

S12 §5 now says the statuses derive from `truncatedPairs`/`giantTeamWorksExcluded`
and that both report `APPLIED, NOT EXERCISED` on that corpus.
`reports/S14-spark-engineer-repairs.md`'s description of the `participation-*`
class is corrected to match the (b) label.

## Verification

`sbt ++2.12.21 "sparkAnalytics/testOnly CoauthorshipGraphBuilderSpec ExportSpec TemporalSpec"`
→ **62/62, exit 0**, after `scalafmt` on the changed sources.

The full gate then re-runs as `s14-gate-run-03`, because this repair changed
source after `s14-gate-run-02` was taken. `s14-gate-run-02` is **retained**: it is
valid evidence for the tree that produced it, and deleting it would hide that the
round-2 repair was needed.

## Still open, unchanged

E7 (S3/S4 expose no `release()`), `per-work-self-join-disclosure` (**OPEN**), n3,
`CanonicalSchemas.Work` duplicate column (`domain-engineer`).

## Disclosure

Same `deepseek-flash` family; not cross-model validation. The blind spot this round
exposed is narrower than round 1's but the same family: I wrote a comment that
described the correct behaviour and code beneath it that did the old thing, and
the round-1 report asserted the comment's version. Two rounds have now found that
the *report* about a repair is less reliable than the repair. The mutation test is
the only counter-measure here that actually worked.
