package dev.scholarchain.services.api

import dev.scholarchain.rag.runtime.WorkflowResult
import dev.scholarchain.rag.runtime.identity.{NameResolution, ResolutionSet}
import dev.scholarchain.rag.runtime.plan.QueryPlan
import dev.scholarchain.services.core.{StoredEvidence, StoredRun}

/** Conversion from Phase 9 types to the wire contract.
  *
  * These are projections, not interpretations: nothing here decides whether an answer is good, and
  * no field is inferred that Phase 9 did not produce.
  */
object Views {

  def planView(plan: QueryPlan): PlanView =
    PlanView(
      operation = plan.operation.map(_.wireName),
      researcherNames = plan.researcherNames,
      yearWindow = plan.yearWindow.map(_.render),
      comparisonWindow = plan.comparisonWindow.map(_.render),
      topic = plan.topic,
      venue = plan.venue,
      institution = plan.institution,
      rankingMetric = plan.rankingMetric.map(_.wireName),
      topK = plan.topK,
      rejected = plan.rejected
    )

  def resolutionViews(resolutions: ResolutionSet): Vector[ResolutionView] =
    resolutions.resolutions.map(resolutionView)

  private def resolutionView(resolution: NameResolution): ResolutionView = {
    val status =
      if (resolution.matched.isDefined) "resolved"
      else if (resolution.candidates.nonEmpty) "ambiguous"
      else "unresolved"
    ResolutionView(
      name = resolution.name,
      status = status,
      canonicalId = resolution.matched.map(_.canonicalId),
      displayName = resolution.matched.map(_.displayName),
      confidence = Some(resolution.confidence),
      candidates = resolution.candidates.map(candidate =>
        CandidateView(
          canonicalId = candidate.researcher.canonicalId,
          displayName = candidate.researcher.displayName,
          confidence = candidate.confidence
        )
      ),
      reason = resolution.reason
    )
  }

  /** The answer, with claim evidence mapped to run-scoped registry ids. */
  def answerView(result: WorkflowResult, stored: StoredRun): AnswerView = {
    val registryIdByBundleId: Map[String, String] =
      stored.evidence.map(entry => entry.bundleEvidenceId -> entry.evidenceId).toMap
    val claims = result.answer.claims.map { verified =>
      ClaimView(
        claimId = verified.claim.claimId,
        claimType = verified.claim.claimType.wireName,
        text = verified.claim.text,
        value = verified.claim.value,
        subjectId = verified.claim.subjectId,
        evidenceIds = verified.claim.evidenceIds.flatMap(registryIdByBundleId.get),
        measure = verified.claim.measure,
        verdict = verified.outcome.wireName
      )
    }
    AnswerView(
      text = result.answer.text,
      abstained = result.answer.abstained,
      claims = claims,
      removedClaimIds = result.answer.removedClaims.map(_.claimId),
      uncertainties = answerUncertainties(result),
      allVerified = result.answer.allVerified
    )
  }

  /** The uncertainties the workflow reported, plus an explicit audit warning.
    *
    * An unpersisted audit record is a reproducibility failure. It is surfaced here rather than
    * hidden because the gate's standard is that a failed condition is disclosed.
    */
  private def answerUncertainties(result: WorkflowResult): Vector[String] = {
    val auditWarning =
      if (result.auditPersisted) Vector.empty
      else Vector("the audit record could not be persisted; this run is not reproducible")
    (result.answer.uncertainties ++ auditWarning).distinct
  }

  /** The verification status shown on query and explain responses. */
  def verificationStatus(result: WorkflowResult): String =
    if (result.answer.abstained) "abstained"
    else
      result.verification match {
        case Some(report) if report.allVerified => "verified"
        case Some(report) if report.weakened.nonEmpty => "weakened"
        case Some(_) => "unverified"
        case None => "no-verification"
      }

