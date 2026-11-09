package dev.scholarchain.services.api

import upickle.default.{ReadWriter, macroRW}

/** The complete JSON wire contract of the Phase 10 service.
  *
  * Every type here is a transport shape. It never becomes an internal domain object by being
  * pattern-matched into one: the service converts explicitly, so a schema change is visible in one
  * file rather than spread across routes.
  */

/** A caller's query.
  *
  * `mode` is `sync` (default) or `async`. Unknown fields are rejected by the decoder rather than
  * ignored, so a caller that sends an unsupported constraint is told, not silently ignored.
  */
final case class QueryRequest(question: String, mode: Option[String] = None)

object QueryRequest {

  /** The only JSON fields a query request may carry. */
  val AllowedFields: Set[String] = Set("question", "mode")

  /** Fields outside [[AllowedFields]], in sorted order.
    *
    * The codec deliberately ignores unknown keys, so strictness lives here where the router and the
    * contract test can share exactly one allow-list.
    */
  def unsupportedFields(value: ujson.Value): Vector[String] =
    value.obj.keys.filterNot(AllowedFields.contains).toVector.sorted
}

final case class CandidateView(
    canonicalId: String,
    displayName: String,
    confidence: Double
)

final case class ResolutionView(
    name: String,
    status: String,
    canonicalId: Option[String],
    displayName: Option[String],
    confidence: Option[Double],
    candidates: Vector[CandidateView],
    reason: Option[String]
)

final case class ClaimView(
    claimId: String,
    claimType: String,
    text: String,
    value: Option[String],
    subjectId: Option[String],
    evidenceIds: Vector[String],
    measure: Option[String],
    verdict: String
)

/** What the user reads, plus the guarantees that make it checkable. */
final case class AnswerView(
    text: String,
    abstained: Boolean,
    claims: Vector[ClaimView],
    removedClaimIds: Vector[String],
    uncertainties: Vector[String],
    allVerified: Boolean
)

final case class PlanView(
    operation: Option[String],
    researcherNames: Vector[String],
    yearWindow: Option[String],
    comparisonWindow: Option[String],
    topic: Option[String],
    venue: Option[String],
    institution: Option[String],
    rankingMetric: Option[String],
    topK: Int,
    rejected: Vector[String]
)

/** A successful synchronous query. */
final case class QueryResponse(
    queryId: String,
    status: String,
    answer: AnswerView,
    plan: PlanView,
    resolutions: Vector[ResolutionView],
    stages: Vector[String],
    evidenceIds: Vector[String],
    verificationStatus: String,
    auditPersisted: Boolean,
    requestId: String,
    traceId: String
)

/** An accepted asynchronous query. */
final case class QueryAcceptedResponse(
    queryId: String,
    jobId: String,
    status: String,
    submittedAtEpochMillis: Long,
    statusUrl: String,
    resultUrl: String,
    requestId: String,
    traceId: String
)

final case class JobErrorView(code: String, message: String)

final case class JobView(
    jobId: String,
    queryId: String,
    status: String,
    submittedAtEpochMillis: Long,
    startedAtEpochMillis: Option[Long],
    completedAtEpochMillis: Option[Long],
    stage: Option[String],
    error: Option[JobErrorView],
    resultUrl: Option[String],
    requestId: String,
    traceId: String
)

final case class DeclaredValueView(measure: String, value: String)

final case class EvidenceView(
    evidenceId: String,
    bundleEvidenceId: String,
    queryId: String,
    kind: String,
    deterministic: Boolean,
    subjectId: String,
    label: String,
    value: String,
    provenance: String,
    supportingWorkIds: Vector[String],
    declaredValues: Vector[DeclaredValueView],
    sourceUri: Option[String]
)

/** A graph node.
  *
  * `degree` is the number of distinct coauthor edges the service observed for this node within the
  * bounded response, not a claim about the whole graph.
  */
