package dev.scholarchain.services.runtime

import java.nio.file.Files

import dev.scholarchain.rag.runtime.{CollaborationWorkflow, WorkflowDependencies}
import dev.scholarchain.rag.runtime.answer.DeterministicAnswerModel
import dev.scholarchain.rag.runtime.audit.InMemoryAuditStore
import dev.scholarchain.rag.runtime.community.{
  BridgeFact,
  CommunityFact,
  CommunityMembership,
  InMemoryCommunityStore
}
import dev.scholarchain.rag.runtime.graph.{CoauthorHop, InMemoryBoundedGraph}
import dev.scholarchain.rag.runtime.identity.{
  DirectoryResearcher,
  InMemoryResearcherDirectory,
  SourceIdentifier
}
import dev.scholarchain.rag.runtime.metrics.{
  DatasetCatalogue,
  InMemoryMetricStore,
  MetricName,
  MetricValue,
  ResearcherAttributes,
  StoredMetric
}
import dev.scholarchain.rag.semantic.{LocalDeterministicEmbeddingModel, RetrievalService}
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.fake.{InMemoryVectorStore, LocalBlobStore}
import dev.scholarchain.services.workflow.SynchronizedAuditStore

/** The local composition root used by `ServiceMain` and by the service test suite.
  *
  * It wires the **real** Phase 9 `CollaborationWorkflow` over in-memory stores. The three
  * researchers and their figures are a hand-built local fixture, not a sample of any dataset, and
  * the answer model is Phase 9's deterministic bundle-driven double. Nothing here calls AWS, reads
  * a secret, or claims a measured dataset reading.
  *
  * This is the default runtime, selected when `SCHOLARCHAIN_RUNTIME` is absent or `local`. The
  * production root is [[AwsRuntime]], selected only by an explicit `aws` value; it builds the
  * Neptune, S3 Vectors and model clients and refuses to start while any workflow port has no
  * production adapter. Nothing ever falls back from one to the other. A deployment that needs a
  * factory other than [[AwsRuntime]] must be given one explicitly; this fixture is never a silent
  * substitute.
  */
final class LocalRuntime {

  import LocalRuntime._

  private val auditStore = new SynchronizedAuditStore(new InMemoryAuditStore())

  private val blobs = new LocalBlobStore(Files.createTempDirectory("scholarchain-services-local"))
  private val documents = new SemanticDocumentStore(blobs, "scholarchain-local", RunId)
  private val retrieval = new RetrievalService(new InMemoryVectorStore(), documents)
  private val embeddingModel = LocalDeterministicEmbeddingModel()

  /** A fresh workflow per call, sharing the read-only stores and the synchronised audit sink. */
  val workflowFactory: () => CollaborationWorkflow = () =>
    new CollaborationWorkflow(
      WorkflowDependencies(
        directory = directory,
        metrics = metricStore,
        graph = graph,
        communities = communityStore,
        retrieval = retrieval,
        embeddingModel = embeddingModel,
        answerModel = DeterministicAnswerModel(),
        audit = auditStore,
        querySalt = "phase-10-local"
      )
    )

  /** The bounded graph the graph API reads. */
  val graph: InMemoryBoundedGraph = LocalRuntime.graph()
}

object LocalRuntime {

  val RunId: String = "phase10-local-001"
  val MetricVersion: String = "phase-06-s14-metrics-1"
  val PolicyVersion: String = "phase-06-s14-1"
  val WindowStart: Int = 2015
  val WindowEnd: Int = 2024

  val AdaId: String = "sch1:" + "a" * 64
  val GraceId: String = "sch1:" + "b" * 64
  val AlanId: String = "sch1:" + "c" * 64

  val Ada: DirectoryResearcher = DirectoryResearcher(
    canonicalId = AdaId,
    displayName = "Ada Lovelace",
    aliases = Vector("A. Lovelace"),
    affiliations = Vector("Analytical Engine Institute"),
    coauthorNames = Vector("Grace Hopper", "Alan Turing"),
    sourceIdentifiers = Vector(SourceIdentifier("dblp", "Lovelace:Ada", 0.97)),
    preferredYearStart = Some(WindowStart),
    preferredYearEnd = Some(WindowEnd)
  )

  val Grace: DirectoryResearcher = DirectoryResearcher(
    canonicalId = GraceId,
    displayName = "Grace Hopper",
    aliases = Vector("G. Hopper"),
    affiliations = Vector("Analytical Engine Institute"),
    coauthorNames = Vector("Ada Lovelace", "Alan Turing"),
    sourceIdentifiers = Vector(SourceIdentifier("dblp", "Hopper:Grace", 0.95)),
    preferredYearStart = Some(WindowStart),
    preferredYearEnd = Some(WindowEnd)
  )

  val Alan: DirectoryResearcher = DirectoryResearcher(
    canonicalId = AlanId,
    displayName = "Alan Turing",
    aliases = Vector("A. Turing"),
    affiliations = Vector("Analytical Engine Institute"),
    coauthorNames = Vector("Ada Lovelace", "Grace Hopper"),
    sourceIdentifiers = Vector(SourceIdentifier("dblp", "Turing:Alan", 0.96)),
    preferredYearStart = Some(WindowStart),
    preferredYearEnd = Some(WindowEnd)
  )

  val catalogue: DatasetCatalogue = DatasetCatalogue(
    runId = RunId,
    metricVersion = MetricVersion,
    policyVersion = PolicyVersion,
    windowStartYear = WindowStart,
    windowEndYear = WindowEnd,
    resolvedResearcherCount = 3L,
    provisionalResearcherCount = 0L,
    researcherNodeCount = 3L,
    workCount = 40L,
    coauthorshipEdgeCount = 3L,
    communityCount = 1L,
    componentCount = 1L,
    caveat = "Local service fixture; not a dataset reading."
  )

