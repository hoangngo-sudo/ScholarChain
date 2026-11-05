# S1 — canonical tables, authorship validation, Spark local proof (spark-engineer)

Order: `docs/agent-runs/phase-06/work-order.md`, routing table entry **S1**
(`spark-engineer`: `model/` + `io/` + `graph/CanonicalTablesBuilder` +
`graph/AuthorshipValidator`; real Spark local test proving the forked JVM can
start a `SparkSession`).

This run was the **close-out** of an S1 implementation that had already been
written but had not produced its report. It is evidence and gate completion
only: no feature was added, no public API changed, nothing was refactored for
taste. Two small defects found during the review were repaired (see
"Deviations", items 6 and 7) and the affected suites were re-run.

## Status

**STATUS: DONE**

## Files added by S1 (full paths)

Main — 19 sources:

```
modules/spark/src/main/scala/dev/scholarchain/spark/model/Researcher.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/Publication.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/Authorship.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/Vocabulary.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/GraphWindow.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/ProvenanceRef.scala
modules/spark/src/main/scala/dev/scholarchain/spark/model/RunManifest.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/JsonLines.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/JsonFields.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase4Decoders.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase4ExportReader.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase5Decoders.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase5DecisionReader.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/ReadResult.scala
modules/spark/src/main/scala/dev/scholarchain/spark/io/Reject.scala
modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTablesBuilder.scala
modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTables.scala
modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalSchemas.scala
modules/spark/src/main/scala/dev/scholarchain/spark/graph/AuthorshipValidator.scala
```

Test — 6 sources:

```
modules/spark/src/test/scala/dev/scholarchain/spark/support/SparkTestSession.scala
modules/spark/src/test/scala/dev/scholarchain/spark/Phase6Fixture.scala
modules/spark/src/test/scala/dev/scholarchain/spark/SparkSessionSmokeSpec.scala
modules/spark/src/test/scala/dev/scholarchain/spark/CanonicalTablesBuilderSpec.scala
modules/spark/src/test/scala/dev/scholarchain/spark/AuthorshipValidatorSpec.scala
modules/spark/src/test/scala/dev/scholarchain/spark/Phase6WireFixtureSpec.scala
```

Test resources — 9 files:

```
modules/spark/src/test/resources/logback-test.xml
modules/spark/src/test/resources/phase-6-s1-wire/README.md
modules/spark/src/test/resources/phase-6-s1-wire/author-mention.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/author-paper.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/work.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/venue.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/institution.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/identity-cluster.jsonl
modules/spark/src/test/resources/phase-6-s1-wire/decided-pair.jsonl
```

Evidence added by this close-out:

```
docs/agent-runs/phase-06/reports/S1-spark-engineer.md   (this file)
docs/agent-runs/phase-06/raw/S1-command-output.txt
```

Nothing outside `modules/spark/**` and these two evidence files was touched.
`build.sbt`, `project/**`, `modules/core/**`, `modules/entity-resolution/**`,
`modules/hadoop/**`, `tests/**`, `.github/**`, `.claude/**` and every `target/`
input are untouched.

## Spark version and session settings actually used

The run logged the version and master itself (`S1 spark version=3.5.8
master=local[2]`), and `SparkSessionSmokeSpec` asserts both, so these are
observed values, not configuration claims:

| Setting | Value |
|---|---|
| Spark | **3.5.8** |
| Scala | 2.12.21 (`sparkAnalytics` is 2.12-only) |
| `spark.master` | `local[2]` |
| `spark.sql.shuffle.partitions` | `4` |
| `spark.ui.enabled` | `false` |
| `spark.driver.host` / `spark.driver.bindAddress` | `127.0.0.1` |
| `spark.sql.catalogImplementation` | `in-memory` |
| `spark.sql.adaptive.enabled` | `false` |
| `spark.ui.showConsoleProgress` | `false` |
| log level | `WARN` |
| warehouse / embedded metastore | under `modules/spark/target/` (git-ignored) |
| app name | the suite class name (one session per suite, stopped in `afterAll`) |

This is a **local/standalone, two-thread** run. It is not EMR, not a cluster and
not a snapshot run (RR1).

