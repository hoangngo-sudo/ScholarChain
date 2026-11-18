package dev.scholarchain.spark.graph

import org.apache.spark.sql.Row
import org.apache.spark.sql.types.ArrayType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

import dev.scholarchain.spark.model.AuthoredEdge
import dev.scholarchain.spark.model.AuthorMention
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.Institution
import dev.scholarchain.spark.model.ProvenanceRef
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.model.Topic
import dev.scholarchain.spark.model.Venue
import dev.scholarchain.spark.model.Work

/** Explicit schemas for every canonical table.
  *
  * Nothing here is inferred from data. A canonical table is one `StructType` plus one row
  * converter, so a column that appears, disappears or changes type is a compile-time-visible edit
  * in this file rather than a silent difference between two runs.
  *
  * Provenance columns are flat (`sourceName`, `sourceRecordId`, ...) and the window is always the
  * last two columns.
  */
object CanonicalSchemas {

  private def provenanceFields: Seq[StructField] = Seq(
    StructField("sourceName", StringType, nullable = false),
    StructField("sourceRecordId", StringType, nullable = false),
    StructField("snapshotId", StringType, nullable = false),
    StructField("snapshotDate", StringType, nullable = false),
    StructField("pipelineRunId", StringType, nullable = false),
    StructField("retrievedAtUtc", StringType, nullable = false),
    StructField("transformVersion", StringType, nullable = false),
    StructField("checksum", StringType, nullable = true)
  )

  /** [[provenanceFields]] without one column.
    *
    * Needed by [[Work]], which already declares its own `sourceRecordId`. The domain record carries
    * that identifier twice `-` top-level (`WorkRecord.sourceRecordId`) and inside
    * (`ProvenanceRef.sourceRecordId`) `-` and the two are decoded from **different JSON fields**,
    * so they are not guaranteed to agree. Projecting both produced two columns with one name and
    * Spark rejected the write with `COLUMN_ALREADY_EXISTS`; see review finding S11 and
    * `raw/BLOCKER-S11-work-schema-duplicate-column.md`.
    *
    * The **top-level** field is kept, because that is the one [[Work]] documents: "`source` is the
    * dataset the record came from; `sourceRecordId` is that dataset's own identifier". Dropping the
    * top-level field instead would change the column's meaning silently whenever the two differ.
    */
  private def provenanceFieldsExcept(name: String): Seq[StructField] =
    provenanceFields.filterNot(_.name == name)

  private def windowFields: Seq[StructField] = Seq(
    StructField("windowStartYear", IntegerType, nullable = false),
    StructField("windowEndYear", IntegerType, nullable = false)
  )

  /** One researcher node per Phase 5 cluster member representation.
    *
    * A node is either `resolved` (one row per `conflicted = false` cluster) or `provisional` (one
    * row per member mention of a `conflicted = true` cluster). `identityStatus` is non-nullable and
    * its value set is closed to [[dev.scholarchain.spark.model.IdentityStatus.values]]; the
    * validator reports any other value rather than coercing it. The status is the only column a
    * consumer may use to tell a claimed person from a disputed mention, so it is never inferred
    * from `identityId`, `clusterId` or `memberCount`.
    *
    * `displayName` is **derived** from the node's author mentions, not carried by Phase 5. It is
    * nullable on purpose: `null` means "no name is derivable from mentions", and downstream must
    * render an omission rather than a placeholder. The column is appended after the window so the
    * order of every pre-existing column is unchanged.
    */
  val Researcher: StructType = StructType(
    Seq(
      StructField("identityId", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("clusterId", StringType, nullable = false),
      StructField("memberCount", IntegerType, nullable = false),
      StructField(
        "memberMentionIds",
        ArrayType(StringType, containsNull = false),
        nullable = false
      ),
      StructField("clusterPolicyVersion", StringType, nullable = false)
    ) ++ windowFields ++ Seq(
      StructField("displayName", StringType, nullable = true)
    )
  )

  /** One work node per Phase 4 source record.
    *
    * `sourceRecordId` appears once. It is the work's own top-level identifier, and the provenance
    * block's copy of the same name is omitted here `-` see [[provenanceFieldsExcept]].
    */
  val Work: StructType = StructType(
    Seq(
      StructField("workId", StringType, nullable = false),
      StructField("source", StringType, nullable = false),
      StructField("sourceRecordId", StringType, nullable = false),
      StructField("title", StringType, nullable = false),
      StructField("normalizedTitle", StringType, nullable = false),
      StructField("year", IntegerType, nullable = true),
      StructField("venueId", StringType, nullable = true),
      StructField("doi", StringType, nullable = true),
      StructField("arxivId", StringType, nullable = true),
      StructField("abstractTextRef", StringType, nullable = true)
    ) ++ provenanceFieldsExcept("sourceRecordId") ++ windowFields
  )

  val Venue: StructType = StructType(
    Seq(
      StructField("venueId", StringType, nullable = false),
      StructField("name", StringType, nullable = false),
      StructField("normalizedName", StringType, nullable = false),
      StructField("issn", StringType, nullable = true),
      StructField("venueType", StringType, nullable = true),
      StructField("publisher", StringType, nullable = true)
    ) ++ provenanceFields ++ windowFields
  )

  val Institution: StructType = StructType(
    Seq(
      StructField("institutionId", StringType, nullable = false),
      StructField("name", StringType, nullable = false),
      StructField("normalizedName", StringType, nullable = false),
      StructField("countryCode", StringType, nullable = true),
      StructField("rorId", StringType, nullable = true)
    ) ++ provenanceFields ++ windowFields
  )

  /** Empty in this phase: the Phase 4 widened export carries no topic entity. */
  val Topic: StructType = StructType(
    Seq(
      StructField("topicId", StringType, nullable = false),
      StructField("name", StringType, nullable = false),
      StructField("normalizedName", StringType, nullable = false),
      StructField("source", StringType, nullable = false)
    ) ++ provenanceFields ++ windowFields
  )

  /** One author observation, with its resolution status and provenance. */
  val AuthorMention: StructType = StructType(
    Seq(
      StructField("authorMentionId", StringType, nullable = false),
      StructField("workId", StringType, nullable = false),
      StructField("displayName", StringType, nullable = false),
      StructField("normalizedName", StringType, nullable = false),
      StructField("position", IntegerType, nullable = false),
      StructField("orcid", StringType, nullable = true),
      StructField("dblpAuthorId", StringType, nullable = true),
      StructField("openalexAuthorId", StringType, nullable = true),
      StructField(
        "affiliationInstitutionIds",
        ArrayType(StringType, containsNull = false),
        nullable = false
      ),
      StructField("resolutionStatus", StringType, nullable = false),
      StructField("resolvedIdentityId", StringType, nullable = true)
    ) ++ provenanceFields ++ windowFields
  )

  /** One `AUTHORED` relation, resolved to a researcher or still pointing at its mention. */
  val AuthoredEdge: StructType = StructType(
    Seq(
      StructField("edgeId", StringType, nullable = false),
      StructField("mentionId", StringType, nullable = false),
      StructField("authorKind", StringType, nullable = false),
      StructField("authorId", StringType, nullable = false),
      StructField("workId", StringType, nullable = false),
      StructField("position", IntegerType, nullable = false),
      StructField("year", IntegerType, nullable = true),
      StructField("source", StringType, nullable = false)
    ) ++ provenanceFields ++ windowFields
  )
}

/** Row converters that match [[CanonicalSchemas]] field for field.
  *
  * An `Option` becomes a `null` only when the schema says the column is nullable; every stable id
  * is non-nullable and the validator checks that a blank one is reported, not hidden.
  */
object CanonicalRows {

