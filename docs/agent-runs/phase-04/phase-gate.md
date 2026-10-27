# Phase 4 gate — raw ingestion and Hadoop MapReduce

> **SIGNED**

No phase is accepted before the human architect signs this gate. This file was
prepared by the orchestrator. No value below may be pre-filled by an agent, and
no agent may sign it.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/27/26
- Human decision: RATIFIED
- Statement recorded verbatim: I ratified the work order in phrase 4
- Accepted commit hash: 6506a7a66138cd327d7c9c5b1396d3d049966f0b
- Signature / initials: MN

## What is being accepted

Phase 4 of the assignment work order (`README.md` lines 1107-1199): raw
ingestion and seven Hadoop MapReduce jobs, plus the tests that prove them.

| Order | Owner | Artifact |
|---|---|---|
| A1 | `dependency-updater` | `junit = "4.13.2"` Test-scope version value |
| A2 | `build-engineer` | `hadoop` Test-scope mini-cluster/HDFS/jobclient/JUnit and four JDK 17 opens |
| B | `hadoop-engineer` | `modules/hadoop/**`: contracts, parsers, normalisers, identifier/name helpers, blocking, pair generation, seven jobs, counters, rejects, driver, unit and mini-cluster tests |
| C | `test-engineer` | `tests/src/test/scala/**`: six adversarial suites, 53 tests |
| D | `code-reviewer` | Read-only review: round 1 REQUEST CHANGES; repairs R1-R4; round 2 REQUEST CHANGES; round 3 APPROVE WITH CONDITIONS recorded in `review-report.md` |

## Evidence

| Item | Location |
|---|---|
| Work order | `docs/agent-runs/phase-04/work-order.md` |
| Order reports | `docs/agent-runs/phase-04/reports/` |
| Review record | `docs/agent-runs/phase-04/review-report.md` |
| Command/result table and freshness | `docs/agent-runs/phase-04/validation.txt` |
| Gate log (gzip) | `docs/agent-runs/phase-04/raw/sbt-check-final.log.gz` |
| Bounded pipeline log and job summary | `docs/agent-runs/phase-04/raw/local-pipeline.log`, `raw/pipeline-jobs.txt` |
| Export partition counts and totals | `docs/agent-runs/phase-04/raw/export-counts.txt`, `raw/export-totals.txt` |
| Input checksums | `docs/agent-runs/phase-04/raw/pipeline-inputs.sha256` |
| Retained failed attempts | `raw/local-pipeline-{compile-classpath,relative-path,unknown-flag}-attempt.log` |

## Gate criteria and status

| Criterion (assignment) | Status | Evidence |
|---|---|---|
| At least two real MapReduce jobs execute, not collection operations disguised as MapReduce | met | four jobs on a real `MiniMRCluster` YARN run, `job_` ids, map and reduce counters; `GraphExportPrepJob` and `PublicationTeamJob` shuffle with explicit reducers |
| DBLP parser handles record boundaries correctly | met | non-splittable input format; scanner unit tests; adversarial XML suite; DTD/external entities disabled |
| Pair generation passes 1, 2, 3 and larger author lists | met | 0/1/3/10 pairs and 500 authors → 124,750; canonical and order-invariant; overflow and per-work cap guarded |
| Counters and reject outputs are visible | met | eleven named counters per job in the pipeline summary; versioned `rejects/<job>/schema-version=<v>/reason=<CODE>/`; tests read `Job.getCounters()` |
| Repeated runs with the same input produce equivalent logical output | met | mini-cluster two-base byte comparison; job-level determinism tests; driver two-base test |
| Sample results contain provenance | met for observation records | every `WorkRecord`, `AuthorMention`, `SourceAuthorRecord`, `CanonicalResearcher`, `IdentityLink`, `BlockFeature`, `MatchCandidate`, team, author-paper and pair-observation record decodes with `Provenance`; the bare `IdentifierKey` does not (see limitation 18) |
| Test engineer adds adversarial XML, Unicode, missing-field, duplicate-ID, common-name, giant-team cases | met | six suites, 53 tests in `tests/**` |
| Code reviewer returns APPROVE | met with conditions | round 1 REQUEST CHANGES; repairs R1-R4; round 2 REQUEST CHANGES; round 3 APPROVE WITH CONDITIONS. The conditions are limitations 1-18 below; all evidence-text corrections from round 3 are applied |
| `sbt check` is the definition of done | met | `CHECK_EXIT=0`, 539 tests, marker written by the wrapper |
| Module boundaries and build policy | met | `validateModuleGraph` passes; `hadoop` Scala 3.3.9 depends only on `core`; no Scala 2.12/3 boundary violation |
| Local bounded pipeline runs | met | `PIPELINE_EXIT=0`; ten `JOB ... status=OK` lines; `export-counts.txt` reconciles with job counters |

## Known limitations the human is accepting

1. **Same-family review.** Implementation and review both used `deepseek-flash`.
   This is not cross-model validation; shared blind spots remain possible. The
   first review returned REQUEST CHANGES, and the repairs were reviewed again in
   a fresh read-only pass; the verdict is in `review-report.md`.
