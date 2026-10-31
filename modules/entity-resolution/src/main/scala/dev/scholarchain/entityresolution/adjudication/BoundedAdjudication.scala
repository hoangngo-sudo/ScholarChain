package dev.scholarchain.entityresolution.adjudication

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.ReasonCodes
import dev.scholarchain.entityresolution.policy.Rules

/** What one bounded adjudication pass did.
  *
  * Every field is a count or a message, so a run report can state exactly how much of the
  * unresolved band was actually adjudicated. The counts are cumulative over the pass and are
  * derived from the decisions, not from a clock or a global counter.
  *
  * @param eligiblePairs
  *   pairs that were UNRESOLVED and inside `[rejectThreshold, acceptThreshold)`
  * @param attempted
  *   pairs actually sent to the port, i.e. eligible pairs that missed the cache
  * @param cacheHits
  *   eligible pairs answered from the cache
  * @param accepted
  *   pairs the adjudicator accepted
  * @param rejected
  *   pairs the adjudicator rejected
  * @param abstained
  *   pairs the adjudicator abstained on; they stay UNRESOLVED
  * @param invalidResponses
  *   pairs whose answer could not be used: a port failure, a payload the closed schema rejected, a
  *   version or binding mismatch, or a revision that failed validation. They stay UNRESOLVED
  * @param skippedOverCap
  *   eligible pairs not asked because `maxAdjudicationsPerRun` was reached
  * @param errors
  *   one deterministic message per invalid response, sorted by pair key
  */
final case class AdjudicationStats(
    eligiblePairs: Int,
    attempted: Int,
    cacheHits: Int,
    accepted: Int,
    rejected: Int,
    abstained: Int,
    invalidResponses: Int,
    skippedOverCap: Int,
    errors: Vector[String]
)

object AdjudicationStats {

  /** A pass that asked nothing. */
  val Empty: AdjudicationStats =
    AdjudicationStats(0, 0, 0, 0, 0, 0, 0, 0, Vector.empty[String])
}

/** The outcome of one bounded adjudication pass: revised decisions, the new cache and the counts.
  */
final case class AdjudicationRun(
    decisions: Vector[EngineDecision],
    cache: AdjudicationCache,
    stats: AdjudicationStats
)

/** The bounded, cached, non-mutating adjudication band.
  *
  * Only a pair that the rule chain left UNRESOLVED *and* whose score is inside
  * `[rejectThreshold, acceptThreshold)` may be adjudicated, and only when the policy enables it.
  * Eligibility is a property of the decision, so the same inputs always select the same pairs. The
  * cap is applied to that selection in a published order - ascending `(sourceId, targetId)` - so
  * raising `maxAdjudicationsPerRun` can only add pairs at the end of a deterministic queue, never
  * reshuffle it.
  *
  * The pass cannot mutate anything: the cache is a value and every revised decision is a new
  * immutable record. An answer is used only when it decodes under the closed schema, reports the
  * policy, prompt and model versions it was asked with, names the pair it was asked about, cites
  * only fields that pair carries (at least one of them observed, unless it is abstaining) and uses
  * no reason code the engine reserves. Anything else leaves the pair UNRESOLVED and is counted,
  * never guessed at - including an adapter that throws instead of returning a failure.
  */
object BoundedAdjudication {

