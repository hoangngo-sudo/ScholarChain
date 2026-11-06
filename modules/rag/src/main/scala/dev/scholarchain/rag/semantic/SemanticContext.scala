package dev.scholarchain.rag.semantic

/** One retrieved semantic-context item.
  *
  * The item deliberately carries **no metric field**. It records only what vector retrieval can
  * honestly provide: which stored vector matched, which entity and document type it describes,
  * where the exact text lives, which model version produced the vector, the year window and the
  * similarity distance. Counts, shortest paths, components and bridge metrics come from the graph
  * and metric stores, never from this type.
  *
  * @param vectorKey
  *   the stable vector key that was retrieved
  * @param entityId
  *   the stable id of the described entity
  * @param entityKind
  *   the entity-kind segment of the vector key
  * @param documentType
  *   the rendered document type (`researcher-profile`, ...)
  * @param textRef
  *   the ordinary-S3 object key holding the exact rendered text
  * @param textHash
  *   the SHA-256 of that text, which the reader re-verifies
  * @param modelVersion
  *   the embedding model version that produced the vector
  * @param yearStart
  *   optional first year of the document's window
  * @param yearEnd
  *   optional last year of the document's window
  * @param distance
  *   the similarity distance reported by the vector store
  * @param topicId
  *   optional topic identifier carried by the hit metadata
  * @param institutionId
  *   optional institution identifier carried by the hit metadata; for a topic/institution summary
  *   this is what distinguishes two institutions of the same topic in the compact context
  */
final case class SemanticContextItem(
    vectorKey: String,
    entityId: String,
    entityKind: String,
    documentType: String,
    textRef: String,
    textHash: String,
    modelVersion: String,
    yearStart: Option[Int],
    yearEnd: Option[Int],
    distance: Double,
    topicId: Option[String] = None,
    institutionId: Option[String] = None
)

/** The compact context handed to the synthesis step.
  *
  * The rendering is fixed and ordered: a header that names vector similarity as the retrieval
  * method, a banner stating where exact facts actually come from, the query and model version, the
  * retrieval bookkeeping, then the items in the order the vector store returned them. Nothing in
  * this type or its rendering can be mistaken for a stored metric.
  *
  * `modelVersion` is the version the whole context is scoped to. It is one value, not one per item:
  * retrieval filters on that version and drops any hit whose metadata disagrees, so a context can
  * never mix vectors from two incomparable embedding spaces.
  *
  * @param droppedWithoutTextRef
  *   hits dropped because they lacked a usable identity or ordinary-S3 pointer
  * @param droppedOtherModelVersion
  *   hits dropped because their metadata `modelVersion` was missing or differed from the context's
  *   version, even though the query filter requested that version (a store may ignore a filter)
  * @param droppedSuperseded
  *   hits dropped because their vector key was superseded by a later write and a supersession
  *   ledger was supplied
  */
final case class SemanticContext(
    queryText: String,
    modelVersion: String,
    items: Vector[SemanticContextItem],
    droppedWithoutTextRef: Int,
    droppedOtherModelVersion: Int = 0,
    droppedSuperseded: Int = 0
) {

  /** Deterministic multi-line rendering, ending with exactly one newline. */
  def render: String = {
    val kept = if (items == null) Vector.empty else items.filter(item => item != null)
    val head = Vector(
      SemanticContext.Header,
      SemanticContext.ExactnessBanner,
      "query: " + String.valueOf(queryText),
      "modelVersion: " + String.valueOf(modelVersion),
      "items: " + kept.size.toString,
      "droppedWithoutTextRef: " + droppedWithoutTextRef.toString,
      "droppedOtherModelVersion: " + droppedOtherModelVersion.toString,
      "droppedSuperseded: " + droppedSuperseded.toString
    )
    (head ++ kept.map(SemanticContext.itemLine)).mkString("\n") + "\n"
  }
}

object SemanticContext {

  /** The fixed first line of a rendered context. */
  val Header: String =
    "Semantic context (retrieved by vector similarity; not a source of exact metrics)"

  /** The mandatory exactness banner. */
  val ExactnessBanner: String =
    "Exact counts, shortest paths, components and bridge metrics come from the graph and metric " +
      "stores, never from vector similarity."

  /** One item line, with the distance rendered to six decimal places under a root locale.
    *
    * `topic` and `institution` are appended only when the hit metadata carried them, so an item
    * that has no such identity renders exactly as before.
    */
  def itemLine(item: SemanticContextItem): String = {
    val base = "- [" + String.valueOf(item.documentType) + "] " + String.valueOf(item.entityId) +
      " distance=" + distanceText(item.distance) +
      " textRef=" + String.valueOf(item.textRef) +
      " textHash=" + String.valueOf(item.textHash) +
      " modelVersion=" + String.valueOf(item.modelVersion) +
      " years=" + yearsText(item.yearStart, item.yearEnd)
    base + optionalField("topic", item.topicId) + optionalField("institution", item.institutionId)
  }

  /** ` <name>=<value>` when the value is present and non-blank, otherwise the empty string. */
  private def optionalField(name: String, value: Option[String]): String =
    value match {
      case Some(text) if text != null && text.trim.nonEmpty => " " + name + "=" + text
      case _ => ""
    }

  /** Six decimal places, locale-independent. */
  def distanceText(distance: Double): String =
    String.format(java.util.Locale.ROOT, "%.6f", Double.box(distance))

  /** `a-b`, or `unknown` when the window is unknown. */
  def yearsText(start: Option[Int], end: Option[Int]): String =
    (start, end) match {
      case (Some(first), Some(last)) => first.toString + "-" + last.toString
      case (None, None) => "unknown"
      case (Some(first), None) => first.toString + "-unknown"
      case (None, Some(last)) => "unknown-" + last.toString
    }
}