final case class GraphNodeView(
    nodeId: String,
    displayName: Option[String],
    degree: Int
)

final case class GraphEdgeView(
    fromId: String,
    fromName: String,
    toId: String,
    toName: String,
    weight: Int,
    years: Vector[Int],
    supportingWorkIds: Vector[String]
)

final case class GraphNeighborhoodView(
    nodeId: String,
    depth: Int,
    edgeTypes: Vector[String],
    nodes: Vector[GraphNodeView],
    edges: Vector[GraphEdgeView],
    truncated: Boolean,
    timedOut: Boolean,
    nextCursor: Option[String],
    requestId: String,
    traceId: String
)

final case class VerificationView(
    claimId: String,
    outcome: String,
    reasons: Vector[String],
    citedEvidenceIds: Vector[String]
)

final case class ScoreComponentView(name: String, value: Long)

/** The audit projection. It carries no reasoning trace and no removed claim text. */
final case class ExplainView(
    queryId: String,
    auditQueryId: String,
    plan: PlanView,
    planRendered: String,
    stages: Vector[String],
    promptVersions: Map[String, String],
    modelVersions: Map[String, String],
    evidenceIds: Vector[String],
    scoreComponents: Vector[ScoreComponentView],
    counters: Map[String, Long],
    verification: Vector[VerificationView],
    verificationStatus: String,
    removedClaimIds: Vector[String],
    weakenedClaimIds: Vector[String],
    abstained: Boolean,
    auditPersisted: Boolean,
    latencyMillis: Long,
    requestId: String,
    traceId: String
)

final case class CheckView(name: String, status: String)

final case class HealthView(
    status: String,
    checks: Vector[CheckView],
    requestId: String,
    traceId: String
)

final case class ErrorBody(
    code: String,
    message: String,
    requestId: String,
    traceId: String,
    details: Vector[String] = Vector.empty
)

final case class ErrorEnvelope(error: ErrorBody)

/** Every codec in one place, so a wire change is a single reviewable diff. */
object ApiJson {

  implicit val queryRequestRW: ReadWriter[QueryRequest] = macroRW
  implicit val candidateViewRW: ReadWriter[CandidateView] = macroRW
  implicit val resolutionViewRW: ReadWriter[ResolutionView] = macroRW
  implicit val claimViewRW: ReadWriter[ClaimView] = macroRW
  implicit val answerViewRW: ReadWriter[AnswerView] = macroRW
  implicit val planViewRW: ReadWriter[PlanView] = macroRW
  implicit val queryResponseRW: ReadWriter[QueryResponse] = macroRW
  implicit val queryAcceptedResponseRW: ReadWriter[QueryAcceptedResponse] = macroRW
  implicit val jobErrorViewRW: ReadWriter[JobErrorView] = macroRW
  implicit val jobViewRW: ReadWriter[JobView] = macroRW
  implicit val declaredValueViewRW: ReadWriter[DeclaredValueView] = macroRW
  implicit val evidenceViewRW: ReadWriter[EvidenceView] = macroRW
  implicit val graphNodeViewRW: ReadWriter[GraphNodeView] = macroRW
  implicit val graphEdgeViewRW: ReadWriter[GraphEdgeView] = macroRW
  implicit val graphNeighborhoodViewRW: ReadWriter[GraphNeighborhoodView] = macroRW
  implicit val verificationViewRW: ReadWriter[VerificationView] = macroRW
  implicit val scoreComponentViewRW: ReadWriter[ScoreComponentView] = macroRW
  implicit val explainViewRW: ReadWriter[ExplainView] = macroRW
  implicit val checkViewRW: ReadWriter[CheckView] = macroRW
  implicit val healthViewRW: ReadWriter[HealthView] = macroRW
  implicit val errorBodyRW: ReadWriter[ErrorBody] = macroRW
  implicit val errorEnvelopeRW: ReadWriter[ErrorEnvelope] = macroRW
}
