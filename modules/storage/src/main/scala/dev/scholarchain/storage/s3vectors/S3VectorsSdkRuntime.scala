package dev.scholarchain.storage.s3vectors

import java.time.Duration

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.ConflictException
import software.amazon.awssdk.services.s3vectors.model.CreateIndexRequest
import software.amazon.awssdk.services.s3vectors.model.GetIndexRequest
import software.amazon.awssdk.services.s3vectors.model.GetIndexResponse
import software.amazon.awssdk.services.s3vectors.model.NotFoundException
import software.amazon.awssdk.services.s3vectors.model.PutInputVector
import software.amazon.awssdk.services.s3vectors.model.PutVectorsRequest
import software.amazon.awssdk.services.s3vectors.model.QueryOutputVector
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsRequest
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsResponse
import software.amazon.awssdk.services.s3vectors.model.VectorData

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.sdk.SdkCall

/** The real [[VectorIndexRuntime]] over the `s3vectors` SDK client.
  *
  * It takes an `S3VectorsClient` rather than building one, so constructing the runtime performs no
  * credential resolution and no network call. Only a gated or deployed path constructs a client
  * through [[S3VectorsSdkRuntime.buildClient]].
  *
  * Dimension is never assumed here: every request is checked against
  * [[StorageConfig.vectorDimension]], the single pinned value the configuration carries. An index
  * that already exists with a different dimension or metric is rejected rather than silently
  * bypassed. Writes are chunked by [[StorageConfig.batchSize]], so a caller cannot exceed the
  * adapter's configured batch bound even when it calls `putBatch` directly. The vector key and
  * metadata contracts are preserved: keys are validated with
  * [[dev.scholarchain.storage.ids.StorageKeys.validateVectorKey]], metadata is written as flat
  * short strings, and `textRef` is never folded into metadata because the pipeline already adds it
  * as an allowed metadata key when it has one.
  *
  * Every call carries a per-call timeout and a bounded retry for transient failures only. No method
  * throws.
  */
