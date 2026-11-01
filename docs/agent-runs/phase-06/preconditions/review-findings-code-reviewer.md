# Review findings — Phase 6 preconditions (code-reviewer, read-only)

Orchestrator-assembled record of the review returned for
`work-order-code-reviewer.md`. The reviewer wrote no file; this is the
orchestrator's transcription of its final message. Verdict: **REQUEST CHANGES**.

Review independence: same-family (`deepseek-flash`) review, not cross-model
validation; shared blind spots possible.

## Blocking

**B1 — ER evidence misstates identifier coverage.**
`raw/er-widened-counts.txt:25` says "0.0 measured (disagreement)";
`report-entity-resolution-engineer.md:104,121` says "measured 0.0
(disagreement) 970". `AuthorFeatures.scala:165-190` defines available = *either*
side carries any author identifier. So 1,356 = 1,005 both-sided + 116 A-only +
235 B-only, and 970 = 619 both-sided non-agreements + 351 one-sided. "available
1,356/1,469 (92.3%)" therefore overstates both-sided evidence (1,005/1,469 =
68.4%). Derived: 1,005 = 386 positive + 598 conflict + 21 both-sided
uncomparable (malformed). Those 21 pairs are invisible in the counts file and
matter to Phase 6.

**B2 — P4 report's unlabelled-population statement is false.**
`report-entity-resolution-engineer-run-02.md:245-246` says "the 371 UNRESOLVED
author pairs with one-sided identifiers (all 475 UNRESOLVED author pairs are
one-sided)". It contradicts the same report at `:95` and the counts file. Correct
decomposition: 475 = 350 one-sided + 21 both-sided uncomparable + 104 no
identifier. "870 identifier-disagreeing author pairs" is really 498 unlabelled
conflicts + 21 uncomparable + 350 one-sided + 1 accepted one-sided.

## Major

**M1 — 1.0/1.0 is a definitional identity, not a measurement.** The sheet takes
100 ACCEPTED + 100 CONFLICT and labels them by the same identifier predicate that
produced the outcomes; TP/FP/TN/FN = 100/0/100/0 are fixed by construction. The
report says "consistency result" but not "definitional"; `metrics-widened.json`
carries no caveat. Phase 6 must not cite 1.0 as matcher quality.

**M2 — gold-file provenance contradicts the reader contract.** `GoldSet.scala:46`
says "manually reviewed examples" and `:77-85` says the file is human-owned and
the reader never fills a label. The file is written by `apply-h9-rule.py` and
stamps `reviewer = Minh Ngo` on 250 rows no person read. H9/H10 authorise this
and the report discloses it, but H7 must waive the assumption explicitly.

**M3 — integrity policy's caps contradict themselves.** 
`datasets/checksums/integrity-policy.md:137-140` (5 OpenAlex, 400,000 total) vs
the same section's run-04 bullet (25 OpenAlex, 1,048,576 total) vs `:166-168`
("a higher cap requires a new human decision"). Run 04 made 50 requests; H8
covers only the DBLP range.

**M4 — Phase 4 acceptance criterion not met as written.** The order says the two
runs' data outputs are "byte-identical"; `report-hadoop-engineer-run-02.md:50-58,
241-246` records they cannot be because `pipelineRunId` is in every record. The
normalised claim is proved (333/333), so this is a criterion amendment.

**M5 — Phase 6 inputs are not durable.** The Phase 4 export, decided pairs and
metrics live only under git-ignored `target/**`; the 41 samples are untracked
today. Phase 6 must regenerate from the 41 committed bytes or pin the export, and
must not cite `target/**` as committed evidence.

## Minor

- **m1** `IdentifierJoinPrepJob` counters do not reconcile (input 619, accepted
  397, duplicate 267, missingKey 54, conflict 26).
- **m2** P3 determinism asserted, not evidenced; no committed diff or per-part
  hashes (unlike P2).
- **m3** No committed `sbt check` log for P2 or P4; only quoted lines.
- **m4** `raw/dataset-validation-run-04.log:28-31` prints
  `REMOVED_OPENALEX=0 / REMOVED_CROSSREF=0` while the log proves 14 files /
  303,303 B removed.
- **m5** "+239 (40.83x)" is a cross-corpus delta against the synthetic corpus,
  not a like-for-like gain.
- **m6** The 50 work labels rest on a block-member join with a first-record
  tie-break, not the canonical work record.
- **m7** P4 order says "the same ten columns" (the sheet has nine) and "ordered
  by pairId" (the implementation used pairKey).
- **n1** The DBLP file is labelled observed although its prolog/wrapper is
  constructed; the selection rule makes it traceable.
- **n2** Correction 1 authorises "one further bounded range request" that run 03
  did not make (zero DBLP requests).
- **n3** H5 "5 ORCIDs x up to 5 works" vs 59 DBLP + 25 OpenAlex + 10 Crossref
  works; state whether H5 bounds only the ORCID-centroid sampling.
- **n4** `researcherMetrics.labelled = 250` includes 50 work labels; the P4
  report quotes it in the author section.
- **n5** `raw/gold-set-summary.txt` "rows citing a one-sided identifier only: 0"
  is true of the selected rows only.

## Residual risks for the Phase 6 work order (R1-R9)

1. Scale: 41 files / 238,260 B; 59 DBLP + 25 OpenAlex + 10 Crossref works, 5
   ORCID persons, 1 OpenCitations record. Not a snapshot; the README 100k/1M/10k
   targets are not met and must not be claimed. EMR deferred (H2).
2. DBLP is the first 1,048,576 gzip bytes of a daily-rebuilt 1,110,687,071-byte
   object; the durable artefact is `dblp-widened-2026-10-31.xml`
   (sha256 `fd93e58a...`).
3. Identity coverage: 396 accepted (26.9%), 598 conflict (40.7%), 475 unresolved
   (32.3%). Only 1,005/1,469 pairs (68.4%) have identifiers on both sides;
   one-sided identifiers are scored 0.0 by design, not as contradiction.
4. Work identity: 75 work pairs, 0 accepted, 75 conflict; work-identifier
   agreement positive 0. No work merges exist in the graph; work metrics are
   undefined (50 < 200 floor; 75 total).
5. The 1.0/1.0 is definitional; the Phase 5 recall interval `[0.003771,
   1.000000]` stands and is not replaced.
6. Labels are rule-applied; "Minh Ngo" names the rule author.
7. Phase 4 `CONFLICT_RECORDS=26` is key-to-multi-entity multiplicity; Phase 5
   `CONFLICT=673` is same-scheme value disagreement. Do not conflate.
8. OpenAlex contributes 216 openalex-scheme and 164 ORCID identity links: volume
   from a source that publishes author-level identifiers, not quality.
9. The synthetic DBLP fixture remains in the repo and is never counted.
