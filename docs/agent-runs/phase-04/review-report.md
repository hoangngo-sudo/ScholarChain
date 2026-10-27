# Phase 4 review record

Reviewer: `code-reviewer` (read-only in every round; no write, execute, or
delegate tool). Model: `deepseek-flash`, the same family as implementation.
This is **not** cross-model validation; shared blind spots remain possible.

## Round 1 — REQUEST CHANGES

Scope: the whole Phase 4 tree against `README.md:1107-1199`, `CLAUDE.md`,
`docs/agents.md` and the work order.

| Finding | Severity | Substance |
|---|---|---|
| B1 | BLOCKER | `GraphExportPrepJob` export identities ignored `blockKey`, collapsing distinct block memberships and match candidates |
| B2 | BLOCKER | `runId`/`snapshotId` were unvalidated path components; `clearForOverwrite` could delete outside the run base |
| M1 | MAJOR | `PublicationTeamJob` was map-only although the work order required map + reduce |
| M2 | MAJOR | Venue output, topics, institutions, abstracts, URLs and Crossref affiliations were missing from ingestion/export |
| M3 | MAJOR | Pair expansion could overflow `Int` and was not bounded by a cap |
| M4 | MAJOR | Match `identifier-agreement` used work DOI/arXiv as author identity evidence |
| M5 | MAJOR | `DBLP_DUPLICATE_KEY` was declared reachable but no job emitted it |
| M6 | MAJOR | Editor-only `proceedings`/`book` records were rejected |
| M7 | MAJOR | Order reports, validation record and complete export counts were absent |
| M8 | MAJOR | `ExternalNormalizeJob` could fabricate a mention id |
| M9 | MAJOR | Identifier-join survivor ordering was not total |
| m1-m6 | MINOR | Counter semantics, explicit partitioners, relative output base, test gaps, provenance checksum, validation test |

Repairs R1-R3:

- **R1** (`hadoop-engineer`): block-key-scoped export identities, path-component
  validation and relative-base refusal, pair overflow refusal and
  `scholarchain.max.pairs.per.work` cap, author-only identifier agreement,
  no fabricated mention ids (`IDENTITY_LINK_MISSING_MENTION`), total survivor
  ordering, distinct `EMITTED_MATCH_CANDIDATE_RECORDS`, explicit
  `DeterministicTextPartitioner` in every map+reduce job.
- **R2** (`hadoop-engineer`): `PublicationTeamJob` converted to map + reduce with
  manifest reducers and mini-cluster shuffle assertions; editor-only
  `proceedings`/`book` accepted with no invented mentions; `DBLP_DUPLICATE_KEY`
  documented as reserved and not emitted.
- **R3** (`hadoop-engineer`): DBLP `venue/` output and `url` parsing, OpenAlex
  institutions/topics/`abstractTextRef`, Crossref affiliations,
  `venue`/`institution`/`topic` export entity types, driver wiring.

## Round 2 — REQUEST CHANGES

The reviewer verified all R1-R3 code repairs as fixed (B1, B2, M1-M6, M8, M9,
m1-m3) but found new blocking defects:

| Finding | Severity | Substance |
|---|---|---|
| F1 | BLOCKING | `identifier-key/` contained `IdentityLink` records, so `GraphExportPrepJob`'s `IdentifierKey` decoder was dead and no `entity=identifier-key` partition existed |
| F2 | BLOCKING | `raw/pipeline-jobs.txt` was from run `phase04-local-002` while `validation.txt` cited it for run 004 |
| F3 | MAJOR | `validation.txt` cited a missing `raw/exit-codes.txt` |
| F4 | MAJOR | The gate cited a missing `review-report.md` |
| F5 | MAJOR | Cross-source `SourceAuthorRecord` export identity collapsed source-faithful observations |
| F6 | MAJOR | Order C's job-level counter assertions live in module tests, not `tests/**` |
| F7 | MINOR | The gate said ten counters; the pipeline prints eleven |
| F8 | MINOR | The driver did not expose `--max-pairs-per-work` |
| F9 | MINOR | The gate log was only gzipped, with no readable suite summary |

Repairs R4 and evidence repair:

- **R4** (`hadoop-engineer`): `identifier-key/` now contains bare
  `IdentifierKey` records (export produces `entity=identifier-key` with 6
  records); `source-author` export identity is source-scoped; the driver exposes
  `--max-pairs-per-work` with the 5,000,000 default. Gate green at 539 tests.
- **Evidence** (orchestrator): `pipeline-jobs.txt`, `export-counts.txt` and
  `export-totals.txt` regenerated from run `phase04-local-005`;
  `exit-codes.txt` and `test-suite-summary.txt` created; the gate wording
  corrected to eleven counters; item 16 records the Order C counter-placement
  limitation and item 17 records the readable gate extract.

## Round 3 — APPROVE WITH CONDITIONS

The reviewer verified F1-F9 fixed or validly recorded as a limitation:

- **F1** verified end to end: `identifier-key/` holds 6 bare `IdentifierKey`
  records, export produces `entity=identifier-key` (CROSSREF 1, OPENALEX 4,
  ORCID 1), and run 002 has no such partition.
- **F2/F3/F4/F7/F8/F9** verified against the regenerated evidence bundle.
- **F5** verified with before/after: external `source-author` rows went from 9
  to 12, restoring the source-faithful observations.
- **F6** verified as an accurate, documented limitation: `tests/**` has no
  Hadoop runtime classpath, so job-level counter assertions live in
  `BlockingJobSpec` and `PublicationTeamJobSpec`.

New findings were evidence-text only and were corrected before signature:

| Finding | Correction |
|---|---|
| N1 gate said 536 tests | corrected to 539 |
| N2 "every record decodes with `Provenance`" was false for the bare `IdentifierKey` | claim scoped to observation records; limitation 18 records the bare-key contract and the Phase 5 constraint |
| N3 R1-R3 vs R1-R4 | gate and order report reconciled to R1-R4 |
| N4/N5 report counts and repair provenance | corrected to 539 and R1-R4 |
| N6 quoted pipeline command omitted `--max-pairs-per-work 5000000` | added |
| N7 gate said `module-candidate` | corrected to `match-candidate` |
| N8/N9 evidence extracts lacked context | headers added to `test-suite-summary.txt` and `exit-codes.txt` |
| N10 work order said `block/` | reconciled to `block-member/` |

Final verdict: **APPROVE WITH CONDITIONS**, conditions limited to the documented
limitations (bare identifier key, adversarial counter placement, same-family
review) that the human is asked to accept in `phase-gate.md`.

Review separation: separate read-only session; same `deepseek-flash` family as
implementation; not cross-model validation.

