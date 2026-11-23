# Hadoop MapReduce job contracts

The contract of every MapReduce job in `modules/hadoop`, read from the job sources on 2026-11-22
(commit `6093547`). The Scaladoc on each job object is the detailed authority; this page puts the same
facts side by side. Owner: `hadoop-engineer`.

## Shared rules (all seven jobs)

| Aspect | Rule | Source |
|---|---|---|
| Output format | JSON lines through `RunOutputFormat` (`TextOutputFormat[NullWritable, Text]`); one record per line, encoded by `core` `JsonCodecs` in case-class field order, so bytes are stable for a fixed record | `io/JsonOutput.scala` |
| Final output key/value | `NullWritable` / `Text` (one JSON line) | `JsonOutput.configure` |
| Named outputs | `MultipleOutputs`, one directory per output name; files are `part-<taskid>` inside it | `config/JobPaths.scala` |
| Compression | map output compressed with `org.apache.hadoop.io.compress.DefaultCodec` (`mapreduce.map.output.compress=true`); final output **uncompressed** JSON lines, because downstream jobs read it as text and a codec chosen at write time would be a hidden contract | `JsonOutput.configureCompression` |
| Combiner | **none** in any job: every reducer needs the complete group (dedup, conflict detection, block bounds), which a combiner cannot see | no `setCombinerClass` in the module |
| Partitioner | `DeterministicTextPartitioner` on the `Text` map key for every job with a reduce phase, so the key → reducer mapping does not depend on `String.hashCode` or JVM | each driver |
| Reducers | per-job entries of `scholarchain.reducers` in the run manifest, default **1**; 0 is refused for jobs with a reduce phase, because duplicates cannot be detected without one | `reducersFor` in each driver |
| Input paths | `scholarchain.input.paths` (comma-separated), set by the runner from the previous jobs' output directories | `inputPaths` in each driver |
| Run layout | `<outputBase>/<runId>/<snapshotId>/<JobName>/<output>/part-*`; rejects in `rejects/<JobName>/schema-version=<v>/reason=<CODE>/part-*`; export in `export/entity=<type>/source=<code>/part-*`. Every path comes from the manifest, never from a clock, host or task id | `JobPaths` |
| S3 prefixes | `outputBase` is a manifest value. Locally it is a file path; for the declared EMR run it is `s3://<curated bucket>/curated/hadoop`, with DBLP input under `s3://<raw bucket>/raw/`. The EMR role grants reads on `raw/*` and writes on `curated/*` only (`infra/terraform/modules/emr/main.tf`). **EMR was not run** (Phase 13 deviation D-1); every recorded run is local | manifest, Terraform |
| Idempotency | `scholarchain.overwrite` defaults to **false**: a run whose output already exists is refused by `RunOutputFormat`'s run-scoped check. With overwrite granted, only that run's directory is cleared, and the run and snapshot ids are validated as single path components first, so a bad id can never delete outside the output base | `RunManifest`, `JobPaths.clearForOverwrite`, `RunOutputFormat` |
| Determinism | outputs depend only on input and manifest: reducers sort values or pairs before writing, pair ids are canonical (lower id first), and no clock, random source or task order reaches a record | job Scaladoc |
| Counters | group `ScholarChain`: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`, `OVERSIZE_BLOCK_RECORDS`, `OVERSIZE_AUTHOR_TEAM_RECORDS`, `EMITTED_PAIR_RECORDS`, `EMITTED_MATCH_CANDIDATE_RECORDS`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS` | `counter/HadoopCounters.scala` |

## Per-job contracts

Order is the pipeline order in `cli/LocalPipelineMain.scala`.

### 1. `DblpExtractJob` (map-only)

