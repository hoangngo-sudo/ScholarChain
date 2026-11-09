package dev.scholarchain.rag.runtime.evidence

import dev.scholarchain.rag.runtime.community.CommunityEvidence
import dev.scholarchain.rag.runtime.graph.PathEvidence
import dev.scholarchain.rag.runtime.identity.ResolutionSet
import dev.scholarchain.rag.runtime.metrics.MetricEvidence
import dev.scholarchain.rag.runtime.semantic.SemanticEvidence

/** The *kind* of an evidence item, which fixes what a claim may be checked against.
  *
  * The distinction is load-bearing: a numeric claim may cite only a [[EvidenceKind.Metric]],
  * [[EvidenceKind.Path]] or [[EvidenceKind.Community]] item, never a
  * [[EvidenceKind.SemanticContext]] item. The verification stage enforces that, so vector
  * similarity can never verify a count.
  */
sealed trait EvidenceKind extends Product with Serializable {

  /** The stable kind name used in evidence ids, prompts and audit records. */
  def wireName: String

  /** Whether this kind is a deterministic, stored fact. */
  def isDeterministic: Boolean
}

object EvidenceKind {

  /** A stored metric with provenance. */
  case object Metric extends EvidenceKind {
    val wireName: String = "metric"
    val isDeterministic: Boolean = true
  }

  /** A bounded graph path or hop with supporting works. */
  case object Path extends EvidenceKind {
    val wireName: String = "path"
    val isDeterministic: Boolean = true
  }

  /** A stored community or bridge fact. */
  case object Community extends EvidenceKind {
    val wireName: String = "community"
    val isDeterministic: Boolean = true
  }

  /** A resolved researcher identity. */
  case object Identity extends EvidenceKind {
    val wireName: String = "identity"
    val isDeterministic: Boolean = true
  }

  /** Descriptive text retrieved by vector similarity. */
  case object SemanticContext extends EvidenceKind {
    val wireName: String = "semantic-context"
    val isDeterministic: Boolean = false
  }

  /** The dataset catalogue (run id, coverage counts). */
  case object Catalogue extends EvidenceKind {
    val wireName: String = "catalogue"
    val isDeterministic: Boolean = true
  }
}

/** One bounded, typed unit of evidence.
  *
  * `evidenceId` is stable and readable: `EV-<kind>-<ordinal>` in bundle order. It is the only
  * handle a claim may cite, so an id that does not exist in the bundle is a verification failure
  * rather than a silent pass.
  */
final case class EvidenceItem(
    evidenceId: String,
    kind: EvidenceKind,
    subjectId: String,
    label: String,
    value: String,
    provenance: String,
    supportingWorkIds: Vector[String] = Vector.empty,
    declaredValues: Vector[DeclaredValue] = Vector.empty
) {

  /** Whether the item is a deterministic stored fact. */
  def isDeterministic: Boolean = kind.isDeterministic

  /** The declared figure for `measure`, if this item declares one. */
  def declared(measure: String): Option[DeclaredValue] =
    if (measure == null) None else declaredValues.find(_.measure == measure)

  /** Every measure this item declares, in declaration order. */
  def measures: Vector[String] = declaredValues.map(_.measure)
}

/** The bundle handed to synthesis and verification.
  *
  * ## Two populations, kept apart
  *
  * `items` is already ordered deterministic-first, then descriptive, so a naive consumer still sees
  * facts before prose. `deterministic` and `descriptive` are the explicit partitions, and
  * [[EvidenceBundle.deterministicItem]] never returns a descriptive item.
  *
  * ## Bounds
  *
  * The bundle is built with a hard maximum item count. When a source has more, the highest-priority
  * items are kept and the omission is recorded in `omissions`, so the answer can say what it did
  * not see.
  *
  * @param question
  *   the question the bundle answers
  * @param plan
  *   the rendered plan, for the prompt and audit record
  * @param resolutions
  *   the identity resolution, including every ambiguity
  * @param items
  *   the ordered evidence items
  * @param omissions
  *   what was dropped to stay inside the bounds, and why
  * @param runId
  *   the producing run id
  * @param metricVersion
  *   the metric-store version
  */
final case class EvidenceBundle(
    question: String,
    plan: String,
    resolutions: ResolutionSet,
    items: Vector[EvidenceItem],
    omissions: Vector[String],
    runId: String,
    metricVersion: String
) {

  /** Every deterministic item. */
  def deterministic: Vector[EvidenceItem] = items.filter(_.isDeterministic)

  /** Every descriptive item. */
  def descriptive: Vector[EvidenceItem] = items.filterNot(_.isDeterministic)

  /** An item by id, or `None`. */
  def item(evidenceId: String): Option[EvidenceItem] =
    items.find(_.evidenceId == evidenceId)

  /** A deterministic item by id; never returns a descriptive item. */
  def deterministicItem(evidenceId: String): Option[EvidenceItem] =
    item(evidenceId).filter(_.isDeterministic)

  /** The items of one kind, in bundle order. */
  def ofKind(kind: EvidenceKind): Vector[EvidenceItem] =
    items.filter(_.kind == kind)

  /** Every supporting work id across the bundle, de-duplicated in bundle order. */
  def supportingWorkIds: Vector[String] = items.flatMap(_.supportingWorkIds).distinct

  /** A deterministic rendering for the synthesis prompt. */
  def render: String = {
    val head = Vector(
      "Evidence bundle",
      "question: " + question,
      "runId: " + runId,
      "metricVersion: " + metricVersion,
      "items: " + items.size.toString + " (deterministic=" + deterministic.size.toString +
        ", descriptive=" + descriptive.size.toString + ")"
    )
    val body = items.map { item =>
      val declared =
        if (item.declaredValues.isEmpty) ""
        else
          " declared=" + item.declaredValues
            .map(entry => entry.measure + ":" + entry.value)
            .mkString(",")
      "- " + item.evidenceId + " [" + item.kind.wireName + "] subject=" + item.subjectId + " " +
        item.label + " = " + item.value + " | " + item.provenance + declared +
        (if (item.supportingWorkIds.isEmpty) ""
         else " | works=" + item.supportingWorkIds.mkString(","))
    }
    val omitted =
      if (omissions.isEmpty) Vector.empty
      else Vector("omitted: " + omissions.mkString("; "))
    (head ++ body ++ omitted).mkString("\n") + "\n"
  }
}

/** The raw outputs of the retrieval stages, before they are typed into a bundle.
  *
  * Bundling is kept a separate, pure step so the shape of the bundle can be tested without any
  * store. Every component is optional: a stage that was not needed for the plan contributes
  * nothing, and the builder records that rather than inventing an empty fact.
  */
final case class EvidenceSources(
    resolutions: ResolutionSet,
    metrics: Option[MetricEvidence],
    paths: Option[PathEvidence],
    communities: Option[CommunityEvidence],
    semantics: Option[SemanticEvidence],
    catalogue: Option[dev.scholarchain.rag.runtime.metrics.DatasetCatalogue]
)