  /** Apply the adjudication band to `decisions`.
    *
    * @param decisions
    *   the decisions produced by the rule chain, in any order; the result preserves that order
    * @param policy
    *   the versioned policy; `null` or `adjudicationEnabled = false` makes this a no-op
    * @param adjudicator
    *   the port; `null` makes this a no-op
    * @param cache
    *   the answers already known; `null` is read as [[AdjudicationCache.Empty]]
    * @param modelVersion
    *   the model identity every request is pinned to
    */
  def apply(
      decisions: Vector[EngineDecision],
      policy: MatchPolicy,
      adjudicator: Adjudicator,
      cache: AdjudicationCache,
      modelVersion: String
  ): AdjudicationRun = {
    val source = if (decisions == null) Vector.empty[EngineDecision] else decisions
    val workingCache = if (cache == null) AdjudicationCache.Empty else cache
    if (policy == null || !policy.adjudicationEnabled || adjudicator == null || source.isEmpty) {
      AdjudicationRun(source, workingCache, AdjudicationStats.Empty)
    } else {
      val eligible = Vector.newBuilder[Int]
      var index = 0
      while (index < source.length) {
        if (isEligible(source(index), policy)) {
          val _ = eligible += index
        }
        index += 1
      }
      val eligibleIndices = eligible.result()
      val sorted = eligibleIndices.sortWith { (left, right) =>
        comparePairKey(source(left), source(right)) < 0
      }
      val cap = if (policy.maxAdjudicationsPerRun < 0) 0 else policy.maxAdjudicationsPerRun
      val selected = sorted.take(cap)
      val skipped = sorted.length - selected.length
      val revised = scala.collection.mutable.HashMap.empty[Int, EngineDecision]
      val errors = Vector.newBuilder[String]
      var attempted = 0
      var cacheHits = 0
      var accepted = 0
      var rejected = 0
      var abstained = 0
      var invalid = 0
      var runningCache = workingCache
      var cursor = 0
      while (cursor < selected.length) {
        val position = selected(cursor)
        val original = source(position)
        val request = buildRequest(original, policy, modelVersion)
        val cached = runningCache.get(request)
        val answer: Either[AdjudicationError, AdjudicationResponse] = cached match {
          case Some(response) =>
            cacheHits = cacheHits + 1
            Right(response)
          case None =>
            attempted = attempted + 1
            // A port is third-party code. "Counted, not raised" has to cover an adapter that throws
            // rather than returning Left, or a future network adapter would abort the whole pass.
            val answered = {
              val fromPort =
                try adjudicator.adjudicate(request)
                catch {
                  case scala.util.control.NonFatal(error) =>
                    Left(
                      AdjudicationError.PortFailure("adapter raised " + describeThrowable(error))
                    )
                }
              // A port is third-party code. It can return null, or a Left holding null, and either
              // shape would otherwise throw outside this guard and abort the whole pass.
              fromPort match {
                case null => Left(AdjudicationError.PortFailure("adapter returned no answer"))
                case Left(null) =>
                  Left(AdjudicationError.PortFailure("adapter returned a null failure"))
                case present => present
              }
            }
            answered.flatMap(payload => AdjudicationSchema.decode(payload))
        }
        answer.flatMap(response => checkBinding(response, request)) match {
          case Left(error) =>
            invalid = invalid + 1
            val _ = errors += describe(original, error)
            annotateInvalid(original, position, revised)
          case Right(response) =>
            var usable = false
            response.outcome match {
              case AdjudicationOutcome.Accept =>
                val revisedDecision = DecisionEngine.revise(
                  original,
                  MatchOutcome.Accepted,
                  response.confidence,
                  appendResponseReasons(Vector(ReasonCodes.LLM_ACCEPT), response.reasonCodes),
                  Rules.LlmAdjudication,
                  Some(response.modelVersion)
                )
                revisedDecision match {
                  case Right(decision) =>
                    accepted = accepted + 1
                    revised.update(position, decision)
                    usable = true
                  case Left(_) =>
                    invalid = invalid + 1
                    val _ = errors += describe(
                      original,
                      AdjudicationError.InvalidResponse("revised record failed validation")
                    )
                    annotateInvalid(original, position, revised)
                }
              case AdjudicationOutcome.Reject =>
                val revisedDecision = DecisionEngine.revise(
                  original,
                  MatchOutcome.Rejected,
                  response.confidence,
                  appendResponseReasons(Vector(ReasonCodes.LLM_REJECT), response.reasonCodes),
                  Rules.LlmAdjudication,
                  Some(response.modelVersion)
                )
                revisedDecision match {
                  case Right(decision) =>
                    rejected = rejected + 1
                    revised.update(position, decision)
                    usable = true
                  case Left(_) =>
                    invalid = invalid + 1
                    val _ = errors += describe(
                      original,
                      AdjudicationError.InvalidResponse("revised record failed validation")
                    )
                    annotateInvalid(original, position, revised)
                }
              case AdjudicationOutcome.Abstain =>
                DecisionEngine.annotate(
                  original,
                  appendReason(original, ReasonCodes.LLM_ABSTAIN)
                ) match {
                  case Right(decision) =>
                    abstained = abstained + 1
                    revised.update(position, decision)
                    usable = true
                  case Left(_) =>
                    invalid = invalid + 1
                    val _ = errors += describe(
                      original,
                      AdjudicationError.InvalidResponse("abstention annotation failed validation")
                    )
                    annotateInvalid(original, position, revised)
                }
            }
            // Cache only an answer that was actually applied: an answer that failed revision
            // validation must not be replayed from the cache on every later run.
            if (usable && cached.isEmpty) {
              runningCache = runningCache.put(AdjudicationCache.keyOf(request), response)
            }
        }
        cursor = cursor + 1
      }
      val rebuilt = source.zipWithIndex.map { entry =>
        revised.get(entry._2) match {
          case Some(decision) => decision
          case None => entry._1
        }
      }
      AdjudicationRun(
        rebuilt,
        runningCache,
        AdjudicationStats(
          eligiblePairs = eligibleIndices.length,
          attempted = attempted,
          cacheHits = cacheHits,
          accepted = accepted,
          rejected = rejected,
          abstained = abstained,
          invalidResponses = invalid,
          skippedOverCap = skipped,
          errors = errors.result()
        )
      )
    }
  }

