package dev.scholarchain.storage.neptune

import java.time.Duration

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryRequest
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryResponse
import software.amazon.awssdk.services.neptunedata.model.Format
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobRequest
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobResponse

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.sdk.SdkCall

/** The real [[NeptuneRuntime]] over the `neptunedata` SDK client.
  *
  * It takes a `NeptunedataClient` rather than building one, so constructing the runtime performs
  * **no** credential resolution and **no** network call. Only a gated or deployed path constructs a
  * client through [[NeptuneSdkRuntime.buildClient]]; local tests script the client interface.
  *
  * `startBulkLoad` sends the loader source, `csv` format, the caller's update strategy as the
  * loader mode, [[StorageConfig.region]] as the S3 bucket region and `loaderRoleArn` as the IAM
  * role. The role ARN is a constructor argument supplied by the caller from environment or Secrets
  * Manager; no ARN, account id or credential literal exists in this source. The loader job name has
  * no wire field in `StartLoaderJobRequest`, so it is used only to label failures.
  *
  * Every call carries a per-call timeout and a bounded retry for transient failures only. No method
  * throws: an SDK failure becomes [[StorageError.BackendUnavailable]] and a response that violates
  * the contract becomes [[StorageError.MalformedMetadata]] or [[StorageError.MalformedRow]].
  */
