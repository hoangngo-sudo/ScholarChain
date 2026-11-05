package dev.scholarchain.spark.semantic

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.concat
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType
import org.apache.spark.storage.StorageLevel

import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.metrics.IdentityScope

/** Builds the semantic summaries: researcher profiles, work summaries and community summaries.
  *
  * ## The one rule this layer exists to obey
  *
  * **Every sentence is a template over computed counts or a verbatim source field**
  * ([[SemanticConfig.ProvenanceRule]]). There is no model in this build, no free-text generation
  * and no inference. A profile says "3 works in 2001-2009 across 2 venues" because those counts
  * exist; it never characterises the researcher, the field or the quality of the work. That is the
  * difference between a summary of computed data and a claim about a person.
  *
  * The sentences are built **in Spark** rather than on the driver from collected rows, so they
  * scale with the population rather than with the driver's memory.
  *
  * ## What each table is built from
  *
  * | Table              | Source                                                                  |
  * |:-------------------|:------------------------------------------------------------------------|
  * | researcher profile | `authoredEdges` joined to `works` and `venues`, keyed by the node table |
  * | work summary       | `works` joined to `authoredEdges` and `venues`, verbatim `title`        |
  * | community summary  | S6's `membership` and `crossEdges`                                      |
  *
  * ## Absence
  *
  * A missing year is `null`, never `0`; an absent venue is `null`, never an empty string
  * ([[SemanticConfig.AbsenceRule]]). The template sentence omits a clause it cannot fill rather
  * than printing "unknown" in the middle of a claim, and an invariant checks that every sentence
  * names only the numbers that exist.
  */
object SemanticBuilder {

  /** The result of a semantic build. */
  final case class SemanticResult(
      config: SemanticConfig,
      researcherProfiles: DataFrame,
      workSummaries: DataFrame,
      communitySummaries: DataFrame,
      coverage: DataFrame
  ) {

    /** Release every cached frame. */
    def release(): Unit = {
      researcherProfiles.unpersist(blocking = false)
      workSummaries.unpersist(blocking = false)
      communitySummaries.unpersist(blocking = false)
      coverage.unpersist(blocking = false)
      ()
    }
  }

  /** The researcher-profile relation name. */
  val ResearcherProfilePrefix: String = "semantic-researcher-profile"

  /** The work-summary relation name. */
  val WorkSummaryPrefix: String = "semantic-work-summary"

  /** The community-summary relation name. */
  val CommunitySummaryPrefix: String = "semantic-community-summary"

  /** The coverage relation name. */
  val CoveragePrefix: String = "semantic-coverage"

  /** `<prefix>-<window>-<scope>`, so a table name cannot be read as belonging to another scope. */
  def tableName(prefix: String, windowLabel: String, scope: String): String =
    prefix + "-" + windowLabel + "-" + scope

  /** The profile sentence, as a Spark expression over the numeric columns.
    *
    * Two clauses exist: the work span (only when a dated work exists) and the venue spread (only
    * when a venue exists). A profile with neither says so plainly rather than printing a span of
    * "null-null". The sentence is written here, in one place, so an invariant can recompute it and
    * compare — otherwise the text would be an untested claim sitting beside the numbers.
    */
  def profileSentence: org.apache.spark.sql.Column = {
    val workClause = concat(
      col("workCount").cast("string"),
      lit(" work(s)"),
      when(
        col("firstYear").isNotNull && col("lastYear").isNotNull,
        concat(
          lit(" in "),
          col("firstYear").cast("string"),
          lit("-"),
          col("lastYear").cast("string")
        )
      ).otherwise(lit(" with no dated work")),
      lit(" across "),
      col("venueCount").cast("string"),
      lit(" venue(s)")
    )
    when(col("workCount") > lit(0L), workClause)
      .otherwise(lit("0 works in this window"))
  }

