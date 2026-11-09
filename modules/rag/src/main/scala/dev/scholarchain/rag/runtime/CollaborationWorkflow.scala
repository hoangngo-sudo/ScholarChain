package dev.scholarchain.rag.runtime

import dev.scholarchain.rag.semantic.EmbeddingModel
import dev.scholarchain.rag.runtime.answer.AnswerModel
import dev.scholarchain.rag.runtime.answer.AnswerSynthesisAgent
import dev.scholarchain.rag.runtime.answer.SynthesisResult
import dev.scholarchain.rag.runtime.audit.AuditRecord
import dev.scholarchain.rag.runtime.audit.AuditStore
import dev.scholarchain.rag.runtime.community.CommunityAnalystAgent
import dev.scholarchain.rag.runtime.community.CommunityEvidence
import dev.scholarchain.rag.runtime.community.CommunityStore
import dev.scholarchain.rag.runtime.evidence.EvidenceBuilderAgent
import dev.scholarchain.rag.runtime.evidence.EvidenceBundle
import dev.scholarchain.rag.runtime.evidence.EvidenceSources
import dev.scholarchain.rag.runtime.graph.BoundedGraphPort
import dev.scholarchain.rag.runtime.graph.PathEvidence
import dev.scholarchain.rag.runtime.graph.PathFinderAgent
import dev.scholarchain.rag.runtime.identity.ResearcherDirectory
import dev.scholarchain.rag.runtime.identity.ResearcherResolverAgent
import dev.scholarchain.rag.runtime.identity.ResolutionSet
import dev.scholarchain.rag.runtime.metrics.CollaborationMetricsAgent
import dev.scholarchain.rag.runtime.metrics.MetricEvidence
import dev.scholarchain.rag.runtime.metrics.MetricStore
import dev.scholarchain.rag.runtime.plan.QueryPlan
import dev.scholarchain.rag.runtime.plan.QueryPlannerAgent
import dev.scholarchain.rag.runtime.semantic.SemanticContextAgent
import dev.scholarchain.rag.runtime.semantic.SemanticEvidence
import dev.scholarchain.rag.runtime.verify.ClaimVerificationAgent
import dev.scholarchain.rag.runtime.verify.VerificationReport

/** The collaborators the workflow runs with. Every one is a port or a pure agent.
  *
  * `clock` is injected so a record's timestamps and latency are reproducible in a test without a
  * sleep. `querySalt` seeds the query id; it is not a credential and is never a secret.
  */
final case class WorkflowDependencies(
    directory: ResearcherDirectory,
    metrics: MetricStore,
    graph: BoundedGraphPort,
    communities: CommunityStore,
    retrieval: dev.scholarchain.rag.semantic.RetrievalService,
    embeddingModel: EmbeddingModel,
    answerModel: AnswerModel,
    audit: AuditStore,
    clock: () => Long = () => System.currentTimeMillis(),
    querySalt: String = "phase-09"
)

/** The outcome of one workflow run.
  *
  * `answer` is what the user reads. `audit` is the appended record. `stages` names the stages that
  * actually executed, in order, so a reader can tell which evidence a run gathered.
  */
final case class WorkflowResult(
    answer: FinalAnswer,
    plan: QueryPlan,
    resolutions: ResolutionSet,
    bundle: Option[EvidenceBundle],
    verification: Option[VerificationReport],
    synthesis: Option[SynthesisResult],
    audit: AuditRecord,
    stages: Vector[String],
    auditError: Option[String] = None
) {

  /** Whether the audit record was persisted. A run with `false` here is not reproducible. */
  def auditPersisted: Boolean = auditError.isEmpty
}

/** Runs the collaboration-analysis workflow end to end.
  *
  * ## Sequence
  *
  * {{{
  * question → plan → resolution → metrics / graph / community / semantic → bundle
  *          → synthesis → verification → final answer → audit
  * }}}
  *
  * ## Abstention is a first-class outcome
  *
  * The workflow stops and abstains, with evidence for *why*, at four points:
  *
  *   1. the question is refused by the planner (injection, unclassifiable, malformed filter);
  *   2. a named researcher is ambiguous or unknown;
  *   3. synthesis produces no valid draft after its bounded retry policy;
  *   4. verification removed every claim, so nothing remains to show.
  *
  * At each point the answer still names the candidates or the missing evidence, and the audit
  * record is still written. An abstention is recorded, never hidden.
  *
  * ## Failure isolation
  *
  * A stage failure that is not an abstention (a store error, a retrieval failure) is recorded in
  * the audit record's `errors`, the affected evidence is treated as missing, and the workflow
  * continues only when enough deterministic evidence remains. Otherwise it abstains. No stage
  * failure is ever converted into a fabricated fact.
  */
