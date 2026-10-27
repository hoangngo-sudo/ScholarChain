# Order B — `hadoop-engineer`

```text
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: Phase 4 Orders B1, B2a-B2j, B3, and repair rounds R1-R4
MODEL: deepseek-flash
```

## Delivered

| Artifact | Location |
|---|---|
| hadoop-local intermediate contracts | `modules/hadoop/src/main/scala/dev/scholarchain/hadoop/contract/` |
| DBLP decoder, boundary scanner, record parser | `.../dblp/` |
| Source normalisers (DBLP, OpenAlex, ORCID, Crossref, OpenCitations) | `.../normalize/` |
| Identifier, name, stable-id helpers | `.../ids/` |
| Pair generator and blocking keys | `.../pair/`, `.../blocking/` |
| Hadoop I/O, JSON output, input formats, partitioner | `.../io/` |
| Run manifest and path layout | `.../config/` |
| Seven MapReduce jobs | `.../job/` |
| Bounded local driver and synthetic corpus | `.../cli/LocalPipelineMain.scala`, `.../job/SyntheticDblpCorpus.scala` |
| Unit, contract-style and integration tests | `modules/hadoop/src/test/scala/**` |

## Job graph

| Job | Kind | Input | Outputs |
|---|---|---|---|
| `DblpExtractJob` | map-only | complete DBLP XML records, no split | `work/`, `author-mention/`, `source-author/`, `venue/`, versioned `rejects/` |
| `ExternalNormalizeJob` | map-only, one run per source | OpenAlex/Crossref JSON Lines; ORCID XML per file; OpenCitations whole-file JSON | `work/`, `author-mention/`, `source-author/`, `researcher/`, `identity-link/`, `institution/`, `topic/`, `rejects/` |
| `IdentifierJoinPrepJob` | map + reduce | work/source-author/researcher/identity-link directories | `identifier-key/`, `identity-link/`, `conflict/`, `rejects/` |
| `BlockingJob` | map + reduce | work/source-author | `block-member/`, `rejects/` |
| `MatchCandidateJob` | map + reduce | block-member | `match-candidate/`, `rejects/` |
| `PublicationTeamJob` | map + reduce | work | `team/`, `author-paper/`, `pair-observation/`, `rejects/` |
| `GraphExportPrepJob` | map + reduce | every typed directory | `export/entity=<type>/source=<code>/`, `rejects/` |

All five map+reduce jobs set `DeterministicTextPartitioner` explicitly (FNV-1a-64 over the
UTF-8 key) and take their reducer count from `scholarchain.reducers`; zero reducers are
refused where a shuffle is required. Intermediate map output is compressed with
`DefaultCodec`; final output is uncompressed JSON Lines.

## Counters

One group, `scholarchain.hadoop`:
`INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `DUPLICATE_RECORDS`,
`CONFLICT_RECORDS`, `OVERSIZE_BLOCK_RECORDS`, `OVERSIZE_AUTHOR_TEAM_RECORDS`,
`EMITTED_PAIR_RECORDS`, `EMITTED_MATCH_CANDIDATE_RECORDS`, `MISSING_KEY_RECORDS`,
`SCHEMA_FAILURE_RECORDS`.

Counter semantics are per job and are not additive across jobs: `OVERSIZE_AUTHOR_TEAM_RECORDS`
is observed by the extract, normalise and team jobs; `EMITTED_PAIR_RECORDS` counts coauthor pair
observations only, while `EMITTED_MATCH_CANDIDATE_RECORDS` counts identity candidates.

## Verified behaviour

- **Record boundaries.** `DblpXmlInputFormat` is not splittable; the scanner balances nested
  elements, skips comments/CDATA/PI/DOCTYPE as units, bounds one record by
  `maxRecordChars` (1 MiB) without buffering the oversized text, and resynchronises after a
  mismatched close tag.
- **XML hardening.** DTD support, external entities, entity replacement and secure processing
  are all set explicitly, with a null `XMLResolver` as a second barrier. A billion-laughs
  internal subset is not expanded. An undeclared entity is classified
  `DBLP_UNDECLARED_ENTITY`; a DTD-bearing entity failure is `DBLP_MALFORMED_XML`.
- **Pair generation.** 1/2/3/5 authors → 0/1/3/10 pairs; 500 authors → 124,750 pairs, canonical
  and sorted. A pair count above `Int.MaxValue` is refused with the exact count, and
  `scholarchain.max.pairs.per.work` (default 5,000,000) bounds expansion; an over-cap work keeps
  its team and author-paper rows, emits no pairs, increments the oversize counter and writes
  `TEAM_PAIR_EXPANSION_EXCEEDED`.
- **Editor-only records.** `proceedings`/`book` with editors and no authors are accepted and
  produce a work with no author mentions; they produce no team, rows or pairs. Other types with
  no authors still reject as `DBLP_NO_AUTHORS`.
- **Determinism.** Every job sorts keys and values before writing; no wall clock, no unseeded
  randomness and no static mutable state enters a record. Repeated runs produce byte-identical
  sorted JSON lines (proven for extraction, blocking, match candidates, teams and export).
- **Idempotency.** `JobPaths.idempotencyGuard` refuses an existing run/job/export path unless
  `scholarchain.overwrite=true`; only then does `clearForOverwrite` delete it.
- **Path safety.** `runId`, `snapshotId`, job names, output names, reason codes, schema
  versions, entity types and source codes are validated before becoming path components; a
  relative output base is refused by the driver.
- **Provenance.** Every emitted record carries `Provenance` built from the run manifest; the
  checksum is the input snapshot checksum kept externally, not a per-record digest (Phase 5
  decision; see the gate's known limitations).

## Execution evidence

- Mini YARN cluster (`MiniMRCluster`, 2 NodeManagers, `file:///`): four jobs ran through
  `Job.waitForCompletion` with `job_...` ids and `mapreduce.framework.name=yarn`. `GraphExportPrepJob`
  ran one reducer with 13 shuffle groups; `PublicationTeamJob` now runs one reducer with two
  groups. Extraction and export determinism were asserted across two output bases.
- Bounded local pipeline: 201 DBLP articles (1 committed synthetic sample + 200 seeded synthetic)
  plus one observed sample each from OpenAlex, ORCID, Crossref and OpenCitations. The final
  command, counters and export counts are in `docs/agent-runs/phase-04/raw/`.

## Known limits

- Whole-file DBLP ingestion: one file is one map task and must fit in one map heap.
- The committed OpenAlex sample carries no topics or abstract, so the `topic/` output is
  registered and tested with inline fixtures but is absent from the sample run. DBLP `url`
  elements are parsed and ordered but not persisted, because no core work field carries a URL.
- Per-record checksums and licenses are not in `Provenance`; checksums are recorded for the
  input snapshot.
- The EMR smoke-run script is owned by the infrastructure workflow and is not part of Phase 4.
