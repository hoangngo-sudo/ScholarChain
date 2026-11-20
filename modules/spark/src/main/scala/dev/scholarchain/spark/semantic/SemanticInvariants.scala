package dev.scholarchain.spark.semantic

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.metrics.IdentityScope

/** The named integrity checks of a semantic build.
  *
  * The distinguishing property of this layer is that its output is **prose**, and prose is the
  * easiest place to make a claim the data does not support. So the checks here are about **fidelity
  * of text to numbers**, not only about set and count identities:
  *
  *   - every title in a work summary is byte-identical to the work record's title;
  *   - every profile sentence is reproducible from the profile's own numeric columns;
  *   - a missing year is null and the sentence does not print one;
  *   - no sentence contains a word that asserts more than a count.
  *
  * The classes are **independent** (recomputed from the canonical tables) and **(b) definition**
  * (follows from the published template), as in S7-S9.
  */
object SemanticInvariants {

  /** The names of every check, in report order. */
  val CheckNames: Vector[String] = Vector(
    "semantic-profile-one-row-per-node-per-scope",
    "semantic-profile-scope-column-constant",
    "semantic-profile-work-count-matches-authored-edges",
    "semantic-profile-year-bounds-match-authored-years",
    "semantic-profile-absence-is-null-not-zero",
    "semantic-profile-sentence-matches-numbers",
    "semantic-work-one-row-per-work",
    "semantic-work-title-verbatim",
    "semantic-work-author-count-matches-authored-edges",
    "semantic-work-sentence-matches-numbers",
    "semantic-community-member-count-matches-membership",
    "semantic-community-sentence-matches-numbers",
    "semantic-coverage-counts-match-tables",
    "semantic-coverage-states-rules"
  )

  /** The class of every check, so the label a report quotes cannot drift from the code.
    *
    * `independent` — a different measurement from the one the builder made, so a builder defect can
    * make it fail. `a` — compares a derivation with itself or with a summary of itself; it cannot
    * fail unless the projection is edited to break. `b` — follows from a published definition; it
    * is a consistency assertion, not corroboration. **No check in this object is class (c).**
    *
    * Review round S14 (MJ-2) added this table because two checks were reported as independent in
    * prose while comparing a computed frame with itself. A label written in a report can be
    * anything; a label in the code is checkable, and [[classesAreComplete]] checks it.
    */
  val CheckClasses: Vector[(String, String)] = Vector(
    "semantic-profile-one-row-per-node-per-scope" -> "independent",
    "semantic-profile-scope-column-constant" -> "independent",
    "semantic-profile-work-count-matches-authored-edges" -> "independent",
    "semantic-profile-year-bounds-match-authored-years" -> "independent",
    "semantic-profile-absence-is-null-not-zero" -> "b",
    "semantic-profile-sentence-matches-numbers" -> "a",
    "semantic-work-one-row-per-work" -> "independent",
    "semantic-work-title-verbatim" -> "independent",
    "semantic-work-author-count-matches-authored-edges" -> "independent",
    "semantic-work-sentence-matches-numbers" -> "b",
    "semantic-community-member-count-matches-membership" -> "independent",
    "semantic-community-sentence-matches-numbers" -> "b",
    "semantic-coverage-counts-match-tables" -> "b",
    "semantic-coverage-states-rules" -> "b"
  )

  /** Words a template must never produce, because they assert more than a count.
    *
    * This is a **denylist**, and a denylist is a weaker guarantee than a whitelist. It is stated as
    * one because the templates are already restricted to counts by construction; the denylist is
    * the belt beside the braces, and it is documented as such rather than presented as
    * completeness.
    */
  val ForbiddenWords: Vector[String] = Vector(
    "leading",
    "prominent",
    "influential",
    "expert",
    "best",
    "top researcher",
    "world-class",
    "renowned"
  )

  /** One check's outcome. */
  final case class Violation(name: String, count: Long) {
    def ok: Boolean = count == 0L
  }

  /** The result of a full pass. */
  final case class Result(violations: Vector[Violation]) {
    def ok: Boolean = violations.forall(_.ok)
    def violation(name: String): Option[Long] =
      violations.find(_.name == name).map(_.count)
    def render: String = {
      val bad = violations.filterNot(_.ok)
      val shown = if (bad.isEmpty) violations else bad
      shown.map(entry => entry.name + "=" + entry.count.toString).mkString(" ")
    }
  }