final class NeptuneSdkRuntime(
    client: NeptunedataClient,
    config: StorageConfig,
    loaderRoleArn: String,
    timeout: Duration = SdkCall.DefaultTimeout
) extends NeptuneRuntime {

  private val storeName = "neptune"
  private val effectiveTimeout = SdkCall.effectiveTimeout(timeout)

  def startBulkLoad(
      jobName: String,
      s3Url: String,
      updateStrategy: String
  ): Either[StorageError, String] =
    for {
      valid <- config.validated
      checkedJob <- requireText(jobName, "loader job name")
      source <- requireLoaderSource(s3Url)
      strategy <- requireText(updateStrategy, "update strategy")
      role <- requireLoaderRole()
      response <- executeStartLoader(valid, checkedJob, source, strategy, role)
      loadId <- loadIdOf(response)
    } yield loadId

  def query(
      cypher: String,
      params: Map[String, StorageValue]
  ): Either[StorageError, Vector[Row]] =
    for {
      valid <- config.validated
      checkedQuery <- requireText(cypher, "openCypher query")
      rows <- executeQuery(valid, checkedQuery, Option(params).getOrElse(Map.empty))
    } yield rows

  private def executeStartLoader(
      valid: StorageConfig,
      jobName: String,
      source: String,
      updateStrategy: String,
      role: String
  ): Either[StorageError, StartLoaderJobResponse] =
    SdkCall
      .guard(storeName, "startLoaderJob request")(
        buildStartLoaderRequest(valid, source, updateStrategy, role)
      )
      .flatMap { request =>
        SdkCall
          .attempt(valid.maxAttempts, valid.baseDelayMillis)(() => client.startLoaderJob(request))
          .left
          .map(error => SdkCall.failure(storeName, "start loader job '" + jobName + "'", error))
      }

  private def buildStartLoaderRequest(
      valid: StorageConfig,
      source: String,
      updateStrategy: String,
      role: String
  ): StartLoaderJobRequest =
    StartLoaderJobRequest
      .builder()
      .source(source)
      .format(Format.CSV)
      .mode(updateStrategy)
      .s3BucketRegion(valid.region)
      .iamRoleArn(role)
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
      .build()

  private def executeQuery(
      valid: StorageConfig,
      cypher: String,
      params: Map[String, StorageValue]
  ): Either[StorageError, Vector[Row]] =
    SdkCall
      .guard(storeName, "openCypher request")(buildQueryRequest(cypher, params))
      .flatMap { request =>
        SdkCall
          .attempt(valid.maxAttempts, valid.baseDelayMillis)(() =>
            client.executeOpenCypherQuery(request)
          )
          .left
          .map(error => SdkCall.failure(storeName, "execute openCypher query", error))
          .flatMap(response => safe(rowsOf(response)))
      }

  private def buildQueryRequest(
      cypher: String,
      params: Map[String, StorageValue]
  ): ExecuteOpenCypherQueryRequest =
    ExecuteOpenCypherQueryRequest
      .builder()
      .openCypherQuery(cypher)
      .parameters(NeptuneQueryJson.render(params))
      .overrideConfiguration(SdkCall.timeouts(effectiveTimeout))
      .build()

  private def loadIdOf(response: StartLoaderJobResponse): Either[StorageError, String] =
    Option(response)
      .flatMap(value => Option(value.payload()))
      .flatMap(payload => Option(payload.get("loadId")))
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(
        StorageError.MalformedMetadata(storeName, "startLoaderJob response carried no loadId")
      )

  private def rowsOf(response: ExecuteOpenCypherQueryResponse): Either[StorageError, Vector[Row]] =
    Option(response).flatMap(value => Option(value.results())) match {
      case None =>
        Left(StorageError.MalformedMetadata(storeName, "openCypher response carried no results"))
      case Some(document) =>
        resultEntries(document).flatMap { entries =>
          sequence(entries.zipWithIndex.map { case (entry, offset) => rowOf(entry, offset) })
        }
    }

  private def resultEntries(document: Document): Either[StorageError, Vector[Document]] = {
    val listDocument =
      if (document.isList) Right(document)
      else if (document.isMap)
        Option(document.asMap().get("results")).toRight(
          StorageError.MalformedMetadata(
            storeName,
            "openCypher response carried no 'results' array"
          )
        )
      else
        Left(
          StorageError.MalformedMetadata(
            storeName,
            "openCypher response is neither an object nor an array"
          )
        )
    listDocument.flatMap { list =>
      if (list.isList) Right(list.asList().asScala.toVector)
      else
        Left(StorageError.MalformedMetadata(storeName, "openCypher 'results' is not an array"))
    }
  }

  private def rowOf(entry: Document, offset: Int): Either[StorageError, Row] = {
    val label = "result " + offset.toString
    if (entry == null || !entry.isMap)
      Left(StorageError.MalformedRow(storeName, label + " is not an object"))
    else
      fieldsOf(entry).left
        .map(detail => StorageError.MalformedRow(storeName, label + " " + detail))
        .map(Row(_))
  }

  private def fieldsOf(document: Document): Either[String, Vector[(String, StorageValue)]] = {
    val pairs = document.asMap().asScala.toVector.map { case (name, value) =>
      toStorageValue(value).map(name -> _)
    }
    sequenceStrings(pairs)
  }

  private def toStorageValue(document: Document): Either[String, StorageValue] =
    if (document == null || document.isNull) Right(StorageValue.NullValue)
    else if (document.isString) Right(StorageValue.Text(document.asString()))
    else if (document.isBoolean) Right(StorageValue.Bool(document.asBoolean()))
    else if (document.isNumber) Right(StorageValue.Number(document.asNumber().bigDecimalValue()))
    else if (document.isMap) fieldsOf(document).map(StorageValue.Record(_))
    else if (document.isList) textListOf(document)
    else Left("carries a value the storage model cannot represent")

  private def textListOf(document: Document): Either[String, StorageValue] =
    sequenceStrings(document.asList().asScala.toVector.map { item =>
      if (item != null && item.isString) Right(item.asString())
      else Left("carries a list with a non-text element")
    }).map(StorageValue.TextList(_))

  private def sequence[A](
      values: Vector[Either[StorageError, A]]
  ): Either[StorageError, Vector[A]] =
    values.collectFirst { case Left(error) => Left(error) }.getOrElse {
      Right(values.collect { case Right(value) => value })
    }

  private def sequenceStrings[A](values: Vector[Either[String, A]]): Either[String, Vector[A]] =
    values.collectFirst { case Left(error) => Left(error) }.getOrElse {
      Right(values.collect { case Right(value) => value })
    }

  private def requireText(value: String, label: String): Either[StorageError, String] =
    Option(value)
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(StorageError.IllegalIdentifier(String.valueOf(value), label + " is blank"))

  private def requireLoaderSource(value: String): Either[StorageError, String] =
    requireText(value, "loader source").flatMap { source =>
      if (source.startsWith("s3://")) Right(source)
      else
        Left(
          StorageError.IllegalIdentifier(source, "loader source must be an s3:// URL")
        )
    }

  private def requireLoaderRole(): Either[StorageError, String] =
    Option(loaderRoleArn)
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(
        StorageError.InvalidConfiguration(Vector("neptune loader role ARN is blank"))
      )

  private def safe[A](body: => Either[StorageError, A]): Either[StorageError, A] =
    try body
    catch {
      case NonFatal(error) =>
        Left(
          StorageError.MalformedMetadata(
            storeName,
            "failed to read openCypher response: " + error.getClass.getSimpleName
          )
        )
    }
}

