# Data lineage

Owner: `documentation-engineer`. This page traces the chain from the DBLP source snapshot to a
verified answer, with the checksums and run identifiers that the phase records contain. Where a
checksum or run identifier is not recorded in the repository, the gap is stated instead of being
filled in.

Sources: `docs/agent-runs/phase-15/real-data-slices.md`,
`docs/agent-runs/phase-15/scale-comparison.md`,
`docs/agent-runs/phase-15/run-p15-dblp10500-002.md`,
`docs/agent-runs/phase-15/neptune-load-runbook.md`,
`docs/agent-runs/phase-15/vector-ingestion.md`,
`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`,
`experiments/evaluation/manifest.json`, `docs/evaluation.md`, `datasets/dataset-manifest.yaml`.

## 1. Chain at a glance

```mermaid
flowchart TD
  DBLP["DBLP XML dump<br/>2026-11-19 snapshot"] --> SLICE["Deterministic slice<br/>slice_dblp_dump.py"]
  SLICE --> K10["10.5k slice<br/>sha256 fa0f26e2..."]
  K10 --> HAD["Hadoop MapReduce<br/>7 jobs"]
  HAD --> ER["Entity resolution<br/>identity clusters and decisions"]
  ER --> SPK["Spark analytics<br/>temporal graph, metrics, communities"]
  SPK --> EXPP["Parquet export"]
  SPK --> EXPN["NDJSON siblings"]
  EXPN --> UPLOAD["Human-run upload<br/>scripts/deploy/upload-export.sh"]
  UPLOAD --> NEP["Neptune bulk load<br/>3,021 nodes, 5,687 edges"]
  UPLOAD --> SVE["S3 Vectors ingestion<br/>3,074 vectors"]
  UPLOAD --> S3R["S3 RAG bucket<br/>semantic-context NDJSON"]
  UPLOAD --> DDB["DynamoDB RunLedger"]
  NEP --> BUNDLE["Evidence bundle<br/>ev- ids"]
  SVE --> BUNDLE
  S3R --> BUNDLE
  BUNDLE --> VERIFY["Claim verification"]
  VERIFY --> ANSWER["Verified answer<br/>evidenceIds and verificationStatus"]
```

## 2. Stage 1: source snapshot

| Field | Value | Source |
|---|---|---|
| Source | `https://dblp.org/xml/dblp.xml.gz` with `dblp.xml.gz.md5` and `dblp.dtd` | `docs/agent-runs/phase-15/real-data-slices.md` section 1 |
| License | CC0 1.0 (`datasets/licenses/dblp.md`) | same |
| Server `last-modified` | Thu, 19 Nov 2026 22:14:08 GMT | same |
| Size | 1,122,310,554 bytes | same |
| Published MD5 | `3aa5d12ca2c25d93172b75d0385ce890`; `md5sum -c dblp.xml.gz.md5` printed `dblp.xml.gz: OK` | same |
| SHA-256 | `0070082378b55f9db21293eef8a87de47181cbf60a9663b9749ba88fc5e816df` | same |
| Local location | `target/phase-12-data/dblp-2026-11-19/` (git-ignored) | same |

The dump is regenerated daily by DBLP, so this is a point-in-time snapshot, not an immutable
release. The dataset manifest records the same limitation for the earlier 2026-10-24 observation
(`datasets/dataset-manifest.yaml`, `snapshot_basis`, `staleness_warning`).

## 3. Stage 2: deterministic slice

The slicer is `datasets/scripts/slice_dblp_dump.py`. It streams the dump in file order and keeps
the first N records whose element is `article` or `inproceedings`. It rewrites the 65 character
entities declared in `dblp.dtd` as numeric references, because the DBLP parser disables DTD
processing and rejects undeclared entities. The input is ISO-8859-1; the output is UTF-8.

| Slice | File | Bytes | SHA-256 | Records kept | Source |
|---|---|---|---|---|---|
| 10.5k | `dblp-slice-10500.xml` | 5,484,563 | `fa0f26e264661aa123b2917445f14ddec8ce19832c5558591e52bf544ed0014b` | 10,500 | `docs/agent-runs/phase-15/real-data-slices.md` section 3 |
| 50k | `dblp-slice-50000.xml` | 28,028,844 | `7dd52f1650677fc34a54244170ec82a5fbd9bd50c72e78f1efed8c9d515d6e08` | 50,000 | same |
| 2k run input | recorded in the run summary | not restated here | `678e494e...` (prefix as recorded in `scale-comparison.md`) | 1,997 accepted | `docs/agent-runs/phase-15/scale-comparison.md` |

Declared bias that travels with every result: a prefix follows DBLP file order, so DAC is 93% of
the 10.5k slice and IGARSS is 72% of the 50k slice. The slices are not a representative sample of
DBLP or of computer science (`real-data-slices.md` section 5).

## 4. Stage 3: Hadoop MapReduce

The 10.5k run `p15-dblp10500-002` is the run behind the deployed graph and the benchmark. Hadoop
ran for 556 s with 2.1 GB peak RSS on a local host (not EMR). Seven jobs ran in pipeline order:

