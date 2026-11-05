package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.LoadResult
import dev.scholarchain.storage.model.VectorRecord

/** A vector index definition: name, dimension and distance metric. */
final case class IndexSpec(name: String, dimension: Int, metric: String)

/** One query hit. */
final case class VectorMatch(key: String, distance: Double, metadata: Vector[(String, String)])

/** A vector store (S3 Vectors).
  *
  * The port separates index administration from vector writes and queries, because those are three
  * different failure surfaces: an index that does not exist, a batch that partly fails, and a query
  * whose filter is unsupported. `upsert` returns a [[LoadResult]] so writes, skips and rejected
  * vectors are counted and reconciled rather than assumed.
  */
trait VectorStore {

  /** Create the index if it does not exist; return the effective specification. */
  def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec]

  /** Describe an existing index, or `None`. */
  def describeIndex(name: String): Either[StorageError, Option[IndexSpec]]

  /** Upsert a batch, idempotently by stable vector key. */
  def upsert(index: String, records: Vector[VectorRecord]): Either[StorageError, LoadResult]

  /** Nearest-neighbour query with a flat metadata filter. */
  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]]
}
