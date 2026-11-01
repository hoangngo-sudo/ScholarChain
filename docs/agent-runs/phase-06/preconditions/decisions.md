# Phase 6 preconditions — decisions and measured constraints

Owner of this record: orchestrator. It is **not** a gate and carries no signature.
The signed Phase 4 (`6506a7a`) and Phase 5 (`5ad3e73`) records are preserved
unmodified; nothing here amends or re-interprets them.

Date recorded: 2026-10-31. Recorded by: orchestrator, from statements made by
the human architect in the Phase 6 session.

## Human decisions

| # | Question | Human answer |
|---|---|---|
| H1 | Which input should Phase 6 build on? | **Widen the dataset first, then re-run Phase 4 and Phase 5.** |
| H2 | Scope of the required bounded EMR run | **Defer EMR**: accept local Spark plus `sbt check` now and record EMR as a pending cloud gate. |
| H3 | Is Phase 5 accepted although its Amendments paragraph still says UNSIGNED? | **Yes.** Commit `7c399bb` set the status to SIGNED and filled the accepted hash; the remaining UNSIGNED sentence is stale prose in a human-owned record and is not corrected by an agent. |
| H4 | May the corpus come from OpenAlex + Crossref + ORCID only, with DBLP as a synthetic fixture? | **No. Real DBLP is required.** |
| H5 | Bounded corpus size | **Small**: 5 ORCIDs x up to 5 works. |
| H6 | Gold labels for the re-run | **Label only the new identifier-bearing stratum.** |
| H7 | Where to record the widening | **New preconditions orders under `docs/agent-runs/phase-06/`**, original signed Phase 4/5 records preserved, their accepted commit hashes cited, and **one new human gate approving the widened inputs before Phase 6 builds on them**. The original Phase 4/5 approvals must not be claimed to cover the new dataset or re-run results. |
| H8 | Authorise a bounded DBLP route | **Authorised**: a new dataset-engineer script may fetch exactly bytes `0-1048575` of `https://dblp.org/xml/dblp.xml.gz` and extract a record sample, as a documented exception to the `fetch_sample.sh` denylist. |

## Why widening is required (measured, not asserted)

The Phase 4/5 snapshot is not observed bibliographic data. Phase 4's
`LocalPipelineMain` was run with `--synthetic-dblp 200 --seed 7`; the corpus is
one committed synthetic record plus 200 seeded synthetic DBLP articles, plus one
observed sample per external source. Consequences measured by Phase 5:

- 0 of 11,103 author pairs carried a *positive* identifier agreement.
- `identifier-agreement` was available on 9 of 11,103 pairs (0.08%).
- 0.39 of the published 0.90 author weight could never be supplied.
- 0 of 333 work pairs were accepted; work precision and recall are undefined.

## Prerequisite measurements (2026-10-31)

| Item | Result |
|---|---|
| `bash scripts/build/check.sh` | **PASS**, `recorded_at=2026-10-31T22:19:01.393Z` |
| Git tree before work | clean at `7c399bb` |
| JDK / sbt | Temurin 17.0.21+9 and sbt launcher present user-locally |
| AWS CLI | absent |
| `~/.aws` | empty |
| `infra/` Terraform | absent (first created in Phase 12) |
| Spark runtime | Spark 3.5.8 is `Provided`; no `spark-submit`; local Spark via the Scala 2.12 Test classpath |
| DBLP HTML/API/mirrors | HTTP 202 anti-bot challenge on every path tested |
| DBLP dump | HTTP 200, `accept-ranges: bytes`, `content-length: 1116087071` |
| DBLP range `0-1048575` | 1 MiB gzip -> 9,423,915 bytes XML -> 22,219 complete records |
| DBLP identifiers in that prefix | 20,590 records with a DOI `ee`; 2,021 author ORCIDs, 1,433 distinct, 299 repeated (max 14) |
| Raw `<author orcid>` occurrences in the prefix | 2,021 across 1,433 distinct ORCIDs |
| Records containing a DTD-declared named entity | 261 of the 2,021 identifier-bearing records |
| Top 5 ORCIDs after the order's entity filter (count desc, ORCID asc) | `0000-0002-9669-5067` (14), `0000-0001-9199-2110` (13), `0000-0002-7380-5876` (12), `0000-0001-9649-1358` (10), `0000-0003-2123-8221` (10) |
| Records for those ORCIDs | 59, all `incollection`, team sizes 1-6, 30,458 record bytes |
| OpenAlex works per ORCID | 105 / 454 / 504 / 202 / 23 |
| ORCID person endpoint | HTTP 200 for all five |
| Crossref by DOI | HTTP 200 |
| Phase 4 normalizers | already parse `author.orcid` and `author.id`; no parser change is assumed |

## Boundaries for the precondition work

- Phase 6 Spark code is **not** started until the new human gate approves the
  widened inputs.
- The synthetic DBLP fixture stays in the repository as a schema fixture and is
  never counted in a coverage or size claim.
- No claim in the re-run may be traced back to the signed Phase 4/5 approvals.
- The EMR run remains a pending cloud gate; no AWS operation is performed.

## Correction 1 (2026-10-31, before any file was written)

The first revision of this record listed `0000-0001-8202-285X` as the fourth
ORCID with 11 occurrences. That figure was a **raw** count taken before the
work order's rule 4 filter, which drops records containing a DTD-declared named
entity because the Phase 4 parser runs with DTD support disabled. All 11 of that
ORCID's occurrences are inside the 261 filtered records, so its post-filter count
is 0. The `dataset-engineer` run `P1` correctly stopped instead of substituting
identifiers. The post-filter ranking was then re-derived independently from the
same cached 1 MiB range and matches the run's output exactly:
`14, 13, 12, 10, 10` with `0000-0003-2123-8221` fifth. The order now states the
post-filter five and requires the script to report the full ranking.

Under H8 the orchestrator authorises **one further bounded range request** so
that the corrected selection can be executed, and records it here. The route,
the range (`0-1048575`) and every cap are unchanged; no other DBLP URL is
contacted.

## Human decision H9 — identifier-stratum labels (2026-11-01)

The human architect authorised a **mechanical, human-authored labelling rule**
for the identifier stratum, rather than filling the sheet by hand:

- `SAME` when at least one cited identifier scheme agrees on both sides;
- `DIFFERENT` when no scheme agrees and at least one scheme has both sides
  present with different values;
- otherwise the pair is `UNDECIDABLE` and is **excluded** from the gold file,
  because the reader's label vocabulary is closed to `SAME` and `DIFFERENT`.

Reviewer of record: **Minh Ngo**, applied mechanically by
`entity-resolution-engineer`. The report must say the labels were rule-applied,
not hand-reviewed row by row, and must not describe them as manual review.

## Human decision H10 — label-set size (2026-11-01)

`GoldSet.MinimumLabels = 200` is a hard read-only floor. The identifier stratum
holds 386 positive and 598 conflicting author pairs and 75 work pairs, so the
human directed that the sheet be **extended to at least 200 identifier-bearing
rows** and the H9 rule applied to all of them. The resulting precision and recall
describe the **identifier-evidence boundary**, not population precision: pairs
without identifiers remain unlabelled and the Phase 5 recall interval is not
recomputed.