## Test counts (Scala 2.12.21, `sparkAnalytics/Test`)

| Suite | Tests | Result |
|---|---|---|
| `CanonicalTablesBuilderSpec` | 6 | 0 failed |
| `SparkSessionSmokeSpec` | 3 | 0 failed |
| `AuthorshipValidatorSpec` | 3 | 0 failed |
| `Phase6WireFixtureSpec` | 4 | 0 failed |
| **Total** | **16** | **`Passed: Total 16, Failed 0, Errors 0`** |

The same 16 tests passed twice in this close-out: once as a targeted
`testOnly` of the two suites touched by the repairs (10 tests: 6 + 4), and once
inside `scripts/build/check.sh` (16 tests, plus the recorded suite evidence
`verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=4,contract=0`).

Contract scope: **no tests**. `modules/spark/src/contract` contains only
`.gitkeep`, so `sparkAnalytics/Contract/test` has zero sources and prints no
test-run output; it exits 0. No contract suite was invented.

## Validator counters observed on the fixture

`AuthorshipValidator.validate(tables, 5)` on the hand-checkable fixture
(`Phase6Fixture`: work W1 with mentions M1, M2; work W2 with M3, M4; cluster C1 =
{M1, M2, M3} → identity I1, `conflicted = false`; cluster C2 = {M4},
`conflicted = true`) returns `ok = true` and exactly:

```
researcher=1 work=2 venue=1 institution=1 topic=0 author-mention=4
authored-edge=4 authored-edge-resolved-author=3
authored-edge-unresolved-author=1 failures=0
```

Builder counters for the same fixture (`CanonicalCounters.render`):

```
authoredEdges=4 authoredEdgesResolvedAuthor=3 authoredEdgesUnresolvedAuthor=1
authoredEdgesWithoutMention=0 authorMentions=4 claimedMentions=3
conflictedClusterNoClaim=1 duplicateAuthorMentionIds=0 duplicateClusterClaims=0
identityClusters=2 institutions=1 mentionsWithoutAuthorshipRecord=0 rejectedLines=0
researchers=1 resolvedMentions=3 topics=0 unresolvedMentions=1 venues=1 works=2
```

`rejectedLines=0` means no fixture line was refused; `rejectsByEntity` still
reports all six input entities (value 0 each), so "no rejects" is a measured
zero, not an absent counter.

## Public API S2 builds on

Model (`dev.scholarchain.spark.model`):

```scala
final case class Researcher(identityId: String, clusterId: String, memberCount: Int,
                            memberMentionIds: Seq[String], clusterPolicyVersion: String,
                            window: GraphWindow)
final case class Work(workId: String, source: String, sourceRecordId: String, title: String,
                      normalizedTitle: String, year: Option[Int], venueId: Option[String],
                      doi: Option[String], arxivId: Option[String],
                      abstractTextRef: Option[String], provenance: ProvenanceRef,
                      window: GraphWindow)
final case class Venue(venueId: String, name: String, normalizedName: String,
                       issn: Option[String], venueType: Option[String],
                       publisher: Option[String], provenance: ProvenanceRef, window: GraphWindow)
final case class Institution(institutionId: String, name: String, normalizedName: String,
                             countryCode: Option[String], rorId: Option[String],
                             provenance: ProvenanceRef, window: GraphWindow)
final case class Topic(topicId: String, name: String, normalizedName: String, source: String,
                       provenance: ProvenanceRef, window: GraphWindow)
final case class AuthorMention(authorMentionId: String, workId: String, displayName: String,
                               normalizedName: String, position: Int, orcid: Option[String],
                               dblpAuthorId: Option[String], openalexAuthorId: Option[String],
                               affiliationInstitutionIds: Seq[String], resolutionStatus: String,
                               resolvedIdentityId: Option[String], provenance: ProvenanceRef,
                               window: GraphWindow) { def isResolved: Boolean }
final case class AuthoredEdge(edgeId: String, mentionId: String, authorKind: String,
                              authorId: String, workId: String, position: Int,
                              year: Option[Int], source: String, provenance: ProvenanceRef,
                              window: GraphWindow)
final case class GraphWindow(startYear: Int, endYear: Int) {
  def contains(year: Int): Boolean; def isValid: Boolean
  def problems: Option[String]; def label: String            // "w1900-2026"
}
object GraphWindow { def validated(startYear: Int, endYear: Int): Either[String, GraphWindow] }
final case class ProvenanceRef(sourceName: String, sourceRecordId: String, snapshotId: String,
                               snapshotDate: String, pipelineRunId: String,
                               retrievedAtUtc: String, transformVersion: String,
                               checksum: Option[String]) { def describe: String }
final case class RunManifest(...); final case class ManifestInput(...); final case class ManifestCounter(...)
object EntityKind { val Researcher, Work, Venue, Institution, Topic, AuthorMention, AuthoredEdge: String
                    val values: Vector[String] }
object Relation { val Authored: String }
object AuthorKind { val Researcher, UnresolvedMention: String; val values: Vector[String] }
object ResolutionStatus { val Resolved, Unresolved: String; val values: Vector[String] }
```

