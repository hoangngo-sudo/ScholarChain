# S14 review round 2 — re-review request

Round 1 returned **REQUEST CHANGES** with 2 blocking and 5 major findings.
All are addressed. This file states each finding, the change, and the evidence.

## Blocking

### B-1 — giant-team cap applied to nothing, reported CLOSED

**Fixed.** `CoauthorshipConfig.giantTeamAuthorCap` (default 50, validated `>= 2`).
`CoauthorshipGraphBuilder.build` §2a removes works above the cap from the fact
table with a `left_anti` join **before** the pair self-join, so the quadratic
expansion does not run. Counters: `giant-team-author-cap`,
`giant-team-works-excluded`, `giant-team-pair-observations-excluded`,
`work-author-pair-observations-uncapped`.

**Evidence.** `CoauthorshipGraphBuilderSpec`:
`a work above the giant-team cap contributes no pairs, and the suppression is
counted` (cap 2 fires) and `a cap the fixture cannot reach leaves the pair set
unchanged` (cap 1000 does not fire). Both pass.

### B-2 — bounded top-k not wired, reported CLOSED

**Fixed.** `CoauthorshipGraphBuilder.build` §4a applies
`BoundedEvidence.topK` **before** any array is materialised, and carries the true
per-pair total from `groupTotals`. `ExportConfig.evidenceTopK` and
`ExportConfig.giantTeamCap` are **deleted** — they were validated and never read,
and they disagreed with the enforced limit (16 vs 8).

**Evidence.** `CoauthorshipGraphBuilderSpec`: `the evidence arrays respect the
configured limit and report truncation`; `ExportSpec`: `the export config carries
no evidence or giant-team bound`. All pass.

## Major

### MJ-1 — self-comparing export check
Replaced `export-neptune-and-s3-agree-on-row-counts` (two projections of one
vector) with `export-row-counts-match-files-on-disk`, which reads the table
directory and requires a non-zero count to be backed by a non-empty part file.
`ExportSpec` now has both a positive and a negative case.

### MJ-2 — mislabelled check classes
`CheckClasses` added to all five invariant objects with a `classesAreComplete`
guard. Corrected: `temporal-delta-arithmetic` → **a**,
`temporal-population-flag-matches-counts` → **b**, the three `participation-*`
aggregate checks → **b**, `semantic-profile-sentence-matches-numbers` → **a**,
`semantic-coverage-counts-match-tables` → **b**, three `export-manifest-*`
checks → **a**.

### MJ-3 — hard-coded check counts
`RunEvidence.integrityFacts` now reads `CheckNames.size` from each invariant
object and throws if a layer declares zero. The reported `0`s for `metrics`,
`components`, `communities` were 32, 29 and 32.

### MJ-4 — RR2 and the full RR table
`S12-spark-local-run.md` cites `dblp-widened-2026-10-31.xml`, sha256
`fd93e58a…`, and states it is a first-1,048,576-byte slice.
`S13-test-engineer.md` §6 states all nine rules.

### MJ-5 — sections verified by heading only
Not repaired; **disclosed**. `paths` is not driven by this run and the report
says so. Recording a scope limitation honestly is the correct outcome.

## The report that was wrong

`S12-spark-local-run.md` §5 claimed both M3 obligations `CLOSED`. §5 now opens by
stating that the claim was wrong and why. A corrected report that does not record
that it was corrected destroys the evidence that review worked.

## Still open (unchanged, and stated)

E7 (S3/S4 no `release()`), `per-work-self-join-disclosure` (**OPEN** — the cap
bounds the quadratic, it does not remove it), n3, and the `CanonicalSchemas.Work`
duplicate column (`domain-engineer`).

## Request

Re-review the repair diff. Two specific things worth attacking:

1. Whether the new `capped pool + giant-team excluded = uncapped pool` identity
   is a real measurement or another arithmetic restatement.
2. Whether `export-row-counts-match-files-on-disk` reads disk independently, or
   whether `ExportedTable.rowCount` and the file listing both descend from the
   same write.

## Disclosure

Same `deepseek-flash` family; not cross-model validation.
