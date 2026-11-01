# Report — Phase 6 precondition P2 run 02: Phase 4 re-run on the corrected widened corpus (hadoop-engineer)

This is a **RUN** order. The corrected OpenAlex and Crossref payloads from the
dataset-engineer's P1b run 04 were staged, two full pipeline runs were executed,
and both passed with **0 rejects on all four external sources** and
`PIPELINE status=OK`. The identifier-coverage claim is now measurable across all
five sources.

No Scala source, test, dataset or Phase 4/5 record was modified. No Spark job
ran. No AWS, EMR or Terraform call was made.

```text
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-hadoop-engineer-phase4-rerun.md
  (inputs approved by decisions.md H4, H5, H8; supersedes no record from run 01)
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-hadoop-engineer-run-02.md (this file)
  - docs/agent-runs/phase-06/preconditions/raw/phase4-widened-run-002.log
    (12,951,483 B; sha256 da239f4605c505211b52160fb33a8c126e8e9f727513b0ec6a3b89f8370f8e6b;
    verbatim copy of the run log, hash equal to the source file)
  - docs/agent-runs/phase-06/preconditions/raw/phase4-widened-run-003.log
    (12,962,671 B; sha256 7147ed18a52ca0728e275cb22cb9afc0c8773672d19484196903273442cdacf9;
    verbatim copy, hash equal to the source file)
  - docs/agent-runs/phase-06/preconditions/raw/phase4-widened-counts-02.txt
    (773 lines: 42 staged sha256, counters, 45-partition line counts, coverage,
    reject and conflict inventories, determinism, 333-row per-part sha256 table)
  - target/phase-06-input/{dblp,openalex,orcid,crossref,opencitations}/ (42 staged
    files, git-ignored staging area, not a deliverable)
  - target/phase-04-pipeline/phase04-widened-002/** and
    target/phase-04-pipeline/phase04-widened-003/** (run trees, git-ignored)
FILES MODIFIED: none in the repository. `git status --porcelain` shows no change
  under modules/, tests/, build.sbt, project/ or docs/agent-runs/phase-04/**.
  The tracked modifications present (`datasets/dataset-manifest.yaml`,
  `datasets/checksums/samples.sha256`, `datasets/checksums/integrity-policy.md`,
  `datasets/samples/README.md`) are the dataset-engineer's uncommitted P1b work,
  timestamped 21:46–21:49 local, before this run started at 21:57; this run did
  not touch datasets/**. Run-01 evidence is preserved unmodified.
COMMANDS RUN: see "Commands and exit codes" (8 numbered commands, including one
  rejected sbt invocation and the read-only measurements).
TEST RESULTS: `bash scripts/build/check.sh` PASS, sbt exit 0,
  904 tests (6 + 88 + 52 + 350 + 68 + 8 + 332), Failed 0, Errors 0,
  0 `[error]` lines, recorded_at=2026-11-01T03:06:17.930Z
VALIDATION RESULTS: run phase04-widened-002 and phase04-widened-003 both
  `PIPELINE status=OK`; DBLP 59/59, OpenAlex 25/25, ORCID 5/5, Crossref 10/10,
  OpenCitations 1/1 accepted, **0 rejected records in every job and no `rejects/`
  directory in either run tree**; identifier-key **245** vs the 6-record baseline
  (+239, 40.83x), identity-link **584** vs 11 (+573, 53.09x); 333 part-* files
  with identical normalised sha256 in both runs (0 differences); the literal
  "byte-identical" acceptance wording is met only after normalising
  `pipelineRunId`, which every record carries — see "Determinism"
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks" — the headline one is that the raw run trees are NOT
  byte-identical by construction, because `Provenance.pipelineRunId` differs by
  design between two runs with different `--run-id`
MANUAL ACTION REQUIRED: the H7 human gate approving the widened inputs for
  Phase 6, and a decision on the determinism wording (normalised comparison) so
  the acceptance criterion is stated in a form the record format permits. No AWS
  action, no EMR action, no cost gate involved
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (0 rejects; run-01 blocker closed by dataset-engineer
  run 04, whose 25 bare OpenAlex work objects and 10 Crossref work-list envelopes
  are accepted here as 25/25 and 10/10)
NEXT GATE: H7 human gate on the widened inputs -> Phase 6 Spark work orders
```