| Job | Input | Output |
|---|---|---|
| `DblpExtractJob` | DBLP XML slice | works, author mentions, source authors, venues |
| `ExternalNormalizeJob` | OpenAlex, ORCID, Crossref, OpenCitations samples | normalized external records |
| `IdentifierJoinPrepJob` | work, source-author, researcher, identity-link records | identifier keys, conflicts |
| `BlockingJob` | work and source-author records | bounded block members |
| `MatchCandidateJob` | block members | match candidates with features |
| `PublicationTeamJob` | work records | teams, author-paper, pair observations |
| `GraphExportPrepJob` | every output above | typed export records |

Measured counts for `p15-dblp10500-002` (`docs/agent-runs/phase-15/scale-comparison.md`):

| Measure | Value |
|---|---|
| DBLP accepted / rejected | 10,495 / 5 |
| Blocking members accepted / oversize blocks | 300,600 / 910 |
| Match candidates | 501,353 |
| Coauthor pairs emitted | 86,123 |
| Maximum team size | 39 |
| Export size on disk | 851 MB |
| Code revision | Hadoop and entity resolution `fbe3b14`; Spark fix later committed as `0dc8580` |

The per-job contracts, counters, reject codes, partitioner and idempotency rules are in
`docs/hadoop/job-contracts.md`. All runs in the record are local; EMR was not run.

## 5. Stage 4: entity resolution

Entity resolution ran for 117 s with 13.0 GB peak RSS on the 10.5k export. It produced identity
clusters, decided pairs and match decisions. The measured decisions recorded in
`experiments/evaluation/derived/phase16-eval-003/entity-resolution.csv` are identical to the
eval-002 file:

| Measure | Value |
|---|---|
| Author pairs / accepted / conflict / unresolved | 11,103 / 9 / 6 / 11,088 |
| Identity nodes in the export | 3,021 (2,934 resolved, 87 provisional) |
| Distinct display names | 2,697 |
| Names mapped to more than one identity | 210 |
| Identity nodes whose name is split | 534 |
| Work pairs / accepted / rejected / unresolved | 333 / 0 / 74 / 259 |

The 50,000-work run failed in entity resolution after 96 s with 16.8 GB peak RSS:
`java.lang.OutOfMemoryError: UTF16 String size is 1206320391, should be less than 1073741823` at
`Phase4Reader.readEntity`. The two match-candidate part files exceed the JVM string limit. This is
recorded as a known limitation and not fixed (`docs/agent-runs/phase-15/scale-comparison.md`;
`reports/final-report.md`).

## 6. Stage 5: Spark analytics and export

Spark ran for 498 s with 18.6 GB peak RSS for the 10.5k graph. It produced the canonical tables,
the coauthorship graph, metrics, components, communities, bridges, k-core, path evidence and
semantic tables, then the export.

| Measure | Value | Source |
|---|---|---|
| Researcher nodes / works / authored edges | 3,021 / 10,521 / 39,751 | `docs/agent-runs/phase-15/scale-comparison.md` |
| Coauthorship edges | 5,687 | `docs/agent-runs/phase-15/neptune-load-runbook.md`; `docs/evaluation.md` section 3.7 |
| Tables / rows exported | 18 / 104,424 | `docs/agent-runs/phase-15/scale-comparison.md` |
| Referential-integrity violations | 0 | `docs/evaluation.md` section 3.7 |
| Duplicate edge pair keys | 0 | same |
| Coauthor-edge support rate | 1.0 | same |

The export is written under `target/phase-15-runs/<run-id>/spark/export/` as Parquet originals
and NDJSON siblings. Neither directory is committed; the run summary and the evidence records are.
The conversion from Parquet to NDJSON is not checksummed (review finding 5,
`docs/evaluation.md` section 6).

## 7. Stage 6: stores

### 7.1 Neptune

`scripts/deploy/export-to-neptune-csv.py` converted the export into two openCypher CSV files,
validating every id as `sch1:` plus 64 hex characters, required properties, duplicate ids and
relationship endpoints.

| File | Rows | SHA-256 | Source |
|---|---|---|---|
| `nodes-researcher.csv` | 3,021 | `0c8116c59be4f2d90d461f14cc916a3884015b59c9ddad7c3d469abe3e548d0c` | `docs/agent-runs/phase-15/neptune-load-runbook.md` |
| `rels-coauthored-with.csv` | 5,687 | `3e534e66ae38f044bdc35eac26e05453b0b92c224d8c01a928fa199fbb13dc54` | same |

The one-off Neptune load task completed with `LOAD_COMPLETED` for the node and relationship jobs;
its read-only verification queries returned 3,021 researchers and 5,687 `COAUTHORED_WITH` edges
(`neptune-load-runbook.md`, load attempt 2). Known limitation: openCypher load format has no array
type, so `evidenceWorkIds` is stored as one `;`-joined string.

### 7.2 S3 Vectors

The successful ingestion run is `emb-p15-dblp10500-002-005` (human-run, 2026-11-22):

