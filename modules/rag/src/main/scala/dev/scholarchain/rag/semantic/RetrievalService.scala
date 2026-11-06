package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.embedding.SupersessionLedger
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.port.VectorStore
import dev.scholarchain.storage.s3vectors.IndexDefinition
import dev.scholarchain.storage.s3vectors.VectorIndexSchema

/** One retrieval request.
  *
  * `filter` is the flat metadata filter the index declares, expressed as name/value pairs so this
  * module never invents a filter language. `topK` is the number of hits the vector store may
  * return; retrieval maps every hit it can honestly resolve and counts the rest as dropped.
  *
  * @param queryText
  *   the natural-language query, embedded with the same model that built the index
  * @param index
  *   one of the five declared vector index names
  * @param topK
  *   maximum number of hits requested from the vector store; must be positive
  * @param filter
  *   flat metadata equality filter
  */
final case class RetrievalRequest(
    queryText: String,
    index: String,
    topK: Int,
    filter: Vector[(String, String)]
)

/** Retrieves semantic context from a vector index and resolves the stored text behind every hit.
  *
  * The service never recomputes a similarity score: `distance` is exactly the value the vector
  * store reported. It also never fabricates an identity: a hit is kept only when its document type
  * maps to a declared entity kind, its identity attribute is present and agrees with the vector
  * key, its vector key validates and it carries the S3 pointer, text hash and model version the
  * gate requires. Everything else is counted in [[SemanticContext.droppedWithoutTextRef]].
  *
  * ## One embedding model version per context
  *
  * Every query is scoped to `model.version.id` by a `modelVersion` metadata filter. Because a store
  * may ignore a filter, the returned hits are also re-checked in process: a hit whose metadata
  * `modelVersion` is missing or different is dropped and counted in
  * [[SemanticContext.droppedOtherModelVersion]]. Without that second check a mixed v1/v2 index
  * would return distances measured in two incomparable vector spaces under one claimed model
  * version.
  *
  * @param supersession
  *   optional supersession ledger; when supplied, a hit whose vector key was replaced by a later
  *   write is dropped and counted in [[SemanticContext.droppedSuperseded]]. Without it, replaced
  *   and replacement vectors are both returned, which is the disclosed fallback.
  *
  * ## Why retrieval may omit the ledger but ingestion may not
  *
  * Retrieval stays usable without a ledger: a reader with no ledger still gets evidence, and
  * [[SemanticContext.droppedSuperseded]] is then `0` — a deliberate zero, not a measurement. That
  * zero can only be trusted when the ingestion run that wrote the vectors recorded supersessions,
  * which is why [[SemanticIngestionPipeline.run]] requires a ledger and this class does not.
  *
  * Without a ledger a caller can still spot a superseded item itself: the pipeline writes one
  * vector per distinct text, so a later edit of the same entity produces a different `textHash`.
  * Comparing an item's [[SemanticContextItem.textHash]] with the hash of the text [[fetchText]]
  * returns detects that the cited text no longer matches the vector, which is why `fetchText`
  * re-verifies the stored hash rather than trusting the pointer.
  */
