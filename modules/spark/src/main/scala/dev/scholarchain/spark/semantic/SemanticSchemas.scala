package dev.scholarchain.spark.semantic

import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the semantic summaries.
  *
  * Nothing is inferred, and — as [[SemanticConfig.ProvenanceRule]] requires — every text column
  * either quotes a source record or is a template filled from the numeric columns beside it.
  */
object SemanticSchemas {

  /** One researcher profile.
    *
    * `firstYear` and `lastYear` are `null` when the researcher has no dated work; they are never
    * `0`, because year 0 is a real year and "unknown" is not (`SemanticConfig.AbsenceRule`).
    *
    * `topVenueName` is the `name` of the venue with the most works, ties broken by the smaller
    * `venueId` so the choice is a function of the data. It is `null` when no work has a venue.
    *
    * `summarySentence` is a template over the numeric columns, restated here so a consumer can read
    * one field instead of assembling a sentence, and so an invariant can check that the text agrees
    * with the numbers it claims to describe.
    */
  val ResearcherProfile: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("workCount", LongType, nullable = false),
      StructField("firstYear", IntegerType, nullable = true),
      StructField("lastYear", IntegerType, nullable = true),
      StructField("venueCount", LongType, nullable = false),
      StructField("topVenueId", StringType, nullable = true),
      StructField("topVenueName", StringType, nullable = true),
      StructField("topVenueWorkCount", LongType, nullable = false),
      StructField("summarySentence", StringType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The researcher-profile column names, in schema order. */
  val ResearcherProfileColumns: Vector[String] = ResearcherProfile.fieldNames.toVector

  /** One work summary: a verbatim title and the measured coauthor and venue facts.
    *
    * `title` is quoted verbatim (`SemanticConfig.TitleRule`). `authorCount` is the number of
    * `AUTHORED` rows for the work; it is a measured count and is never called a team size, because
    * a team is a Phase 5 construct with its own rules.
    */
  val WorkSummary: StructType = StructType(
    Seq(
      StructField("workId", StringType, nullable = false),
      StructField("title", StringType, nullable = false),
      StructField("year", IntegerType, nullable = true),
      StructField("venueId", StringType, nullable = true),
      StructField("venueName", StringType, nullable = true),
      StructField("authorCount", LongType, nullable = false),
      StructField("resolvedAuthorCount", LongType, nullable = false),
      StructField("summarySentence", StringType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The work-summary column names, in schema order. */
  val WorkSummaryColumns: Vector[String] = WorkSummary.fieldNames.toVector

  /** One community summary, from S6's membership and S7's participation table. */
  val CommunitySummary: StructType = StructType(
    Seq(
      StructField("communityId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("memberCount", LongType, nullable = false),
      StructField("resolvedMemberCount", LongType, nullable = false),
      StructField("provisionalMemberCount", LongType, nullable = false),
      StructField("crossEdgeCount", LongType, nullable = false),
      StructField("summarySentence", StringType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The community-summary column names, in schema order. */
  val CommunitySummaryColumns: Vector[String] = CommunitySummary.fieldNames.toVector

  /** The one-row coverage block, stating the provenance, title and absence rules verbatim. */
  val Coverage: StructType = StructType(
    Seq(
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("researcherProfileCount", LongType, nullable = false),
      StructField("workSummaryCount", LongType, nullable = false),
      StructField("communitySummaryCount", LongType, nullable = false),
      StructField("provenanceRule", StringType, nullable = false),
      StructField("titleRule", StringType, nullable = false),
      StructField("absenceRule", StringType, nullable = false)
    )
  )

  /** The coverage column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
