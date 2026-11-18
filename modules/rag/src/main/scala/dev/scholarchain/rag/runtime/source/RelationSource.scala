package dev.scholarchain.rag.runtime.source

import java.nio.charset.StandardCharsets

import scala.util.control.NonFatal

import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

/** A typed failure of the NDJSON read path.
  *
  * The cases are deliberately disjoint so a caller can tell a relation the run never exported
  * ([[RelationError.MissingRelation]]) from one it exported with no rows
  * ([[RelationError.EmptyRelation]]) from a line the decoder refused
  * ([[RelationError.MalformedLine]]). None of them is a default value and none is a guess: a read
  * that fails produces no rows at all, so a downstream port cannot mistake a failure for a measured
  * absence.
  *
  * `message` is human-readable and never carries a secret, an ARN or an account id: a backend
  * failure is rendered as the storage error's case name only.
  */
sealed trait RelationError extends Product with Serializable {

  /** A human-readable description. Not a programmatic contract. */
  def message: String
}

object RelationError {

  /** The location a read would use cannot be used. */
  final case class InvalidLocation(detail: String) extends RelationError {
    def message: String = "read port location is unusable: " + detail
  }

  /** No NDJSON sibling for the relation exists under the run and version. */
  final case class MissingRelation(relation: String, runId: String, version: String)
      extends RelationError {
    def message: String =
      "relation '" + relation + "' has no ndjson sibling under run='" + runId + "' version='" +
        version + "'"
  }

  /** The relation exists but holds no row. */
  final case class EmptyRelation(relation: String, runId: String, version: String)
      extends RelationError {
    def message: String =
      "relation '" + relation + "' under run='" + runId + "' version='" + version +
        "' holds no row"
  }

  /** One line of one object is not a JSON object the row model can carry. */
  final case class MalformedLine(
      relation: String,
      file: String,
      line: Int,
      detail: String
  ) extends RelationError {
    def message: String =
      "malformed json in relation '" + relation + "' at " + file + " line " + line.toString +
        ": " + detail
  }

  /** A decoded row is missing a value the port contract requires. */
  final case class MalformedRow(relation: String, rowIndex: Int, detail: String)
      extends RelationError {
    def message: String =
      "malformed row in relation '" + relation + "' at row " + rowIndex.toString + ": " + detail
  }

  /** The blob store refused the read. `reason` is the storage error's case name only. */
  final case class BackendFailure(relation: String, reason: String) extends RelationError {
    def message: String = "relation '" + relation + "' could not be read: " + reason
  }
}

/** Where one run's exported relations live, and how to reach them.
  *
  * The keys are the layout `TableUploader` writes and `StorageKeys.s3ObjectKey` validates:
  * `<prefixRoot>/<dataset>/.../run=<runId>/v=<version>/<file>`. The segment immediately before
  * `run=<runId>` is the relation directory, so a relation can be selected from the key alone. `v`
  * may never be the mutable label `latest`: a key that can change meaning cannot prove what an
  * answer was derived from.
  *
  * A location is immutable and holds no open handle. It also carries no credential: the blob store
  * resolves those on its own first call.
  */
final case class ReadPortLocation(
    blobStore: BlobStore,
    bucket: String,
    prefixRoot: String,
    dataset: String,
    runId: String,
    version: String
) {

  /** Every reason this location cannot be used, in a fixed order. */
  def problems: Vector[String] = {
    val builder = Vector.newBuilder[String]
    if (blobStore == null) builder += "no blob store was supplied"
    if (blank(bucket)) builder += "bucket is blank"
    if (blank(dataset)) builder += "dataset is blank"
    if (blank(runId)) builder += "run id is blank"
    if (blank(version)) {
      builder += "object version is blank"
    } else if (version.equalsIgnoreCase(StorageKeys.ForbiddenVersion)) {
      builder += "object version may not be the mutable label '" + StorageKeys.ForbiddenVersion + "'"
    } else if (StorageKeys.requirePrefixPath(prefixRoot).isLeft) {
      builder += "prefix root is not a valid prefix path"
    }
    builder.result()
  }

  /** True when [[problems]] is empty. */
  def isUsable: Boolean = problems.isEmpty

  private def blank(value: String): Boolean = value == null || value.trim.isEmpty
}