  private def isEligible(decision: EngineDecision, policy: MatchPolicy): Boolean =
    decision != null &&
      decision.decision != null &&
      decision.decision.decision == MatchOutcome.Unresolved &&
      decision.score >= policy.rejectThreshold &&
      decision.score < policy.acceptThreshold &&
      !isHardRuleBound(decision)

  /** True when a hard rule has already forbade acceptance, so no opinion may accept the pair.
    *
    * The name floor and the no-evidence rule are not score bands: they state that the evidence is
    * insufficient to merge two records. An adjudication may never overrule them, exactly as it may
    * never overrule an authoritative identifier conflict.
    */
  private def isHardRuleBound(decision: EngineDecision): Boolean = {
    val reasons = decision.decision.reasonCodes
    reasons != null &&
    (reasons.contains(ReasonCodes.NAME_FLOOR) || reasons.contains(ReasonCodes.NO_EVIDENCE))
  }

  private def buildRequest(
      decision: EngineDecision,
      policy: MatchPolicy,
      modelVersion: String
  ): AdjudicationRequest =
    AdjudicationRequest(
      candidateAId = decision.decision.sourceId,
      candidateBId = decision.decision.targetId,
      entityKind = entityKindOf(decision),
      features = decision.vector,
      policyVersion = policy.policyVersion,
      promptVersion = AdjudicationPrompt.Version,
      modelVersion = if (modelVersion == null) "" else modelVersion
    )

  private def entityKindOf(decision: EngineDecision): MatchEntityKind =
    if (decision.vector == null) MatchEntityKind.Author
    else {
      val names = decision.vector.names
      val hasWorkFeature = names.exists(name => name == "title-similarity")
      if (hasWorkFeature) MatchEntityKind.Work else MatchEntityKind.Author
    }

