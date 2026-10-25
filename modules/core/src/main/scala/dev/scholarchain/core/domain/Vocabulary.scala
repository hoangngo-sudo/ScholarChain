package dev.scholarchain.core.domain

import upickle.default.ReadWriter
import upickle.default.readwriter

import dev.scholarchain.core.validation.ValidationError

/** Common surface of every closed vocabulary value.
  *
  * The vocabularies are modelled as `sealed abstract class` + `case object` rather than a Scala 3
  * `enum`, because `core` is cross-built for Scala 3.3.x and Scala 2.12.x (see `CLAUDE.md`). Each
  * value carries a stable string `code`; that code, not the Scala object name, is the wire
  * contract.
  */
trait CodedVocabularyValue {

  /** Stable wire code. Never rename a code without a contract-change record. */
  def code: String
}

private[domain] object Vocabulary {

  def fromCode[A <: CodedVocabularyValue](
      vocabulary: String,
      code: String,
      values: Vector[A]
  ): Either[ValidationError, A] = {
    if (code == null) {
      Left(ValidationError.UnknownVocabularyCode(vocabulary, "null"))
    } else {
      values.find(_.code == code) match {
        case Some(value) => Right(value)
        case None => Left(ValidationError.UnknownVocabularyCode(vocabulary, code))
      }
    }
  }

  def writer[A <: CodedVocabularyValue](
      vocabulary: String,
      values: Vector[A]
  ): ReadWriter[A] =
    readwriter[String].bimap[A](
      _.code,
      code => {
        fromCode(vocabulary, code, values) match {
          case Right(value) => value
          case Left(error) => throw new IllegalArgumentException(error.message)
        }
      }
    )
}

/** Where an observed record came from. */
sealed abstract class SourceType(val code: String) extends CodedVocabularyValue

object SourceType {

  case object Dblp extends SourceType("DBLP")

  case object OpenAlex extends SourceType("OPENALEX")

  case object Orcid extends SourceType("ORCID")

  case object Crossref extends SourceType("CROSSREF")

  case object OpenCitations extends SourceType("OPENCITATIONS")

  case object ScholarChain extends SourceType("SCHOLARCHAIN")

  val values: Vector[SourceType] =
    Vector(Dblp, OpenAlex, Orcid, Crossref, OpenCitations, ScholarChain)

  def fromCode(code: String): Either[ValidationError, SourceType] =
    Vocabulary.fromCode("SourceType", code, values)

  implicit val rw: ReadWriter[SourceType] = Vocabulary.writer("SourceType", values)
}

/** Required entity-linkage outcomes. */
sealed abstract class MatchOutcome(val code: String) extends CodedVocabularyValue

object MatchOutcome {

  case object Accepted extends MatchOutcome("ACCEPTED")

  case object Rejected extends MatchOutcome("REJECTED")

  case object Unresolved extends MatchOutcome("UNRESOLVED")

  case object Conflict extends MatchOutcome("CONFLICT")

  val values: Vector[MatchOutcome] = Vector(Accepted, Rejected, Unresolved, Conflict)

  def fromCode(code: String): Either[ValidationError, MatchOutcome] =
    Vocabulary.fromCode("MatchOutcome", code, values)

  implicit val rw: ReadWriter[MatchOutcome] = Vocabulary.writer("MatchOutcome", values)
}

/** The kind of evidence a retrieval step is allowed to return. */
sealed abstract class EvidenceType(val code: String) extends CodedVocabularyValue

object EvidenceType {

  /** A bibliographic field of a work record. */
  case object Bibliographic extends EvidenceType("BIBLIOGRAPHIC")

  /** A path through the research graph. */
  case object GraphPath extends EvidenceType("GRAPH_PATH")

  /** A text chunk embedded for retrieval. */
  case object TextChunk extends EvidenceType("TEXT_CHUNK")

  /** A computed collaboration metric. */
  case object Metric extends EvidenceType("METRIC")

  /** An entity-resolution decision. */
  case object MatchDecision extends EvidenceType("MATCH_DECISION")

  val values: Vector[EvidenceType] =
    Vector(Bibliographic, GraphPath, TextChunk, Metric, MatchDecision)

  def fromCode(code: String): Either[ValidationError, EvidenceType] =
    Vocabulary.fromCode("EvidenceType", code, values)

  implicit val rw: ReadWriter[EvidenceType] = Vocabulary.writer("EvidenceType", values)
}

/** Collaboration measures exposed for the research questions. */
sealed abstract class CollaborationMetric(val code: String) extends CodedVocabularyValue

object CollaborationMetric {

  case object JointPublicationCount extends CollaborationMetric("JOINT_PUBLICATION_COUNT")

  case object DistinctCoauthorCount extends CollaborationMetric("DISTINCT_COAUTHOR_COUNT")

  case object TotalCoauthorOccurrences extends CollaborationMetric("TOTAL_COAUTHOR_OCCURRENCES")

  case object AverageCoauthorsPerPaper extends CollaborationMetric("AVERAGE_COAUTHORS_PER_PAPER")

  case object MaximumCoauthorsOnOnePaper
      extends CollaborationMetric(
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER"
      )

  case object WeightedDegree extends CollaborationMetric("WEIGHTED_DEGREE")

  case object BridgeScore extends CollaborationMetric("BRIDGE_SCORE")

  case object Coreness extends CollaborationMetric("CORENESS")

  val values: Vector[CollaborationMetric] = Vector(
    JointPublicationCount,
    DistinctCoauthorCount,
    TotalCoauthorOccurrences,
    AverageCoauthorsPerPaper,
    MaximumCoauthorsOnOnePaper,
    WeightedDegree,
    BridgeScore,
    Coreness
  )

