package dev.scholarchain.storage.ids

import dev.scholarchain.storage.error.StorageError

/** Deterministic, validated key formulas for every store Phase 7 writes.
  *
  * ## Why keys live in one object
  *
  * The gate requires that "DynamoDB keys support stated access patterns" and that "Neptune graph
  * identifiers match Spark output identifiers". Both are statements about **key construction**, so
  * the construction is centralised here and unit-tested. An adapter that hand-rolled a key could
  * silently disagree with the access pattern the table is designed for.
  *
  * ## Idempotency
  *
  * Every key is a pure function of its inputs and reads no clock, random source, locale or host
  * name. A reload therefore produces the **same** key and overwrites (or conditionally refuses),
  * which is what makes a load idempotent.
  */
object StorageKeys {

  /** The prefix every ScholarChain stable identifier carries (see core `StableId`). */
  val StableIdPrefix: String = "sch1:"

  /** The segment delimiter used inside composite keys. */
  val Delimiter: Char = '#'

  /** A version label that is mutable and therefore forbidden. */
  val ForbiddenVersion: String = "latest"

  private val hex64 = "^[0-9a-f]{64}$".r

  /** Validate a ScholarChain stable identifier: `sch1:` followed by 64 lowercase hex characters. */
  def requireStableId(value: String): Either[StorageError, String] =
    if (value == null || value.trim.isEmpty)
      Left(StorageError.IllegalIdentifier(String.valueOf(value), "identifier is blank"))
    else if (!value.startsWith(StableIdPrefix))
      Left(
        StorageError.IllegalIdentifier(value, "must start with '" + StableIdPrefix + "'")
      )
    else {
      val digest = value.substring(StableIdPrefix.length)
      if (hex64.matches(digest)) Right(value)
      else
        Left(
          StorageError.IllegalIdentifier(
            value,
            "id body must be 64 lowercase hex characters, found " + digest.length.toString
          )
        )
    }

  /** Validate one segment of a composite key: non-blank, no delimiter, no path separator. */
  def requireSegment(name: String, value: String): Either[StorageError, String] = {
    val blank = value == null || value.trim.isEmpty
    val reason =
      if (blank) Some(name + " is blank")
      else if (value.indexOf(Delimiter) >= 0)
        Some(name + " contains the delimiter '" + Delimiter + "'")
      else if (value.indexOf('/') >= 0) Some(name + " contains a path separator '/'")
      else if (value.exists(ch => ch.isWhitespace || ch.isControl))
        Some(name + " contains whitespace or a control character")
      else None
    reason
      .toLeft(value)
      .left
      .map(detail => StorageError.IllegalIdentifier(String.valueOf(value), detail))
  }

  /** Join validated segments with [[Delimiter]]. */
  def composite(parts: String*): Either[StorageError, String] = {
    if (parts.isEmpty)
      Left(StorageError.IllegalIdentifier("", "a composite key needs at least one segment"))
    else {
      val checked = parts.toVector.map(part => requireSegment("key segment", part))
      checked.collectFirst { case Left(error) => Left(error) }.getOrElse {
        Right(parts.mkString(Delimiter.toString))
      }
    }
  }

  /** Validate a prefix path: one or more segments joined by `/`, no leading or trailing slash. */
  def requirePrefixPath(value: String): Either[StorageError, String] = {
    val fail: String => Either[StorageError, String] = reason =>
      Left(StorageError.IllegalIdentifier(String.valueOf(value), reason))
    if (value == null || value.trim.isEmpty) fail("prefix path is blank")
    else if (value.startsWith("/") || value.endsWith("/"))
      fail("prefix path may not start or end with '/'")
    else {
      val segments = value.split("/", -1).toVector
      if (segments.exists(_.isEmpty)) fail("prefix path has an empty segment")
      else if (segments.exists(segment => segment == "." || segment == ".."))
        fail("prefix path may not contain '.' or '..' segments")
      else if (value.exists(_.isControl)) fail("prefix path may not contain control characters")
      else Right(value)
    }
  }

  /** An S3 object key under a prefix, versioned and run-scoped.
    *
    * Shape: `<prefixRoot>/<dataset>/run=<runId>/v=<version>/<fileName>`.
    *
    * The version is mandatory and may not be a mutable label (`latest`), because a mutable key
    * makes a load non-idempotent and makes an object's content unprovable after the fact.
    */
  def s3ObjectKey(
      prefixRoot: String,
      dataset: String,
      runId: String,
      version: String,
      fileName: String
  ): Either[StorageError, String] = {
    val checkedVersion =
      if (version == null || version.trim.isEmpty)
        Left(StorageError.IllegalIdentifier(String.valueOf(version), "object version is blank"))
      else if (version.equalsIgnoreCase(ForbiddenVersion))
        Left(
          StorageError.IllegalIdentifier(
            version,
            "object version may not be the mutable label '" + ForbiddenVersion + "'"
          )
        )
      else requireSegment("object version", version)

    for {
      root <- requirePrefixPath(prefixRoot)
      ds <- requireSegment("dataset", dataset)
      run <- requireSegment("run id", runId)
      ver <- checkedVersion
      file <- requireSegment("file name", fileName)
    } yield root + "/" + ds + "/run=" + run + "/v=" + ver + "/" + file
  }

  /** A partition-key value for a DynamoDB table: `<prefix>#<id>`. */
  def partitionKey(prefix: String, id: String): Either[StorageError, String] =
    composite(prefix, id)

  /** A sort-key value for a DynamoDB table: `<prefix>#<id>`. */
  def sortKey(prefix: String, id: String): Either[StorageError, String] =
    composite(prefix, id)

  /** A stable vector key: `<entityKind>#<stableId>#<contentVersion>`.
    *
    * The content version is part of the key so an identical entity re-written with the same content
    * version overwrites the same vector (idempotent), while new content is a new key rather than a
    * silent mutation of an existing vector.
    */
  def vectorKey(
      entityKind: String,
      stableId: String,
      contentVersion: String
  ): Either[StorageError, String] =
    for {
      kind <- requireSegment("entity kind", entityKind)
      id <- requireStableId(stableId)
      version <- requireSegment("content version", contentVersion)
    } yield kind + Delimiter + id + Delimiter + version

  /** Validate an existing vector key against the same shape [[vectorKey]] produces:
    * `<entityKind>#<sch1:stableId>#<contentVersion>`.
    *
    * The planner validates a record's key with this, so a caller cannot bypass the stable-key
    * convention by passing an arbitrary string: an idempotency guarantee that is only a convention
    * is not a guarantee.
    */
  def validateVectorKey(value: String): Either[StorageError, String] = {
    if (value == null) Left(StorageError.IllegalIdentifier("null", "vector key is null"))
    else {
      val parts = value.split(Delimiter.toString, -1).toVector
      if (parts.length != 3)
        Left(
          StorageError.IllegalIdentifier(
            value,
            "vector key must be <entityKind>#<stableId>#<contentVersion>"
          )
        )
      else
        for {
          _ <- requireSegment("entity kind", parts(0))
          _ <- requireStableId(parts(1))
          _ <- requireSegment("content version", parts(2))
        } yield value
    }
  }
}
