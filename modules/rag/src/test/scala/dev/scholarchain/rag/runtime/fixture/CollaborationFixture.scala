package dev.scholarchain.rag.runtime.fixture

import dev.scholarchain.rag.runtime.community.BridgeFact
import dev.scholarchain.rag.runtime.community.CommunityFact
import dev.scholarchain.rag.runtime.community.CommunityMembership
import dev.scholarchain.rag.runtime.community.InMemoryCommunityStore
import dev.scholarchain.rag.runtime.identity.DirectoryResearcher
import dev.scholarchain.rag.runtime.identity.InMemoryResearcherDirectory
import dev.scholarchain.rag.runtime.identity.SourceIdentifier
import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue
import dev.scholarchain.rag.runtime.metrics.InMemoryMetricStore
import dev.scholarchain.rag.runtime.metrics.MetricName
import dev.scholarchain.rag.runtime.metrics.MetricValue
import dev.scholarchain.rag.runtime.metrics.ResearcherAttributes
import dev.scholarchain.rag.runtime.metrics.StoredMetric
import dev.scholarchain.rag.runtime.graph.CoauthorHop
import dev.scholarchain.rag.runtime.graph.InMemoryBoundedGraph

/** A small, fully deterministic collaboration fixture for the Phase 9 runtime.
  *
  * The fixture is deliberately hand-built rather than derived from the Phase 6 Parquet export. A
  * runtime test needs readings it can assert exactly, and a six-researcher “university” whose
  * metrics, communities, bridges and coauthorship edges are all stated by hand gives that. It is
  * **not** a sample of the real dataset and no number here is a dataset claim.
  *
  * ## Shape
  *
  * Two research communities of three researchers each, connected by one bridge:
  *
  * {{{
  *   Community "compiler-architecture"          Community "ml-systems"
  *   Ada Lovelace ── Grace Hopper              Barbara Liskov ── Leslie Lamport
  *        \            /                            \             /
  *         Alan Turing                                Frances Allen
  *              |                                            |
  *              +───────── cross-community edge ─────────────+
  *              Ada Lovelace ── crossCommunityWeight 6 ── Barbara Liskov
  * }}}
  *
  * Ada has high weighted degree inside her community and the highest bridge score, so the fixture
  * can distinguish collaboration popularity from structural bridge importance. Grace has the
  * highest distinct coauthor count, so breadth and bridge importance disagree in a second,
  * independent way.
  *
  * ## Identity ambiguity
  *
  * `J. Smith` appears twice (two different `sch1:` ids) with different affiliations, so a test can
  * exercise ambiguity and affiliation-based disambiguation without touching the six main names.
  */
object CollaborationFixture {

  /** The stable run id every metric, community and bridge record quotes. */
  val RunId: String = "phase09-local-001"

  /** The metric version every record quotes. */
  val MetricVersion: String = "phase-06-s14-metrics-1"

  /** The policy version every record quotes. */
  val PolicyVersion: String = "phase-06-s14-1"

  /** The window the fixture's metrics describe. */
  val WindowStart: Int = 2015

  /** The window the fixture's metrics describe. */
  val WindowEnd: Int = 2024

  /** A fixture researcher plus the facts the runtime needs about them. */
  final case class Person(
      core: DirectoryResearcher,
      communityId: String,
      publications: Long,
      distinctCoauthors: Long,
      totalCoauthorOccurrences: Long,
      averageCoauthorsPerWork: Double,
      maxTeamSize: Long,
      weightedDegree: Long,
      componentId: String,
      bridgeScore: Double,
      participationCoefficient: Double,
      coreness: Long,
      degree: Long,
      neighbourCommunityCount: Int,
      isBoundary: Boolean,
      topics: Set[String],
      institutions: Set[String],
      venues: Set[String]
  )

  /** Stable ids, written out in full so a test can quote one and a reader can check the hash shape.
    */
  val AdaId: String = "sch1:" + "a" * 64
  val GraceId: String = "sch1:" + "b" * 64
  val AlanId: String = "sch1:" + "c" * 64
  val BarbaraId: String = "sch1:" + "d" * 64
  val LeslieId: String = "sch1:" + "e" * 64
  val FrancesId: String = "sch1:" + "f" * 64
  val SmithOneId: String = "sch1:" + "1" * 64
  val SmithTwoId: String = "sch1:" + "2" * 64

