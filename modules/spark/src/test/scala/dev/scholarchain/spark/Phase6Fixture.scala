package dev.scholarchain.spark

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.ProvenanceRef
import dev.scholarchain.spark.support.SparkTestSession

/** The hand-checkable canonicalisation fixture, generated inside the test process.
  *
  * Every id, name and year below is a fixed literal and the provenance timestamp is a fixed
  * constant, so the suite reads no clock and no data set. The tree uses the real export layout
  * (`entity=<type>/source=<CODE>/part-*` and `<artefact>/part-*`) so the production readers are
  * exercised against the shape they will meet in a run.
  *
  * The scenario is deliberately tiny and completely enumerable:
  *
  * {{{
  * work W1 (2010)   work W2 (2012)
  *   M1 Alice         M3 Alice
  *   M2 Alice E.      M4 Bob
  *
  * cluster C1: {M1, M2, M3} -> identity I1   (conflicted = false, so it claims a person)
  * cluster C2: {M4}         -> no identity   (conflicted = true, so it claims nothing)
  * }}}
  *
  * Expected canonicalisation: 1 researcher (3 members), 4 mention rows (3 resolved, 1 unresolved),
  * 4 `AUTHORED` edges (3 with a researcher endpoint, 1 with a mention endpoint).
  */
object Phase6Fixture {

  /** The inclusive window every fixture row carries. */
  val Window: GraphWindow = GraphWindow(2000, 2026)

  /** The fixed provenance timestamp. Never a clock read. */
  val RetrievedAtUtc: String = "2026-10-31T00:00:00Z"

  val SnapshotId: String = "s1-fixture-2026-10-31"

  val SnapshotDate: String = "2026-10-31"

  val Phase4RunId: String = "phase06-s1-fixture-phase4"

  val Phase5RunId: String = "phase06-s1-fixture-phase5"

  val WorkOne: String = "sch1:fixture-work-0001"

  val WorkTwo: String = "sch1:fixture-work-0002"

  val VenueOne: String = "sch1:fixture-venue-0001"

  val InstitutionOne: String = "sch1:fixture-institution-0001"

  val MentionOne: String = "sch1:fixture-mention-0001"

  val MentionTwo: String = "sch1:fixture-mention-0002"

  val MentionThree: String = "sch1:fixture-mention-0003"

  val MentionFour: String = "sch1:fixture-mention-0004"

  val ClusterOne: String = "sch1:fixture-cluster-0001"

  val ClusterTwo: String = "sch1:fixture-cluster-0002"

  val IdentityOne: String = "sch1:fixture-identity-0001"

  /** A root pair of directories: the Phase 4 export tree and the Phase 5 run tree. */
  final case class Roots(phase4Export: String, phase5Run: String)

  /** Write the fixture under `<target>/<name>/` and return the two roots. */
  def create(name: String): Roots = {
    val base = new File(SparkTestSession.targetRoot, "s1-fixture/" + name)
    deleteRecursively(base)
    val phase4 = new File(base, "phase4")
    val phase5 = new File(base, "phase5")
    write(phase4, "entity=author-mention/source=DBLP/part-00000.jsonl", authorMentionLines)
    write(phase4, "entity=author-paper/source=DBLP/part-00000.jsonl", authorPaperLines)
    write(phase4, "entity=work/source=DBLP/part-00000.jsonl", workLines)
    write(phase4, "entity=venue/source=DBLP/part-00000.jsonl", venueLines)
    write(phase4, "entity=institution/source=DBLP/part-00000.jsonl", institutionLines)
    write(phase5, "identity-cluster/part-00000.jsonl", identityClusterLines)
    Roots(phase4.getAbsolutePath, phase5.getAbsolutePath)
  }

  /** The fixed provenance every fixture record carries. */
  def provenance: ProvenanceRef =
    ProvenanceRef(
      sourceName = "DBLP",
      sourceRecordId = "fixture/source-record",
      snapshotId = SnapshotId,
      snapshotDate = SnapshotDate,
      pipelineRunId = Phase4RunId,
      retrievedAtUtc = RetrievedAtUtc,
      transformVersion = "s1-fixture",
      checksum = None
    )

  /** The fixture's mention rows, in id order. */
  val mentionIds: Vector[String] = Vector(MentionOne, MentionTwo, MentionThree, MentionFour)

  private def provenanceJson(runId: String, sourceRecordId: String): String =
    s"""{"sourceName":"DBLP","sourceRecordId":"$sourceRecordId","snapshotId":"$SnapshotId","snapshotDate":"$SnapshotDate","pipelineRunId":"$runId","retrievedAtUtc":"$RetrievedAtUtc","transformVersion":"s1-fixture","checksum":null}"""

  private def stringArray(values: Seq[String]): String =
    values.map(value => "\"" + value + "\"").mkString("[", ",", "]")

  private def authorMention(
      mentionId: String,
      workId: String,
      displayName: String,
      normalizedName: String,
      position: Int,
      sourceRecordId: String
  ): String =
    s"""{"authorMentionId":"$mentionId","workId":"$workId","displayName":"$displayName","normalizedName":"$normalizedName","position":$position,"orcid":null,"dblpAuthorId":null,"openalexAuthorId":null,"affiliationInstitutionIds":[],"schemaVersion":"1.0.0","provenance":${provenanceJson(
        Phase4RunId,
        sourceRecordId
      )}}"""

