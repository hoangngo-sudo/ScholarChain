# Phase 4 work order — raw ingestion and Hadoop MapReduce

Status: PREPARED by the orchestrator, 2026-10-25. Not a ratification record.
This file is evidence assembly by the orchestrator; it records no human decision.

Phase 3 is closed: HEAD `f89299f`, tree clean, Phase 3 gate signed RATIFIED
(accepted commit `c299e345e275964062f96f6293fa622be6612c8e`).

## Authority

- Assignment: `README.md` "Phase 4: implement raw ingestion and Hadoop
  MapReduce" (lines 1107-1199), including "Required Hadoop data flow"
  (line 1175).
- Ownership: `docs/agents.md` matrix. `hadoop-engineer` owns
  `modules/hadoop/**` (MapReduce jobs, integration tests, counters,
  rejected-record formats). `build-engineer` owns `build.sbt` and
  `scripts/build/**`. `dependency-updater` owns version values in
  `project/Dependencies.scala`. `test-engineer` owns `tests/**`.
  `code-reviewer` is read-only.
- Phase gate: at least two real MapReduce jobs execute; DBLP record boundaries
  are handled; pair generation is correct for 1, 2, 3 and larger author lists;
  counters and reject outputs are visible; repeated runs are logically
  equivalent; sample results carry provenance; the test engineer adds the
  adversarial cases; the reviewer returns APPROVE.
- Constitution: `CLAUDE.md` (module boundaries, one owner per artifact, secrets,
  provenance, definition of done).

## Environment facts (measured, not assumed)

Toolchain on this host:

- Temurin JDK 17.0.21+9 at `~/.local/share/scholarchain/toolchain/jdk17`.
- sbt launcher 1.13.0 via `~/.local/bin/sbt`.
- `bash scripts/build/check.sh` is the only approved test command (it
  re-stamps the Stop/SubagentStop marker after sbt exits).
- Network to Maven Central is reachable (verified 2026-10-25), so Test-scope
  Hadoop artifacts that are not yet cached can be resolved.

Execution-mode probe (throwaway project under `/tmp/hadoop-probe`, Hadoop
3.4.2, JDK 17), run before this work order was issued:

| Mode | Result |
|---|---|
| `mapreduce.framework.name=local` (`LocalJobRunner`) | job succeeded, 2 reducers, `MAP_INPUT_RECORDS=2`, `REDUCE_INPUT_GROUPS=3` |
| `MiniMRCluster(2, "file:///", 1)` | real mini YARN cluster started (MRAppMaster, NodeManagers), `mapreduce.framework.name=yarn`, job succeeded, same counter values |

Two conditions were required for the mini-cluster:

1. `junit:junit` on the classpath — `MiniYARNCluster` calls
   `GenericTestUtils`, which uses `org.junit.Assert`; `hadoop-minicluster`
   does not bring JUnit transitively.
2. These JVM opens in the forked test JVM:
   `--add-opens=java.base/java.lang=ALL-UNNAMED`,
   `--add-opens=java.base/java.util=ALL-UNNAMED`,
   `--add-opens=java.base/java.nio=ALL-UNNAMED`,
   `--add-opens=java.base/sun.nio.ch=ALL-UNNAMED`.

The probe is environment evidence only. It is not committed and proves no
ScholarChain behaviour.

## Architecture decision recorded by the orchestrator

`core` (Phase 3) defines post-resolution records: `CanonicalResearcher`,
`AuthorshipRecord`, `PublicationTeam`, `CoauthorPairCandidate` and
`CoauthorEdge` all assume resolved researcher identities. Phase 4 runs
*before* entity resolution, so its publication-team, author-paper, block and
match-candidate records cannot use those types without inventing researcher
identities early.

Phase 4 therefore defines **hadoop-local intermediate contracts** under
`modules/hadoop/src/main/scala/dev/scholarchain/hadoop/contract/`
(owned by `hadoop-engineer`). They reuse `core` values where the meaning is
identical (`Provenance`, `SourceType`, `TimeWindow`, `SchemaVersion`,
`StableIdentifiers`) and carry `schemaVersion` plus `provenance` like every
other record. Every one of them is a pre-resolution observation, never a final
identity claim.

If Phase 5 needs any of these types across the module boundary, promoting them
to `core` is a separate `domain-engineer` order; `hadoop-engineer` must not
edit `modules/core/**` and `entity-resolution-engineer` must not depend on
`modules/hadoop`.