final class RetrievalService(
    vectors: VectorStore,
    textStore: SemanticDocumentStore,
    supersession: Option[SupersessionLedger] = None
) {

  private val supersessionLedger: Option[SupersessionLedger] = Option(supersession).flatten

  /** Embed `request.queryText`, query the index and map the hits to a [[SemanticContext]]. */
  def retrieve(
      model: EmbeddingModel,
      request: RetrievalRequest
  ): Either[SemanticError, SemanticContext] =
    for {
      checked <- validate(request)
      modelVersion <- modelVersionOf(model)
      definition <- VectorIndexSchema
        .byName(checked.index)
        .toRight(
          SemanticError.InvalidInput(
            "index",
            "unknown vector index '" + String.valueOf(checked.index) + "'"
          )
        )
      filter <- scopedFilter(checked.filter, modelVersion)
      superseded <- supersededKeys()
      embedding <- model.embed(checked.queryText)
      matches <- vectors
        .query(checked.index, embedding, checked.topK, filter)
        .left
        .map(SemanticError.StorageFailure.apply)
    } yield mappedContext(checked, definition, modelVersion, superseded, matches)

  /** Fetch the text behind `item` and prove it is the text the vector was built from.
    *
    * The stored SHA-256 is recomputed over the bytes read back, never over a re-rendered string. A
    * mismatch, a blank pointer or a storage failure is a typed retrieval error.
    */
  def fetchText(item: SemanticContextItem): Either[SemanticError, String] =
    if (item == null) Left(SemanticError.Retrieval("context item is null"))
    else
      textStore
        .verify(item.textRef, item.textHash)
        .left
        .map(error => SemanticError.Retrieval(error.message))
        .flatMap(_ =>
          textStore
            .get(item.textRef)
            .left
            .map(error => SemanticError.Retrieval(error.message))
        )

  private def validate(request: RetrievalRequest): Either[SemanticError, RetrievalRequest] =
    if (request == null)
      Left(SemanticError.InvalidInput("request", "retrieval request is null"))
    else if (blank(request.queryText))
      Left(SemanticError.InvalidInput("queryText", "must not be blank"))
    else if (blank(request.index))
      Left(SemanticError.InvalidInput("index", "must not be blank"))
    else if (request.topK <= 0)
      Left(
        SemanticError.InvalidInput("topK", "must be positive, found " + request.topK.toString)
      )
    else Right(request)

  private def modelVersionOf(model: EmbeddingModel): Either[SemanticError, String] =
    if (model == null || model.version == null || blank(model.version.id))
      Left(
        SemanticError.InvalidInput("modelVersion", "the embedding model has no usable version id")
      )
    else Right(model.version.id)

  /** Add the model-version equality filter, or refuse a caller filter that contradicts it.
    *
    * The filter is the store-side half of the model scoping. A caller filter that names a different
    * version is a contradiction, not a request to widen the search, so it is refused rather than
    * silently rewritten. A matching filter is kept exactly once.
    */
  private def scopedFilter(
      filter: Vector[(String, String)],
      modelVersion: String
  ): Either[SemanticError, Vector[(String, String)]] = {
    val supplied = if (filter == null) Vector.empty else filter
    supplied.find { case (name, _) => name == RetrievalService.ModelVersionKey } match {
      case Some((_, value)) if value != modelVersion =>
        Left(
          SemanticError.InvalidInput(
            RetrievalService.ModelVersionKey,
            "the filter requests model version '" + String.valueOf(value) +
              "' but retrieval is scoped to '" + modelVersion + "'"
          )
        )
      case Some(_) => Right(supplied)
      case None => Right(supplied :+ (RetrievalService.ModelVersionKey -> modelVersion))
    }
  }

  /** The superseded keys, or the empty set when no ledger was supplied. */
  private def supersededKeys(): Either[SemanticError, Set[String]] =
    supersessionLedger match {
      case None => Right(Set.empty[String])
      case Some(ledger) =>
        ledger.supersededKeys.left.map(error => SemanticError.StorageFailure(error): SemanticError)
    }

  /** Classify every hit once and build the context with all three drop counters.
    *
    * Precedence is fixed so a hit is counted in exactly one bucket: a hit from another model
    * version is not comparable at all, a superseded hit is stale but comparable, and the remaining
    * hits must still resolve to a usable identity and pointer.
    */
  private def mappedContext(
      request: RetrievalRequest,
      definition: IndexDefinition,
      modelVersion: String,
      superseded: Set[String],
      matches: Vector[VectorMatch]
  ): SemanticContext = {
    val items = Vector.newBuilder[SemanticContextItem]
    var droppedWithoutTextRef = 0
    var droppedOtherModelVersion = 0
    var droppedSuperseded = 0
    matches.foreach { hit =>
      if (hit == null || hit.metadata == null) droppedWithoutTextRef += 1
      else {
        val metadata = hit.metadata.toMap
        if (!metadata.get(RetrievalService.ModelVersionKey).filterNot(blank).contains(modelVersion))
          droppedOtherModelVersion += 1
        else if (superseded.contains(hit.key)) droppedSuperseded += 1
        else
          mapHit(hit, definition) match {
            case Some(item) => items += item
            case None => droppedWithoutTextRef += 1
          }
      }
    }
    SemanticContext(
      queryText = request.queryText,
      modelVersion = modelVersion,
      items = items.result(),
      droppedWithoutTextRef = droppedWithoutTextRef,
      droppedOtherModelVersion = droppedOtherModelVersion,
      droppedSuperseded = droppedSuperseded
    )
  }

  /** Map one hit, or `None` when it lacks a usable identity or ordinary-S3 pointer.
    *
    * `textRef` is read from the hit's flat metadata because [[VectorMatch]] carries no separate
    * pointer field. The field is therefore part of the write contract the pipeline honours; this
    * counter is documented as "hits without a usable S3 pointer", not merely "hits without a key".
    *
    * The vector key's entity kind and entity id must agree with the metadata identity. A key that
    * names one entity while the metadata names another is a contradiction, so the hit is dropped
    * rather than attributed to the wrong entity.
    */
  private def mapHit(
      hit: VectorMatch,
      definition: IndexDefinition
  ): Option[SemanticContextItem] =
    if (hit == null) None
    else {
      val metadata = if (hit.metadata == null) Map.empty[String, String] else hit.metadata.toMap
      val documentType = metadata.get("documentType").filterNot(blank)
      val textRef = metadata.get("textRef").filterNot(blank)
      val textHash = metadata.get("textHash").filterNot(blank)
      val modelVersion = metadata.get("modelVersion").filterNot(blank)
      for {
        dt <- documentType
        kind <- SemanticEntityKind.fromDocumentType(dt)
        _ <- if (kind.index == definition.name) Some(()) else None
        entityId <- metadata.get(kind.primaryIdAttribute).filterNot(blank)
        ref <- textRef
        hash <- textHash
        version <- modelVersion
        _ <- if (keyNamesEntity(hit.key, kind, entityId)) Some(()) else None
      } yield SemanticContextItem(
        vectorKey = hit.key,
        entityId = entityId,
        entityKind = kind.wireName,
        documentType = dt,
        textRef = ref,
        textHash = hash,
        modelVersion = version,
        yearStart = yearOf(metadata, "yearStart"),
        yearEnd = yearOf(metadata, "yearEnd"),
        distance = hit.distance,
        topicId = metadata.get("topicId").filterNot(blank),
        institutionId = metadata.get("institutionId").filterNot(blank)
      )
    }

  /** True when `vectorKey` parses and its kind and id segments equal the metadata identity. */
  private def keyNamesEntity(
      vectorKey: String,
      kind: SemanticEntityKind,
      entityId: String
  ): Boolean =
    StorageKeys.validateVectorKey(vectorKey).toOption.exists { checked =>
      val parts = checked.split(StorageKeys.Delimiter.toString, -1).toVector
      parts.size == 3 && parts(0) == kind.wireName && parts(1) == entityId
    }

  private def yearOf(metadata: Map[String, String], key: String): Option[Int] =
    metadata.get(key).flatMap(value => value.toIntOption)

  private def blank(value: String): Boolean = value == null || value.trim.isEmpty
}

object RetrievalService {

  /** The metadata key retrieval scopes every query to. */
  val ModelVersionKey: String = "modelVersion"
}
