package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError

/** Validation shared by every object-key implementation.
  *
  * A key is a forward-slash separated path. It must not be blank, must not start with `/`, must not
  * contain an empty segment, a `.` or `..` segment, a backslash or a control character. The
  * traversal rule matters even for S3, where there is no filesystem: the local fake *does* map keys
  * to files, and a contract that only one implementation honours is not a contract.
  */
object ObjectKeyPolicy {

  /** Validate a key, returning it unchanged when it is acceptable. */
  def validate(key: String): Either[StorageError, String] = {
    val fail: String => Either[StorageError, String] = reason =>
      Left(StorageError.IllegalIdentifier(String.valueOf(key), reason))
    if (key == null || key.trim.isEmpty) fail("object key is blank")
    else if (key.startsWith("/")) fail("object key must be relative, not absolute")
    else {
      val segments = key.split("/", -1).toVector
      if (segments.exists(_.isEmpty)) fail("object key has an empty path segment")
      else if (segments.exists(segment => segment == "." || segment == ".."))
        fail("object key may not contain '.' or '..' segments")
      else if (key.indexOf('\\') >= 0) fail("object key may not contain a backslash")
      else if (key.exists(_.isControl)) fail("object key may not contain control characters")
      else Right(key)
    }
  }
}