## Orchestrator routing (five implementation orders)

| Order | Owner | Scope |
|---|---|---|
| A1 | `dependency-updater` | `junit = "4.13.2"` version value in `project/Dependencies.scala` |
| A2 | `build-engineer` | `hadoop` Test-scope Hadoop/mini-cluster/JUnit dependencies and `--add-opens`; no other change |
| B1 | `hadoop-engineer` | hadoop-local contracts, DBLP parser, source normalizers, identifier and name normalisation, pure unit tests |
| B2 | `hadoop-engineer` | the seven MapReduce jobs, input/output formats, counters, reject outputs, driver, job unit tests |
| B3 | `hadoop-engineer` | mini-cluster and local integration tests, determinism proof, bounded local pipeline run, per-order report |
| C | `test-engineer` | adversarial suite in `tests/**` (XML, Unicode, missing fields, duplicate IDs, common names, giant teams) |
| D | `code-reviewer` | read-only review of the phase |

B1-B3 are sequential parts of one specialist's deliverable, split only so no
single work order exceeds a reliable context budget. They are not separate
owners and must not overlap file ownership with Order C.

Orders A1 and A2 are build-owner routing required by the mini-cluster
evidence above. They widen no specialist's scope.

## Non-negotiable constraints for every order

- Bind exactly `deepseek-flash`. No substitution, fallback, alias, or second
  model family. If the model is unavailable, stop and report.
- Never invoke another subagent. Return `BLOCKED-ON` with the required owner.
- Never read secrets, credentials, `.env` files, private keys, or AWS
  credentials. Never call AWS, Terraform, or Docker.
- Never download a full corpus. Work only from `datasets/samples/**` and from
  deterministic synthetic fixtures generated inside the test or pipeline
  process.
- `modules/hadoop` is Scala 3.3.9 only and may depend only on `core`. It must
  not import `entityResolution`, `sparkAnalytics`, `storage`, `rag`,
  `services`, `tests`, `datasets/**`, `infra/**`, or `experiments/**`.
- `sbt check` is the repository definition of done. The approved command is
  `bash scripts/build/check.sh`. Do not hand-write test markers.
- Formatting is part of done: `sbt "hadoop/scalafmtAll" "hadoop/Test/scalafmt"
  "hadoop/Contract/scalafmt"` must be run before the final check.
- Preserve every existing behaviour. Add, do not weaken, build policy.
- No wall-clock value may enter a record. `Provenance.retrievedAtUtc` and
  `snapshotDate` come from the run manifest/input metadata supplied on the
  command line, so identical inputs produce identical outputs.
- Never claim a run that did not happen. Failed and incomplete runs are kept
  and reported.

## Order A1 — `dependency-updater`

Scope: `project/Dependencies.scala` version values only.

- Add `val junit: String = "4.13.2"` with a comment stating it is a pure-Java
  Test-scope helper required by `hadoop-minicluster`'s `GenericTestUtils`, and
  that it is not a production dependency.
- Change no other version. Do not touch `build.sbt`.
- Run `bash scripts/build/check.sh` and report the exact result.

## Order A2 — `build-engineer`

Scope: `build.sbt` build structure only. Prefer no change to
`scripts/build/**`.

In the `hadoop` project only:

- Add Test-scope dependencies, all reading the ledger:
  - `"org.apache.hadoop" % "hadoop-minicluster" % Dependencies.hadoop % Test`
  - `"org.apache.hadoop" % "hadoop-mapreduce-client-jobclient" % Dependencies.hadoop % Test`
  - `"org.apache.hadoop" % "hadoop-hdfs" % Dependencies.hadoop % Test`
  - `"junit" % "junit" % Dependencies.junit % Test`
- Add the four `--add-opens` flags above to `Test / javaOptions` (append; do
  not replace the existing `-Dscholarchain.scala.version` option).
- Keep `hadoop-common` and `hadoop-mapreduce-client-core` as `Provided` for
  production code: the EMR runtime supplies Hadoop. Test scope may see them
  through the Provided classpath; if it does not, add a Test-scope copy of the
  two coordinates rather than changing their production scope.
- Do not add Hadoop or mini-cluster dependencies to any other project.
- Prove resolution with `sbt "hadoop/update" "show hadoop/Test/dependencyClasspath"`,
  then run `bash scripts/build/check.sh` and report the exact result.

## Order B1 — `hadoop-engineer`: contracts, parsers, normalizers