object ReadPortLocation {

  /** The NDJSON extension `NdjsonSink` writes. */
  val NdjsonExtension: String = ".ndjson"
}

/** Reads one exported relation as rows, from a [[BlobStore]] rather than a filesystem.
  *
  * ## Why this is not `NdjsonRowSource`
  *
  * `dev.scholarchain.storage.source.NdjsonRowSource` reads a `java.nio.file.Path` and walks a
  * directory. The workflow ports read from a [[BlobStore]] (ordinary S3 in production), which has
  * no path and no directory walk; it has `list` and `get`. `NdjsonRowSource`'s decoder is private,
  * so it cannot be reused directly either. This reader therefore restates exactly that decoder's
  * rules and is tested against them:
  *
  *   - one JSON object per line, blank lines skipped, UTF-8;
  *   - `null` becomes [[StorageValue.NullValue]], a string [[StorageValue.Text]], a boolean
  *     [[StorageValue.Bool]], a whole number a `Long` [[StorageValue.Number]] and any other number
  *     a `BigDecimal` [[StorageValue.Number]];
  *   - a nested object becomes [[StorageValue.Record]];
  *   - an array is only accepted when every element is a string, and becomes
  *     [[StorageValue.TextList]]. Anything else is refused rather than stringified, because a
  *     stringified array silently changes the value's type.
  *
  * A refused line stops the whole read: the result is a [[RelationError.MalformedLine]] naming the
  * object and line, and no partial row set is returned.
  *
  * ## Relation selection
  *
  * `read(relation)` lists the location's `dataset` first; if that yields no sibling for the
  * relation and the dataset name differs from the relation name, it lists the relation name as the
  * dataset segment. Both layouts are recorded in the repository: `TableUploaderSpec` uploads a
  * table with the table name as the dataset segment, while a pipeline may keep one dataset segment
  * and nest the relation below it. The fallback is explicit and only runs when the first listing
  * matches nothing, so it cannot shadow a present relation.
  */
final class NdjsonRelationReader(location: ReadPortLocation) {

  import RelationError._

  /** Whether the location can be used at all. */
  def problems: Vector[String] =
    if (location == null) Vector("no read port location was supplied") else location.problems

  /** Read every row of `relation`, or one typed failure. */
  def read(relation: String): Either[RelationError, Vector[Row]] = {
    if (!problems.isEmpty) return Left(InvalidLocation(problems.mkString("; ")))
    if (relation == null || relation.trim.isEmpty) {
      return Left(InvalidLocation("relation name is blank"))
    }
    siblings(relation).flatMap { objects =>
      if (objects.isEmpty) {
        Left(MissingRelation(relation, location.runId, location.version))
      } else decodeAll(relation, objects)
    }
  }

  private def siblings(relation: String): Either[RelationError, Vector[ObjectRef]] =
    listUnder(location.dataset, relation).flatMap { primary =>
      val matched = primary.filter(ref => isSibling(ref.key, relation))
      if (matched.nonEmpty || location.dataset == relation) Right(matched)
      else listUnder(relation, relation).map(_.filter(ref => isSibling(ref.key, relation)))
    }

  private def listUnder(
      segment: String,
      relation: String
  ): Either[RelationError, Vector[ObjectRef]] =
    location.blobStore.list(location.bucket, location.prefixRoot, segment) match {
      case Left(error) => Left(BackendFailure(relation, error.productPrefix))
      case Right(refs) => Right(refs)
    }

