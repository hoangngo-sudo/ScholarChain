package dev.scholarchain.storage.error

/** Typed failures for the storage layer.
  *
  * Every adapter returns `Either[StorageError, A]` rather than throwing, so a caller can
  * distinguish a configuration mistake from a malformed record from a backend failure without
  * parsing message text. The `message` of each case is human-readable but is **not** a contract:
  * callers branch on the case, not the string.
  */
sealed trait StorageError extends Product with Serializable {

  /** A human-readable description. Never used for programmatic decisions. */
  def message: String
}

object StorageError {

  /** The configuration cannot be used. Carries every problem, not just the first. */
  final case class InvalidConfiguration(problems: Vector[String]) extends StorageError {
    def message: String = "invalid storage configuration: " + problems.mkString("; ")
  }

  /** A table or index named by a load was not found in its manifest. */
  final case class MissingTable(name: String) extends StorageError {
    def message: String = "no manifest entry for table '" + name + "'"
  }

  /** A row source format is not implemented, with the reason and its implication. */
  final case class UnsupportedFormat(format: String, detail: String) extends StorageError {
    def message: String = "unsupported row format '" + format + "': " + detail
  }

  /** A record could not be read into a row without losing meaning. */
  final case class MalformedRow(table: String, detail: String) extends StorageError {
    def message: String = "malformed row in table '" + table + "': " + detail
  }

  /** A manifest file is missing, has the wrong header, or carries an invalid value. */
  final case class MalformedMetadata(source: String, detail: String) extends StorageError {
    def message: String = "malformed metadata in '" + source + "': " + detail
  }

  /** A key that must be unique already exists and the write demanded absence. */
  final case class DuplicateKey(store: String, key: String) extends StorageError {
    def message: String = "duplicate key in " + store + ": '" + key + "'"
  }

  /** A conditional write's precondition did not hold. Not an error in the data. */
  final case class ConditionalWriteFailed(store: String, key: String) extends StorageError {
    def message: String = "conditional write precondition failed in " + store + ": '" + key + "'"
  }

  /** The backend is unavailable or returned an unexpected error. */
  final case class BackendUnavailable(store: String, detail: String) extends StorageError {
    def message: String = "backend '" + store + "' unavailable: " + detail
  }

  /** An identifier does not satisfy the stable-id contract or a key segment rule. */
  final case class IllegalIdentifier(value: String, detail: String) extends StorageError {
    def message: String = "illegal identifier '" + value + "': " + detail
  }

  /** Vector metadata is invalid: too many keys, an empty key, or a value that is long text. */
  final case class MalformedVectorMetadata(vectorKey: String, detail: String) extends StorageError {
    def message: String = "malformed vector metadata for key '" + vectorKey + "': " + detail
  }
}
