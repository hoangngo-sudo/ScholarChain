package dev.scholarchain.core.validation

/** A typed validation failure.
  *
  * `ValidationError` is the only error type this module returns across a public API boundary. It
  * carries a stable, machine-readable `code` and a human-readable `message`, and it is deliberately
  * NOT an `Exception`: callers cannot use exception handling as control flow for validation.
  *
  * Every subclass is a case class so call sites can pattern match on the precise failure. The
  * `code` strings are part of the validation-report wire contract; renaming one is a contract
  * change and requires a contract test update.
  */
sealed abstract class ValidationError(val code: String, val message: String)
    extends Product
    with Serializable

object ValidationError {

  /** A required field was `null`. */
  final case class MissingField(field: String)
      extends ValidationError("MISSING_FIELD", "required field '" + field + "' is null or missing")

  /** A required text field was empty or whitespace only. */
  final case class BlankField(field: String)
      extends ValidationError("BLANK_FIELD", "required field '" + field + "' must not be blank")

  /** A numeric field was NaN or infinite. */
  final case class NonFiniteNumber(field: String, value: Double)
      extends ValidationError(
        "NON_FINITE_NUMBER",
        "field '" + field + "' must be a finite number, got " + value
      )

  /** A numeric field was outside its documented inclusive range. */
  final case class NumberOutOfRange(field: String, value: Double, minimum: Double, maximum: Double)
      extends ValidationError(
        "NUMBER_OUT_OF_RANGE",
        "field '" + field + "' must be within [" + minimum + ", " + maximum + "], got " + value
      )

  /** A schema version string was syntactically invalid. */
  final case class MalformedSchemaVersion(value: String)
      extends ValidationError(
        "MALFORMED_SCHEMA_VERSION",
        "schema version '" + value + "' is not a MAJOR.MINOR.PATCH string"
      )

  /** A schema version string was well formed but not in the supported set. */
  final case class UnsupportedSchemaVersion(value: String)
      extends ValidationError(
        "UNSUPPORTED_SCHEMA_VERSION",
        "schema version '" + value + "' is not supported by this build"
      )

  /** A stable identifier did not match the documented `sch1:` + SHA-256 lowercase-hex shape. */
  final case class MalformedStableId(field: String, value: String, reason: String)
      extends ValidationError(
        "MALFORMED_STABLE_ID",
        "field '" + field + "' holds a malformed stable id ('" + reason + "'): " + value
      )

  /** A canonical external identifier did not match its documented shape. */
  final case class MalformedExternalId(value: String, reason: String)
      extends ValidationError(
        "MALFORMED_EXTERNAL_ID",
        "canonical external id is malformed ('" + reason + "'): " + value
      )

  /** An undirected pair was supplied in a non-canonical order, or was not strictly ordered. */
  final case class NonCanonicalPairOrdering(first: String, second: String)
      extends ValidationError(
        "NON_CANONICAL_PAIR_ORDER",
        "undirected pair must be ordered with first < second, got ('" + first + "', '" + second +
          "')"
      )

  /** Both endpoints of an undirected pair were the same researcher. */
  final case class IdenticalPair(value: String)
      extends ValidationError(
        "IDENTICAL_PAIR",
        "an undirected pair requires two distinct researchers, got '" + value + "' twice"
      )

  /** A time window had `startYear > endYear`. */
  final case class InvalidTimeWindow(startYear: Int, endYear: Int)
      extends ValidationError(
        "INVALID_TIME_WINDOW",
        "time window startYear=" + startYear + " must not exceed endYear=" + endYear
      )

  /** A value that must be non-negative was negative. */
  final case class NegativeValue(field: String, value: Long)
      extends ValidationError(
        "NEGATIVE_VALUE",
        "field '" + field + "' must be >= 0, got " + value
      )

  /** A checksum was neither a bare SHA-256 nor a `sha256:`-prefixed SHA-256. */
  final case class MalformedChecksum(field: String, value: String)
      extends ValidationError(
        "MALFORMED_CHECKSUM",
        "field '" + field + "' must be 64 lowercase hex characters, optionally prefixed 'sha256:'"
      )

  /** A snapshot date was not an ISO-8601 `YYYY-MM-DD` calendar date. */
  final case class MalformedSnapshotDate(value: String)
      extends ValidationError(
        "MALFORMED_SNAPSHOT_DATE",
        "snapshot date '" + value + "' is not an ISO-8601 calendar date (YYYY-MM-DD)"
      )

  /** A vocabulary code was not one of the closed set. */
  final case class UnknownVocabularyCode(vocabulary: String, value: String)
      extends ValidationError(
        "UNKNOWN_VOCABULARY_CODE",
        "'" + value + "' is not a member of the closed vocabulary " + vocabulary
      )

  /** A consolidation input mixed schema versions, which cannot be merged deterministically. */
  final case class MixedSchemaVersion(identifier: String, versions: Vector[String])
      extends ValidationError(
        "MIXED_SCHEMA_VERSION",
        "cannot consolidate '" + identifier + "' across schema versions " + versions.mkString(", ")
      )

  /** A consolidation input had a shape the documented tie-break cannot resolve deterministically.
    */
  final case class DuplicateConsolidationConflict(identifier: String, detail: String)
      extends ValidationError(
        "DUPLICATE_CONSOLIDATION_CONFLICT",
        "cannot consolidate '" + identifier + "': " + detail
      )

  /** A declared count disagreed with the actual collection size. */
  final case class InconsistentCount(field: String, declared: Int, actual: Int)
      extends ValidationError(
        "INCONSISTENT_COUNT",
        "field '" + field + "' declares " + declared + " but the collection holds " + actual
      )

  /** A collection that must be non-empty was empty. */
  final case class EmptyCollection(field: String)
      extends ValidationError("EMPTY_COLLECTION", "collection '" + field + "' must not be empty")

  /** A value disagreed with the value it must repeat or derive from. */
  final case class InconsistentValue(field: String, expected: String, actual: String)
      extends ValidationError(
        "INCONSISTENT_VALUE",
        "field '" + field + "' must be '" + expected + "', got '" + actual + "'"
      )

  /** A collection that must contain distinct elements contained a duplicate. */
  final case class DuplicateElement(field: String, value: String)
      extends ValidationError(
        "DUPLICATE_ELEMENT",
        "collection '" + field + "' contains the duplicate element '" + value + "'"
      )

  /** A sequence that must be in canonical (sorted) order was not. */
  final case class NonCanonicalSequence(field: String)
      extends ValidationError(
        "NON_CANONICAL_SEQUENCE",
        "collection '" + field + "' must be sorted and distinct"
      )

  /** A JSON document could not be decoded. The detail is the codec failure's exception CLASS NAME,
    * never the codec's message: a codec message can quote the document it rejected, which would
    * echo caller payload text (and any secret that payload carries) into an error report.
    */
  final case class MalformedJson(detail: String)
      extends ValidationError("MALFORMED_JSON", "json could not be decoded: " + detail)
}