| Field | Value |
|---|---|
| Command | `bash scripts/reproduce/run-vector-ingestion.sh --ingestion-run-id emb-p15-dblp10500-002-005` |
| Result line | `INGEST status=OK run=emb-p15-dblp10500-002-005 attempted=3161 written=3074 skippedUnchanged=0 rejected=87 retries=0 batches=31 vectorsByIndex=researcher-profile-v1:3074 failures=0 startedAt=2026-11-22T07:12:30.714383567Z endedAt=2026-11-22T07:32:16.893747598Z` |
| Model version | `voyage-4-lite-d1024` |
| Index count check | `list-vectors` on `researcher-profile-v1` returned 3,074 vectors (500 x 6 + 74) |
| Source | `docs/agent-runs/phase-15/vector-ingestion.md`, real run 5 |

Failed runs 001 to 004 are preserved in the same file. Only `researcher-profile-v1` was ingested.
The other four declared indexes are empty.

### 7.3 S3, DynamoDB

The S3 RAG bucket holds the `semantic-context/` NDJSON metric, community and text records that the
runtime reads. The upload is human-run through `scripts/deploy/upload-export.sh`. DynamoDB
`RunLedger` records each ingestion run and stage; `AuditRecord` receives one audit record per
query at runtime. The evaluation records `auditPersisted` true on 20 of 20 responses in every run
(`docs/evaluation.md` section 3.3).

## 8. Stage 7: evidence bundle and verified answer

A query produces evidence items with `ev-` identifiers. Each item records its kind (`identity`,
`metric`, `path`, `community`, `semantic-context`, `catalogue`), its subject, its declared values,
its supporting work ids and its provenance string. The answer cites evidence ids per claim. The
claim verifier accepts, weakens or removes claims.

Measured integrity of the eval-003 bundle (`experiments/evaluation/derived/phase16-eval-003/`
tables; `docs/evaluation.md` section 3.3):

| Measure | eval-003 value |
|---|---|
| Claims returned / supported by a cited, fetched evidence item | 68 / 66 |
| Identifiers checked / valid | 143 / 143 |
| Supporting works checked / valid | 110 / 110 |
| One-hop path edges checked / valid | 50 / 50 |
| Contradictions against export metrics | 0 |
| `auditPersisted` true | 20 / 20 |

Example of a verified semantic answer: query `q-3e07abeb57bf...` (Q11, "Explain who the researcher
Ziran Zhu is and what they work on.") returned `verificationStatus` `verified`, `abstained` false,
`allVerified` true, six evidence items, and stages `plan, resolve, metrics, graph, semantic,
evidence, synthesis, verify, audit`
(`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`, live verification of 02c).

Benchmark integrity: all three evaluation runs used benchmark file
`experiments/evaluation/benchmark-v1.json` with SHA-256
`8d4a929262749f08a4642410df382b087ba6c7881790735c9365029412be2911`
(`experiments/evaluation/manifest.json`; `docs/evaluation.md` section 2.4). The benchmark labels
are derived from the export tables, so the labels and the graph share a source. That circularity
is disclosed in `docs/evaluation.md` section 8.

## 9. Run identity table

| Run | Identity | Evidence location |
|---|---|---|
| 10.5k pipeline | `p15-dblp10500-002` | `docs/agent-runs/phase-15/run-p15-dblp10500-002.md` |
| Neptune load | one-off ECS task, counts 3,021 and 5,687 | `docs/agent-runs/phase-15/neptune-load-runbook.md` |
| Vector ingestion | `emb-p15-dblp10500-002-005` | `docs/agent-runs/phase-15/vector-ingestion.md` |
| Evaluation run 1 | `phase16-eval-001`, run-time SHA `f69ab3ef...`, task definition `:8`, image `0229f9e` | `experiments/evaluation/raw/phase16-eval-001/` |
| Evaluation run 2 | `phase16-eval-002`, run-time SHA `161efc06...`, task definition `:11`, image `e3c6618` | `experiments/evaluation/raw/phase16-eval-002/` |
| Evaluation run 3 | `phase16-eval-003`, run-time SHA `4a2bab02...`, task definition `:14`, image `373c522` | `experiments/evaluation/raw/phase16-eval-003/` |
| Elasticity run 04 | `phase15-elasticity-ecs-cpu-04-20261123T150307Z` | `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/` |

## 10. Gaps in the lineage record

These are stated, not estimated:

- The Parquet originals and their conversion to NDJSON are not checksummed (review finding 5).
- The S3 upload of the export is human-run; no upload manifest checksum is recorded in the
  repository beyond the run summary and the Neptune CSV hashes.
- The 50,000-work chain stops at entity resolution; no Spark output exists for that slice.
- EMR, OpenSearch and the SQS embedding backlog never entered the chain.
- The community and topic vector indexes were never ingested, so no lineage exists for them.
- Numeric claims whose `(subject, measure)` has no gold fact (43 of 56 in eval-003) are neither
  confirmed nor contradicted by the available labels (`docs/evaluation.md` sections 4 and 7).
