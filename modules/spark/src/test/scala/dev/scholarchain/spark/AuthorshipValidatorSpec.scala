package dev.scholarchain.spark

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.col

import dev.scholarchain.spark.graph.AuthorshipValidator
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalRows
import dev.scholarchain.spark.graph.CanonicalSchemas
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.AuthoredEdge
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the referential-integrity validator.
  *
  * The validator reports; the caller decides. These tests therefore assert that a violation appears
  * in `failures` with a bounded sample and that `validate` returns normally - a thrown exception
  * would lose the counters a run needs in order to fail cleanly.
  */
class AuthorshipValidatorSpec extends SparkSuite {

  private var tables: CanonicalTables = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = Phase6Fixture.create("validator")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, Phase6Fixture.Window)
  }

  test("a clean table set reports zero failures with exact counters") {
    val result = AuthorshipValidator.validate(tables, 5)
    assertEquals(result.ok, true)
    assertEquals(result.failures, Vector.empty[AuthorshipValidator.Failure])
    assertEquals(
      result.counters,
      Vector(
        "researcher" -> 2L,
        "researcher-resolved" -> 1L,
        "researcher-provisional" -> 1L,
        "work" -> 2L,
        "venue" -> 1L,
        "institution" -> 1L,
        "topic" -> 0L,
        "author-mention" -> 4L,
        "authored-edge" -> 4L,
        "authored-edge-resolved-author" -> 3L,
        "authored-edge-unresolved-author" -> 1L,
        "failures" -> 0L
      )
    )
    assertEquals(
      result.renderCounters,
      "researcher=2 researcher-resolved=1 researcher-provisional=1 work=2 venue=1 " +
        "institution=1 topic=0 author-mention=4 authored-edge=4 " +
        "authored-edge-resolved-author=3 authored-edge-unresolved-author=1 failures=0"
    )
  }

  test("a dangling AUTHORED endpoint is reported as a failure, not thrown") {
    // The key `(MentionFour, WorkOne)` does not exist in the fixture, so the injected row is the
    // only violation: a researcher endpoint that no researcher node carries. Both the mention and
    // the work endpoint stay valid, which isolates the check under test.
    val dangling = edgeFrame(
      AuthoredEdge(
        edgeId = "sch1:fixture-dangling-edge",
        mentionId = Phase6Fixture.MentionFour,
        authorKind = AuthorKind.Researcher,
        authorId = "sch1:fixture-missing-identity",
        workId = Phase6Fixture.WorkOne,
        position = 1,
        year = Some(2010),
        source = "DBLP",
        provenance = Phase6Fixture.provenance,
        window = Phase6Fixture.Window
      )
    )
    val broken = tables.copy(authoredEdges = tables.authoredEdges.union(dangling))
    val result = AuthorshipValidator.validate(broken, 5)
    assertEquals(result.ok, false)
    assertEquals(
      result.failures.map(failure => failure.check),
      Vector("authored-edge-researcher-endpoint-missing")
    )
    val failure = result.failures.head
    assert(failure.detail.startsWith("1 row(s)"), failure.detail)
    assert(failure.detail.contains("sch1:fixture-missing-identity"), failure.detail)
    assert(
      failure.message.startsWith("authored-edge-researcher-endpoint-missing: "),
      failure.message
    )
    assertEquals(result.counter("authored-edge"), Some(5L))
    assertEquals(result.counter("failures"), Some(1L))
  }

  test("a blank stable id and a duplicated edge key are both reported, not thrown") {
    val blankResearcher = Researcher(
      identityId = "",
      identityStatus = IdentityStatus.Resolved,
      clusterId = Phase6Fixture.ClusterTwo,
      memberCount = 1,
      memberMentionIds = Seq(Phase6Fixture.MentionFour),
      clusterPolicyVersion = "s1-fixture-policy",
      window = Phase6Fixture.Window,
      displayName = None
    )
    val researchers = tables.researchers.union(
      session.createDataFrame(
        session.sparkContext.parallelize(Seq(CanonicalRows.researcher(blankResearcher))),
        CanonicalSchemas.Researcher
      )
    )
    val duplicated = tables.authoredEdges.union(
      tables.authoredEdges.filter(col("mentionId") === Phase6Fixture.MentionThree)
    )
    // A caller that widens a slice must keep the node table coherent with it: `researcherNodes` is
    // the table the counters and the export read.
    val result = AuthorshipValidator.validate(
      tables.copy(
        researchers = researchers,
        researcherNodes = tables.researcherNodes.union(researcherFrame(blankResearcher)),
        authoredEdges = duplicated
      ),
      5
    )
    assertEquals(result.ok, false)
    val checks = result.failures.map(failure => failure.check)
    assert(checks.contains("blank-stable-id"), checks.mkString)
    assert(checks.contains("authored-edge-duplicate-key"), checks.mkString)
    assertEquals(result.counter("researcher"), Some(3L))
    assertEquals(result.counter("researcher-resolved"), Some(2L))
    assertEquals(result.counter("researcher-provisional"), Some(1L))
    assertEquals(result.counter("authored-edge"), Some(5L))
    assertEquals(result.counter("failures"), Some(2L))
    assertEquals(result.counter("failures"), Some(result.failures.length.toLong))
  }

  test("a provisional node whose mention is missing is reported as a failure, not thrown") {
    // A provisional node stands for a mention. If that mention is not in the mention table the node
    // represents nothing, so it must be reported rather than silently accepted.
    val orphan = Researcher.provisional(
      mentionId = "sch1:fixture-mention-missing",
      clusterId = Phase6Fixture.ClusterTwo,
      clusterPolicyVersion = "s1-fixture-policy",
      window = Phase6Fixture.Window
    )
    val broken = tables.copy(
      provisionalResearchers = tables.provisionalResearchers.union(researcherFrame(orphan))
    )
    val result = AuthorshipValidator.validate(broken, 5)
    assertEquals(result.ok, false)
    assertEquals(
      result.failures.map(failure => failure.check),
      Vector("provisional-node-mention-missing")
    )
    val failure = result.failures.head
    assert(failure.detail.startsWith("1 row(s)"), failure.detail)
    assert(failure.detail.contains("sch1:fixture-mention-missing"), failure.detail)
    assert(failure.detail.contains(orphan.identityId), failure.detail)
    assertEquals(result.counter("researcher-provisional"), Some(2L))
  }

  test("an identity status outside the closed set is reported as a failure, not thrown") {
    // The status is the only column that separates a claimed person from a disputed mention, so an
    // unknown value is reported instead of being coerced to one of the two legal values.
    val unknown = Researcher(
      identityId = "sch1:fixture-unknown-status",
      identityStatus = "verified",
      clusterId = Phase6Fixture.ClusterTwo,
      memberCount = 1,
      memberMentionIds = Seq(Phase6Fixture.MentionFour),
      clusterPolicyVersion = "s1-fixture-policy",
      window = Phase6Fixture.Window,
      displayName = None
    )
    val broken = tables.copy(
      researcherNodes = tables.researcherNodes.union(researcherFrame(unknown))
    )
    val result = AuthorshipValidator.validate(broken, 5)
    assertEquals(result.ok, false)
    assertEquals(
      result.failures.map(failure => failure.check),
      Vector("researcher-identity-status-invalid")
    )
    val failure = result.failures.head
    assert(failure.detail.startsWith("1 row(s)"), failure.detail)
    assert(failure.detail.contains("sch1:fixture-unknown-status"), failure.detail)
    assert(failure.detail.contains("verified"), failure.detail)
    assertEquals(result.counter("researcher"), Some(3L))
  }

  private def researcherFrame(node: Researcher): DataFrame =
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(CanonicalRows.researcher(node))),
      CanonicalSchemas.Researcher
    )

  private def edgeFrame(edge: AuthoredEdge): DataFrame =
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(CanonicalRows.authoredEdge(edge))),
      CanonicalSchemas.AuthoredEdge
    )
}