## What changed relative to run 01

| Aspect | Run 01 (`phase04-widened-001`) | Run 02 (this report) |
|---|---|---|
| Staged files | 21 (incl. envelope shapes) | **42** = 41 widened + OpenCitations |
| OpenAlex | 5 inputs, 0 accepted, 5 rejected `OPENALEX_UNSUPPORTED_TYPE` | **25 inputs, 25 accepted, 0 rejected** |
| Crossref | 9 inputs, 0 accepted, 9 rejected `CROSSREF_EMPTY_DOCUMENT` | **10 inputs, 10 accepted, 0 rejected** |
| DBLP / ORCID / OpenCitations | 59/59, 5/5, 1/1 | 59/59, 5/5, 1/1 (unchanged) |
| `identifier-key` | 75 | **245** |
| `identity-link` | 141 | **584** |
| Runs executed | 1 (second run stopped by the boundary) | **2**, both OK, determinism proved |

The two run-01 reason codes do not occur anywhere in either new run:
`find target/phase-04-pipeline/phase04-widened-002 -type d -name rejects`
returns nothing and the reject-file count under the tree is 0.

## Per-job counters (identical in both runs)

| Job | input | accepted | rejected | missingKey | duplicate | conflict | schemaFailure |
|---|---|---|---|---|---|---|---|
| `DblpExtractJob` | 59 | 59 | 0 | 0 | 0 | 0 | 0 |
| `ExternalNormalizeJob(OPENALEX)` | 25 | 25 | 0 | 0 | 0 | 0 | 0 |
| `ExternalNormalizeJob(ORCID)` | 5 | 5 | 0 | 0 | 0 | 0 | 0 |
| `ExternalNormalizeJob(CROSSREF)` | 10 | 10 | 0 | 0 | 0 | 0 | 0 |
| `ExternalNormalizeJob(OPENCITATIONS)` | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| `IdentifierJoinPrepJob` | 619 | 397 | 0 | 54 | 267 | 26 | 0 |
| `BlockingJob` | 347 | 2025 | 0 | 0 | 504 | 0 | 0 |
| `MatchCandidateJob` | 2025 | 0 | 0 | 0 | 0 | 0 | 0 |
| `PublicationTeamJob` | 95 | 85 | 0 | 0 | 10 | 0 | 0 |
| `GraphExportPrepJob` | 7202 | 7013 | 0 | 0 | 189 | 0 | 0 |

`MatchCandidateJob` additionally emitted 2817 match candidates;
`PublicationTeamJob` emitted 425 pair observations. `MISSING_KEY_RECORDS=54`
counts join inputs with no identifier claim at all — it is not a reject and
writes no reject record (mapper increments it when `decoded.claims.isEmpty`).

`PIPELINE status=OK maxTeamSize=19 largestPairExpansion=171
largestBlockingGroup=33 reducers=2` — twice, with run-specific `exportRoot`.

## Identifier coverage (the number this precondition exists to move)

| Export | Run 02 | Phase 4 baseline | Delta |
|---|---|---|---|
| `export/entity=identifier-key/**` | **245** | **6** | +239 (40.83x) |
| `export/entity=identity-link/**` | **584** | **11** | +573 (53.09x) |

Baseline: `docs/agent-runs/phase-04/phase-gate.md` item 18 records 6
identifier-key records; the accepted tree `phase04-local-005` was re-measured
here as 6 identifier-key and 11 identity-link.

By scheme, `identifier-key` is `doi 85 + openalex 80 + orcid 80 = 245`. The
baseline was `doi 1 + openalex 4 + orcid 1 = 6`, and run 01's `openalex` stratum
was 0 because every OpenAlex file was rejected — that stratum is now 80, and
`doi` grew from 1 to 85. All 245 keys are distinct; no key is duplicated across
sources in the export.

`identity-link` by `(source, scheme)`: `(CROSSREF, doi) 10`,
`(CROSSREF, orcid) 38`, `(DBLP, doi) 59`, `(DBLP, orcid) 71`,
`(OPENALEX, doi) 15`, `(OPENALEX, openalex) 216`, `(OPENALEX, orcid) 164`,
`(OPENCITATIONS, doi) 1`, `(ORCID, orcid) 10` = 584. By entity kind:
work 85, author 285, researcher 5, author-mention 209.