object NeptuneSdkRuntime {

  /** The default per-call timeout for a runtime constructed without an explicit one. */
  val DefaultTimeout: Duration = SdkCall.DefaultTimeout

  /** Build a client for the configured region using the SDK default credential chain.
    *
    * Only a gated or deployed path calls this. The region comes from configuration; no region is
    * hardcoded and no credential is read here.
    */
  def buildClient(region: String, endpoint: String, port: Int): NeptunedataClient =
    NeptunedataClient
      .builder()
      .region(Region.of(region))
      .endpointOverride(endpointUri(endpoint, port))
      .build()

  /** The cluster's own HTTPS endpoint. `neptunedata` has no usable regional default: a Neptune
    * cluster is reached only at its cluster endpoint and port, so a client built without an
    * override resolves a host that does not exist (`UnknownHostException`, found in the Phase 16
    * live evaluation, `experiments/evaluation/raw/phase16-eval-001/`). A blank endpoint or a port
    * outside 1..65535 is refused here rather than sent.
    */
  def endpointUri(endpoint: String, port: Int): java.net.URI = {
    val host = Option(endpoint).map(_.trim).getOrElse("")
    require(host.nonEmpty, "a Neptune cluster endpoint is required")
    require(
      !host.contains("://") && !host.contains("/"),
      "the Neptune endpoint must be a host name"
    )
    require(port >= 1 && port <= 65535, "the Neptune port must be between 1 and 65535")
    java.net.URI.create("https://" + host + ":" + port.toString)
  }
}

/** Renders openCypher parameters as the JSON object the `parameters` field expects.
  *
  * Numbers are written with `BigDecimal.toPlainString` rather than through a `Double`, so an
  * integer parameter read from CSV cannot drift. Object keys are sorted so the rendered string is
  * deterministic. Strings are escaped by uPickle, which `core` already provides.
  */
private[neptune] object NeptuneQueryJson {

  def render(params: Map[String, StorageValue]): String = {
    val fields = params.toVector.sortBy(_._1).map { case (name, value) =>
      ujson.Str(name).render() + ":" + valueJson(value)
    }
    fields.mkString("{", ",", "}")
  }

  private def valueJson(value: StorageValue): String = value match {
    case StorageValue.NullValue => "null"
    case StorageValue.Text(text) => ujson.Str(text).render()
    case StorageValue.Number(number) => number.bigDecimal.toPlainString
    case StorageValue.Bool(flag) => flag.toString
    case StorageValue.TextList(values) =>
      values.map(text => ujson.Str(text).render()).mkString("[", ",", "]")
    case StorageValue.Record(fields) =>
      fields
        .sortBy(_._1)
        .map { case (name, nested) =>
          ujson.Str(name).render() + ":" + valueJson(nested)
        }
        .mkString("{", ",", "}")
  }
}