  def fromCode(code: String): Either[ValidationError, CollaborationMetric] =
    Vocabulary.fromCode("CollaborationMetric", code, values)

  implicit val rw: ReadWriter[CollaborationMetric] =
    Vocabulary.writer("CollaborationMetric", values)
}

/** Operations a query plan may contain. */
sealed abstract class QueryOperation(val code: String) extends CodedVocabularyValue

object QueryOperation {

  case object FindResearchers extends QueryOperation("FIND_RESEARCHERS")

  case object CoauthorCount extends QueryOperation("COAUTHOR_COUNT")

  case object DirectCollaboration extends QueryOperation("DIRECT_COLLABORATION")

  case object ShortestPath extends QueryOperation("SHORTEST_PATH")

  case object Components extends QueryOperation("COMPONENTS")

  case object Communities extends QueryOperation("COMMUNITIES")

  case object BridgeResearchers extends QueryOperation("BRIDGE_RESEARCHERS")

  case object TemporalChange extends QueryOperation("TEMPORAL_CHANGE")

  case object TopicSearch extends QueryOperation("TOPIC_SEARCH")

  case object InstitutionSearch extends QueryOperation("INSTITUTION_SEARCH")

  case object EvidenceLookup extends QueryOperation("EVIDENCE_LOOKUP")

  val values: Vector[QueryOperation] = Vector(
    FindResearchers,
    CoauthorCount,
    DirectCollaboration,
    ShortestPath,
    Components,
    Communities,
    BridgeResearchers,
    TemporalChange,
    TopicSearch,
    InstitutionSearch,
    EvidenceLookup
  )

  def fromCode(code: String): Either[ValidationError, QueryOperation] =
    Vocabulary.fromCode("QueryOperation", code, values)

  implicit val rw: ReadWriter[QueryOperation] = Vocabulary.writer("QueryOperation", values)
}

/** Verification state of an answer claim. */
sealed abstract class VerificationStatus(val code: String) extends CodedVocabularyValue

object VerificationStatus {

  case object Verified extends VerificationStatus("VERIFIED")

  case object PartiallyVerified extends VerificationStatus("PARTIALLY_VERIFIED")

  case object Unverified extends VerificationStatus("UNVERIFIED")

  case object Contradicted extends VerificationStatus("CONTRADICTED")

  val values: Vector[VerificationStatus] =
    Vector(Verified, PartiallyVerified, Unverified, Contradicted)

  def fromCode(code: String): Either[ValidationError, VerificationStatus] =
    Vocabulary.fromCode("VerificationStatus", code, values)

  implicit val rw: ReadWriter[VerificationStatus] =
    Vocabulary.writer("VerificationStatus", values)
}

/** Required research-graph node classes. */
sealed abstract class GraphNodeType(val code: String) extends CodedVocabularyValue

object GraphNodeType {

  case object Researcher extends GraphNodeType("RESEARCHER")

  case object AuthorMention extends GraphNodeType("AUTHOR_MENTION")

  case object Work extends GraphNodeType("WORK")

  case object Venue extends GraphNodeType("VENUE")

  case object Institution extends GraphNodeType("INSTITUTION")

  case object Topic extends GraphNodeType("TOPIC")

  case object TextChunk extends GraphNodeType("TEXT_CHUNK")

  case object DatasetSnapshot extends GraphNodeType("DATASET_SNAPSHOT")

  val values: Vector[GraphNodeType] = Vector(
    Researcher,
    AuthorMention,
    Work,
    Venue,
    Institution,
    Topic,
    TextChunk,
    DatasetSnapshot
  )

  def fromCode(code: String): Either[ValidationError, GraphNodeType] =
    Vocabulary.fromCode("GraphNodeType", code, values)

  implicit val rw: ReadWriter[GraphNodeType] = Vocabulary.writer("GraphNodeType", values)
}

/** Required research-graph edge classes.
  *
  * `undirected` is the logical property, independent of the physical representation chosen by a
  * storage adapter. `COAUTHORED_WITH` is logically undirected, so its endpoints are stored in
  * canonical (lexicographically ordered) order.
  */
sealed abstract class GraphEdgeType(val code: String, val undirected: Boolean)
    extends CodedVocabularyValue

object GraphEdgeType {

  case object Authored extends GraphEdgeType("AUTHORED", undirected = false)

  case object ResolvesTo extends GraphEdgeType("RESOLVES_TO", undirected = false)

  case object CoauthoredWith extends GraphEdgeType("COAUTHORED_WITH", undirected = true)

  case object PublishedIn extends GraphEdgeType("PUBLISHED_IN", undirected = false)

  case object AffiliatedWith extends GraphEdgeType("AFFILIATED_WITH", undirected = false)

  case object HasTopic extends GraphEdgeType("HAS_TOPIC", undirected = false)

  case object DerivedFrom extends GraphEdgeType("DERIVED_FROM", undirected = false)

  case object SupportedBy extends GraphEdgeType("SUPPORTED_BY", undirected = false)

  val values: Vector[GraphEdgeType] = Vector(
    Authored,
    ResolvesTo,
    CoauthoredWith,
    PublishedIn,
    AffiliatedWith,
    HasTopic,
    DerivedFrom,
    SupportedBy
  )

  def fromCode(code: String): Either[ValidationError, GraphEdgeType] =
    Vocabulary.fromCode("GraphEdgeType", code, values)

  implicit val rw: ReadWriter[GraphEdgeType] = Vocabulary.writer("GraphEdgeType", values)
}