Scope: `modules/hadoop/src/main/scala/**` and
`modules/hadoop/src/test/scala/**` only.

Deliver pure, framework-independent code. No `Job`, `Mapper`, `Reducer`,
`Configuration`, or file-system calls in this order; those arrive in B2. Every
function that can reject input returns a typed result carrying a reject reason
code, never an exception used as control flow.

1. `contract/` records (uPickle `ReadWriter`, `schemaVersion` = `SchemaVersion.Current`,
   mandatory `provenance`):
   - `SourceAuthorRecord` — a source author observation with its source id,
     display and normalised name, optional ORCID/OpenAlex/DBLP id, affiliation
     ids, position, work id.
   - `AuthorPaperRecord` — author mention ↔ work keyed record, position, year.
   - `HadoopPublicationTeam` — work id plus ordered author mention ids (or
     author-paper ids), team size, year.
   - `CoauthorPairObservation` — one unordered pair of author mentions on one
     work, canonical order, work id, year, author positions, source.
   - `BlockKey` / `BlockMember` — blocking key, key kind, member reference,
     source, bounded-partition metadata.
   - `MatchCandidate` — deterministic feature record: candidate ids, feature
     values (name similarity, initial agreement, year delta, venue match,
     coauthor overlap, identifier agreement), block key, policy version.
   - `IdentifierKey` / `IdentityLink` — normalised identifier key, source,
     source record id, work or author reference, conflict marker.
   - `RejectRecord` — reason code, source name, raw record or a bounded and
     escaped excerpt plus its SHA-256, transform version, snapshot id, schema
     version.
2. `DblpRecordParser` — a pure parser for one complete DBLP record:
   - supports the record types present in the chosen snapshot and exercised by
     the fixtures: `article`, `inproceedings`, `proceedings`, `book`,
     `incollection`, `phdthesis`, `mastersthesis`, `www`;
   - extracts key, title, ordered authors, year, venue fields, `ee` links and
     record type;
   - handles ISO-8859-1 input, CDATA, XML entities, nested tags, attribute
     order, whitespace and multi-line records;
   - never resolves external entities and never expands a DOCTYPE internal
     subset (billion-laughs protection); external DTD references are ignored;
   - rejects missing key, missing title, empty author list, malformed year and
     unsupported record type with distinct reason codes.
3. `DblpRecordBoundary` — a pure splitter/record-reader helper that finds
   complete `<article>...</article>`-style boundaries without splitting a
   record, including records that contain nested elements with the same tag
   name in text. B2 wraps it in an `InputFormat`.
4. `SourceNormalizers` — one normalizer per selected dataset:
   `DblpNormalizer`, `OpenAlexNormalizer`, `OrcidNormalizer`,
   `CrossrefNormalizer`, `OpenCitationsNormalizer`. Map each source into
   `WorkRecord`, `AuthorMention`, `SourceAuthorRecord` (and
   `CanonicalResearcher` for ORCID) without dropping source-specific ids.
   Malformed or unsupported records return `RejectRecord` with a reason code.
5. `IdentifierNormalizer` — DOI, arXiv, ORCID, OpenAlex, PMID and OpenCitations
   forms: strip URL and `doi:`/`arXiv:` prefixes, lower-case DOIs, strip arXiv
   versions only where the contract says so, validate shape, return a typed
   invalid-identifier reject. ORCID check-digit validation is explicitly out of
   scope for Phase 4 (Phase 3 recorded it as a later requirement); the shape
   rule must be documented in the code.
6. `NameNormalizer` — Unicode-aware display/normalised name with NFKC folding,
   diacritic folding, case folding, punctuation collapse and initial
   extraction. Must be deterministic and locale-independent.
7. `PairGenerator` — canonical unordered pair generation from an ordered
   author list: `n * (n - 1) / 2` pairs, lexicographically ordered mention ids,
   position and year preserved. Must be pure and safe for huge teams.
8. `BlockingKeys` — deterministic bounded block keys from normalised name,
   initials, coauthor context, title, year, venue, affiliation and source.
   Define the overflow rule (for example a salt/partition suffix) that keeps a
   pathological common-name block under the configured cap.
9. Unit tests for every item above, including the 1, 2, 3 and 5 author cases,
   duplicate and conflicting identifiers, invalid identifiers, Unicode names,
   malformed XML, missing fields and unsupported record types.

Report: file list, the exact stable-id formulas used, reason codes, and the
names of the tests. Run `bash scripts/build/check.sh` and report the result.