| Field | Value |
|---|---|
| Input | DBLP XML (`dblp.xml`, gzip allowed), path from `scholarchain.input.paths` |
| Input format | `DblpXmlInputFormat`: a record reader that keeps each top-level DBLP record whole across input splits (a record that starts in a split is read to its end) |
| Mapper in → out | `(LongWritable offset, Text record XML)` → `(NullWritable, Text JSON)` |
| Reducers | 0 (map-only) |
| Outputs | `work`, `author-mention`, `source-author`, `venue` |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `OVERSIZE_AUTHOR_TEAM_RECORDS` |
| Rejects | `DBLP_DECODE_*`, `DBLP_MISSING_KEY`, `DBLP_MISSING_TITLE`, `DBLP_NO_AUTHORS`, `DBLP_MISSING_YEAR`, `DBLP_MALFORMED_YEAR`, `DBLP_UNSUPPORTED_RECORD_TYPE`, `DBLP_MALFORMED_XML`, `DBLP_UNDECLARED_ENTITY`, `DBLP_TRUNCATED_RECORD`, `DBLP_MISMATCHED_TAGS`, `DBLP_RECORD_OVERSIZE`, `DBLP_NORMALIZE_*` |
| Test fixture | `DblpExtractJobSpec`, `DblpRecordReaderSpec`; `datasets/samples/raw/dblp-record.synthetic.xml`; `SyntheticDblpCorpus` |

### 2. `ExternalNormalizeJob` (map-only, one run per source)

| Field | Value |
|---|---|
| Input | one external dataset per run: `scholarchain.source` ∈ OpenAlex, ORCID, Crossref, OpenCitations |
| Input format | per source (`inputFormatFor(source)`): `TextInputFormat` (one JSON record per line) for OpenAlex and Crossref; `WholeFileTextInputFormat` (one whole document per file) for ORCID XML and OpenCitations |
| Mapper in → out | `(key, Text document)` → `(NullWritable, Text JSON)` |
| Reducers | 0 |
| Outputs | `work`, `author-mention`, `source-author`, `institution`, `topic`, `researcher`, `identity-link` |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `OVERSIZE_AUTHOR_TEAM_RECORDS` |
| Rejects | `OPENALEX_*`, `ORCID_*`, `CROSSREF_*`, `OPENCITATIONS_*`, `IDENTITY_LINK_MISSING_MENTION` |
| Test fixture | `ExternalNormalizeJobSpec`; `datasets/samples/raw/{openalex-work.json, orcid-person.xml, crossref-work.json, opencitations-meta.json}` |

### 3. `IdentifierJoinPrepJob`

| Field | Value |
|---|---|
| Input | `work`, `source-author`, `researcher`, `identity-link` outputs of jobs 1-2 |
| Input format | `TextInputFormat` over JSON lines |
| Mapper in → out | `(LongWritable, Text JSON)` → `(Text "<scheme>:<normalised identifier>", Text identity-link JSON)` |
| Reducer in → out | all claims on one normalised identifier → `identity-link`, `identifier-key`, `conflict` |
| Reducers | manifest, default 1 |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `MISSING_KEY_RECORDS`, `DUPLICATE_RECORDS`, `CONFLICT_RECORDS` |
| Rejects | `IDENTIFIER_EMPTY`, `IDENTIFIER_UNKNOWN_SCHEME`, `IDENTIFIER_INVALID_{DOI,ARXIV,ORCID,OPENALEX,PMID,OMID}` |
| Test fixture | `IdentifierJoinPrepJobSpec`, `IdentifierNormalizerSpec` |

### 4. `BlockingJob`

| Field | Value |
|---|---|
| Input | `work`, `source-author` outputs |
| Input format | `TextInputFormat` over JSON lines |
| Mapper in → out | `(LongWritable, Text JSON)` → `(Text blockKey, Text keyed member JSON)`; primary and fallback keys from `BlockingKeys` |
| Reducer in → out | one block → `block-member` records; blocks over the cap are split into deterministic buckets and counted |
| Reducers | manifest, default 1 |
| Block bound | maximum block size from the manifest (16 in the Phase 15 runs); oversize policy: deterministic bucketing in the reducer and `OVERSIZE_BLOCK_RECORDS`. **Known limitation:** the bound is applied in the reducer, after it has received the whole block; there is no mapper-side pre-pass or salting |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `DUPLICATE_RECORDS`, `MISSING_KEY_RECORDS`, `OVERSIZE_BLOCK_RECORDS` |
| Rejects | `BLOCKING_EMPTY_NAME`, `BLOCKING_INVALID_CAP` |
| Test fixture | `BlockingJobSpec`, `BlockingKeysSpec` |