One attribution shift is worth recording rather than hiding: the DBLP
`identifier-key` partition is 70 here and 74 in run 01. That is not a loss. The
export holds one row per key attributed to one source, and four ORCID keys that
run 01 attributed to DBLP are now attributed to CROSSREF, which also supplies
them. Set comparison: run-001 keys (75) ⊆ run-002 keys (245), 0 keys lost, 170
gained, 4 re-attributed (`0000-0001-9199-2110`, `0000-0001-9649-1358`,
`0000-0002-9669-5067`, `0000-0003-2123-8221`).

## Conflicts

`IdentifierJoinPrepJob conflict=26` counts **keys**, not rows. All 26 are
`entityKind=author`; 162 flagged claim rows were written to
`IdentifierJoinPrepJob/conflict`, and 151 rows carry `conflict=true` in
`export/entity=identity-link` after the export dedupe. Twelve keys are OpenAlex
`A...` author ids and fourteen are ORCIDs. Each conflicting key maps one
identifier value to several entities because Phase 4 does not merge author
mentions: one OpenAlex author on 5 works yields 5 entities, one ORCID on 20
records yields 20 entities. There is no pair of claims on the same key with
disagreeing identifier *values*; the multiplicity is exactly the deduplication
Phase 5 performs. Full per-key table in `raw/phase4-widened-counts-02.txt`
section 7.

## Output counts

45 `(entity, source)` partitions, 7013 records total, which equals
`GraphExportPrepJob accepted=7013`. Per entity: author-mention 219,
author-paper 216, block-member 2025, identifier-key 245, identity-link 584,
institution 45, match-candidate 2817, pair-observation 425, researcher 5,
source-author 252, team 85, venue 10, work 85. `export/entity=*/source=OPENALEX`
and `source=CROSSREF` partitions now exist for every entity those sources
produce; in run 01 they did not exist at all.

## Determinism

`diff -r --exclude='run-manifest.json'` between the two run trees differs, and
the difference is **only** `Provenance.pipelineRunId` (`...-002` vs `...-003`),
which every emitted record carries. Nothing else was assumed about that: the
trees were copied, every regular file outside `.crc`/`_mapred-local` had the run
id rewritten to `RUNID`, the four `external/<SOURCE>/<runId>/` directories were
renamed, and `diff -r` then returned **exit 0 with zero output lines**.

- 333 `part-*` files per tree, identical relative path sets.
- Raw sha256: 53 identical (zero-byte files), 280 differing — all only through
  the run id.
- Run-id-normalised sha256: **333 identical, 0 differing**.
- Raw `diff -r` also lists 38 `Only in` entries, all
  `_mapred-local/localRunner/mngo/job_local*` directories whose names embed the
  Hadoop job id; they hold no data records.
- No `run-manifest.json` exists anywhere in either tree (the order's exclusion
  is vacuous here; `RunManifest` is a typed view over Configuration keys, not a
  persisted file).

The per-part sha256 table is in `raw/phase4-widened-counts-02.txt` section 8.3.

## Commands and exit codes

```text
1. rm -rf target/phase-06-input && mkdir -p ... && cp -p <42 approved files>   exit 0
2. find target/phase-06-input -type f | sort | xargs sha256sum                 exit 0
3. sbt -batch "hadoop/Test/runMain ... LocalPipelineMain ... --run-id phase04-widened-002"
                                                                              exit 1
   -> this launcher rejects -batch ("Not a valid command: -"); no run tree was
      created and no job started. Dropped the flag, as run 01 also did.
4. sbt -Dsbt.log.noformat=true "hadoop/Test/runMain dev.scholarchain.hadoop.cli.LocalPipelineMain
     --output-base /home/mngo/projects/ScholarChain/target/phase-04-pipeline
     --run-id phase04-widened-002 --snapshot-id samples-2026-10-31-widened
     --snapshot-date 2026-10-31 --retrieved-at 2026-11-01T02:14:48Z
     --transform-version phase-4/1
     --dblp .../target/phase-06-input/dblp --openalex .../openalex --orcid .../orcid
     --crossref .../crossref --opencitations .../opencitations
     --reducers 2 --max-block-size 64 --max-author-team-size 100
     --max-pairs-per-work 50000"
   -> [success] Total time: 33 s, completed Oct 31, 2026, 9:58:07 PM            exit 0
      PIPELINE status=OK maxTeamSize=19 largestPairExpansion=171
      largestBlockingGroup=33 reducers=2
5. same command with --run-id phase04-widened-003
   -> [success] Total time: 32 s, completed Oct 31, 2026, 9:59:03 PM            exit 0
      PIPELINE status=OK maxTeamSize=19 largestPairExpansion=171
      largestBlockingGroup=33 reducers=2
6. diff -r --exclude='run-manifest.json' phase04-widened-00{2,3}               exit 1
   -> only pipelineRunId and Hadoop job-id directory names differ
7. normalised diff -r (run id -> RUNID) over copies of both trees              exit 0
   -> zero output lines; 333/333 normalised part sha256 identical
8. bash scripts/build/check.sh                                                 exit 0
   -> PASS (recorded_at=2026-11-01T03:06:17.930Z)
```