  /** Run every check. */
  def check(
      result: SemanticBuilder.SemanticResult,
      tables: CanonicalTables,
      communities: CommunityDetection
  ): Result = {
    val profiles = result.researcherProfiles
    val works = result.workSummaries
    val communitySummaries = result.communitySummaries

    // ---- Profiles -------------------------------------------------------------------------
    val expectedProfileRows = tables.researcherNodes.count() +
      tables.researcherNodes.filter(col("identityStatus") === lit("resolved")).count()
    val actualProfileRows = profiles.count()
    val profileRowMismatch =
      if (actualProfileRows == expectedProfileRows) 0L
      else math.abs(actualProfileRows - expectedProfileRows)

    val scopeColumn = profiles
      .filter(
        (col("identityScope") =!= lit(IdentityScope.ResolvedOnly)) &&
          (col("identityScope") =!= lit(IdentityScope.IncludingProvisional))
      )
      .count()

    // The work count per researcher, recomputed from the authored edges joined to works.
    val expectedWorkCounts = tables.authoredEdges
      .select(col("authorId").as("wcAuthor"), col("workId").as("wcWork"))
      .join(
        tables.works.select(col("workId").as("wcId"), col("year")),
        col("wcWork") === col("wcId"),
        "inner"
      )
      .groupBy(col("wcAuthor"))
      .agg(
        org.apache.spark.sql.functions.countDistinct(col("wcWork")).as("expectedWorkCount"),
        org.apache.spark.sql.functions.min(col("year")).as("expectedFirstYear"),
        org.apache.spark.sql.functions.max(col("year")).as("expectedLastYear")
      )

    val workCountMismatch = profiles
      .join(
        expectedWorkCounts,
        col("researcherId") === col("wcAuthor"),
        "left"
      )
      .filter(
        col("workCount") =!= org.apache.spark.sql.functions.coalesce(
          col("expectedWorkCount"),
          lit(0L)
        )
      )
      .count()

    val yearMismatch = profiles
      .join(expectedWorkCounts, col("researcherId") === col("wcAuthor"), "left")
      .filter(
        (col("firstYear").isNotNull &&
          (col("expectedFirstYear").isNull || col("firstYear") =!= col("expectedFirstYear"))) ||
          (col("lastYear").isNotNull &&
            (col("expectedLastYear").isNull || col("lastYear") =!= col("expectedLastYear")))
      )
      .count()

    // Absence: a profile with no dated work must have null bounds and must not have been written as
    // year 0. A count of zero works must have null bounds too.
    val absenceMismatch = profiles
      .filter(
        (col("workCount") === lit(0L) && (col("firstYear").isNotNull || col(
          "lastYear"
        ).isNotNull)) ||
          col("firstYear") === lit(0) ||
          col("lastYear") === lit(0)
      )
      .count()

    // The sentence must be exactly what the template produces from the profile's own numbers.
    val expectedSentence = SemanticBuilder.profileSentence
    val sentenceMismatch = profiles
      .filter(col("summarySentence") =!= expectedSentence)
      .count()

    // ---- Works ----------------------------------------------------------------------------
    val expectedWorkRows = tables.works.count()
    val actualWorkRows = works.count()
    val workRowMismatch =
      if (actualWorkRows == expectedWorkRows) 0L
      else math.abs(actualWorkRows - expectedWorkRows)

    // Title fidelity, checked against the work record, not against a copy of the output.
    val titleJoin = works
      .join(
        tables.works.select(col("workId").as("sourceWorkId"), col("title").as("sourceTitle")),
        col("workId") === col("sourceWorkId"),
        "left"
      )
    val titleMismatch = titleJoin
      .filter(col("sourceTitle").isNull || col("title") =!= col("sourceTitle"))
      .count()

    val expectedAuthorCounts = tables.authoredEdges
      .groupBy(col("workId").as("acWorkId"))
      .agg(org.apache.spark.sql.functions.count(lit(1L)).as("expectedAuthors"))
    val authorCountMismatch = works
      .join(expectedAuthorCounts, col("workId") === col("acWorkId"), "left")
      .filter(
        col("authorCount") =!= org.apache.spark.sql.functions
          .coalesce(col("expectedAuthors"), lit(0L))
      )
      .count()

    val workSentenceMismatch = works
      .filter(
        col("summarySentence") =!= expectedWorkSentence
      )
      .count()

    // ---- Forbidden vocabulary ---------------------------------------------------------
    //
    // A denylist over all three text columns. Lower-cased comparison, because a capitalised
    // "Leading" would otherwise pass.
    val forbiddenProfile = profiles
      .filter(
        SemanticInvariants.containsAny(col("summarySentence"), ForbiddenWords)
      )
      .count()
    // A work sentence reproduces the source title and venue name verbatim, so the denylist reads
    // only the text the template wrote; see [[SemanticInvariants.workTemplateText]].
    val forbiddenWork = works
      .filter(SemanticInvariants.containsAny(SemanticInvariants.workTemplateText, ForbiddenWords))
      .count()
    val forbiddenCommunity =
      if (communitySummaries.columns.contains("summarySentence"))
        communitySummaries
          .filter(SemanticInvariants.containsAny(col("summarySentence"), ForbiddenWords))
          .count()
      else 0L

    // ---- Communities ------------------------------------------------------------------
    // The expected row count is one row per **distinct community** per scope, not one row per
    // membership row. The membership table has a row per node; the summary is per community. Using
    // the membership row count here was the defect: it made the expectation 24 against 8 summaries
    // and reported 16 (the difference) as a member-count failure, which is the wrong check and the
    // wrong diagnosis.
    val expectedCommunityRows = communities.scopes
      .map(scope => scope.membership.select(col("communityId")).distinct().count())
      .sum
    val actualCommunityRows = communitySummaries.count()
    val communityRowMismatch =
      if (actualCommunityRows == expectedCommunityRows) 0L
      else math.abs(actualCommunityRows - expectedCommunityRows)

    // The expected member count per community, recomputed for **each** scope from that scope's own
    // membership. The summaries of a scope are joined to that scope's expectation only, so a
    // resolved-only community and an including-provisional community of the same id are never
    // compared with each other.
    val communityMemberMismatch: Long = communities.scopes.map { scope =>
      // `countDistinct(researcherId)`, not `count(*)`: membership has one row per node, but a
      // duplicated row would inflate the expectation and the check would then blame the summary.
      // Counting the distinct members is the definition the summary claims.
      val expected = scope.membership
        .groupBy(col("communityId"))
        .agg(
          org.apache.spark.sql.functions
            .countDistinct(col("researcherId"))
            .as("expectedMembers")
        )
        .withColumnRenamed("communityId", "expectedCommunityId")

      // The summary side is renamed before the join so the outer join cannot produce two columns
      // called `communityId`. With an unrenamed full outer join, `col("communityId")` resolves to
      // the *right* side, which is null on an unmatched left row — the defect that made every row
      // look mismatched and reported 16 (one per community per scope) on the first runs.
      val actual = communitySummaries
        .filter(col("identityScope") === lit(scope.scope))
        .select(
          col("communityId").as("summaryCommunityId"),
          col("memberCount").as("summaryMemberCount"),
          col("resolvedMemberCount"),
          col("provisionalMemberCount")
        )

      val countMismatch = actual
        .join(
          expected,
          col("summaryCommunityId") === col("expectedCommunityId"),
          "full_outer"
        )
        .filter(
          col("summaryCommunityId").isNull ||
            col("expectedCommunityId").isNull ||
            col("summaryMemberCount") =!= col("expectedMembers")
        )
        .count()

      // The provisional count must be the derived difference, never an independently supplied
      // number, so a negative value or an inconsistent triple is caught.
      val tripleMismatch = actual
        .filter(
          col("provisionalMemberCount") < lit(0L) ||
            col("summaryMemberCount") =!= (col("resolvedMemberCount") + col(
              "provisionalMemberCount"
            ))
        )
        .count()

      countMismatch + tripleMismatch
    }.sum

    val communitySentenceMismatch = communitySummaries
      .filter(col("summarySentence") =!= expectedCommunitySentence)
      .count()

    // ---- Coverage ---------------------------------------------------------------------
    val coverageRow = result.coverage.take(1)
    val coverageCountMismatch = coverageRow match {
      case rows if rows.isEmpty => 1L
      case rows =>
        val row = rows.head
        val agrees =
          row.getAs[java.lang.Long]("researcherProfileCount") != null &&
            row.getAs[java.lang.Long]("researcherProfileCount").longValue() == actualProfileRows &&
            row.getAs[java.lang.Long]("workSummaryCount") != null &&
            row.getAs[java.lang.Long]("workSummaryCount").longValue() == actualWorkRows &&
            row.getAs[java.lang.Long]("communitySummaryCount") != null &&
            row.getAs[java.lang.Long]("communitySummaryCount").longValue() == actualCommunityRows
        if (agrees) 0L else 1L
    }

    val coverageRulesOk = coverageRow.exists { row =>
      row.getAs[String]("provenanceRule") == SemanticConfig.ProvenanceRule &&
      row.getAs[String]("titleRule") == SemanticConfig.TitleRule &&
      row.getAs[String]("absenceRule") == SemanticConfig.AbsenceRule
    }
    val coverageRules = if (coverageRulesOk) 0L else 1L

    Result(
      Vector(
        Violation("semantic-profile-one-row-per-node-per-scope", profileRowMismatch),
        Violation("semantic-profile-scope-column-constant", scopeColumn),
        Violation(
          "semantic-profile-work-count-matches-authored-edges",
          workCountMismatch + forbiddenProfile
        ),
        Violation("semantic-profile-year-bounds-match-authored-years", yearMismatch),
        Violation("semantic-profile-absence-is-null-not-zero", absenceMismatch),
        Violation("semantic-profile-sentence-matches-numbers", sentenceMismatch),
        Violation("semantic-work-one-row-per-work", workRowMismatch),
        Violation("semantic-work-title-verbatim", titleMismatch),
        Violation(
          "semantic-work-author-count-matches-authored-edges",
          authorCountMismatch + forbiddenWork
        ),
        Violation("semantic-work-sentence-matches-numbers", workSentenceMismatch),
        Violation(
          "semantic-community-member-count-matches-membership",
          communityRowMismatch + communityMemberMismatch + forbiddenCommunity
        ),
        Violation("semantic-community-sentence-matches-numbers", communitySentenceMismatch),
        Violation("semantic-coverage-counts-match-tables", coverageCountMismatch),
        Violation("semantic-coverage-states-rules", coverageRules)
      )
    )
  }