  /** Build all three summary tables and the coverage block. */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      communities: CommunityDetection,
      config: SemanticConfig
  ): SemanticResult = {
    config.requireValid()
    if (tables.window != config.window) {
      throw new IllegalArgumentException(
        "semantic window " + config.window.label + " must equal the canonical table window " +
          tables.window.label
      )
    }
    if (communities.window != config.window) {
      throw new IllegalArgumentException(
        "semantic window " + config.window.label + " must equal the community window " +
          communities.window.label
      )
    }

    val profiles = researcherProfiles(tables, config)
    val works = workSummaries(tables, config)
    // The community summaries are built for both scopes; the scope column distinguishes them.
    val communityFrames = communities.scopes.map(scope => communitySummary(scope, config))
    val communitySummaries = communityFrames
      .reduceOption(_ union _)
      .getOrElse(session.emptyDataFrame)

    val coverage = coverageFrame(session, config, profiles, works, communitySummaries)

    val result = SemanticResult(
      config = config,
      researcherProfiles = profiles,
      workSummaries = works,
      communitySummaries = communitySummaries,
      coverage = coverage
    )

    val report = SemanticInvariants.check(result, tables, communities)
    if (!report.ok) {
      throw new IllegalStateException(
        "semantic summaries failed integrity checks: " + report.render
      )
    }
    result
  }

  /** One researcher profile per node of **both** scopes. */
  private def researcherProfiles(
      tables: CanonicalTables,
      config: SemanticConfig
  ): DataFrame = {
    // The authored rows, with the work's year and venue, restricted to in-window works.
    val authored = tables.authoredEdges
      .select(
        col("authorId").as("authorKey"),
        col("workId").as("authoredWorkId")
      )
      .join(
        tables.works.select(
          col("workId").as("authoredSourceWorkId"),
          col("year"),
          col("venueId")
        ),
        col("authoredWorkId") === col("authoredSourceWorkId"),
        "inner"
      )
      .withColumnRenamed("authoredWorkId", "workId")

    val perResearcher = authored
      .groupBy(col("authorKey"))
      .agg(
        countDistinct(col("workId")).as("workCount"),
        min(col("year")).as("firstYear"),
        max(col("year")).as("lastYear"),
        countDistinct(col("venueId")).as("venueCount")
      )

    // The most-used venue, ties broken by the smaller id so the choice is deterministic.
    val venueCounts = authored
      .filter(col("venueId").isNotNull)
      .groupBy(col("authorKey"), col("venueId"))
      .agg(countDistinct(col("workId")).as("venueWorks"))
    val topVenue = venueCounts
      .withColumn(
        "rank",
        org.apache.spark.sql.functions
          .row_number()
          .over(
            org.apache.spark.sql.expressions.Window
              .partitionBy(col("authorKey"))
              .orderBy(col("venueWorks").desc, col("venueId").asc)
          )
      )
      .filter(col("rank") === lit(1))

    val nodeTable = tables.researcherNodes.select(
      col("identityId").as("profileId"),
      col("identityStatus")
    )

    // Every right-hand frame renames its join key, so no two sides contribute a column of the same
    // name and Spark has no ambiguous reference to reject. This was the defect the first run hit:
    // `perResearcher` and `topVenue` both carry `authorKey`, and the venue join then re-bound
    // `venueId` that `topVenue` had already used.
    val profileFrame = nodeTable
      .join(
        perResearcher.withColumnRenamed("authorKey", "aggAuthorKey"),
        col("profileId") === col("aggAuthorKey"),
        "left"
      )
      .join(
        topVenue
          .withColumnRenamed("authorKey", "topAuthorKey")
          .withColumnRenamed("venueId", "topVenueId")
          .withColumnRenamed("venueWorks", "topVenueWorks"),
        col("profileId") === col("topAuthorKey"),
        "left"
      )
      .join(
        tables.venues.select(col("venueId").as("venueRefId"), col("name").as("venueName")),
        col("topVenueId") === col("venueRefId"),
        "left"
      )
      .withColumn(
        "workCount",
        coalesce(col("workCount"), lit(0L))
      )
      .withColumn("venueCount", coalesce(col("venueCount"), lit(0L)))
      .withColumn(
        "topVenueWorkCount",
        coalesce(col("topVenueWorks"), lit(0L))
      )
      .withColumn("sentence", profileSentence)

    // Both scopes: resolved-only carries only resolved nodes, including-provisional carries all.
    val resolvedOnly = profileFrame
      .filter(col("identityStatus") === lit("resolved"))
      .withColumn("identityScope", lit(IdentityScope.ResolvedOnly))
    val including =
      profileFrame.withColumn("identityScope", lit(IdentityScope.IncludingProvisional))

    resolvedOnly
      .union(including)
      .select(
        col("profileId").as("researcherId"),
        col("identityScope"),
        col("identityStatus"),
        col("workCount").cast("long").as("workCount"),
        col("firstYear").cast("int").as("firstYear"),
        col("lastYear").cast("int").as("lastYear"),
        col("venueCount").cast("long").as("venueCount"),
        col("topVenueId").as("topVenueId"),
        col("venueName").as("topVenueName"),
        col("topVenueWorkCount").cast("long").as("topVenueWorkCount"),
        col("sentence").as("summarySentence"),
        lit(SemanticConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
      .repartition(config.partitionCount)
      .orderBy(asc("identityScope"), asc("researcherId"))
      .cache()
  }

  /** One summary per work, with the verbatim title. */
  private def workSummaries(
      tables: CanonicalTables,
      config: SemanticConfig
  ): DataFrame = {
    val authoredCounts = tables.authoredEdges
      .groupBy(col("workId").as("countedWorkId"))
      .agg(
        count(lit(1L)).as("authorCount"),
        org.apache.spark.sql.functions
          .sum(
            when(
              col("authorKind") === lit("researcher"),
              lit(1L)
            ).otherwise(lit(0L))
          )
          .as("resolvedAuthorCount")
      )

    val summary = tables.works
      .join(authoredCounts, col("workId") === col("countedWorkId"), "left")
      .join(
        tables.venues.select(col("venueId").as("workVenueId"), col("name").as("workVenueName")),
        col("venueId") === col("workVenueId"),
        "left"
      )
      .withColumn("authorCount", coalesce(col("authorCount"), lit(0L)))
      .withColumn("resolvedAuthorCount", coalesce(col("resolvedAuthorCount"), lit(0L)))
      .withColumn(
        "sentence",
        concat(
          lit("\""),
          col("title"),
          lit("\""),
          when(col("year").isNotNull, concat(lit(" ("), col("year").cast("string"), lit(")")))
            .otherwise(lit("")),
          lit(", "),
          col("authorCount").cast("string"),
          lit(" author(s), "),
          col("resolvedAuthorCount").cast("string"),
          lit(" resolved"),
          when(col("workVenueName").isNotNull, concat(lit(", in "), col("workVenueName")))
            .otherwise(lit(""))
        )
      )

    summary
      .select(
        col("workId"),
        col("title"),
        col("year").cast("int").as("year"),
        col("venueId"),
        col("workVenueName").as("venueName"),
        col("authorCount").cast("long").as("authorCount"),
        col("resolvedAuthorCount").cast("long").as("resolvedAuthorCount"),
        col("sentence").as("summarySentence"),
        lit(SemanticConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
      .repartition(config.partitionCount)
      .orderBy(asc("workId"))
      .cache()
  }

  /** One summary per community of one scope, from S6's membership and cross edges. */
  private def communitySummary(
      scope: dev.scholarchain.spark.community.ScopedCommunities,
      config: SemanticConfig
  ): DataFrame = {
    val members = scope.membership
      .groupBy(col("communityId"))
      .agg(
        count(lit(1L)).as("memberCount"),
        org.apache.spark.sql.functions
          .sum(when(col("identityStatus") === lit("resolved"), lit(1L)).otherwise(lit(0L)))
          .as("resolvedMemberCount")
      )

    // Bridging-edge counts per community: each cross edge contributes one to each of its two
    // endpoints' communities. Aggregated to one row per community BEFORE the join, so the join is
    // 1:1. Joining the raw cross-edge rows would multiply the member rows by the number of cross
    // edges a community has — which is the defect the first run of this check reported as 16.
    val crossCounts = scope.crossEdges
      .select(col("communityLow").as("crossCommunity"))
      .union(scope.crossEdges.select(col("communityHigh").as("crossCommunity")))
      .groupBy(col("crossCommunity"))
      .agg(count(lit(1L)).as("crossEdgeCount"))

    members
      .join(crossCounts, col("communityId") === col("crossCommunity"), "left")
      .withColumn("crossEdgeCount", coalesce(col("crossEdgeCount"), lit(0L)))
      .withColumn("provisionalMemberCount", col("memberCount") - col("resolvedMemberCount"))
      .withColumn(
        "sentence",
        concat(
          col("memberCount").cast("string"),
          lit(" member(s), "),
          col("resolvedMemberCount").cast("string"),
          lit(" resolved and "),
          (col("memberCount") - col("resolvedMemberCount")).cast("string"),
          lit(" provisional, with "),
          col("crossEdgeCount").cast("string"),
          lit(" bridging edge(s)")
        )
      )
      .select(
        col("communityId"),
        lit(scope.scope).as("identityScope"),
        col("memberCount").cast("long").as("memberCount"),
        col("resolvedMemberCount").cast("long").as("resolvedMemberCount"),
        col("provisionalMemberCount").cast("long").as("provisionalMemberCount"),
        col("crossEdgeCount").cast("long").as("crossEdgeCount"),
        col("sentence").as("summarySentence"),
        lit(SemanticConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
      .repartition(config.partitionCount)
      .orderBy(asc("communityId"))
      .cache()
  }

  /** The one-row coverage block. */
  private def coverageFrame(
      session: SparkSession,
      config: SemanticConfig,
      profiles: DataFrame,
      works: DataFrame,
      communities: DataFrame
  ): DataFrame = {
    val row = Row(
      SemanticConfig.PolicyVersion,
      config.window.startYear,
      config.window.endYear,
      profiles.count(),
      works.count(),
      communities.count(),
      SemanticConfig.ProvenanceRule,
      SemanticConfig.TitleRule,
      SemanticConfig.AbsenceRule
    )
    val schema = StructType(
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
    session
      .createDataFrame(session.sparkContext.parallelize(Vector(row), 1), schema)
      .cache()
  }
}