Readers (`dev.scholarchain.spark.io`):

```scala
object JsonLines {
  val SourceFileColumn, LineNumberColumn, LineTextColumn: String
  val Schema: StructType
  def read(session: SparkSession, path: String): DataFrame
  def decode[T: ClassTag](entity: String, lines: DataFrame,
                          decoder: (String, String) => Either[String, T]): ReadResult[T]
  def readDecoded[T: ClassTag](session: SparkSession, entity: String, path: String,
                               decoder: (String, String) => Either[String, T]): ReadResult[T]
}
final class ReadResult[T] {
  def entity: String; def records: RDD[T]; def rejects: RDD[Reject]
  def recordCount: Long; def rejectCount: Long
  def takeRecords(limit: Int): Array[T]; def takeRejects(limit: Int): Array[Reject]
  def release(): Unit
}
final case class Reject(entity: String, sourceFile: String, lineNumber: Long, detail: String) {
  def message: String
}
final class Phase4ExportReader(session: SparkSession, exportRoot: String) {
  def entityGlob(entity: String): String
  def authorMentions / authorPapers / teams / works / venues / institutions /
      sourceAuthors / researchers / pairObservations / identifierKeys /
      identityLinks / blockMembers / matchCandidates: ReadResult[...]
}
object Phase4ExportReader { val EntityAuthorMention, EntityAuthorPaper, EntityTeam, EntityWork,
                                EntityVenue, EntityInstitution, EntitySourceAuthor,
                                EntityResearcher, EntityPairObservation: String
                           def apply(session: SparkSession, exportRoot: String): Phase4ExportReader }
final class Phase5DecisionReader(session: SparkSession, runRoot: String) {
  def artefactGlob(artefact: String): String
  def identityClusters: ReadResult[Phase5IdentityCluster]
  def decidedPairs: ReadResult[Phase5DecidedPair]
}
object Phase4Decoders { def authorMention/authorPaper/team/work/venue/institution/
                               sourceAuthor/researcher/pairObservation(
                               line: String, path: String): Either[String, ...] }
object Phase5Decoders { def identityCluster(line: String, path: String): Either[String, Phase5IdentityCluster]
                        def decidedPair(line: String, path: String): Either[String, Phase5DecidedPair] }
final case class Phase5IdentityCluster(...) { def claimsIdentity: Boolean }
```

Graph layer (`dev.scholarchain.spark.graph`) — the entry points S2 calls:

```scala
final case class CanonicalInputs(authorMentions: ReadResult[Phase4AuthorMention],
                                 authorPapers: ReadResult[Phase4AuthorPaper],
                                 works: ReadResult[Phase4Work],
                                 venues: ReadResult[Phase4Venue],
                                 institutions: ReadResult[Phase4Institution],
                                 identityClusters: ReadResult[Phase5IdentityCluster]) {
  def rejectsByEntity: Vector[RejectCount]; def release(): Unit
}
object CanonicalInputs {
  def fromExport(session: SparkSession, phase4ExportRoot: String,
                 phase5RunRoot: String): CanonicalInputs
}
object CanonicalTablesBuilder {
  val AuthoredEdgeIdKind: String
  def build(session: SparkSession, inputs: CanonicalInputs,
            window: GraphWindow): CanonicalTables
}
final case class CanonicalTables(window: GraphWindow,
                                 researchers: DataFrame, works: DataFrame, venues: DataFrame,
                                 institutions: DataFrame, topics: DataFrame, mentions: DataFrame,
                                 authoredEdges: DataFrame, counters: CanonicalCounters) {
  def tableName(kind: String): String                       // e.g. "work_w2000-2026"
  def frames: Vector[(String, DataFrame)]
}
final case class CanonicalCounters(...) {
  def rejectedLines: Long; def asMap: Vector[(String, Long)]; def render: String
}
final case class RejectCount(entity: String, count: Long)
object CanonicalSchemas { val Researcher, Work, Venue, Institution, Topic, AuthorMention,
                              AuthoredEdge: StructType }
object CanonicalRows { def researcher/work/venue/institution/topic/mention/authoredEdge(
                         value: ...): Row }
object AuthorshipValidator {
  val DefaultSampleLimit: Int          // 5
  val CounterNames: Vector[String]
  def validate(tables: CanonicalTables, sampleLimit: Int = DefaultSampleLimit): ValidationResult
  final case class Failure(check: String, detail: String) { def message: String }
  final case class ValidationResult(counters: Vector[(String, Long)], failures: Vector[Failure]) {
    def ok: Boolean; def counter(name: String): Option[Long]; def renderCounters: String
  }
}
```

For S2 the operative sequence is:
`CanonicalInputs.fromExport(session, phase4ExportRoot, phase5RunRoot)` →
`CanonicalTablesBuilder.build(session, inputs, window)` →
`tables.authoredEdges` (a `DataFrame` of `AUTHORED` facts with `authorKind`,
`authorId`, `mentionId`, `workId`, `position`, `year`, `source`, provenance and
window columns) → `AuthorshipValidator.validate(tables)` for the counter and
invariant report.

## What S1 deliberately does NOT do

- **No coauthorship edges.** No `COAUTHORED_WITH` relation, no
  `graph/CoauthorshipGraphBuilder`. Pair mapping, self-pair dropping, canonical
  endpoint ordering, pair aggregation, weights and evidence pointers are S2.
- **No metrics.** No `P_r`, `C_r`, `T_r`, `A_r`, `M_r`, `W_r`, no collaboration
  breadth, no team size (S3).
- **No components, communities, paths, k-core, bridges.** No
  `components/`, `community/`, `paths/`, `bridge/`, `core/` packages (S4-S8).
- **No temporal recomputation** of metrics per window (S9) and **no semantic
  summaries** (S10). The window is carried on every row but nothing is
  recomputed for it.
- **No export.** No Parquet writer, no partitioned tables, no load manifests for
  Neptune/DynamoDB/S3 Vectors/S3, no `export/` package, no `cli/` entry point
  (S11). S1 writes no file at all: it returns in-memory `DataFrame`s plus
  counters.
- **No work merge.** Work nodes are per Phase 4 source record (RR4); no work
  metric and no duplicated-work claim exists anywhere.
- **No run manifest is written.** `RunManifest` is a carrier type only.

## How RR1-RR9 and the M2 non-waiver are respected