  val directory: InMemoryResearcherDirectory =
    InMemoryResearcherDirectory(Vector(Ada, Grace, Alan))

  val metricStore: InMemoryMetricStore = {
    val people = Vector(
      (Ada, 24L, 2L, 6L, 3.0, 4L, 9L, 0.62, 3L),
      (Grace, 31L, 2L, 7L, 3.5, 5L, 11L, 0.21, 3L),
      (Alan, 18L, 2L, 6L, 3.0, 3L, 9L, 0.08, 3L)
    )
    val rows = people.flatMap {
      case (
            person,
            publications,
            coauthors,
            occurrences,
            average,
            team,
            degree,
            bridge,
            coreness
          ) =>
        Vector(
          count(person, MetricName.PublicationCount, publications),
          count(person, MetricName.DistinctCoauthors, coauthors),
          count(person, MetricName.TotalCoauthorOccurrences, occurrences),
          decimal(person, MetricName.AverageCoauthorsPerWork, average),
          count(person, MetricName.MaxTeamSize, team),
          count(person, MetricName.WeightedDegree, degree),
          identifier(person, MetricName.ComponentId, "component-main"),
          identifier(person, MetricName.CommunityId, "community-compiler"),
          decimal(person, MetricName.BridgeScore, bridge),
          count(person, MetricName.Coreness, coreness),
          StoredMetric(
            researcherId = person.canonicalId,
            displayName = person.displayName,
            identityScope = DirectoryResearcher.ResolvedOnly,
            name = MetricName.YearWindow,
            value = MetricValue.Years(WindowStart, WindowEnd),
            metricVersion = MetricVersion,
            runId = RunId,
            yearStart = WindowStart,
            yearEnd = WindowEnd
          )
        )
    }
    val attributes = Vector(Ada, Grace, Alan).map { person =>
      person.canonicalId -> ResearcherAttributes(
        topics = Set("compilers"),
        institutions = Set("Analytical Engine Institute"),
        venues = Set("PLDI")
      )
    }.toMap
    val names =
      Vector(Ada, Grace, Alan).map(person => person.canonicalId -> person.displayName).toMap
    InMemoryMetricStore(catalogue, rows, attributes, names)
  }

  val communityStore: InMemoryCommunityStore = {
    val community = CommunityFact(
      communityId = "community-compiler",
      identityScope = DirectoryResearcher.ResolvedOnly,
      memberCount = 3L,
      crossCommunityEdgeCount = 0L,
      internalEdgeCount = 3L,
      yearStart = WindowStart,
      yearEnd = WindowEnd,
      topMemberIds = Vector(GraceId, AdaId, AlanId),
      sharedTopics = Vector("compilers"),
      institutions = Vector("Analytical Engine Institute"),
      metricVersion = MetricVersion,
      runId = RunId
    )
    val bridges = Vector(
      (Ada, 2L, 9L, 0.62, 0.10, 3L),
      (Grace, 2L, 11L, 0.21, 0.08, 3L),
      (Alan, 2L, 9L, 0.08, 0.05, 3L)
    ).map { case (person, degree, weighted, bridge, participation, coreness) =>
      BridgeFact(
        researcherId = person.canonicalId,
        displayName = person.displayName,
        identityScope = DirectoryResearcher.ResolvedOnly,
        communityId = "community-compiler",
        degree = degree,
        weightedDegree = weighted,
        bridgeScore = bridge,
        participationCoefficient = participation,
        neighbourCommunityCount = 1,
        isCommunityBoundaryNode = person == Ada,
        metricVersion = MetricVersion,
        runId = RunId
      )
    }
    val memberships = Vector(Ada, Grace, Alan).map { person =>
      CommunityMembership(
        researcherId = person.canonicalId,
        displayName = person.displayName,
        communityId = "community-compiler",
        identityScope = DirectoryResearcher.ResolvedOnly
      )
    }
    InMemoryCommunityStore(catalogue, Vector(community), bridges, memberships)
  }

  def graph(): InMemoryBoundedGraph = {
    val hops = Vector(
      hop(Ada, Grace, 5, Vector(2016, 2018, 2021), Vector("W-ada-grace-1", "W-ada-grace-2")),
      hop(Grace, Alan, 6, Vector(2019, 2022), Vector("W-grace-alan-1")),
      hop(Ada, Alan, 4, Vector(2015, 2017), Vector("W-ada-alan-1"))
    )
    val names =
      Vector(Ada, Grace, Alan).map(person => person.canonicalId -> person.displayName).toMap
    new InMemoryBoundedGraph(hops, names)
  }

  private def hop(
      from: DirectoryResearcher,
      to: DirectoryResearcher,
      weight: Int,
      years: Vector[Int],
      works: Vector[String]
  ): CoauthorHop =
    CoauthorHop(
      fromId = from.canonicalId,
      fromName = from.displayName,
      toId = to.canonicalId,
      toName = to.displayName,
      weight = weight,
      years = years,
      supportingWorkIds = works
    )

  private def count(person: DirectoryResearcher, name: MetricName, value: Long): StoredMetric =
    StoredMetric(
      researcherId = person.canonicalId,
      displayName = person.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Count(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )

  private def decimal(person: DirectoryResearcher, name: MetricName, value: Double): StoredMetric =
    StoredMetric(
      researcherId = person.canonicalId,
      displayName = person.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Decimal(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )

  private def identifier(
      person: DirectoryResearcher,
      name: MetricName,
      value: String
  ): StoredMetric =
    StoredMetric(
      researcherId = person.canonicalId,
      displayName = person.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Identifier(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )
}