  private def authorPaper(
      mentionId: String,
      workId: String,
      position: Int,
      year: Int,
      sourceRecordId: String
  ): String =
    s"""{"authorMentionId":"$mentionId","workId":"$workId","position":$position,"year":$year,"source":"DBLP","schemaVersion":"1.0.0","provenance":${provenanceJson(
        Phase4RunId,
        sourceRecordId
      )}}"""

  private def identityCluster(
      clusterId: String,
      identityId: Option[String],
      members: Seq[String],
      conflicted: Boolean,
      conflictingPairs: Seq[String]
  ): String = {
    val identity = identityId match {
      case Some(value) => "\"" + value + "\""
      case None => "null"
    }
    s"""{"clusterId":"$clusterId","identityId":$identity,"memberIds":${stringArray(
        members
      )},"conflicted":$conflicted,"conflictingPairs":${stringArray(
        conflictingPairs
      )},"policyVersion":"s1-fixture-policy","schemaVersion":"1.0.0","provenance":${provenanceJson(
        Phase5RunId,
        clusterId
      )}}"""
  }

  /** `author-mention` lines: M1 and M2 on work one, M3 and M4 on work two. */
  def authorMentionLines: Vector[String] =
    Vector(
      authorMention(MentionOne, WorkOne, "Alice Example", "alice example", 0, "fixture/an/1"),
      authorMention(MentionTwo, WorkOne, "Alice E. Example", "alice e example", 1, "fixture/an/1"),
      authorMention(MentionThree, WorkTwo, "Alice Example", "alice example", 0, "fixture/an/2"),
      authorMention(MentionFour, WorkTwo, "Bob Example", "bob example", 1, "fixture/an/2")
    )

  /** `author-paper` lines: exactly one per mention. */
  def authorPaperLines: Vector[String] =
    Vector(
      authorPaper(MentionOne, WorkOne, 0, 2010, "fixture/ap/1"),
      authorPaper(MentionTwo, WorkOne, 1, 2010, "fixture/ap/1"),
      authorPaper(MentionThree, WorkTwo, 0, 2012, "fixture/ap/2"),
      authorPaper(MentionFour, WorkTwo, 1, 2012, "fixture/ap/2")
    )

  /** `work` lines: one per source record, no merge. */
  def workLines: Vector[String] =
    Vector(
      s"""{"workId":"$WorkOne","source":"DBLP","sourceRecordId":"fixture/work/1","title":"First Fixture Work","normalizedTitle":"first fixture work","year":2010,"venueId":"$VenueOne","doi":"10.0000/fixture.1","arxivId":null,"authors":[],"abstractTextRef":null,"schemaVersion":"1.0.0","provenance":${provenanceJson(
          Phase4RunId,
          "fixture/work/1"
        )}}""",
      s"""{"workId":"$WorkTwo","source":"DBLP","sourceRecordId":"fixture/work/2","title":"Second Fixture Work","normalizedTitle":"second fixture work","year":2012,"venueId":null,"doi":"10.0000/fixture.2","arxivId":null,"authors":[],"abstractTextRef":null,"schemaVersion":"1.0.0","provenance":${provenanceJson(
          Phase4RunId,
          "fixture/work/2"
        )}}"""
    )

  /** `venue` lines. */
  def venueLines: Vector[String] =
    Vector(
      s"""{"venueId":"$VenueOne","name":"Fixture Venue","normalizedName":"fixture venue","issn":null,"venueType":"journal","publisher":null,"schemaVersion":"1.0.0","provenance":${provenanceJson(
          Phase4RunId,
          "fixture/venue/1"
        )}}"""
    )

  /** `institution` lines. */
  def institutionLines: Vector[String] =
    Vector(
      s"""{"institutionId":"$InstitutionOne","name":"Fixture Institution","normalizedName":"fixture institution","countryCode":"XX","rorId":null,"schemaVersion":"1.0.0","provenance":${provenanceJson(
          Phase4RunId,
          "fixture/institution/1"
        )}}"""
    )

  /** Phase 5 `identity-cluster` lines: one claiming cluster of three, one conflicted cluster. */
  def identityClusterLines: Vector[String] =
    Vector(
      identityCluster(
        ClusterOne,
        Some(IdentityOne),
        Vector(MentionOne, MentionTwo, MentionThree),
        conflicted = false,
        Vector.empty
      ),
      identityCluster(
        ClusterTwo,
        None,
        Vector(MentionFour),
        conflicted = true,
        Vector(MentionOne + "|" + MentionFour)
      )
    )

  private def write(root: File, relativePath: String, lines: Vector[String]): Unit = {
    val file = new File(root, relativePath)
    val parent = file.getParentFile
    if (parent != null) {
      val created = parent.mkdirs()
      if (!created && !parent.isDirectory) {
        sys.error("cannot create fixture directory " + parent.getAbsolutePath)
      }
    }
    val body = lines.mkString("", "\n", "\n")
    val written = Files.write(file.toPath, body.getBytes(StandardCharsets.UTF_8))
    if (!written.toFile.isFile) {
      sys.error("cannot write fixture file " + file.getAbsolutePath)
    }
  }

  private def deleteRecursively(file: File): Unit =
    if (file.exists()) {
      val children = file.listFiles()
      if (children != null) {
        var index = 0
        while (index < children.length) {
          deleteRecursively(children(index))
          index += 1
        }
      }
      val deleted = file.delete()
      if (!deleted && file.exists()) {
        sys.error("cannot delete stale fixture path " + file.getAbsolutePath)
      }
    }
}