final class S3VectorsSdkRuntime(
    client: S3VectorsClient,
    config: StorageConfig,
    timeout: Duration = SdkCall.DefaultTimeout
) extends VectorIndexRuntime {

  private val storeName = "s3-vectors"
  private val effectiveTimeout = SdkCall.effectiveTimeout(timeout)

  def ensureIndex(index: String, dimension: Int, metric: String): Either[StorageError, Unit] =
    for {
      valid <- config.validated
      name <- requireName(index)
      checkedMetric <- requireMetric(metric)
      _ <- requirePinnedDimension(name, dimension, valid.vectorDimension)
      existing <- describeIndexAt(valid, name)
      _ <- existing match {
        case Some(spec) => requireCompatible(name, spec, dimension, checkedMetric)
        case None => createIndexAt(valid, name, dimension, checkedMetric)
      }
    } yield ()

  def describeIndex(index: String): Either[StorageError, Option[IndexSpec]] =
    for {
      valid <- config.validated
      name <- requireName(index)
      described <- describeIndexAt(valid, name)
    } yield described

  def putBatch(index: String, records: Vector[VectorRecord]): Either[StorageError, Unit] =
    for {
      valid <- config.validated
      name <- requireName(index)
      checked <- validateRecords(
        name,
        Option(records).getOrElse(Vector.empty),
        valid.vectorDimension
      )
      _ <- writeChunks(valid, name, checked)
    } yield ()

  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]] =
    for {
      valid <- config.validated
      name <- requireName(index)
      checkedEmbedding <- requireEmbedding(name, embedding, valid.vectorDimension)
      _ <- requireTopK(name, topK)
      checkedFilter <- requireFilter(name, Option(filter).getOrElse(Vector.empty))
      matches <- executeQuery(valid, name, checkedEmbedding, topK, checkedFilter)
    } yield matches

  private def describeIndexAt(
      valid: StorageConfig,
      index: String
  ): Either[StorageError, Option[IndexSpec]] = {
    val request = GetIndexRequest
      .builder()
      .vectorBucketName(valid.vectorBucket)
      .indexName(index)
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
      .build()
    SdkCall.attempt(valid.maxAttempts, valid.baseDelayMillis)(() =>
      client.getIndex(request)
    ) match {
      case Right(response) => specOf(index, response).map(Some(_))
      case Left(_: NotFoundException) => Right(None)
      case Left(error) => Left(SdkCall.failure(storeName, "get index '" + index + "'", error))
    }
  }

  private def specOf(
      requested: String,
      response: GetIndexResponse
  ): Either[StorageError, IndexSpec] = {
    val described = Option(response).flatMap(value => Option(value.index()))
    described match {
      case None =>
        Left(
          StorageError.MalformedMetadata(requested, "getIndex response carried no index")
        )
      case Some(index) =>
        val name = Option(index.indexName()).map(_.trim).filter(_.nonEmpty)
        val dimension = Option(index.dimension()).map(_.intValue()).filter(_ > 0)
        val metric = Option(index.distanceMetricAsString()).map(_.trim).filter(_.nonEmpty)
        (name, dimension, metric) match {
          case (Some(actualName), Some(actualDimension), Some(actualMetric)) =>
            Right(IndexSpec(actualName, actualDimension, actualMetric))
          case _ =>
            Left(
              StorageError.MalformedMetadata(
                requested,
                "getIndex response carried no index name, positive dimension or distance metric"
              )
            )
        }
    }
  }

  private def createIndexAt(
      valid: StorageConfig,
      index: String,
      dimension: Int,
      metric: String
  ): Either[StorageError, Unit] =
    SdkCall
      .guard(storeName, "createIndex request")(
        buildCreateIndexRequest(valid, index, dimension, metric)
      )
      .flatMap { request =>
        SdkCall.attempt(valid.maxAttempts, valid.baseDelayMillis)(() =>
          client.createIndex(request)
        ) match {
          case Right(_) => Right(())
          case Left(_: ConflictException) =>
            // Another writer created the index between the describe and the create. Accept it
            // only when it satisfies the requested contract; otherwise report the contradiction.
            describeIndexAt(valid, index).flatMap {
              case Some(existing) => requireCompatible(index, existing, dimension, metric)
              case None =>
                Left(
                  StorageError.BackendUnavailable(
                    storeName,
                    "create index '" + index + "' conflicted but the index cannot be described"
                  )
                )
            }
          case Left(error) =>
            Left(SdkCall.failure(storeName, "create index '" + index + "'", error))
        }
      }

  private def buildCreateIndexRequest(
      valid: StorageConfig,
      index: String,
      dimension: Int,
      metric: String
  ): CreateIndexRequest =
    CreateIndexRequest
      .builder()
      .vectorBucketName(valid.vectorBucket)
      .indexName(index)
      .dimension(Integer.valueOf(dimension))
      .distanceMetric(metric)
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
      .build()

  private def validateRecords(
      index: String,
      records: Vector[VectorRecord],
      dimension: Int
  ): Either[StorageError, Vector[VectorRecord]] = {
    val checked = records.map(record => validateRecord(index, record, dimension))
    checked.collectFirst { case Left(error) => Left(error) }.getOrElse(Right(records))
  }

  private def validateRecord(
      index: String,
      record: VectorRecord,
      dimension: Int
  ): Either[StorageError, Unit] =
    if (record == null) Left(StorageError.MalformedRow(index, "vector record is null"))
    else if (record.key == null || record.key.trim.isEmpty)
      Left(StorageError.IllegalIdentifier(String.valueOf(record.key), "vector key is blank"))
    else if (record.embedding == null || record.metadata == null)
      Left(
        StorageError.MalformedVectorMetadata(
          record.key,
          "embedding or metadata is null"
        )
      )
    else if (record.metadata.exists { case (name, value) => name == null || value == null })
      Left(
        StorageError.MalformedVectorMetadata(
          record.key,
          "metadata contains a null key or value"
        )
      )
    else
      StorageKeys.validateVectorKey(record.key).flatMap { _ =>
        val metrics = record.metadataProblems
        if (metrics.nonEmpty)
          Left(StorageError.MalformedVectorMetadata(record.key, metrics.mkString("; ")))
        else if (record.embedding.size != dimension)
          Left(
            StorageError.MalformedMetadata(
              index,
              "vector '" + record.key + "' has embedding length " +
                record.embedding.size.toString + ", index dimension is " + dimension.toString
            )
          )
        else Right(())
      }

  private def writeChunks(
      valid: StorageConfig,
      index: String,
      records: Vector[VectorRecord]
  ): Either[StorageError, Unit] = {
    val chunks = records.grouped(valid.batchSize).toVector
    var failure: Option[StorageError] = None
    var position = 0
    while (position < chunks.size && failure.isEmpty) {
      putChunk(valid, index, chunks(position)) match {
        case Left(error) => failure = Some(error)
        case Right(_) => ()
      }
      position += 1
    }
    failure.toLeft(())
  }

  private def putChunk(
      valid: StorageConfig,
      index: String,
      records: Vector[VectorRecord]
  ): Either[StorageError, Unit] =
    SdkCall
      .guard(storeName, "putVectors request")(buildPutVectorsRequest(valid, index, records))
      .flatMap { request =>
        SdkCall.attempt(valid.maxAttempts, valid.baseDelayMillis)(() =>
          client.putVectors(request)
        ) match {
          case Right(_) => Right(())
          case Left(_: NotFoundException) => Left(StorageError.MissingTable(index))
          case Left(error) =>
            Left(SdkCall.failure(storeName, "put vectors into '" + index + "'", error))
        }
      }

  private def buildPutVectorsRequest(
      valid: StorageConfig,
      index: String,
      records: Vector[VectorRecord]
  ): PutVectorsRequest =
    PutVectorsRequest
      .builder()
      .vectorBucketName(valid.vectorBucket)
      .indexName(index)
      .vectors(records.map(toInputVector).asJava)
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
      .build()

  private def toInputVector(record: VectorRecord): PutInputVector = {
    val builder =
      PutInputVector.builder().key(record.key).data(vectorData(record.embedding))
    if (record.metadata.nonEmpty) {
      builder.metadata(metadataDocument(record.metadata))
      ()
    }
    builder.build()
  }

  private def executeQuery(
      valid: StorageConfig,
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]] =
    SdkCall
      .guard(storeName, "queryVectors request")(
        buildQueryVectorsRequest(valid, index, embedding, topK, filter)
      )
      .flatMap { request =>
        SdkCall.attempt(valid.maxAttempts, valid.baseDelayMillis)(() =>
          client.queryVectors(request)
        ) match {
          case Right(response) => safe(matchesOf(index, response))
          case Left(_: NotFoundException) => Left(StorageError.MissingTable(index))
          case Left(error) =>
            Left(SdkCall.failure(storeName, "query index '" + index + "'", error))
        }
      }

  private def buildQueryVectorsRequest(
      valid: StorageConfig,
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): QueryVectorsRequest = {
    val builder = QueryVectorsRequest
      .builder()
      .vectorBucketName(valid.vectorBucket)
      .indexName(index)
      .queryVector(vectorData(embedding))
      .topK(Integer.valueOf(topK))
      .returnMetadata(java.lang.Boolean.TRUE)
      .returnDistance(java.lang.Boolean.TRUE)
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
    if (filter.nonEmpty) {
      builder.filter(filterDocument(filter))
      ()
    }
    builder.build()
  }

  private def matchesOf(
      index: String,
      response: QueryVectorsResponse
  ): Either[StorageError, Vector[VectorMatch]] = {
    val vectors = Option(response)
      .flatMap(value => Option(value.vectors()))
      .map(_.asScala.toVector)
      .getOrElse(Vector.empty)
    sequence(vectors.map(vector => matchOf(index, vector)))
  }

  private def matchOf(index: String, vector: QueryOutputVector): Either[StorageError, VectorMatch] =
    for {
      key <- Option(vector)
        .flatMap(value => Option(value.key()))
        .map(_.trim)
        .filter(_.nonEmpty)
        .toRight(StorageError.MalformedMetadata(index, "query result carried no vector key"))
      distance <- Option(vector.distance())
        .map(_.toDouble)
        .toRight(
          StorageError.MalformedMetadata(index, "query result '" + key + "' carried no distance")
        )
      metadata <- metadataOf(index, key, if (vector == null) null else vector.metadata())
    } yield VectorMatch(key, distance, metadata)

  private def metadataOf(
      index: String,
      key: String,
      document: Document
  ): Either[StorageError, Vector[(String, String)]] =
    if (document == null || document.isNull) Right(Vector.empty)
    else if (!document.isMap)
      Left(
        StorageError.MalformedMetadata(
          index,
          "query result '" + key + "' metadata is not an object"
        )
      )
    else {
      val entries = document.asMap().asScala.toVector.map { case (name, value) =>
        if (value == null || value.isNull)
          Left(
            StorageError.MalformedMetadata(
              index,
              "query result '" + key + "' metadata '" + name + "' is null"
            )
          )
        else if (value.isString) Right(name -> value.asString())
        else if (value.isNumber) Right(name -> value.asNumber().stringValue())
        else if (value.isBoolean) Right(name -> value.asBoolean().toString)
        else
          Left(
            StorageError.MalformedMetadata(
              index,
              "query result '" + key + "' metadata '" + name + "' is not a scalar"
            )
          )
      }
      sequence(entries)
    }

  private def vectorData(embedding: Vector[Float]): VectorData =
    VectorData.fromFloat32(embedding.map(value => java.lang.Float.valueOf(value)).asJava)

  private def metadataDocument(metadata: Vector[(String, String)]): Document = {
    val map = new java.util.LinkedHashMap[String, Document]()
    metadata.foreach { case (name, value) =>
      map.put(name, Document.fromString(value))
      ()
    }
    Document.fromMap(map)
  }

  /** The S3 Vectors filter document for a flat equality filter.
    *
    * One condition is sent as `{"key": "value"}`. Several are sent as
    * `{"$and": [{"key": {"$eq": "value"}}, ...]}`: S3 Vectors refuses a document with more than one
    * top-level field with `ValidationException: Invalid filter`. Found in the Phase 16 live
    * evaluation, where every researcher query carries `researcherId` plus the `modelVersion` scope
    * that `RetrievalService` adds, so no semantic evidence was ever returned; confirmed against the
    * live index with the AWS CLI (two top-level fields refused, the `$and` form accepted).
    */
  private[s3vectors] def filterDocument(filter: Vector[(String, String)]): Document =
    if (filter.size == 1) {
      val (name, value) = filter.head
      Document.fromMap(java.util.Collections.singletonMap(name, Document.fromString(value)))
    } else {
      val conditions = new java.util.ArrayList[Document]()
      filter.foreach { case (name, value) =>
        val eq = java.util.Collections.singletonMap("$eq", Document.fromString(value))
        conditions.add(
          Document.fromMap(java.util.Collections.singletonMap(name, Document.fromMap(eq)))
        )
        ()
      }
      Document.fromMap(java.util.Collections.singletonMap("$and", Document.fromList(conditions)))
    }

  private def requireName(value: String): Either[StorageError, String] =
    Option(value)
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(StorageError.IllegalIdentifier(String.valueOf(value), "index name is blank"))

  private def requireMetric(value: String): Either[StorageError, String] =
    Option(value)
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(
        StorageError.InvalidConfiguration(Vector("vector index metric is blank"))
      )

  private def requirePinnedDimension(
      index: String,
      requested: Int,
      pinned: Int
  ): Either[StorageError, Unit] =
    if (requested == pinned) Right(())
    else
      Left(
        StorageError.InvalidConfiguration(
          Vector(
            "index '" + index + "' requests dimension " + requested.toString +
              " but configuration pins " + pinned.toString
          )
        )
      )

  private def requireCompatible(
      index: String,
      existing: IndexSpec,
      dimension: Int,
      metric: String
  ): Either[StorageError, Unit] =
    if (existing.dimension != dimension)
      Left(
        StorageError.MalformedMetadata(
          index,
          "index exists with dimension " + existing.dimension.toString +
            ", requested " + dimension.toString
        )
      )
    else if (!existing.metric.equalsIgnoreCase(metric))
      Left(
        StorageError.MalformedMetadata(
          index,
          "index exists with metric '" + existing.metric + "', requested '" + metric + "'"
        )
      )
    else Right(())

  private def requireEmbedding(
      index: String,
      embedding: Vector[Float],
      dimension: Int
  ): Either[StorageError, Vector[Float]] = {
    val checked = Option(embedding).getOrElse(Vector.empty)
    if (checked.isEmpty)
      Left(StorageError.MalformedMetadata(index, "query embedding is empty"))
    else if (checked.size != dimension)
      Left(
        StorageError.MalformedMetadata(
          index,
          "query embedding has length " + checked.size.toString +
            ", index dimension is " + dimension.toString
        )
      )
    else Right(checked)
  }

  private def requireTopK(index: String, topK: Int): Either[StorageError, Unit] =
    if (topK >= 1) Right(())
    else
      Left(
        StorageError.MalformedMetadata(index, "topK must be positive, found " + topK.toString)
      )

  private def requireFilter(
      index: String,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[(String, String)]] =
    if (filter.exists { case (name, _) => name == null || name.trim.isEmpty })
      Left(StorageError.MalformedMetadata(index, "filter contains a blank metadata key"))
    else if (filter.map(_._1).distinct.size != filter.size)
      Left(StorageError.MalformedMetadata(index, "filter repeats a metadata key"))
    else if (filter.exists { case (_, value) => value == null })
      Left(StorageError.MalformedMetadata(index, "filter contains a null metadata value"))
    else Right(filter)

  private def sequence[A](
      values: Vector[Either[StorageError, A]]
  ): Either[StorageError, Vector[A]] =
    values.collectFirst { case Left(error) => Left(error) }.getOrElse {
      Right(values.collect { case Right(value) => value })
    }

  private def safe[A](body: => Either[StorageError, A]): Either[StorageError, A] =
    try body
    catch {
      case NonFatal(error) =>
        Left(
          StorageError.MalformedMetadata(
            storeName,
            "failed to read query response: " + error.getClass.getSimpleName
          )
        )
    }
}

object S3VectorsSdkRuntime {

  /** The default per-call timeout for a runtime constructed without an explicit one. */
  val DefaultTimeout: Duration = SdkCall.DefaultTimeout

  /** Build a client for the configured region using the SDK default credential chain.
    *
    * Only a gated or deployed path calls this. The region comes from configuration; no region is
    * hardcoded and no credential is read here.
    */
  def buildClient(region: String): S3VectorsClient =
    S3VectorsClient.builder().region(Region.of(region)).build()
}