| Risk | What S1 does |
|---|---|
| **RR1** (scale is 41 files / 238,260 B, not a snapshot) | S1 runs on `local[2]` and on synthetic fixtures only. No snapshot, corpus-scale, cluster-scale or "at scale" claim is made. The printed version/master line is the only performance-adjacent statement, and it is a version string. |
| **RR2** (DBLP input is a first-1,048,576-byte slice, `dblp-widened-2026-10-31.xml`) | S1 reads no DBLP byte. Its inputs are generated fixtures plus seven committed wire lines whose `README.md` names the source runs (`phase04-widened-003`, `samples-2026-10-31-widened`, `phase05-widened-001`). No claim of completeness or live-URL reproducibility is made, and no run manifest exists to mis-cite. |
| **RR3** (396 accepted / 598 conflict / 475 unresolved; one-sided identifiers score 0.0 by design) | S1 reads and reports identity-cluster decisions only. It never reads a score, never interprets `identifier-agreement`, never moves a threshold and never presents a coverage percentage. |
| **RR4** (75 work pairs, 0 accepted; no work merges) | Work nodes are one per source record. The report states this explicitly; no work dedup, work precision/recall or merged-work count appears. |
| **RR5** (the Phase 5 `1.0/1.0` is definitional and non-compliant) | No precision, recall, F1 or matcher-quality number exists in any S1 source, test or report. `Phase5DecidedPair` decodes `band`/`decision` for reporting a distribution and scores nothing. |
| **RR6** (labels are rule-applied, not human-reviewed) | S1 reads no label file and emits no label. The decoded `decided-pairs` record carries no evaluation label and is never treated as ground truth. |
| **RR7** (Phase 4 `CONFLICT_RECORDS` ≠ Phase 5 `CONFLICT`) | Neither number is computed or quoted. The counters that do exist are named per artefact (`rejectedLines`, `conflictedClusterNoClaim`, `duplicateClusterClaims`), so they cannot be confused with either conflict metric. |
| **RR8** (OpenAlex link volume is volume, not quality) | S1 makes no coverage or quality claim of any kind; OpenAlex appears only as a source code string in decoded provenance. |
| **RR9** (the synthetic DBLP fixture stays in the repo) | The synthetic fixture (`Phase6Fixture`) is generated inside the test process, is never counted as data and is never aggregated into a number that leaves the report. The seven committed wire lines are wire-shape evidence only; their `README.md` says so, and no test aggregates them. |
| **M2 non-waiver** | `target/phase-05-er/.../evaluation/metrics.json` and `raw/metrics-widened.json` are not read anywhere. `1.0/1.0` does not appear. The population recall interval is neither quoted nor recomputed. Work precision/recall remain undefined. No assertion is made that "examples are human reviewed" or "at least 200 manually reviewed pairs". |

## Deviations and why

1. **The window type is `GraphWindow`, not `Window`.** `sparkAnalytics` also uses
   `org.apache.spark.sql.expressions.Window` for `row_number()`; two types with
   the same simple name in one module is how a wrong import silently changes a
   query. The rename is documented on the type itself.
2. **The topic table exists but is empty.** The Phase 4 widened export carries no
   `topic` entity tree. The schema is declared and zero rows are produced,
   rather than inferring topics from titles.
3. **`RunManifest` is declared and unused.** It is the carrier a later run
   manifest will be built from; no S1 code reads a clock or writes a manifest.
4. **`Phase4Decoders` covers more entities than the builder consumes**
   (`team`, `source-author`, `researcher`, `pair-observation` in addition to the
   six the canonicalisation reads). The export contract is therefore closed for
   later orders; `CanonicalInputs.fromExport` still reads only the six it needs.
5. **Duplicate identity claims.** A mention claimed by more than one
   non-conflicted Phase 5 cluster is evidence of contradiction, so it is left
   `UNRESOLVED` and counted in `duplicateClusterClaims` rather than resolved by
   picking one claim. The claiming clusters themselves still each produce a
   `Researcher` node documenting their own members.
6. **Repair (this close-out): the `topics` counter is now measured.** It was a
   hard-coded `0L` while the file's own rule is "a counter that is not counted is
   a claim, not evidence". It is now `topics.count()` on the empty table. Value
   unchanged (0), so no public API and no assertion changed; the affected suite
   was re-run.
7. **Repair (this close-out): the decoder-closure test now also proves
   top-level closure.** The existing case injected an undeclared field into the
   nested `provenance` object, which would still pass if the record-level schema
   were left open. An additional case injects `unexpectedTopLevelField` into the
   record itself; the test now asserts three rejects instead of two. No
   production code changed for this one.
8. **No `--add-opens` / forked-JVM change.** That is S0 (`build-engineer`), and
   this order did not touch `build.sbt`.

## Environment warnings observed (facts, not failures)

Observed verbatim in the Spark suites and in the gate run:

