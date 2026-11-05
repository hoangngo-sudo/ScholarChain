package dev.scholarchain.storage.util

import java.io.InputStream
import java.security.MessageDigest

/** SHA-256 helpers for content addressing.
  *
  * Content hashes are how the S3 adapter proves an object's bytes, how a run manifest records what
  * it uploaded, and how a reload can tell "same content" from "same key, different content". The
  * hash is always lowercase hex, computed over the exact bytes, never over a re-serialised value.
  */
object Sha256 {

  /** Lowercase hex SHA-256 of the bytes. */
  def hex(bytes: Array[Byte]): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    render(digest.digest(bytes))
  }

  /** Lowercase hex SHA-256 of the UTF-8 bytes of the text. */
  def hexOfText(text: String): String =
    hex(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))

  /** Lowercase hex SHA-256 of a stream, without loading it wholly into memory. */
  def hexOfStream(stream: InputStream): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](8192)
    var read = stream.read(buffer)
    while (read >= 0) {
      if (read > 0) digest.update(buffer, 0, read)
      read = stream.read(buffer)
    }
    render(digest.digest())
  }

  private def render(bytes: Array[Byte]): String = {
    val builder = new StringBuilder(bytes.length * 2)
    bytes.foreach { byte =>
      val unsigned = byte & 0xff
      if (unsigned < 16) builder.append('0')
      builder.append(Integer.toHexString(unsigned))
    }
    builder.toString
  }
}
