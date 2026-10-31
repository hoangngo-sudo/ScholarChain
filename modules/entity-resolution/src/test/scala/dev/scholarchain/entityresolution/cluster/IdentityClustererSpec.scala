package dev.scholarchain.entityresolution.cluster

import java.time.Instant

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.RunContext

/** Behavioural specification for [[IdentityClusterer]].
  *
  * The decisions are real engine records whose outcome is then set to the case under test, so the
  * clusterer is exercised against records with the correct ids, features and provenance. The three
  * properties that matter are transitivity, the contradiction guard and determinism.
  */
class IdentityClustererSpec extends munit.FunSuite {

  private val Context: RunContext = RunContext(
    decidedAtUtc = Instant.parse("2026-10-27T00:00:00Z"),
    pipelineRunId = "phase05-local-001",
    snapshotId = "samples-2026-10-24",
    snapshotDate = "2026-10-24",
    transformVersion = "er-transform-1",
    runId = StableIdentifiers.runId("phase05-cluster-fixture") match {
      case Right(value) => value
      case Left(error) => throw new IllegalStateException(error.message)
    }
  )

  private def author(id: String, name: String): AuthorProfile =
    AuthorProfile.of(
      memberId = id,
      displayName = name,
      position = None,
      coauthorContext = Vector.empty[String],
      affiliationIds = Vector.empty[String],
      affiliationText = None,
      year = None,
      venue = None,
      orcid = None,
      openalexAuthorId = None,
      dblpAuthorId = None,
      source = SourceType.Crossref
    )

  private def decision(leftId: String, rightId: String, outcome: MatchOutcome): EngineDecision = {
    val base = DecisionEngine.decideAuthor(
      author(leftId, "Alpha, One"),
      author(rightId, "Beta, Two"),
      0,
      MatchPolicy.V1,
      Context
    ) match {
      case Right(value) => value
      case Left(errors) => fail(errors.map(_.message).mkString("; "))
    }
    base.copy(decision = base.decision.copy(decision = outcome))
  }

  test("a chain of accepted decisions becomes one transitive cluster") {
    val clusters = IdentityClusterer.cluster(
      Vector(
        decision("sch1:a", "sch1:b", MatchOutcome.Accepted),
        decision("sch1:b", "sch1:c", MatchOutcome.Accepted)
      ),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters.length, 1)
    assertEquals(clusters.head.memberIds, Vector("sch1:a", "sch1:b", "sch1:c"))
    assertEquals(clusters.head.conflicted, false)
    assert(clusters.head.identityId.isDefined)
    assert(clusters.head.identityId.getOrElse("").startsWith("sch1:"))
    assertEquals(clusters.head.policyVersion, MatchPolicy.V1.policyVersion)
  }

  test("argument order does not change the cluster or its identity") {
    val forward = IdentityClusterer.cluster(
      Vector(
        decision("sch1:a", "sch1:b", MatchOutcome.Accepted),
        decision("sch1:b", "sch1:c", MatchOutcome.Accepted)
      ),
      MatchPolicy.V1,
      Context
    )
    val reverse = IdentityClusterer.cluster(
      Vector(
        decision("sch1:c", "sch1:b", MatchOutcome.Accepted),
        decision("sch1:b", "sch1:a", MatchOutcome.Accepted)
      ),
      MatchPolicy.V1,
      Context
    )
    assertEquals(forward, reverse)
  }

  test("a rejected pair inside a component marks it conflicted and mints no identity") {
    val clusters = IdentityClusterer.cluster(
      Vector(
        decision("sch1:a", "sch1:b", MatchOutcome.Accepted),
        decision("sch1:b", "sch1:c", MatchOutcome.Accepted),
        decision("sch1:a", "sch1:c", MatchOutcome.Rejected)
      ),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters.length, 1)
    assertEquals(clusters.head.conflicted, true)
    assertEquals(clusters.head.identityId, None)
    assertEquals(clusters.head.conflictingPairs, Vector("sch1:a|sch1:c"))
    assertEquals(clusters.head.memberIds.length, 3)
    assert(clusters.head.clusterId.startsWith("sch1:"))
  }

  test("a conflict decision is treated exactly like a rejection") {
    val clusters = IdentityClusterer.cluster(
      Vector(
        decision("sch1:a", "sch1:b", MatchOutcome.Accepted),
        decision("sch1:a", "sch1:b", MatchOutcome.Conflict)
      ),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters.head.conflicted, true)
    assertEquals(clusters.head.conflictingPairs, Vector("sch1:a|sch1:b"))
  }

  test("unresolved decisions never merge members and singletons are not emitted") {
    val clusters = IdentityClusterer.cluster(
      Vector(decision("sch1:a", "sch1:b", MatchOutcome.Unresolved)),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters, Vector.empty[IdentityCluster])
    assertEquals(
      IdentityClusterer.cluster(Vector.empty[EngineDecision], MatchPolicy.V1, Context),
      Vector.empty[IdentityCluster]
    )
    assertEquals(
      IdentityClusterer.cluster(null, MatchPolicy.V1, Context),
      Vector.empty[IdentityCluster]
    )
  }

  test("disjoint accepted components stay separate and are ordered by their smallest member") {
    val clusters = IdentityClusterer.cluster(
      Vector(
        decision("sch1:m", "sch1:n", MatchOutcome.Accepted),
        decision("sch1:a", "sch1:b", MatchOutcome.Accepted)
      ),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters.length, 2)
    assertEquals(clusters.head.memberIds, Vector("sch1:a", "sch1:b"))
    assertEquals(clusters(1).memberIds, Vector("sch1:m", "sch1:n"))
    assertNotEquals(clusters.head.identityId, clusters(1).identityId)
  }

  test("the cluster record carries the run's provenance and the current schema version") {
    val clusters = IdentityClusterer.cluster(
      Vector(decision("sch1:a", "sch1:b", MatchOutcome.Accepted)),
      MatchPolicy.V1,
      Context
    )
    val cluster = clusters.head
    assertEquals(cluster.provenance.sourceName, SourceType.ScholarChain.code)
    assertEquals(cluster.provenance.snapshotId, Context.snapshotId)
    assertEquals(cluster.provenance.pipelineRunId, Context.pipelineRunId)
    assertEquals(cluster.provenance.retrievedAtUtc, Context.decidedAtUtc)
    assertEquals(cluster.schemaVersion.version, "1.0.0")
    assertEquals(cluster.provenance.sourceRecordId, cluster.clusterId)
  }
}