final class CollaborationWorkflow(
    deps: WorkflowDependencies,
    semanticMaxItems: Int = SemanticContextAgent.DefaultMaxItems,
    bundleMaxItems: Int = EvidenceBuilderAgent.DefaultMaxItems
) {

  require(deps != null, "workflow dependencies are required")

  private val planner = new QueryPlannerAgent()
  private val resolver = new ResearcherResolverAgent(deps.directory)
  private val metricsAgent = new CollaborationMetricsAgent(deps.metrics)
  private val pathFinder = new PathFinderAgent(deps.graph)
  private val communityAgent = new CommunityAnalystAgent(deps.communities, deps.metrics)
  private val semanticAgent =
    new SemanticContextAgent(deps.retrieval, deps.embeddingModel, semanticMaxItems)
  private val evidenceBuilder = new EvidenceBuilderAgent(bundleMaxItems)
  private val synthesisAgent = new AnswerSynthesisAgent(deps.answerModel)
  private val verifier = new ClaimVerificationAgent()

  /** Answer `question`. Always returns a result; abstention is a result, not an exception. */
  def run(question: String): WorkflowResult = {
    val started = deps.clock()
    val stages = scala.collection.mutable.ArrayBuffer.empty[String]
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]

    // ---- 1. Plan -----------------------------------------------------------------------------
    val plan = planner.plan(question)
    stages += "plan"
    if (!plan.isExecutable) {
      return finish(
        question,
        plan,
        ResolutionSet(
          Vector.empty,
          Vector.empty,
          dev.scholarchain.rag.runtime.identity.ResolutionPolicy.Version
        ),
        None,
        None,
        None,
        abstentionAnswer("I cannot answer this question.", plan.rejected),
        started,
        stages.toVector,
        errors.toVector ++ plan.rejected,
        abstained = true
      )
    }

    // ---- 2. Resolve --------------------------------------------------------------------------
    // The question is passed as disambiguation context; the names themselves come from the plan.
    val resolutions = resolver.resolveAll(plan.researcherNames, plan.question)
    stages += "resolve"
    if (plan.researcherNames.nonEmpty && !resolutions.isComplete) {
      val reasons = resolutions.resolutions.map { resolution =>
        resolution.matched match {
          case Some(researcher) => resolution.name + " resolved to " + researcher.canonicalId
          case None if resolution.candidates.nonEmpty =>
            resolution.name + " is ambiguous: candidates are " +
              resolution.candidates
                .map(candidate =>
                  candidate.researcher.canonicalId + " (" + candidate.researcher.displayName + ")"
                )
                .mkString(", ")
          case None => resolution.name + " is unknown to the researcher directory"
        }
      }
      return finish(
        question,
        plan,
        resolutions,
        None,
        None,
        None,
        abstentionAnswer(
          "I cannot answer this question because the researcher identity is not established.",
          reasons
        ),
        started,
        stages.toVector,
        errors.toVector ++ reasons,
        abstained = true
      )
    }

    val researcherIds = resolutions.resolved.map(_.canonicalId)

    // ---- 3-6. Retrieval ----------------------------------------------------------------------
    val metricEvidence: Option[MetricEvidence] =
      metricsAgent.gather(plan, researcherIds) match {
        case Right(value) =>
          stages += "metrics"
          Some(value)
        case Left(error) =>
          errors += error.message
          None
      }

    val pathEvidence: Option[PathEvidence] =
      pathFinder.find(plan, resolutions.resolved) match {
        case Right(value) =>
          stages += "graph"
          Some(value)
        case Left(error) =>
          errors += error.message
          None
      }

    val communityEvidence: Option[CommunityEvidence] =
      if (needsCommunities(plan)) {
        val value = communityAgent.analyse(plan, researcherIds)
        stages += "community"
        Some(value)
      } else None
    val semanticEvidence: Option[SemanticEvidence] =
      if (needsSemantics(plan)) {
        semanticAgent.retrieveContext(plan, resolutions.resolved) match {
          case Right(value) =>
            stages += "semantic"
            Some(value)
          case Left(error) =>
            errors += "semantic retrieval failed: " + error.message
            None
        }
      } else None

    // Review round 01 (M1): bridge records produced by the community analyst were never consumed,
    // so bridge scores never reached a bindable numeric evidence item. They are folded into the
    // metric evidence here, which is the only place a claim may cite a figure.
    //
    // Review round 02 (R5/N3): the bridge store cannot apply the plan's topic/venue/institution/year
    // filter itself, so for a filtered plan the analyst re-reads the bridge measures from the same
    // filtered metric store the metric query uses. A researcher the filter excludes is reported as
    // an omission, which is carried into `errors` below where every dropped-evidence reason is
    // recorded.
    val bridgeFold: (Option[MetricEvidence], Vector[String]) =
      (metricEvidence, communityEvidence) match {
        case (Some(metrics), Some(_)) if researcherIds.nonEmpty =>
          val bridgeRead = communityAgent.bridgeMetricRecords(plan, researcherIds)
          (
            Some(metrics.copy(records = metrics.records ++ bridgeRead.records)),
            bridgeRead.omissions
          )
        case (other, _) => (other, Vector.empty)
      }
    val metricEvidenceWithBridges: Option[MetricEvidence] = bridgeFold._1
    val bridgeOmissions: Vector[String] = bridgeFold._2

    // ---- 7. Bundle ---------------------------------------------------------------------------
    val sources = EvidenceSources(
      resolutions = resolutions,
      metrics = metricEvidenceWithBridges,
      paths = pathEvidence,
      communities = communityEvidence,
      semantics = semanticEvidence,
      catalogue = Some(deps.metrics.catalogue)
    )
    val bundle = evidenceBuilder.build(plan, sources)
    stages += "evidence"

    bundle.omissions.foreach(omission => errors += "evidence bound: " + omission)
    bridgeOmissions.foreach(omission => errors += "bridge evidence withheld: " + omission)
    metricEvidence.foreach(evidence => evidence.missing.foreach(reason => errors += reason))
    pathEvidence.foreach(evidence => evidence.missing.foreach(reason => errors += reason))
    communityEvidence.foreach(evidence => evidence.missing.foreach(reason => errors += reason))
    semanticEvidence.foreach(evidence => evidence.missing.foreach(reason => errors += reason))

    if (bundle.deterministic.isEmpty) {
      return finish(
        question,
        plan,
        resolutions,
        Some(bundle),
        None,
        None,
        abstentionAnswer(
          "I cannot answer this question from deterministic evidence.",
          errors.toVector ++ Vector("no stored metric, path or community fact supports an answer")
        ),
        started,
        stages.toVector,
        errors.toVector,
        abstained = true
      )
    }

    // ---- 8-9. Synthesize and verify ----------------------------------------------------------
    val synthesis = synthesisAgent.synthesize(bundle)
    stages += "synthesis"

    if (synthesis.abstained || !synthesis.hasClaims) {
      return finish(
        question,
        plan,
        resolutions,
        Some(bundle),
        None,
        Some(synthesis),
        abstentionAnswer(
          "I cannot produce a verified answer.",
          synthesis.uncertainties ++ errors.toVector,
          synthesis.summary
        ),
        started,
        stages.toVector,
        errors.toVector,
        abstained = true,
        promptVersion = synthesis.promptVersion
      )
    }

    val verification = verifier.verify(synthesis.claims, bundle)
    stages += "verify"

    val remaining = verification.accepted ++ verification.weakened
    if (remaining.isEmpty) {
      return finish(
        question,
        plan,
        resolutions,
        Some(bundle),
        Some(verification),
        Some(synthesis),
        abstentionAnswer(
          "Verification removed every claim in the drafted answer.",
          verification.verifications.map(verification =>
            verification.claimId + ": " + verification.reasons.mkString("; ")
          ) ++ errors.toVector
        ),
        started,
        stages.toVector,
        errors.toVector,
        abstained = true,
        promptVersion = synthesis.promptVersion
      )
    }

    val uncertainties =
      synthesis.uncertainties ++
        verification
          .byOutcome(dev.scholarchain.rag.runtime.verify.VerificationOutcome.Unsupported)
          .map(verification =>
            "claim " + verification.claimId + " was removed: " + verification.reasons.mkString("; ")
          ) ++
        verification
          .byOutcome(dev.scholarchain.rag.runtime.verify.VerificationOutcome.Conflicting)
          .map(verification =>
            "claim " + verification.claimId + " is conflicting: " +
              verification.reasons.mkString("; ")
          ) ++
        errors.toVector

    val answer =
      FinalAnswer.render(synthesis.summary, verification, uncertainties, abstained = false)
    val result = finish(
      question,
      plan,
      resolutions,
      Some(bundle),
      Some(verification),
      Some(synthesis),
      answer,
      started,
      stages.toVector,
      errors.toVector,
      abstained = false,
      promptVersion = synthesis.promptVersion
    )

    // ---- 10. Audit ---------------------------------------------------------------------------
    stages += "audit"
    result.copy(stages = stages.toVector)
  }

  // ---------------------------------------------------------------- helpers

  private def needsCommunities(plan: QueryPlan): Boolean = {
    import dev.scholarchain.rag.runtime.plan.QueryOperation
    plan.operation.exists(op =>
      op == QueryOperation.Communities || op == QueryOperation.BridgeRanking ||
        op == QueryOperation.Components
    )
  }

  private def needsSemantics(plan: QueryPlan): Boolean = {
    import dev.scholarchain.rag.runtime.plan.QueryOperation
    plan.operation.exists(op =>
      op == QueryOperation.SemanticExplanation || op == QueryOperation.Communities ||
        op == QueryOperation.BridgeRanking
    )
  }

  private def abstentionAnswer(
      summary: String,
      reasons: Vector[String],
      detail: String = null
  ): FinalAnswer = {
    val head = if (detail == null || detail.trim.isEmpty) Vector.empty else Vector(detail)
    FinalAnswer.abstain(summary, head ++ reasons)
  }

  private def finish(
      question: String,
      plan: QueryPlan,
      resolutions: ResolutionSet,
      bundle: Option[EvidenceBundle],
      verification: Option[VerificationReport],
      synthesis: Option[SynthesisResult],
      answer: FinalAnswer,
      started: Long,
      stages: Vector[String],
      errors: Vector[String],
      abstained: Boolean,
      promptVersion: String = dev.scholarchain.rag.runtime.answer.AnswerPrompt.Version
  ): WorkflowResult = {
    val finished = deps.clock()
    val answered = if (abstained) answer else answer
    val evidenceIds = bundle.map(_.items.map(_.evidenceId)).getOrElse(Vector.empty)
    val outcomes = verification
      .map(report => report.verifications.map(v => v.claimId -> v.outcome.wireName).toMap)
      .getOrElse(Map.empty[String, String])
    val removed = verification.map(_.removed.map(_.claimId)).getOrElse(Vector.empty)
    val weakened = verification.map(_.weakened.map(_.claimId)).getOrElse(Vector.empty)
    val prompt = bundle.map(evidenceBuilderPrompt).getOrElse("")
    val planText = plan.render
    val record = AuditRecord(
      queryId = AuditRecord.queryIdFor(question, started, deps.querySalt),
      createdAtEpochMillis = finished,
      question = if (question == null) "" else question,
      plan = planText,
      planOperation = plan.operation.map(_.wireName).getOrElse("none"),
      resolvedResearcherIds = resolutions.resolved.map(_.canonicalId),
      resolutionOutcome = resolutions match {
        case set if set.resolved.nonEmpty && set.isComplete => "resolved"
        case set if set.ambiguous.nonEmpty => "ambiguous"
        case set if set.requested.nonEmpty => "unresolved"
        case _ => "not-required"
      },
      evidenceIds = evidenceIds,
      deterministicEvidenceCount = bundle.map(_.deterministic.size).getOrElse(0),
      descriptiveEvidenceCount = bundle.map(_.descriptive.size).getOrElse(0),
      graphRunId = deps.metrics.catalogue.runId,
      metricVersion = deps.metrics.catalogue.metricVersion,
      metricRunId = deps.metrics.catalogue.runId,
      plannerPromptVersion = QueryPlannerAgent.PromptVersion,
      synthesisPromptVersion = promptVersion,
      queryPlanSchemaVersion = QueryPlannerAgent.SchemaVersion,
      evidenceSchemaVersion = EvidenceBuilderAgent.SchemaVersion,
      verificationSchemaVersion = ClaimVerificationAgent.SchemaVersion,
      answerModelId = deps.answerModel.modelId,
      embeddingModelVersion = deps.embeddingModel.version.id,
      verificationOutcomes = outcomes,
      abstained = abstained,
      removedClaimIds = removed,
      weakenedClaimIds = weakened,
      answerHash = AuditRecord.hash(answered.text),
      finalAnswerChars = answered.text.length,
      latencyMillis = math.max(0L, finished - started),
      promptTokens = None,
      completionTokens = None,
      syntheticTokenEstimate = false,
      errors = errors
    )
    // Review round 01 (B3): a run whose audit record cannot be persisted must not look successful.
    // The failure is recorded on the result and folded into the record's error list.
    val persisted = deps.audit.append(record)
    val auditError = persisted.left.toOption
    val finalRecord =
      auditError match {
        case Some(error) => record.copy(errors = record.errors :+ "audit append failed: " + error)
        case None => record
      }
    WorkflowResult(
      answered,
      plan,
      resolutions,
      bundle,
      verification,
      synthesis,
      finalRecord,
      stages,
      auditError
    )
  }

  private def evidenceBuilderPrompt(bundle: EvidenceBundle): String =
    dev.scholarchain.rag.runtime.answer.AnswerPrompt.render(bundle)
}
