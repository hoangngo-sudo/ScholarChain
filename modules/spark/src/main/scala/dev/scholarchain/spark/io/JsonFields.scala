package dev.scholarchain.spark.io

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.entityresolution.input.Phase4Wire
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.spark.model.ProvenanceRef

/** Strict field accessors shared by the Spark-local decoders.
  *
  * The parsing rules are the repository's, not new ones: [[StrictJson]] rejects trailing content,
  * duplicate keys and malformed numbers, and every decoder closes its schema so a field this
  * version does not define is refused rather than ignored. Only the error type differs - the Spark
  * decoders report a plain message because the caller wraps it in a [[Reject]] that already carries
  * the entity, the file and the line number.
  */
private[io] object JsonFields {

  type Fields = Vector[(String, JsonValue)]

  /** The only wire schema version these decoders read. */
  val WireSchemaVersion: String = Phase4Wire.WireSchemaVersion

  private val ProvenanceFields: Vector[String] = Vector(
    "sourceName",
    "sourceRecordId",
    "snapshotId",
    "snapshotDate",
    "pipelineRunId",
    "retrievedAtUtc",
    "transformVersion",
    "checksum"
  )

  /** Parse one line into an object's fields. */
  def fieldsOf(line: String, path: String): Either[String, Fields] =
    StrictJson.parse(line) match {
      case Left(error) => Left(error.message)
      case Right(value) =>
        StrictJson.Shape.asObject(value, path) match {
          case Left(error) => Left(error.message)
          case Right(fields) => Right(fields)
        }
    }

  /** Refuse any key outside `allowed`. */
  def close(fields: Fields, allowed: Vector[String], path: String): Either[String, Unit] =
    StrictJson.Shape.rejectUnknownKeys(fields, allowed, path) match {
      case Left(error) => Left(error.message)
      case Right(_) => Right(())
    }

  /** A required string field. */
  def requiredString(fields: Fields, name: String, path: String): Either[String, String] =
    optionalString(fields, name, path) match {
      case Left(error) => Left(error)
      case Right(Some(text)) => Right(text)
      case Right(None) => Left(at(path, name) + ": missing field")
    }

  /** An optional string field; an explicit `null` reads as absent. */
  def optionalString(fields: Fields, name: String, path: String): Either[String, Option[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asString(value, at(path, name)) match {
          case Left(error) => Left(error.message)
          case Right(text) => Right(Some(text))
        }
    }

  /** A required string field that must not be blank, used for stable ids. */
  def requiredId(fields: Fields, name: String, path: String): Either[String, String] =
    requiredString(fields, name, path) match {
      case Left(error) => Left(error)
      case Right(text) =>
        if (text.trim.isEmpty) Left(at(path, name) + ": blank stable id")
        else Right(text)
    }

  /** An optional 32-bit integer field; an explicit `null` reads as absent. */
  def optionalInt(fields: Fields, name: String, path: String): Either[String, Option[Int]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asNumber(value, at(path, name)) match {
          case Left(error) => Left(error.message)
          case Right(number) => intValue(number, at(path, name)).map(Some(_))
        }
    }

  /** A required 32-bit integer field. */
  def requiredInt(fields: Fields, name: String, path: String): Either[String, Int] =
    optionalInt(fields, name, path) match {
      case Left(error) => Left(error)
      case Right(Some(value)) => Right(value)
      case Right(None) => Left(at(path, name) + ": missing field")
    }

  /** A required finite number field. */
  def requiredDouble(fields: Fields, name: String, path: String): Either[String, Double] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(at(path, name) + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asNumber(value, at(path, name)) match {
          case Left(error) => Left(error.message)
          case Right(number) => Right(number)
        }
    }

  /** A required boolean field. */
  def requiredBoolean(fields: Fields, name: String, path: String): Either[String, Boolean] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(at(path, name) + ": missing field")
      case Some(JsonValue.JBool(flag)) => Right(flag)
      case Some(_) => Left(at(path, name) + ": expected a boolean")
    }

  /** An array of strings; absent and `null` both read as empty. */
  def stringArray(fields: Fields, name: String, path: String): Either[String, Vector[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(Vector.empty[String])
      case Some(JsonValue.JNull) => Right(Vector.empty[String])
      case Some(value) =>
        StrictJson.Shape.asArray(value, at(path, name)) match {
          case Left(error) => Left(error.message)
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[String] = None
            while (index < values.length && failure.isEmpty) {
              val itemPath = at(path, name) + "[" + index.toString + "]"
              StrictJson.Shape.asString(values(index), itemPath) match {
                case Left(error) => failure = Some(error.message)
                case Right(text) => val _ = builder += text
              }
              index += 1
            }
            failure match {
              case Some(error) => Left(error)
              case None => Right(builder.result())
            }
        }
    }

  /** The `name` member of each object in an array of objects, keeping document order.
    *
    * Each entry is closed against `allowed`, so an array element carrying an undeclared field is
    * refused like any other unknown key.
    */
  def objectNames(
      fields: Fields,
      name: String,
      allowed: Vector[String],
      path: String
  ): Either[String, Vector[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(at(path, name) + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asArray(value, at(path, name)) match {
          case Left(error) => Left(error.message)
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[String] = None
            while (index < values.length && failure.isEmpty) {
              val itemPath = at(path, name) + "[" + index.toString + "]"
              StrictJson.Shape.asObject(values(index), itemPath) match {
                case Left(error) => failure = Some(error.message)
                case Right(entries) =>
                  close(entries, allowed, itemPath) match {
                    case Left(error) => failure = Some(error)
                    case Right(_) =>
                      requiredString(entries, "name", itemPath) match {
                        case Left(error) => failure = Some(error)
                        case Right(text) => val _ = builder += text
                      }
                  }
              }
              index += 1
            }
            failure match {
              case Some(error) => Left(error)
              case None => Right(builder.result())
            }
        }
    }

  /** The wire schema version, which must be exactly the one this adapter reads. */
  def schemaVersion(fields: Fields, path: String): Either[String, String] =
    requiredString(fields, "schemaVersion", path) match {
      case Left(error) => Left(error)
      case Right(raw) =>
        if (raw == WireSchemaVersion) Right(raw)
        else {
          Left(
            at(path, "schemaVersion") + ": unsupported wire schema " + raw +
              ", this adapter reads " + WireSchemaVersion
          )
        }
    }

  /** The `wireVersion` of a Phase 5 record, which must be exactly the version this adapter reads.
    */
  def wireVersion(fields: Fields, path: String): Either[String, String] =
    requiredString(fields, "wireVersion", path) match {
      case Left(error) => Left(error)
      case Right(raw) =>
        if (raw == WireSchemaVersion) Right(raw)
        else {
          Left(
            at(path, "wireVersion") + ": unsupported wire version " + raw +
              ", this adapter reads " + WireSchemaVersion
          )
        }
    }

  /** A source code that must be one of the closed [[SourceType]] values; the code is returned. */
  def sourceCode(fields: Fields, name: String, path: String): Either[String, String] =
    requiredString(fields, name, path) match {
      case Left(error) => Left(error)
      case Right(raw) =>
        SourceType.fromCode(raw) match {
          case Right(source) => Right(source.code)
          case Left(error) => Left(at(path, name) + ": " + error.message)
        }
    }

  /** The record provenance, copied field by field with the timestamp kept verbatim. */
  def provenance(fields: Fields, path: String): Either[String, ProvenanceRef] = {
    val provenancePath = at(path, "provenance")
    StrictJson.Shape.field(fields, "provenance") match {
      case None => Left(provenancePath + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asObject(value, provenancePath) match {
          case Left(error) => Left(error.message)
          case Right(entries) =>
            for {
              _ <- close(entries, ProvenanceFields, provenancePath)
              sourceName <- requiredString(entries, "sourceName", provenancePath)
              sourceRecordId <- requiredString(entries, "sourceRecordId", provenancePath)
              snapshotId <- requiredString(entries, "snapshotId", provenancePath)
              snapshotDate <- requiredString(entries, "snapshotDate", provenancePath)
              pipelineRunId <- requiredString(entries, "pipelineRunId", provenancePath)
              retrievedAtUtc <- requiredString(entries, "retrievedAtUtc", provenancePath)
              transformVersion <- requiredString(entries, "transformVersion", provenancePath)
              checksum <- optionalString(entries, "checksum", provenancePath)
            } yield ProvenanceRef(
              sourceName = sourceName,
              sourceRecordId = sourceRecordId,
              snapshotId = snapshotId,
              snapshotDate = snapshotDate,
              pipelineRunId = pipelineRunId,
              retrievedAtUtc = retrievedAtUtc,
              transformVersion = transformVersion,
              checksum = checksum
            )
        }
    }
  }

  /** A nested required object, closed against `allowed`. */
  def nestedObject(
      fields: Fields,
      name: String,
      allowed: Vector[String],
      path: String
  ): Either[String, Fields] = {
    val nestedPath = at(path, name)
    StrictJson.Shape.field(fields, name) match {
      case None => Left(nestedPath + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asObject(value, nestedPath) match {
          case Left(error) => Left(error.message)
          case Right(entries) =>
            close(entries, allowed, nestedPath) match {
              case Left(error) => Left(error)
              case Right(_) => Right(entries)
            }
        }
    }
  }

  /** The JSON path of a named field. */
  def at(path: String, name: String): String = path + "." + name

  private def intValue(number: Double, path: String): Either[String, Int] =
    if (number != Math.floor(number) || number < Int.MinValue || number > Int.MaxValue) {
      Left(path + ": expected a 32-bit integer")
    } else Right(number.toInt)
}