  private def isSibling(key: String, relation: String): Boolean = {
    val segments = key.split("/", -1).toVector
    val fileName = segments.lastOption.getOrElse("")
    if (!key.endsWith(ReadPortLocation.NdjsonExtension)) false
    else if (fileName.startsWith("_") || fileName.startsWith(".")) false
    else {
      val runMarker = "run=" + location.runId
      val versionMarker = "v=" + location.version
      val index = segments.indexOf(runMarker)
      index > 0 && index + 1 < segments.size &&
      segments(index - 1) == relation && segments(index + 1) == versionMarker
    }
  }

  private def decodeAll(
      relation: String,
      objects: Vector[ObjectRef]
  ): Either[RelationError, Vector[Row]] = {
    val rows = Vector.newBuilder[Row]
    var failure: Option[RelationError] = None
    objects.foreach { ref =>
      if (failure.isEmpty) {
        readObject(ref, relation) match {
          case Left(error) => failure = Some(error)
          case Right(parsed) => rows ++= parsed
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None =>
        val all = rows.result()
        if (all.isEmpty) Left(EmptyRelation(relation, location.runId, location.version))
        else Right(all)
    }
  }

  private def readObject(ref: ObjectRef, relation: String): Either[RelationError, Vector[Row]] =
    location.blobStore.get(ObjectRef(location.bucket, ref.key, ref.version)) match {
      case Left(error) => Left(BackendFailure(relation, error.productPrefix))
      case Right(bytes) => decode(relation, ref.key, bytes)
    }

  private def decode(
      relation: String,
      key: String,
      bytes: Array[Byte]
  ): Either[RelationError, Vector[Row]] = {
    val fileName = key.split("/", -1).lastOption.getOrElse(key)
    val lines = new String(bytes, StandardCharsets.UTF_8).split("\n", -1).toVector
    val rows = Vector.newBuilder[Row]
    var failure: Option[RelationError] = None
    lines.zipWithIndex.foreach { case (line, offset) =>
      val trimmed = line.trim
      if (failure.isEmpty && trimmed.nonEmpty) {
        val parsed =
          try Right(ujson.read(trimmed))
          catch {
            case NonFatal(error) =>
              Left(
                MalformedLine(relation, fileName, offset + 1, "not valid json: " + error.getMessage)
              )
          }
        parsed match {
          case Left(error) => failure = Some(error)
          case Right(obj: ujson.Obj) =>
            fromObject(obj) match {
              case Left(detail) =>
                failure = Some(MalformedLine(relation, fileName, offset + 1, detail))
              case Right(row) => rows += row
            }
          case Right(other) =>
            failure = Some(
              MalformedLine(
                relation,
                fileName,
                offset + 1,
                "expected a JSON object, found " + other.getClass.getSimpleName
              )
            )
        }
      }
    }
    failure.toLeft(rows.result())
  }

  private def fromObject(obj: ujson.Obj): Either[String, Row] = {
    val fields = Vector.newBuilder[(String, StorageValue)]
    var failure: Option[String] = None
    obj.value.foreach { case (name, json) =>
      if (failure.isEmpty) {
        toValue(json) match {
          case Left(detail) => failure = Some("field '" + name + "': " + detail)
          case Right(value) => fields += (name -> value)
        }
      }
    }
    failure.toLeft(Row(fields.result()))
  }

  private def toValue(json: ujson.Value): Either[String, StorageValue] = json match {
    case ujson.Null => Right(StorageValue.NullValue)
    case ujson.Str(text) => Right(StorageValue.Text(text))
    case ujson.Bool(flag) => Right(StorageValue.Bool(flag))
    case ujson.Num(number) =>
      if (number.isWhole && number >= Long.MinValue.toDouble && number <= Long.MaxValue.toDouble)
        Right(StorageValue.Number(BigDecimal(number.toLong)))
      else Right(StorageValue.Number(BigDecimal(number.toString)))
    case obj: ujson.Obj => fromObject(obj).map(fields => StorageValue.Record(fields.fields))
    case arr: ujson.Arr =>
      val texts = arr.value.collect { case ujson.Str(text) => text }.toVector
      if (texts.size == arr.value.size) Right(StorageValue.TextList(texts))
      else Left("arrays must contain only strings to map to TextList")
  }
}