## Order B2 — `hadoop-engineer`: the MapReduce jobs

Scope: `modules/hadoop/src/main/scala/**` and
`modules/hadoop/src/test/scala/**` only.

Implement seven jobs. Every job is a real `org.apache.hadoop.mapreduce.Job`
(or `mapred.JobConf` equivalent) with explicit mapper/reducer classes. No job
may be implemented with driver-side collection processing.

| Job | Kind | Input → Output | Required behaviour |
|---|---|---|---|
| `DblpExtractJob` | map-only | complete DBLP XML records → `work/`, `author-mention/`, `venue/`, `reject/` | uses B1's boundary reader so no record is split; counters for accepted/rejected/schema failure/unsupported type |
| `ExternalNormalizeJob` | map-only | per-source records → `work/`, `author-mention/`, `researcher/`, `identity-link/`, `reject/` | one mapper per selected source selected by configuration; preserves source ids |
| `IdentifierJoinPrepJob` | map + reduce | `identity-link/` + identifier keys → `identifier-key/`, `conflict/`, `reject/` | reduce groups by normalised identifier; duplicate and conflict counters; deterministic winner rule |
| `BlockingJob` | map + reduce | normalised records → `block-member/`, `reject/` (oversize block) | bounded blocks; oversize-block counter; deterministic salt rule |
| `MatchCandidateJob` | map + reduce | `block-member/` + features → `match-candidate/`, `reject/` | joins members inside one block only; deterministic feature values; emits `MatchCandidate`, never a hidden guess |
| `PublicationTeamJob` | map + reduce | `author-mention/` grouped by work → `team/`, `author-paper/`, `pair-observation/`, `reject/` | ordered teams; `n*(n-1)/2` pairs; year, position and provenance preserved; oversize-team and emitted-pair counters; maximum team size counter |
| `GraphExportPrepJob` | map + reduce | all curated outputs → partitioned `export/` tree | repartitions by entity type and source, deduplicates by stable id, emits Spark-ready files, keeps provenance |

Required operational behaviour:

- **Counters.** One explicit counter group (for example
  `scholarchain.hadoop`) with at least: input, accepted, rejected, duplicate,
  conflict, oversize block, oversize author team, emitted pair, missing key and
  schema failure. Tests must read them from `Job.getCounters()`, not from logs.
- **Partitioning.** Explicit partitioner per job and an explicit reducer count
  from configuration. Report the partitioner class and default partition count.
- **Paths.** Output base is caller-supplied and must contain `runId` and
  `snapshotId`. A job refuses to write into an existing run path unless
  `--overwrite` is given explicitly. Use `FileOutputFormat` semantics, never a
  hand-rolled writer that can leave a half-written success directory.
- **Determinism.** Same input, same run manifest → logically identical output.
  No wall-clock timestamps, no random salts without a recorded seed, no
  `HashSet`/`HashMap` iteration in output ordering, and stable sort before
  write where merge order could vary.
- **Compression.** Intermediate map output compression enabled in the shared
  job configuration; final output codec declared explicitly.
- **No mutable shared state.** No `object`-level mutable collections, no
  static counters, no cross-task caches.
- **Rejects.** Versioned path (`reject/schema-version=<v>/reason=<code>/`) and
  a `RejectRecord` body with a bounded, escaped raw excerpt and its SHA-256.
- **Driver.** `LocalPipelineMain` composes the seven jobs in order from a run
  manifest (`runId`, `snapshotId`, snapshot date, retrieval instant, input
  paths, output base, reducer counts, caps). It must be runnable with
  `Test/runMain` or `Compile/runMain` against `datasets/samples/raw/**` and a
  deterministic synthetic corpus supplied by the caller. It prints a machine
  readable summary of every job's counters and output paths.
- **No EMR script.** The bounded EMR smoke-run script is owned by the
  infrastructure workflow and is explicitly out of scope for Phase 4. Do not
  create cloud code, Terraform, or deployment scripts.

Unit tests for the jobs that do not need a cluster: partitioners, grouping
keys, reducer-side pair generation, feature computation, reject routing, path
construction and idempotency guard. Run `bash scripts/build/check.sh`.

## Order B3 — `hadoop-engineer`: cluster integration, determinism, pipeline

Scope: `modules/hadoop/src/test/scala/**` only, plus the report.