  def verificationViews(result: WorkflowResult, stored: StoredRun): Vector[VerificationView] = {
    val registryIdByBundleId: Map[String, String] =
      stored.evidence.map(entry => entry.bundleEvidenceId -> entry.evidenceId).toMap
    result.verification
      .map(_.verifications.map { verification =>
        VerificationView(
          claimId = verification.claimId,
          outcome = verification.outcome.wireName,
          reasons = verification.reasons,
          citedEvidenceIds = verification.citedEvidenceIds.flatMap(registryIdByBundleId.get)
        )
      })
      .getOrElse(Vector.empty)
  }

  def evidenceView(run: StoredRun, entry: StoredEvidence): EvidenceView = {
    val item = entry.item
    EvidenceView(
      evidenceId = entry.evidenceId,
      bundleEvidenceId = entry.bundleEvidenceId,
      queryId = run.queryId,
      kind = item.kind.wireName,
      deterministic = item.isDeterministic,
      subjectId = item.subjectId,
      label = item.label,
      value = item.value,
      provenance = item.provenance,
      supportingWorkIds = item.supportingWorkIds,
      declaredValues =
        item.declaredValues.map(declared => DeclaredValueView(declared.measure, declared.value)),
      sourceUri = sourceUriOf(item.provenance)
    )
  }

  /** Extract a source URI from provenance when one is present, and only then.
    *
    * The value is copied, never resolved or fetched. A provenance string with no URI yields `None`
    * rather than a guessed location.
    */
  private def sourceUriOf(provenance: String): Option[String] =
    Option(provenance)
      .flatMap(_.split("\\s+").find(token => {
        val lower = token.toLowerCase(java.util.Locale.ROOT)
        (lower.startsWith("s3://") || lower.startsWith("https://") ||
          lower.startsWith("http://") || lower.startsWith("file://")) &&
        token.length <= 2048
      }))

  /** The audit projection.
    *
    * Only fields already present on `WorkflowResult` are returned. There is no reasoning field, and
    * removed claim text is deliberately absent; only its id is exposed.
    */
  def explainView(
      stored: StoredRun,
      requestId: String,
      traceId: String
  ): ExplainView = {
    val result = stored.result
    val audit = result.audit
    val counters = Map(
      "evidence.items" -> stored.evidence.size.toLong,
      "evidence.deterministic" -> audit.deterministicEvidenceCount.toLong,
      "evidence.descriptive" -> audit.descriptiveEvidenceCount.toLong,
      "answer.chars" -> audit.finalAnswerChars.toLong,
      "answer.latencyMillis" -> audit.latencyMillis,
      "claims.shown" -> result.answer.claims.size.toLong,
      "claims.removed" -> result.answer.removedClaims.size.toLong
    )
    ExplainView(
      queryId = stored.queryId,
      auditQueryId = audit.queryId,
      plan = planView(result.plan),
      planRendered = result.plan.render,
      stages = result.stages,
      promptVersions = Map(
        "planner" -> audit.plannerPromptVersion,
        "synthesis" -> audit.synthesisPromptVersion,
        "queryPlanSchema" -> audit.queryPlanSchemaVersion,
        "evidenceSchema" -> audit.evidenceSchemaVersion,
        "verificationSchema" -> audit.verificationSchemaVersion
      ),
      modelVersions = Map(
        "answerModel" -> audit.answerModelId,
        "embeddingModel" -> audit.embeddingModelVersion
      ),
      evidenceIds = stored.evidence.map(_.evidenceId),
      scoreComponents = Vector(
        ScoreComponentView("evidence.deterministic", audit.deterministicEvidenceCount.toLong),
        ScoreComponentView("evidence.descriptive", audit.descriptiveEvidenceCount.toLong),
        ScoreComponentView("answer.latencyMillis", audit.latencyMillis)
      ),
      counters = counters,
      verification = verificationViews(result, stored),
      verificationStatus = verificationStatus(result),
      removedClaimIds = audit.removedClaimIds,
      weakenedClaimIds = audit.weakenedClaimIds,
      abstained = result.answer.abstained,
      auditPersisted = result.auditPersisted,
      latencyMillis = audit.latencyMillis,
      requestId = requestId,
      traceId = traceId
    )
  }
}