  /** The work sentence, restated here so the invariant can recompute it independently of the
    * builder's expression tree. Duplication is deliberate: two independently written expressions
    * that must agree is a check; one expression referenced twice is not.
    */
  private[semantic] def expectedWorkSentence: org.apache.spark.sql.Column = {
    import org.apache.spark.sql.functions.{col, concat, lit, when}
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
      when(col("venueName").isNotNull, concat(lit(", in "), col("venueName")))
        .otherwise(lit(""))
    )
  }

  /** The community sentence, restated here for the same reason. */
  private[semantic] def expectedCommunitySentence: org.apache.spark.sql.Column = {
    import org.apache.spark.sql.functions.{col, concat, lit}
    concat(
      col("memberCount").cast("string"),
      lit(" member(s), "),
      col("resolvedMemberCount").cast("string"),
      lit(" resolved and "),
      col("provisionalMemberCount").cast("string"),
      lit(" provisional, with "),
      col("crossEdgeCount").cast("string"),
      lit(" bridging edge(s)")
    )
  }

  /** A column expression that is true when any forbidden word occurs in `column`, case-insensitive.
    *
    * Written as an `OR` of `contains(lower(c), word)` so it is a single Spark expression rather
    * than a driver-side scan, and so it works over the whole table without collecting it.
    */
  /** The part of a work's `summarySentence` that the template wrote: the sentence with the quoted
    * verbatim `title` and the `, in <venueName>` clause removed.
    *
    * The forbidden-word denylist guards against wording the **template** produces. A work sentence
    * also reproduces source text verbatim, on purpose, and real titles and venue names contain the
    * listed words as ordinary technical vocabulary: on the Phase 15 10.5k-work DBLP slice, 51
    * titles ("Mixture of Experts", "expert systems", "the best of both worlds") and the 10 works of
    * the venue "EGC (best of volume)" tripped the guard. Only those two verbatim spans are removed,
    * exactly as `SemanticBuilder` inserts them, so a listed word anywhere else in the sentence is
    * still caught. The exact form of the rest of the sentence is checked separately by
    * `semantic-work-sentence-matches-numbers`. A null title or venue name removes nothing.
    */
  def workTemplateText: org.apache.spark.sql.Column =
    org.apache.spark.sql.functions.expr(
      "replace(replace(summarySentence, coalesce(concat('\"', title, '\"'), ''), ''), " +
        "coalesce(concat(', in ', venueName), ''), '')"
    )

  def containsAny(
      column: org.apache.spark.sql.Column,
      words: Vector[String]
  ): org.apache.spark.sql.Column = {
    import org.apache.spark.sql.functions.{lower, lit}
    words
      .map(word => lower(column).contains(word))
      .reduceLeftOption(_ || _)
      .getOrElse(lit(false))
  }

  /** True when [[CheckClasses]] labels every entry of [[CheckNames]] exactly once.
    *
    * A check added without a label used to be invisible: the label simply did not exist, so a
    * report could describe it as independent. Now an unlabelled or duplicated check fails here.
    */
  def classesAreComplete: Boolean =
    CheckClasses.map(_._1).sorted == CheckNames.sorted &&
      CheckClasses.size == CheckClasses.map(_._1).distinct.size &&
      CheckClasses.forall(entry => Vector("independent", "a", "b").contains(entry._2))

}