```
WARN org.apache.spark.util.Utils -- Your hostname, hoang resolves to a loopback address: 127.0.1.1; using 10.255.255.254 instead (on interface lo)
WARN org.apache.spark.util.Utils -- Set SPARK_LOCAL_IP if you need to bind to another address
WARN org.apache.hadoop.util.NativeCodeLoader -- Unable to load native-hadoop library for your platform... using builtin-java classes where applicable
SLF4J(W): Class path contains multiple SLF4J providers.
SLF4J(W): Found provider [ch.qos.logback.classic.spi.LogbackServiceProvider@...]
SLF4J(W): Found provider [org.apache.logging.slf4j.SLF4JServiceProvider@...]
```

These are environment facts of this host. The session binds loopback explicitly
(`spark.driver.host` / `spark.driver.bindAddress` = `127.0.0.1`), the native
Hadoop library is simply absent, and the SLF4J notice is the known
multiple-binding warning; logback is the actual provider. None of them is a test
failure and none was silenced to make a run look clean.

The hadoop module's own tests additionally log
`java.io.FileNotFoundException: HADOOP_HOME and hadoop.home.dir are unset` at
DEBUG. That belongs to `modules/hadoop/**` suites, not to S1, and it did not
fail anything.

## Commands run and gate result

Exact command lines, verbatim markers and exit codes:
`docs/agent-runs/phase-06/raw/S1-command-output.txt`. That file is a filtered
capture of a 391,680-line / 50,660,772-byte log; the statement at its head names
the filter exactly and points at the unfiltered copies kept under
`target/phase-06/S1-raw-*.txt`.

```
sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"   exit 0
sbt "++2.12.21" "sparkAnalytics/Test/testOnly dev.scholarchain.spark.Phase6WireFixtureSpec dev.scholarchain.spark.CanonicalTablesBuilderSpec"   exit 0  (Passed: Total 10)
sbt "++2.12.21" "sparkAnalytics/Contract/test"   exit 0  (no tests)
bash scripts/build/check.sh   exit 0
```

Gate result, verbatim:

```
[info] Passed: Total 16, Failed 0, Errors 0, Passed 16
[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=4,contract=0
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
[info] markTestRun: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T06:49:22.108Z)
```

The wrapper re-stamped both markers itself; no marker was written by hand. The
fresh marker records `suite=sparkAnalytics/Test scala=2.12.21 tests=4
names=...CanonicalTablesBuilderSpec, ...SparkSessionSmokeSpec,
...AuthorshipValidatorSpec, ...Phase6WireFixtureSpec` and
`suite=sparkAnalytics/Contract scala=2.12.21 tests=0 names=-`.

## Assumptions

- The seven committed wire lines remain byte-identical to the accepted Phase 4
  and Phase 5 artefacts; their SHA-256 list lives in
  `modules/spark/src/test/resources/phase-6-s1-wire/README.md`.
- `sparkAnalytics` stays on Scala 2.12.21 only. Any move off that line would
  have to come from `dependency-updater` / `build-engineer`, not from here.
- A mention id is unique in the Phase 4 export. Duplicates are counted
  (`duplicateAuthorMentionIds`) rather than silently deduplicated, so a
  surprising input becomes a visible number.

## Risks

- The canonicalisation is only proven on a four-mention fixture plus seven
  decoded wire lines. It has **not** been run against the 41-file widened
  export; that is S12's bounded local run.
- `JsonLines.read` numbers lines with `row_number()` over
  `monotonically_increasing_id()`, which costs one shuffle. That is acceptable
  at RR1 scale and is documented in the source, but it is a real cost on a
  larger input.
- A mention claimed by two non-conflicted clusters is left unresolved while both
  clusters still produce researcher nodes; the contradiction is counted, not
  resolved. S2 must not assume the researcher and mention tables are in perfect
  agreement in that (to date unobserved) case.

## Manual action required

None inside `modules/spark/**`. No gate field was signed or pre-filled by this
order, and no ratification is implied: the Phase 6 human gate remains with the
human architect after S14.

## Blocked-on

None. `BLOCKED-ON` was not required: the gate failed for no reason inside or
outside my ownership.
