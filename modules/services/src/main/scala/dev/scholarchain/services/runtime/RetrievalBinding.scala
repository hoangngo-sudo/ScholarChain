package dev.scholarchain.services.runtime

import dev.scholarchain.rag.semantic.RetrievalService
import dev.scholarchain.storage.embedding.SemanticDocumentStore

/** The retrieval binding the AWS composition root builds, with the configuration it was built from.
  *
  * ## The index is a per-request field, not a pin
  *
  * [[dev.scholarchain.rag.semantic.RetrievalService]] is constructed with a vector store and a text
  * store only. The index travels in [[dev.scholarchain.rag.semantic.RetrievalRequest.index]] on
  * every call, because the correct index depends on the document type the workflow wants to
  * retrieve. This record therefore does not claim the service is pinned to [[defaultIndex]]; it
  * names the one index the binding treats as the deployment's anchor.
  *
  * ## Why the researcher-profile index is the anchor
  *
  * The production workflow adds a researcher-profile request to every plan that resolved a
  * researcher, and a generic descriptive question queries that index alone. It is also the one
  * index whose documents are long text, so it is the index whose retrieval actually exercises
  * [[documents]] and the rag bucket this record names. The other four versioned names are carried
  * by `s3Vectors.indexes` and are selected per request by the workflow, so the root must not choose
  * between them for a whole deployment.
  *
  * ## Redaction
  *
  * `datasetId`, `ragBucket` and `defaultIndex` are deployment topology, so `toString` renders none
  * of them; use the typed accessors.
  *
  * @param service
  *   the composed retrieval service, populated into `AwsPorts.retrieval`
  * @param documents
  *   the semantic text store the service resolves long text through
  * @param datasetId
  *   the `dataset.id` the text store and every object key are scoped to
  * @param ragBucket
  *   the `storage.ragBucket` ordinary-S3 semantic text is read from
  * @param defaultIndex
  *   the `s3Vectors.indexes.researchers` value the binding treats as its anchor index
  */
final case class RetrievalBinding(
    service: RetrievalService,
    documents: SemanticDocumentStore,
    datasetId: String,
    ragBucket: String,
    defaultIndex: String
) {

  /** A redacted rendering: the dataset id, bucket and index name are omitted. */
  override def toString: String = "RetrievalBinding(details=redacted)"
}