  private def checkBinding(
      response: AdjudicationResponse,
      request: AdjudicationRequest
  ): Either[AdjudicationError, AdjudicationResponse] =
    if (response == null) {
      Left(AdjudicationError.InvalidResponse("response is null"))
    } else if (response.schemaVersion != AdjudicationSchema.SchemaVersion) {
      Left(
        AdjudicationError.InvalidResponse(
          "$.schemaVersion: unsupported version " + response.schemaVersion
        )
      )
    } else if (response.outcome == null) {
      Left(AdjudicationError.InvalidResponse("$.outcome: missing outcome"))
    } else if (!(response.confidence >= 0.0 && response.confidence <= 1.0)) {
      Left(AdjudicationError.InvalidResponse("$.confidence: must be inside [0.0, 1.0]"))
    } else if (response.policyVersion != request.policyVersion) {
      Left(
        AdjudicationError.VersionMismatch(
          "policyVersion",
          request.policyVersion,
          response.policyVersion
        )
      )
    } else if (response.promptVersion != request.promptVersion) {
      Left(
        AdjudicationError.VersionMismatch(
          "promptVersion",
          request.promptVersion,
          response.promptVersion
        )
      )
    } else if (response.modelVersion != request.modelVersion) {
      Left(
        AdjudicationError.VersionMismatch(
          "modelVersion",
          request.modelVersion,
          response.modelVersion
        )
      )
    } else if (
      response.candidateAId != request.candidateAId || response.candidateBId != request.candidateBId
    ) {
      Left(
        AdjudicationError.BindingMismatch(
          "answer names pair '" + response.candidateAId + "|" + response.candidateBId +
            "', the request was '" + request.candidateAId + "|" + request.candidateBId + "'"
        )
      )
    } else {
      val cited = if (response.citedFields == null) Vector.empty[String] else response.citedFields
      val carried = if (request.features == null) Vector.empty[String] else request.features.names
      val unknown = cited.filterNot(name => carried.contains(name))
      val observed =
        cited.filter(name => request.features != null && request.features.isAvailable(name))
      val reserved =
        if (response.outcome == AdjudicationOutcome.Abstain || response.reasonCodes == null) {
          Vector.empty[String]
        } else {
          response.reasonCodes.filter(code =>
            ReasonCodes.reserved.contains(code) ||
              code == AdjudicationSchema.AdjudicationReasonCodes.ABSTAIN_BY_CONFIGURATION
          )
        }
      if (unknown.nonEmpty) {
        Left(
          AdjudicationError.BindingMismatch(
            "answer cites field(s) this pair does not carry: " + unknown.mkString(", ")
          )
        )
      } else if (reserved.nonEmpty) {
        Left(
          AdjudicationError.BindingMismatch(
            "answer uses reason code(s) the engine reserves: " + reserved.mkString(", ")
          )
        )
      } else if (response.outcome != AdjudicationOutcome.Abstain && observed.isEmpty) {
        Left(
          AdjudicationError.BindingMismatch(
            "a " + response.outcome.code +
              " answer must cite at least one observed field; " + cited.length.toString +
              " cited field(s) were not observed"
          )
        )
      } else Right(response)
    }

  private def comparePairKey(left: EngineDecision, right: EngineDecision): Int = {
    val bySource = left.decision.sourceId.compareTo(right.decision.sourceId)
    if (bySource != 0) bySource else left.decision.targetId.compareTo(right.decision.targetId)
  }

  /** Record an unusable answer on the affected pair, so the per-record audit trail agrees with the
    * aggregate `invalidResponses` count.
    */
  private def annotateInvalid(
      original: EngineDecision,
      position: Int,
      revised: scala.collection.mutable.HashMap[Int, EngineDecision]
  ): Unit =
    DecisionEngine.annotate(
      original,
      appendReason(original, ReasonCodes.LLM_INVALID_RESPONSE)
    ) match {
      case Right(decision) => revised.update(position, decision)
      case Left(_) => ()
    }

  /** A throwable's message, or its class name when it carries none. Never includes a stack trace.
    */
  private def describeThrowable(error: Throwable): String =
    if (error == null) "unknown error"
    else if (error.getMessage == null) error.getClass.getName
    else error.getMessage

  private def appendReason(original: EngineDecision, code: String): Vector[String] =
    distinctPreservingOrder(
      (if (original.decision.reasonCodes == null) Vector.empty[String]
       else original.decision.reasonCodes) :+ code
    )

  private def appendResponseReasons(head: Vector[String], tail: Vector[String]): Vector[String] =
    distinctPreservingOrder(head ++ (if (tail == null) Vector.empty[String] else tail))

  private def distinctPreservingOrder(values: Vector[String]): Vector[String] = {
    val seen = scala.collection.mutable.HashSet.empty[String]
    val out = Vector.newBuilder[String]
    var index = 0
    while (index < values.length) {
      val value = values(index)
      if (value != null && !seen.contains(value)) {
        discard(seen.add(value))
        discard(out += value)
      }
      index += 1
    }
    out.result()
  }

  /** Evaluate `value` for its side effect and drop the result.
    *
    * Scala 2.12 rejects a second `val _ = ...` in one block, and this module is cross-built, so the
    * discard needs a single named helper rather than a wildcard definition per statement.
    */
  private def discard(value: Any): Unit = ()

  private def describe(original: EngineDecision, error: AdjudicationError): String =
    original.decision.sourceId + "|" + original.decision.targetId + " " +
      (if (error == null) "unknown error" else error.message)
}