  private def nullable(value: Option[Any]): Any =
    value match {
      case Some(inner) => inner
      case None => null
    }

  /** Provenance columns in [[provenanceFields]] order, excluding one named column.
    *
    * The name/value pairs are written together so a column can only be dropped by name, never by
    * position. Dropping by index would silently shift every later value when the field order
    * changes, and a shifted row still has the right width, so nothing downstream would complain.
    */
  private def provenanceColumnsExcept(value: ProvenanceRef, name: String): Vector[Any] =
    Vector(
      "sourceName" -> value.sourceName,
      "sourceRecordId" -> value.sourceRecordId,
      "snapshotId" -> value.snapshotId,
      "snapshotDate" -> value.snapshotDate,
      "pipelineRunId" -> value.pipelineRunId,
      "retrievedAtUtc" -> value.retrievedAtUtc,
      "transformVersion" -> value.transformVersion,
      "checksum" -> nullable(value.checksum)
    ).collect { case (column, fieldValue) if column != name => fieldValue }

  private def provenanceColumns(value: ProvenanceRef): Vector[Any] =
    provenanceColumnsExcept(value, "")

  private def windowColumns(window: GraphWindow): Vector[Any] =
    Vector(window.startYear, window.endYear)

  def researcher(value: Researcher): Row =
    Row.fromSeq(
      Vector(
        value.identityId,
        value.identityStatus,
        value.clusterId,
        value.memberCount,
        value.memberMentionIds.toArray,
        value.clusterPolicyVersion
      ) ++ windowColumns(value.window) ++ Vector(nullable(value.displayName))
    )

  def work(value: Work): Row =
    Row.fromSeq(
      Vector(
        value.workId,
        value.source,
        value.sourceRecordId,
        value.title,
        value.normalizedTitle,
        nullable(value.year),
        nullable(value.venueId),
        nullable(value.doi),
        nullable(value.arxivId),
        nullable(value.abstractTextRef)
      ) ++ provenanceColumnsExcept(value.provenance, "sourceRecordId") ++
        windowColumns(value.window)
    )

  def venue(value: Venue): Row =
    Row.fromSeq(
      Vector(
        value.venueId,
        value.name,
        value.normalizedName,
        nullable(value.issn),
        nullable(value.venueType),
        nullable(value.publisher)
      ) ++ provenanceColumns(value.provenance) ++ windowColumns(value.window)
    )

  def institution(value: Institution): Row =
    Row.fromSeq(
      Vector(
        value.institutionId,
        value.name,
        value.normalizedName,
        nullable(value.countryCode),
        nullable(value.rorId)
      ) ++ provenanceColumns(value.provenance) ++ windowColumns(value.window)
    )

  def topic(value: Topic): Row =
    Row.fromSeq(
      Vector(value.topicId, value.name, value.normalizedName, value.source) ++
        provenanceColumns(value.provenance) ++ windowColumns(value.window)
    )

  def mention(value: AuthorMention): Row =
    Row.fromSeq(
      Vector(
        value.authorMentionId,
        value.workId,
        value.displayName,
        value.normalizedName,
        value.position,
        nullable(value.orcid),
        nullable(value.dblpAuthorId),
        nullable(value.openalexAuthorId),
        value.affiliationInstitutionIds.toArray,
        value.resolutionStatus,
        nullable(value.resolvedIdentityId)
      ) ++ provenanceColumns(value.provenance) ++ windowColumns(value.window)
    )

  def authoredEdge(value: AuthoredEdge): Row =
    Row.fromSeq(
      Vector(
        value.edgeId,
        value.mentionId,
        value.authorKind,
        value.authorId,
        value.workId,
        value.position,
        nullable(value.year),
        value.source
      ) ++ provenanceColumns(value.provenance) ++ windowColumns(value.window)
    )
}