  /** Ada Lovelace: high popularity, highest bridge score, spans both communities. */
  val Ada: Person = Person(
    core = DirectoryResearcher(
      canonicalId = AdaId,
      displayName = "Ada Lovelace",
      aliases = Vector("A. Lovelace", "Ada King"),
      affiliations = Vector("Analytical Engine Institute"),
      coauthorNames = Vector("Grace Hopper", "Alan Turing", "Barbara Liskov"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Lovelace:Ada", 0.97)),
      preferredYearStart = Some(2015),
      preferredYearEnd = Some(2024)
    ),
    communityId = "community-compiler",
    publications = 24L,
    distinctCoauthors = 3L,
    totalCoauthorOccurrences = 9L,
    averageCoauthorsPerWork = 2.5,
    maxTeamSize = 4L,
    weightedDegree = 15L,
    componentId = "component-main",
    bridgeScore = 0.62,
    participationCoefficient = 0.58,
    coreness = 3L,
    degree = 3L,
    neighbourCommunityCount = 2,
    isBoundary = true,
    topics = Set("compilers", "program-analysis"),
    institutions = Set("Analytical Engine Institute"),
    venues = Set("PLDI")
  )

  /** Grace Hopper: widest distinct-coauthor reach, modest bridge score. */
  val Grace: Person = Person(
    core = DirectoryResearcher(
      canonicalId = GraceId,
      displayName = "Grace Hopper",
      aliases = Vector("G. Hopper"),
      affiliations = Vector("Analytical Engine Institute"),
      coauthorNames = Vector("Ada Lovelace", "Alan Turing"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Hopper:Grace", 0.95)),
      preferredYearStart = Some(2016),
      preferredYearEnd = Some(2024)
    ),
    communityId = "community-compiler",
    publications = 31L,
    distinctCoauthors = 4L,
    totalCoauthorOccurrences = 12L,
    averageCoauthorsPerWork = 3.0,
    maxTeamSize = 5L,
    weightedDegree = 19L,
    componentId = "component-main",
    bridgeScore = 0.21,
    participationCoefficient = 0.19,
    coreness = 3L,
    degree = 4L,
    neighbourCommunityCount = 1,
    isBoundary = false,
    topics = Set("compilers", "programming-languages"),
    institutions = Set("Analytical Engine Institute"),
    venues = Set("PLDI", "POPL")
  )

  /** Alan Turing: mid popularity, lowest bridge score in the compiler community. */
  val Alan: Person = Person(
    core = DirectoryResearcher(
      canonicalId = AlanId,
      displayName = "Alan Turing",
      aliases = Vector("A. Turing"),
      affiliations = Vector("Analytical Engine Institute"),
      coauthorNames = Vector("Ada Lovelace", "Grace Hopper"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Turing:Alan", 0.96)),
      preferredYearStart = Some(2015),
      preferredYearEnd = Some(2023)
    ),
    communityId = "community-compiler",
    publications = 18L,
    distinctCoauthors = 2L,
    totalCoauthorOccurrences = 6L,
    averageCoauthorsPerWork = 2.0,
    maxTeamSize = 3L,
    weightedDegree = 8L,
    componentId = "component-main",
    bridgeScore = 0.08,
    participationCoefficient = 0.07,
    coreness = 3L,
    degree = 2L,
    neighbourCommunityCount = 1,
    isBoundary = false,
    topics = Set("computability"),
    institutions = Set("Analytical Engine Institute"),
    venues = Set("POPL")
  )

  /** Barbara Liskov: high popularity in the ML-systems community, the bridge's far end. */
  val Barbara: Person = Person(
    core = DirectoryResearcher(
      canonicalId = BarbaraId,
      displayName = "Barbara Liskov",
      aliases = Vector("B. Liskov"),
      affiliations = Vector("Systems Laboratory"),
      coauthorNames = Vector("Leslie Lamport", "Frances Allen", "Ada Lovelace"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Liskov:Barbara", 0.94)),
      preferredYearStart = Some(2016),
      preferredYearEnd = Some(2024)
    ),
    communityId = "community-ml-systems",
    publications = 27L,
    distinctCoauthors = 3L,
    totalCoauthorOccurrences = 10L,
    averageCoauthorsPerWork = 2.8,
    maxTeamSize = 4L,
    weightedDegree = 16L,
    componentId = "component-main",
    bridgeScore = 0.55,
    participationCoefficient = 0.51,
    coreness = 3L,
    degree = 3L,
    neighbourCommunityCount = 2,
    isBoundary = true,
    topics = Set("distributed-systems", "type-systems"),
    institutions = Set("Systems Laboratory"),
    venues = Set("POPL", "SOSP")
  )

  /** Leslie Lamport: mid popularity, low bridge score. */
  val Leslie: Person = Person(
    core = DirectoryResearcher(
      canonicalId = LeslieId,
      displayName = "Leslie Lamport",
      aliases = Vector("L. Lamport"),
      affiliations = Vector("Systems Laboratory"),
      coauthorNames = Vector("Barbara Liskov", "Frances Allen"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Lamport:Leslie", 0.93)),
      preferredYearStart = Some(2015),
      preferredYearEnd = Some(2024)
    ),
    communityId = "community-ml-systems",
    publications = 22L,
    distinctCoauthors = 2L,
    totalCoauthorOccurrences = 7L,
    averageCoauthorsPerWork = 2.2,
    maxTeamSize = 3L,
    weightedDegree = 9L,
    componentId = "component-main",
    bridgeScore = 0.11,
    participationCoefficient = 0.10,
    coreness = 3L,
    degree = 2L,
    neighbourCommunityCount = 1,
    isBoundary = false,
    topics = Set("distributed-systems"),
    institutions = Set("Systems Laboratory"),
    venues = Set("SOSP")
  )

  /** Frances Allen: low popularity, modest bridge score. */
  val Frances: Person = Person(
    core = DirectoryResearcher(
      canonicalId = FrancesId,
      displayName = "Frances Allen",
      aliases = Vector("F. Allen"),
      affiliations = Vector("Systems Laboratory"),
      coauthorNames = Vector("Barbara Liskov", "Leslie Lamport"),
      sourceIdentifiers = Vector(SourceIdentifier("dblp", "Allen:Frances", 0.92)),
      preferredYearStart = Some(2017),
      preferredYearEnd = Some(2024)
    ),
    communityId = "community-ml-systems",
    publications = 15L,
    distinctCoauthors = 2L,
    totalCoauthorOccurrences = 5L,
    averageCoauthorsPerWork = 2.0,
    maxTeamSize = 3L,
    weightedDegree = 6L,
    componentId = "component-main",
    bridgeScore = 0.09,
    participationCoefficient = 0.08,
    coreness = 3L,
    degree = 2L,
    neighbourCommunityCount = 1,
    isBoundary = false,
    topics = Set("optimising-compilers"),
    institutions = Set("Systems Laboratory"),
    venues = Set("PLDI")
  )

  /** `J. Smith`, first identity: an institution one Smith. */
  val SmithOne: DirectoryResearcher = DirectoryResearcher(
    canonicalId = SmithOneId,
    displayName = "J. Smith",
    affiliations = Vector("Analytical Engine Institute"),
    sourceIdentifiers = Vector(SourceIdentifier("dblp", "Smith:J:1", 0.61))
  )

  /** `J. Smith`, second identity: a different person at a different institution. */
  val SmithTwo: DirectoryResearcher = DirectoryResearcher(
    canonicalId = SmithTwoId,
    displayName = "J. Smith",
    affiliations = Vector("Systems Laboratory"),
    sourceIdentifiers = Vector(SourceIdentifier("dblp", "Smith:J:2", 0.60))
  )

  /** Every fixture person, in a fixed order. */
  val People: Vector[Person] =
    Vector(Ada, Grace, Alan, Barbara, Leslie, Frances)

  /** The dataset catalogue, stated rather than derived. */
  val Catalogue: DatasetCatalogue = DatasetCatalogue(
    runId = RunId,
    metricVersion = MetricVersion,
    policyVersion = PolicyVersion,
    windowStartYear = WindowStart,
    windowEndYear = WindowEnd,
    resolvedResearcherCount = 6L,
    provisionalResearcherCount = 0L,
    researcherNodeCount = 6L,
    workCount = 137L,
    coauthorshipEdgeCount = 7L,
    communityCount = 2L,
    componentCount = 1L,
    caveat = "Resolved-only population; provisional nodes are not included in any count."
  )

  /** The researcher directory. */
  def directory: InMemoryResearcherDirectory =
    InMemoryResearcherDirectory(People.map(_.core) ++ Vector(SmithOne, SmithTwo))

  /** The metric store, with one stored row per metric per person. */
  def metricStore: InMemoryMetricStore = {
    val rows = People.flatMap { person =>
      Vector(
        count(person, MetricName.PublicationCount, person.publications),
        count(person, MetricName.DistinctCoauthors, person.distinctCoauthors),
        count(person, MetricName.TotalCoauthorOccurrences, person.totalCoauthorOccurrences),
        decimal(person, MetricName.AverageCoauthorsPerWork, person.averageCoauthorsPerWork),
        count(person, MetricName.MaxTeamSize, person.maxTeamSize),
        count(person, MetricName.WeightedDegree, person.weightedDegree),
        identifier(person, MetricName.ComponentId, person.componentId),
        identifier(person, MetricName.CommunityId, person.communityId),
        decimal(person, MetricName.BridgeScore, person.bridgeScore),
        count(person, MetricName.Coreness, person.coreness),
        StoredMetric(
          researcherId = person.core.canonicalId,
          displayName = person.core.displayName,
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
    val attributes = People.map { person =>
      person.core.canonicalId -> ResearcherAttributes(
        topics = person.topics,
        institutions = person.institutions,
        venues = person.venues
      )
    }.toMap
    val names = People.map(person => person.core.canonicalId -> person.core.displayName).toMap
    InMemoryMetricStore(Catalogue, rows, attributes, names)
  }

  /** The community and bridge store. */
  def communityStore: InMemoryCommunityStore = {
    val communities = Vector(
      CommunityFact(
        communityId = "community-compiler",
        identityScope = DirectoryResearcher.ResolvedOnly,
        memberCount = 3L,
        crossCommunityEdgeCount = 1L,
        internalEdgeCount = 3L,
        yearStart = WindowStart,
        yearEnd = WindowEnd,
        topMemberIds = Vector(GraceId, AdaId, AlanId),
        sharedTopics = Vector("compilers"),
        institutions = Vector("Analytical Engine Institute"),
        metricVersion = MetricVersion,
        runId = RunId
      ),
      CommunityFact(
        communityId = "community-ml-systems",
        identityScope = DirectoryResearcher.ResolvedOnly,
        memberCount = 3L,
        crossCommunityEdgeCount = 1L,
        internalEdgeCount = 3L,
        yearStart = WindowStart,
        yearEnd = WindowEnd,
        topMemberIds = Vector(BarbaraId, LeslieId, FrancesId),
        sharedTopics = Vector("distributed-systems"),
        institutions = Vector("Systems Laboratory"),
        metricVersion = MetricVersion,
        runId = RunId
      )
    )
    val bridges = People.map { person =>
      BridgeFact(
        researcherId = person.core.canonicalId,
        displayName = person.core.displayName,
        identityScope = DirectoryResearcher.ResolvedOnly,
        communityId = person.communityId,
        degree = person.degree,
        weightedDegree = person.weightedDegree,
        bridgeScore = person.bridgeScore,
        participationCoefficient = person.participationCoefficient,
        neighbourCommunityCount = person.neighbourCommunityCount,
        isCommunityBoundaryNode = person.isBoundary,
        metricVersion = MetricVersion,
        runId = RunId
      )
    }
    val memberships = People.map { person =>
      CommunityMembership(
        researcherId = person.core.canonicalId,
        displayName = person.core.displayName,
        communityId = person.communityId,
        identityScope = DirectoryResearcher.ResolvedOnly
      )
    }
    InMemoryCommunityStore(Catalogue, communities, bridges, memberships)
  }

  /** The coauthorship graph. */
  def graph: InMemoryBoundedGraph = {
    val hops = Vector(
      hop(Ada, Grace, 5, Vector(2016, 2018, 2021), Vector("W-ada-grace-1", "W-ada-grace-2")),
      hop(Ada, Alan, 4, Vector(2015, 2017), Vector("W-ada-alan-1")),
      hop(Grace, Alan, 6, Vector(2019, 2022, 2024), Vector("W-grace-alan-1")),
      hop(Barbara, Leslie, 5, Vector(2016, 2020), Vector("W-barbara-leslie-1")),
      hop(Barbara, Frances, 4, Vector(2017, 2018), Vector("W-barbara-frances-1")),
      hop(Leslie, Frances, 5, Vector(2021, 2023), Vector("W-leslie-frances-1")),
      hop(Ada, Barbara, 6, Vector(2022, 2024), Vector("W-ada-barbara-cross-1"))
    )
    val names = People.map(person => person.core.canonicalId -> person.core.displayName).toMap
    InMemoryBoundedGraph(hops, names)
  }

  // ---------------------------------------------------------------- builders

  private def hop(
      from: Person,
      to: Person,
      weight: Int,
      years: Vector[Int],
      works: Vector[String]
  ): CoauthorHop =
    CoauthorHop(
      fromId = from.core.canonicalId,
      fromName = from.core.displayName,
      toId = to.core.canonicalId,
      toName = to.core.displayName,
      weight = weight,
      years = years,
      supportingWorkIds = works
    )

  private def count(person: Person, name: MetricName, value: Long): StoredMetric =
    StoredMetric(
      researcherId = person.core.canonicalId,
      displayName = person.core.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Count(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )

  private def decimal(person: Person, name: MetricName, value: Double): StoredMetric =
    StoredMetric(
      researcherId = person.core.canonicalId,
      displayName = person.core.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Decimal(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )

  private def identifier(person: Person, name: MetricName, value: String): StoredMetric =
    StoredMetric(
      researcherId = person.core.canonicalId,
      displayName = person.core.displayName,
      identityScope = DirectoryResearcher.ResolvedOnly,
      name = name,
      value = MetricValue.Identifier(value),
      metricVersion = MetricVersion,
      runId = RunId,
      yearStart = WindowStart,
      yearEnd = WindowEnd
    )
}
