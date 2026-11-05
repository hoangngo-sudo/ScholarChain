# S14 phase review — `code-reviewer`, round 1

**Verdict: REQUEST CHANGES.**
Phase 6 is **not approved**.

- Reviewer: `code-reviewer` (read-only role, separate session and context)
- Reviewed tree: `971be0e` + the uncommitted S7–S13 working tree
- Basis of evidence: the authoritative gate `s13-gate-run-01`
- Model: every role binds `deepseek-flash`. This review is **same family**, not
  cross-model validation.

## Blocking findings

**B-1 — the M3 giant-team cap is applied to nothing, but reported CLOSED.**
`BoundedEvidence.teamClass`/`suppressionCounters` have **no production caller**;
`ExportConfig.giantTeamCap` is validated and never read. Pair generation lives in
`CoauthorshipGraphBuilder` and has no team-size cap, so a work with more than the
cap still contributes every pair. `RunEvidence` records the obligation `CLOSED`
and the S12 report repeats it. This is a definitional item presented as a
measured closure — the failure mode M3 itself named.

**B-2 — the M3 bounded top-k is likewise not wired, and reported CLOSED.**
`BoundedEvidence.topK`/`groupTotals` have no production caller. The live bound is
`sort_array(collect_set(...))` then `slice(...)`, i.e. *collect everything and
slice* — the exact defect M3 named. The measurement offered as proof ("longest
array 4, configured k = 8") cannot distinguish a working bound from an input too
small to exceed it. The two limits also disagree: `evidenceWorkIdLimit = 8` (the
one actually applied) and `evidenceTopK = 16` (the one the report quotes).

## Major findings

- **MJ-1** `export-neptune-and-s3-agree-on-row-counts` compares two manifests the
  exporter built from the same vector. Self-comparison, class (a).
- **MJ-2** Three checks are labelled independent in reports but are not:
  `TemporalInvariants.deltaArithmetic` (same in-memory tuples both sides — a true
  tautology), `TemporalInvariants.populationFlagMatchesCounts` (recomputes the
  same equality), and `BridgeInvariants`' participation max/min aggregate
  (compares the bridge frame with a summary of the bridge frame).
- **MJ-3** `RunEvidence` hard-codes per-layer check counts, reporting `0` for
  `metrics`, `components` and `communities`, which actually run 32, 29 and 32
  checks. The one section S12 is required to produce carries false measurements.
- **MJ-4** RR2 is not satisfied: neither the S12 report nor the generated report
  cites the DBLP durable artifact or its checksum. S13's RR table omits RR2, RR6
  and RR7.
- **MJ-5** "All eleven required report sections" is verified by heading presence
  only. `paths` reports that the behaviour was not exercised.

## Minor

`giantTeamCap`/`evidenceTopK` are dead configuration; the export's table-offer
check is class (a); `SemanticInvariants.sentenceMismatch` reuses the builder's own
expression for the profile sentence (the work/community sentences *are*
duplicated and do count); `coverageCountMismatch` is class (b) mislabelled; the
temporal delta permits a gap between windows; the DynamoDB key is a single
placeholder `pk`; the S3 Vectors manifest describes an index that does not exist.

## What the review confirmed as sound

- `KCoreInvariants` is the strongest object in the phase: 15 checks, none
  tautological, with `minimum-degree` recomputed from the graph edge set.
- The k-core peeling bookkeeping is correct including the K4 never-peels case,
  and the survivor core is *measured* then asserted against the loop's own claim.
- Report test counts verify exactly: S8 17, S9 14, S10 11, S11 22, S13 15.
- The M2 non-waiver holds — no Phase 6 artifact presents a matcher-quality
  figure, and no work precision/recall is claimed anywhere.
- RR1, RR4, RR7 and RR9 are met.
- E7, n3 and the M3 quadratic disclosure are honestly stated open.

## Routing

Repairs belong to `spark-engineer` (S2/S7/S9/S10/S11/S12 code) except the S12
report claims, which belong to `spark-engineer` as the S12 author. The
`CanonicalSchemas.Work` duplicate column belongs to `domain-engineer`.