### 5. `MatchCandidateJob`

| Field | Value |
|---|---|
| Input | `block-member` output of job 4 |
| Mapper in → out | `(LongWritable, Text JSON)` → `(Text blockKey, Text member JSON)` |
| Reducer in → out | one bounded block → `match-candidate` records with deterministic `MatchFeatures` for each in-block pair |
| Reducers | manifest, default 1 |
| Counters | `INPUT_RECORDS`, `DUPLICATE_RECORDS`, `MISSING_KEY_RECORDS`, `EMITTED_MATCH_CANDIDATE_RECORDS` |
| Rejects | none written; unusable members are counted as `MISSING_KEY_RECORDS` |
| Test fixture | `MatchCandidateJobSpec` |

### 6. `PublicationTeamJob`

| Field | Value |
|---|---|
| Input | `work` outputs of jobs 1-2 |
| Mapper in → out | `(LongWritable, Text JSON)` → `(Text workId, Text work JSON)` |
| Reducer in → out | all observations of one work → one `team` record (ordered author mentions), `author-paper` records keyed by (work id, author position), and `pair-observation` records: unordered pairs, n(n-1)/2 per work, no self-pairs, each with work id, year, positions and source provenance |
| Reducers | manifest, default 1 |
| Pair cap | `scholarchain.max.pairs.per.work` (50,000 in every recorded run). For a work whose pair count would exceed it, the team and its author-paper rows are still written; only the quadratic pair expansion is refused, written as a `TEAM_PAIR_EXPANSION_EXCEEDED` reject. Separately, a team larger than the manifest's maximum author-team size is counted as `OVERSIZE_AUTHOR_TEAM_RECORDS` |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `DUPLICATE_RECORDS`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS`, `OVERSIZE_AUTHOR_TEAM_RECORDS`, `EMITTED_PAIR_RECORDS` |
| Rejects | `TEAM_MISSING_WORK_ID`, `TEAM_PAIR_EXPANSION_EXCEEDED` |
| Test fixture | `PublicationTeamJobSpec`, `PairGeneratorSpec` (hand-checked teams of 1, 2, 3 and larger) |

### 7. `GraphExportPrepJob`

| Field | Value |
|---|---|
| Input | every output above (works, mentions, source authors, venues, institutions, topics, researchers, identity links, identifier keys, block members, match candidates, teams, author-paper, pair observations) |
| Mapper in → out | `(LongWritable, Text JSON)` → `(Text "<entityType>|<stableId>", Text record JSON)` |
| Reducer in → out | one entity → one export record; extra copies counted as duplicates |
| Reducers | manifest, default 1 |
| Output | `export/entity=<type>/source=<code>/part-*` |
| Counters | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `DUPLICATE_RECORDS`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS` |
| Rejects | none written; unparseable or untyped lines are counted as `SCHEMA_FAILURE_RECORDS` |
| Test fixture | `GraphExportPrepJobSpec`; the end-to-end `MiniClusterIntegrationSpec` and `LocalPipelineMainSpec` run all seven jobs |

## The pair cap on real data: no pairs were dropped

The cap rejects only works with more than about 316 authors (316 × 315 / 2 = 49,770 ≤ 50,000 <
317 × 316 / 2 = 50,086). In the recorded real-data runs (`docs/agent-runs/phase-15/scale-comparison.md`)
the largest team was **33**, **39** and **62** authors at 2,000, 10,500 and 50,000 works, at most 1,891
pairs. So `TEAM_PAIR_EXPANSION_EXCEEDED` did not fire on real data, and every pair of every work was
emitted. The cap only bounds a single reducer against a work with several hundred authors, and even then the
work's team and author-paper records are kept.