2. **Whole-file DBLP ingestion.** `DblpXmlInputFormat` never splits a file, so
   one DBLP file is one map task and must fit in one map heap (`DefaultMaxFileBytes`
   2 GiB). Record-level splitting is deliberately refused to protect boundaries.
3. **Mini-cluster is local YARN, not EMR.** The suite runs `MiniMRCluster` on
   `file:///` with two NodeManagers. It proves the jobs execute through the
   Hadoop framework; it is not EMR-scale evidence.
4. **No EMR smoke-run script.** That script is owned by the infrastructure
   workflow (Phase 12/13), not by `hadoop-engineer`.
5. **Bounded pipeline uses `LocalJobRunner`.** 201 DBLP articles (1 committed
   synthetic sample + 200 seeded synthetic) plus one observed sample per source.
   `maxTeamSize=5`, `largestPairExpansion=10`, `largestBlockingGroup=57`; this is
   not evidence of large-scale behavior.
6. **Topic output is absent from the sample run.** The committed OpenAlex sample
   carries no `topics`/`concepts`, so no `entity=topic` partition is produced.
   The normaliser and export path are implemented and tested with inline
   fixtures; the sample limitation is a data fact, not missing code.
7. **DBLP `url` elements are parsed but not persisted.** No core work field
   carries a URL in Phase 4; `ee` values remain the persisted link source and
   feed DOI/arXiv identifiers.
8. **Provenance carries no per-record checksum or license.** Checksums are
   recorded for the input snapshot (`pipeline-inputs.sha256`, matching
   `datasets/checksums/samples.sha256`); per-record checksums would require a
   `Provenance` contract change and are deferred.
9. **`DBLP_DUPLICATE_KEY` is reserved, not emitted.** Phase 4 detects duplicate
   identifier claims in `IdentifierJoinPrepJob` and duplicate work observations
   in `PublicationTeamJob`, counted with `DUPLICATE_RECORDS`; the reason code is
   documented as a later dedup-stage concern.
10. **Counter semantics are per job.** `OVERSIZE_AUTHOR_TEAM_RECORDS` is observed
    by three jobs and cannot be summed across them; `EMITTED_PAIR_RECORDS`
    counts coauthor pair observations while `EMITTED_MATCH_CANDIDATE_RECORDS`
    counts identity candidates.
11. **`IDENTITY_LINK_MISSING_MENTION` is proven through the pure path.** No
    upstream normaliser can produce a mention-less source-author from real
    input, so the reject classification is tested at the pure boundary and
    through `RejectPolicy`, not through a full job fixture.
12. **Relative `--output-base` is refused.** The driver requires an absolute
    base; the retained failed attempt shows why.
13. **Identifier agreement for matching uses author identifiers only.** Work
    DOI/arXiv are carried on `BlockFeature` but excluded from the identity
    feature, so coauthors of one work do not score as the same person.
14. **ORCID check-digit validation remains out of scope** (Phase 3 recorded the
    same limitation); Phase 4 validates ORCID shape only.
15. **Export is JSON Lines for Spark.** Phase 6 consumes
    `export/entity=<type>/source=<code>/part-*`; no Parquet or storage adapter
    exists yet.
16. **Adversarial counter assertions live in module tests.** `tests/**` has no
    Hadoop runtime dependency, so `AdversarialCommonNameSpec` and
    `AdversarialGiantTeamSpec` assert the pure bounding/pair behaviour, while
    the job-level `OVERSIZE_BLOCK_RECORDS` and `OVERSIZE_AUTHOR_TEAM_RECORDS`
    assertions live in `BlockingJobSpec` and `PublicationTeamJobSpec`. The
    behaviour is covered; the literal Order C placement is not.
17. **The gate log is stored gzipped** (`raw/sbt-check-final.log.gz`).
    `raw/test-suite-summary.txt` carries a readable extract (every suite total
    and the wrapper PASS line) so the counts can be checked without
    decompressing the full log.
18. **`IdentifierKey` is a bare, provenance-free, unversioned export record.**
    `identifier-key/` and `export/entity=identifier-key/` carry exactly
    `normalizedKey`, `scheme`, `source` and `sourceRecordId` (6 records in the
    accepted run), with no `Provenance` and no `schemaVersion`, because a key
    claim is a normalised tuple rather than an observation record. Phase 5 must
    not assume provenance or a schema version on this entity; the owning
    provenance lives on the `IdentityLink` rows that reference the key. If the
    human requires the generic contract rule for this record too, a
    `hadoop-engineer` contract change is needed before Phase 5.

## Post-signature actions (orchestrator)

1. Confirm the re-review verdict in `review-report.md` is APPROVE or APPROVE
   WITH CONDITIONS, and route any condition before committing.
2. Commit the phase as a single reviewed change, then record the commit hash in
   this gate by hand.
3. Restart before Phase 5.
4. Phase 5 (entity resolution) is owned by `entity-resolution-engineer` and
   consumes `match-candidate`, `identifier-key`, `identity-link` and
   `block-member` outputs. If Phase 5 needs any hadoop-local intermediate
   contract in `core`, that promotion is a separate `domain-engineer` order.