## Assumptions

1. The 42 staged files are the approved input set and are byte copies of their
   `datasets/samples/raw/` sources; the sha256 of every staged file is recorded
   in `raw/phase4-widened-counts-02.txt` section 1.
2. One OpenAlex file = one record, because `ExternalNormalizeJob` hands one file
   to `OpenAlexNormalizer.normalize`; the corrected files are one bare work
   object each, so 25 files = 25 records. One Crossref file is one document whose
   `message.items[]` holds exactly one work, so 10 files = 10 records.
3. The `identifier-key` baseline is the 6 recorded in the Phase 4 gate; the
   identity-link baseline 11 is re-measured from `phase04-local-005`.
4. `--reducers 2`, `--max-block-size 64`, `--max-author-team-size 100` and
   `--max-pairs-per-work 50000` are the order's values, used unchanged; no
   `--synthetic-dblp` and no `--max-records` were passed.
5. Hadoop DEBUG lines in both logs that print a `FileNotFoundException:
   HADOOP_HOME and hadoop.home.dir are unset.` and a
   `UserGroupInformation` `java.lang.Exception` trace are Hadoop's own caught
   diagnostics, logged at DEBUG by the local runner; both runs complete with
   `[success]` and `PIPELINE status=OK`, and no `[error]` line exists.
6. The sbt success line is the exit-status evidence for commands 4 and 5: the
   terminal integration did not capture the wrapper's `echo EXIT=$?` for those
   two invocations, so this report does not claim a measured `$?` it did not see.

## Risks

1. **Determinism wording.** The acceptance criterion says the two runs' data
   outputs must be byte-identical. They cannot be, by design: `pipelineRunId` is
   part of every record's `Provenance`, and the two runs necessarily have
   different run ids. The correct claim, proved here, is "identical after
   normalising the run id". If the criterion must hold literally, the record
   format has to stop carrying the run id — a contract change, not a run change.
2. **Coverage is not graph resolution.** 245 identifier keys and 584 links are
   ingestion coverage, not merged identities: the 26 conflicting keys remain 26
   until Phase 5. Quoting 584 as "resolved identities" would be wrong.
3. **Crossref/OpenAlex author-claim volume.** OpenAlex contributes 216
   `openalex`-scheme links and 164 ORCID links, far more than DBLP; Phase 6 must
   not read that as higher quality, only as higher volume from a source that
   publishes author-level identifiers.
4. **Log size.** The two new logs are ~13 MB each (39 MB of evidence with run
   01) because the order names `.log` paths and the local runner logs at DEBUG.
   Phase 4 stored its final gate log gzipped; the orchestrator may gzip these at
   commit time without changing content.
5. **Substitution risk.** Re-running with reshaped files, a record cap, or the
   synthetic fixture would still pass; the recorded staged sha256 list exists to
   make that detectable.

## Notes for the orchestrator

- The run-01 blocker is closed: the two reason codes do not occur, and 25 + 10
  real work records that were previously dropped now enter the join.
- Run 01's trees and evidence are untouched and remain the record of the
  rejected shapes.
- H7 (human approval of the widened inputs) is the next gate. This run does not
  self-approve the dataset and does not open Phase 6 Spark work.