1. **Mini-cluster integration suite.** Start one `MiniMRCluster` (YARN mode,
   `file:///` or a `MiniDFSCluster`) for the suite, shut it down in `afterAll`,
   and run at least `DblpExtractJob`, `PublicationTeamJob` and
   `GraphExportPrepJob` end to end through `Job.waitForCompletion`. Assert:
   - the job really ran on YARN (`mapreduce.framework.name=yarn`, a
     `job_...` id, non-zero map and reduce task counters);
   - expected record counts per output directory;
   - required counters by name;
   - reject outputs contain the injected bad record and a reason code;
   - every emitted record carries provenance.
2. **Local-mode integration suite.** Run the same jobs through
   `LocalJobRunner` so the gate does not depend on a single execution mode,
   and record both modes separately.
3. **Determinism.** Run one job twice into two different output bases with the
   same manifest; assert the logical output (sorted JSON lines per output
   name/partition) is identical. Also assert the idempotency guard refuses a
   second write without `--overwrite`.
4. **Bounded local pipeline run.** Execute `LocalPipelineMain` on
   `datasets/samples/raw/**` plus a deterministic synthetic DBLP corpus
   (bounded, labelled synthetic, generated in-process) into
   `target/phase-04-pipeline/<runId>/` and capture the full output as evidence.
   Report: job graph, mapper/reducer key-value contracts, partition counts,
   every counter, rejected record counts by reason, output paths, maximum
   observed team size, largest pair expansion and largest blocking group.
5. **Report.** Write `docs/agent-runs/phase-04/reports/order-b-hadoop-engineer.md`
   with the evidence above and the exact commands and exits.

Run a final `bash scripts/build/check.sh` and report the exact result and
marker freshness.

## Order C — `test-engineer`: adversarial suite

Scope: `tests/src/test/scala/**` only. Production code must not change.

Add adversarial cases against the hadoop public pure API (no edits to
`modules/hadoop/**`; if a needed symbol is not public, return `BLOCKED-ON` with
the exact symbol instead of widening scope):

- adversarial XML: truncated record, unclosed tag, mismatched tags, duplicate
  attributes, DOCTYPE internal subset (must not expand), external DTD reference,
  CDATA containing tags, very long attribute, CRLF, BOM, ISO-8859-1 bytes,
  binary garbage;
- Unicode: NFC/NFD pairs, CJK, combining diacritics, emoji, zero-width joiner,
  right-to-left text, all-uppercase and all-lowercase names;
- missing fields: no author, no title, no year, empty venue, missing `ee`;
- duplicate IDs: same DBLP key twice, same DOI on two different works, same
  ORCID on two different names;
- common names: a block of thousands of identical normalised names must stay
  bounded and raise the oversize-block counter instead of materialising every
  candidate pair;
- giant teams: 1, 2, 3, 5, 100 and 500 authors; assert exact pair counts
  (0, 1, 3, 10, 4950, 124750), the oversize-team counter beyond the cap, and
  that no quadratic memory blow-up occurs.

Report exact suite names, test counts, pass/fail and the command used. Run
`bash scripts/build/check.sh` and report the result.

## Order D — `code-reviewer`

Read-only. Review the Phase 4 diff against `README.md` lines 1107-1199,
`CLAUDE.md`, and this work order. Verify in particular:

- at least two genuinely distinct MapReduce jobs executed through the Hadoop
  framework, with counter evidence, not collection processing;
- record-boundary correctness and entity-expansion safety;
- pair generation and ordering for 1/2/3/large teams;
- counters and reject outputs are visible and versioned;
- determinism and idempotency claims match the evidence;
- provenance on every emitted record;
- no invented dataset fact, no cloud call, no scope violation, no weakened
  build policy.

Return APPROVE, APPROVE WITH CONDITIONS, or REQUEST CHANGES with file and line
references. Do not edit, execute, or repair anything. Re-review after repairs
is a fresh read-only pass.

## Evidence the orchestrator will assemble

| Item | Location |
|---|---|
| This work order | `docs/agent-runs/phase-04/work-order.md` |
| Order reports (A1, A2, B, C) | `docs/agent-runs/phase-04/reports/` |
| Raw command logs, counters, pipeline output | `docs/agent-runs/phase-04/raw/` |
| Command/result table and freshness proof | `docs/agent-runs/phase-04/validation.txt` |
| Review record | `docs/agent-runs/phase-04/review-report.md` |
| Gate for human signature | `docs/agent-runs/phase-04/phase-gate.md` |

The phase gate is prepared unsigned. No agent may sign it, pre-fill the human
decision, or commit the phase before the human ratifies.
