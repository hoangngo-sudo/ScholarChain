package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.community.LabelPropagationBuilder
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.semantic.SemanticBuilder
import dev.scholarchain.spark.semantic.SemanticConfig
import dev.scholarchain.spark.semantic.SemanticInvariants
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the semantic summaries.
  *
  * The distinguishing risk in this layer is **prose that outruns its data**, so the assertions are
  * mostly about text-to-number fidelity: a title must be byte-identical to the record, a sentence
  * must be exactly what the template produces from the numbers printed beside it, and no sentence
  * may contain a word that asserts more than a count.
  */
class SemanticSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  private val SampleLimit: Int = 128

  private var tables: CanonicalTables = _
  private var communities: CommunityDetection = _
  private var summaries: SemanticBuilder.SemanticResult = _

  private def config: SemanticConfig =
    SemanticConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = CoauthorshipFixture.CommunityPartitionCount,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createCommunities("semantic-summaries")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.CommunityWindow)
    val graph = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = CoauthorshipFixture.CommunityPartitionCount,
        evidenceWorkIdLimit = 4
      )
    )
    communities =
      LabelPropagationBuilder.build(session, tables, graph, CoauthorshipFixture.CommunityJobConfig)
    summaries = SemanticBuilder.build(session, tables, communities, config)
  }

  override def afterAll(): Unit = {
    if (summaries != null) summaries.release()
    super.afterAll()
  }

  // -------------------------------------------------------------------------
  // Configuration is validated before any Spark job runs.
  // -------------------------------------------------------------------------

  test("a non-positive partition count is rejected") {
    val invalid = config.copy(partitionCount = 0)
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] { invalid.requireValid() }
  }

  test("a window that disagrees with the canonical tables is rejected") {
    val shifted = config.copy(window = dev.scholarchain.spark.model.GraphWindow(1990, 1999))
    intercept[IllegalArgumentException] {
      SemanticBuilder.build(session, tables, communities, shifted)
    }
  }

  test("the published rules state what the layer will not do") {
    assert(SemanticConfig.ProvenanceRule.contains("no sentence is model-generated"))
    assert(SemanticConfig.ProvenanceRule.contains("tables do not contain"))
    assert(SemanticConfig.TitleRule.contains("verbatim"))
    assert(SemanticConfig.TitleRule.contains("never shortened"))
    assert(SemanticConfig.AbsenceRule.contains("never as 0"))
  }

  // -------------------------------------------------------------------------
  // Every check passes on the real fixture.
  // -------------------------------------------------------------------------

  test("the completed invariant pass reports zero violations") {
    val report = SemanticInvariants.check(summaries, tables, communities)
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_.name), SemanticInvariants.CheckNames)
  }

  test("both scopes appear in the researcher profiles") {
    val scopes = summaries.researcherProfiles
      .select(col("identityScope"))
      .distinct()
      .take(SampleLimit)
      .map(_.getString(0))
      .toSet
    assertEquals(scopes, Set(IdentityScope.ResolvedOnly, IdentityScope.IncludingProvisional))

    // The resolved-only scope carries no provisional node, by construction.
    val provisionalInResolved = summaries.researcherProfiles
      .filter(col("identityScope") === lit(IdentityScope.ResolvedOnly))
      .filter(col("identityStatus") =!= lit("resolved"))
      .count()
    assertEquals(provisionalInResolved, 0L)
  }

  // -------------------------------------------------------------------------
  // Text-to-number fidelity.
  // -------------------------------------------------------------------------

  test("every work title in the summary is byte-identical to the work record") {
    val rows = summaries.workSummaries
      .select(col("workId"), col("title"))
      .take(SampleLimit)
    val source = tables.works
      .select(col("workId"), col("title"))
      .take(SampleLimit)
      .map(r => r.getString(0) -> r.getString(1))
      .toMap
    assert(rows.nonEmpty, "the fixture must have works for this test to mean anything")
    rows.foreach { row =>
      assertEquals(
        row.getString(1),
        source(row.getString(0)),
        "work " + row.getString(0) + " must quote its title verbatim"
      )
    }
  }

  test("every profile sentence is exactly what the numbers produce") {
    // The sentence is recomputed from the profile's own columns by the same template the builder
    // uses. A sentence that drifted from its numbers would fail here.
    val wrong = summaries.researcherProfiles
      .filter(col("summarySentence") =!= SemanticBuilder.profileSentence)
      .count()
    assertEquals(wrong, 0L, "every profile sentence must be reproducible from its numbers")
  }

  test("a profile with no dated work says so instead of printing year 0") {
    // Find a profile with zero works if one exists; otherwise assert the template's shape on a
    // profile that has works. Both branches are asserted so neither is dead.
    val zeroWork = summaries.researcherProfiles.filter(col("workCount") === lit(0L)).take(1)
    zeroWork.foreach { row =>
      assert(row.isNullAt(row.fieldIndex("firstYear")), "an undated profile has a null firstYear")
      assert(row.isNullAt(row.fieldIndex("lastYear")), "an undated profile has a null lastYear")
      assert(
        row.getString(row.fieldIndex("summarySentence")).contains("0 works"),
        "a profile with no works must say so: " + row.getString(row.fieldIndex("summarySentence"))
      )
    }
    val withWork = summaries.researcherProfiles.filter(col("workCount") > lit(0L)).take(1)
    assert(withWork.nonEmpty, "the fixture must have at least one researcher with works")
    val sentence = withWork.head.getString(withWork.head.fieldIndex("summarySentence"))
    assert(sentence.contains("across"), "a dated profile must name its venue spread: " + sentence)
  }

  test("no summary contains a word that asserts more than a count") {
    val check = (frame: org.apache.spark.sql.DataFrame) =>
      frame
        .filter(
          SemanticInvariants.containsAny(col("summarySentence"), SemanticInvariants.ForbiddenWords)
        )
        .count()
    assertEquals(check(summaries.researcherProfiles), 0L)
    assertEquals(check(summaries.workSummaries), 0L)
    assertEquals(check(summaries.communitySummaries), 0L)
  }

  test("the sentence template itself is checked, not only its output") {
    // Synthesise a row that says "leading" and require the filter to catch it. Without this, the
    // test above would pass on a table that happened never to contain the word.
    val poisoned = summaries.researcherProfiles
      .limit(1)
      .withColumn("summarySentence", lit("a leading researcher"))
    assertEquals(
      poisoned
        .filter(
          SemanticInvariants.containsAny(col("summarySentence"), SemanticInvariants.ForbiddenWords)
        )
        .count(),
      1L,
      "the forbidden-word filter must fire on a sentence that contains one"
    )
  }

  /** The violation that carries the work-sentence forbidden-word count, as the invariant pass
    * reports it.
    */
  private val WorkForbiddenViolation = "semantic-work-author-count-matches-authored-edges"

  /** The fixture's work summaries with one work's title, venue name and sentence replaced. The
    * other columns, the author counts among them, are unchanged.
    */
  private def withOneWork(
      title: String,
      venueName: String,
      sentence: String
  ): SemanticBuilder.SemanticResult = {
    val works = summaries.workSummaries
    val victim = works.select(col("workId")).orderBy(col("workId")).take(1).head.getString(0)
    val isVictim = col("workId") === lit(victim)
    val edited = works
      .withColumn(
        "title",
        org.apache.spark.sql.functions.when(isVictim, lit(title)).otherwise(col("title"))
      )
      .withColumn(
        "venueName",
        org.apache.spark.sql.functions.when(isVictim, lit(venueName)).otherwise(col("venueName"))
      )
      .withColumn(
        "summarySentence",
        org.apache.spark.sql.functions
          .when(isVictim, lit(sentence))
          .otherwise(col("summarySentence"))
      )
    summaries.copy(workSummaries = edited)
  }

  test("a listed word inside a verbatim title or venue name is not a forbidden-word violation") {
    // Phase 15, 10.5k DBLP slice: 51 real titles ("Mixture of Experts", "expert systems", "the
    // best of both worlds") and the venue "EGC (best of volume)" tripped the guard 61 times. The
    // guard is for words the template writes; source text is reproduced verbatim on purpose.
    val title = "An expert system for the best routing"
    val venue = "EGC (best of volume)"
    val corrupted = withOneWork(
      title = title,
      venueName = venue,
      sentence = "\"" + title + "\" (2001), 2 author(s), 1 resolved, in " + venue
    )
    val report = SemanticInvariants.check(corrupted, tables, communities)
    assertEquals(report.violation(WorkForbiddenViolation), Some(0L), report.render)
  }

  test("a listed word the template writes is still a violation beside a verbatim title") {
    val title = "An expert system for the best routing"
    val venue = "EGC (best of volume)"
    val corrupted = withOneWork(
      title = title,
      venueName = venue,
      sentence = "\"" + title + "\" (2001), a leading work, 2 author(s), 1 resolved, in " + venue
    )
    val report = SemanticInvariants.check(corrupted, tables, communities)
    assertEquals(report.violation(WorkForbiddenViolation), Some(1L), report.render)
  }

  // -------------------------------------------------------------------------
  // Coverage.
  // -------------------------------------------------------------------------

  test("the coverage block counts what the tables hold and states the rules") {
    val row = summaries.coverage.take(1).head
    assertEquals(
      row.getAs[java.lang.Long]("researcherProfileCount").longValue(),
      summaries.researcherProfiles.count()
    )
    assertEquals(
      row.getAs[java.lang.Long]("workSummaryCount").longValue(),
      summaries.workSummaries.count()
    )
    assertEquals(row.getAs[String]("provenanceRule"), SemanticConfig.ProvenanceRule)
    assertEquals(row.getAs[String]("titleRule"), SemanticConfig.TitleRule)
    assertEquals(row.getAs[String]("absenceRule"), SemanticConfig.AbsenceRule)
  }

  // -------------------------------------------------------------------------
  // Review round S14 (MJ-2): every check carries a class, and the classes agree
  // with the code. A check added without a label used to be invisible, which is
  // how a self-comparison could be reported as an independent measurement.
  // -------------------------------------------------------------------------

  test("semantic: every check carries exactly one class label") {
    assert(
      SemanticInvariants.classesAreComplete,
      "SemanticInvariants.CheckClasses must label every entry of CheckNames exactly once with " +
        "'independent', 'a' or 'b'; got " + SemanticInvariants.CheckClasses.toString
    )
  }

}
