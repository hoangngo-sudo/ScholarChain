# S14 review round 2 — `code-reviewer`

**Verdict: APPROVE WITH CONDITIONS.**

Round 1's two blocking findings (B-1, B-2) are repaired **in code**, with
non-vacuous tests. The repair introduced one new major defect and left one
finding not actually fixed. Both are addressed below; the conditions are met in
`reports/S14-spark-engineer-repairs-2.md`.

- Reviewer: `code-reviewer` (read-only; no edit, execute or delegate)
- Model: `deepseek-flash` — **same family**, not cross-model validation

## Blocking: none

- **B-1 fixed.** The cap is applied at `CoauthorshipGraphBuilder.build` §2a before
  the pair self-join, so the quadratic expansion does not run.
- **B-2 fixed.** `topK`/`groupTotals` are called in `src/main`;
  `ExportConfig` no longer carries `evidenceTopK`/`giantTeamCap`.

## Major, new — MJ-R1: the cap left an uncapped class in a capped identity

`workAuthorPairObservations` became the capped pool and `classified` is counted on
`cappedFacts`, but `duplicateFactGroups` was still grouped from `factsWithWork`,
the **uncapped** table. So `equalEdgeIdPairObservations` described a different
population from the pool it is folded into, and identities 1 and 2 could fail on
any input where an excluded giant work contains two facts sharing an `edgeId` —
a mention recorded twice on one work, which is legitimate. On real widened data
the build could throw in `requireReconciled` while nothing was wrong. The gate
passed only because the fixture's giant works happen to have distinct `edgeId`s.

**This is the most serious finding of either round**, because it would have
failed a production run rather than misreported one.

## Major, new — MJ-R2: the M3 status predicates were not measurements

- `giant-team-cap` used `if (counters.giantTeamAuthorCap >= 2) "CLOSED"`, a
  configuration-validity test that is always true, while its own comment said "a
  run where the cap excluded nothing measured nothing, so it is OPEN". The code
  contradicted the comment and ignored both exclusion counters.
- `bounded-evidence-top-k` used `longest <= configuredK`, which is precisely the
  criterion round 1 falsified. `truncatedPairs` was computed and printed but not
  consulted.

So the round-1 repair report's claim that "a missing or zero measurement reads
`OPEN`, never `CLOSED`" was false for both. The mechanisms are genuinely wired;
the derivation was not.

## Answers to the two questions asked

**Q1 — `capped pool + excluded = uncapped pool`: class (b), a set-partition
identity, not an independent measurement.** All three terms are
`Σ combinationsInGroup` over filtered subsets of the same `factsPerWork`. It
holds by construction. It is *not* vacuous — it is a real regression guard for
the exact bug it names, and it did fire when first written — but it must not be
quoted as independent corroboration of the pool magnitude.

**Q2 — the disk check is an independent source but coarse.** `rowCount` descends
from a frame `count()`; the listing reads the filesystem, so it is genuinely a
second source and MJ-1 is substantively fixed. But it compares only *emptiness*,
so a table claiming 100 rows over a 1-row file passes; the name overstated it;
and the zero-row clause false-positived on legitimately empty Spark output.

## Minor

`worksConsidered` is now uncapped while the pool is capped (MN-1);
`teamClass`/`candidatePairs`/`suppressionCounters` still had no production caller,
and the builder re-implemented the cap inline instead of calling `teamClass`
(MN-2); check name and empty-file clause (MN-3); S12 §5 wording (MN-4); the
repair report's description of the `participation-*` class did not match the
label definition (MN-5).

## Verified sound

MJ-2 landed and no mislabels remain beyond MN-5's wording;
`classesAreComplete` is a real guard asserted in five specs; MJ-3 reads
`CheckNames.size` and cannot report 0; MJ-4 cites the artefact and covers all
nine rules; S9/S10/S11 corrections match the code; `cappedFacts` is released and
no partition assumption was broken.

## What the reviewer could not verify

The generated `run-report.md` in `s12-local-005` (code path reviewed instead);
the actual counter values for `truncatedPairs`/`giantTeamWorksExcluded` in that
run; and it ran nothing — all "passes" rest on the recorded gate markers.
