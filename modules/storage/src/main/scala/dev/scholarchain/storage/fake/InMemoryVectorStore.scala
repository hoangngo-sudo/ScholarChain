package dev.scholarchain.storage.fake

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.port.VectorStore

/** An in-memory [[VectorStore]] for contract tests and local runs.
  *
  * It keeps one vector per stable key (so a reload overwrites, not duplicates) and answers a query
  * by Euclidean distance. It is a local verification double, not a claim about S3 Vectors' ranking
  * or latency.
  */
final class InMemoryVectorStore extends VectorStore {

  private val indexes = mutable.LinkedHashMap.empty[String, IndexSpec]
  private val vectors =
    mutable.LinkedHashMap.empty[String, mutable.LinkedHashMap[String, VectorRecord]]

  def vectorCount(index: String): Int = vectors.get(index).map(_.size).getOrElse(0)

  def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec] = {
    indexes.get(spec.name) match {
      case Some(existing) if existing.dimension != spec.dimension =>
        Left(
          StorageError.MalformedMetadata(
            spec.name,
            "index exists with dimension " + existing.dimension.toString
          )
        )
      case _ =>
        indexes.update(spec.name, spec)
        Right(spec)
    }
  }

  def describeIndex(name: String): Either[StorageError, Option[IndexSpec]] =
    Right(indexes.get(name))

  def upsert(
      index: String,
      records: Vector[VectorRecord]
  ): Either[StorageError, dev.scholarchain.storage.model.LoadResult] = {
    val store = vectors.getOrElseUpdate(index, mutable.LinkedHashMap.empty[String, VectorRecord])
    val rejected = Vector.newBuilder[dev.scholarchain.storage.model.RejectedRecord]
    var written = 0L
    records.foreach { record =>
      if (record.key.trim.isEmpty)
        rejected += dev.scholarchain.storage.model.RejectedRecord("row", "blank key")
      else {
        store.update(record.key, record)
        written += 1L
      }
    }
    val result = dev.scholarchain.storage.model.LoadResult(
      "s3-vectors",
      index,
      records.size.toLong,
      written,
      0L,
      rejected.result()
    )
    Right(result)
  }

  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]] =
    Right {
      vectors
        .get(index)
        .map(_.values.toVector)
        .getOrElse(Vector.empty)
        .filter { record =>
          filter.forall { case (name, value) =>
            record.metadata.exists { case (key, candidate) => key == name && candidate == value }
          }
        }
        .map(record =>
          VectorMatch(record.key, distance(record.embedding, embedding), record.metadata)
        )
        .sortBy(_.distance)
        .take(topK)
    }

  private def distance(left: Vector[Float], right: Vector[Float]): Double = {
    val length = math.min(left.size, right.size)
    var sum = 0.0
    var index = 0
    while (index < length) {
      val delta = left(index).toDouble - right(index).toDouble
      sum += delta * delta
      index += 1
    }
    math.sqrt(sum)
  }
}
