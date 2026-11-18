package dev.scholarchain.rag.runtime.source

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.port.ObjectRef

/** A fresh [[LocalBlobStore]] holding handwritten NDJSON siblings.
  *
  * The bytes are written at the exact key shape `TableUploader` produces
  * (`<prefixRoot>/<relation>/run=<runId>/v=<version>/<file>`), through the real [[LocalBlobStore]],
  * so the test exercises the same listing, key validation and SHA-256 path the S3 adapter honours.
  * No network and no AWS account is involved.
  *
  * The location's `dataset` deliberately differs from every relation name, so the tests also
  * exercise the reader's documented fallback from the configured dataset segment to the relation
  * segment.
  */
final class NdjsonFixture(val root: Path) {

  /** The blob store the fixture writes through. */
  val store: LocalBlobStore = new LocalBlobStore(root)

  /** The bucket every fixture object lives in. */
  val Bucket: String = "fixture-bucket"

  /** The prefix root every fixture object lives under. */
  val PrefixRoot: String = "graph"

  /** The run every fixture object belongs to. */
  val RunId: String = "run-1"

  /** The immutable version every fixture object belongs to. */
  val Version: String = "v1"

  /** The configured dataset segment, intentionally not a relation name. */
  val Dataset: String = "dataset-1"

  /** The location the readers under test are given. */
  val location: ReadPortLocation =
    ReadPortLocation(store, Bucket, PrefixRoot, Dataset, RunId, Version)

  /** Write one NDJSON sibling for `relation`, one object per line and newline-terminated. */
  def write(relation: String, lines: Vector[String]): Unit =
    writeBytes(relation, (lines.mkString("", "\n", "\n")).getBytes(StandardCharsets.UTF_8))

  /** Write one NDJSON sibling whose bytes are exactly `text`. */
  def writeRaw(relation: String, text: String): Unit =
    writeBytes(relation, text.getBytes(StandardCharsets.UTF_8))

  /** Write one NDJSON sibling with no bytes at all. */
  def writeEmpty(relation: String): Unit = writeBytes(relation, Array.emptyByteArray)

  /** The key the fixture uses for a relation. */
  def keyOf(relation: String): String =
    PrefixRoot + "/" + relation + "/run=" + RunId + "/v=" + Version +
      "/part-00000-fixture-c000.snappy.ndjson"

  private def writeBytes(relation: String, bytes: Array[Byte]): Unit = {
    val written = store.put(
      ObjectRef(Bucket, keyOf(relation)),
      bytes,
      "application/x-ndjson"
    )
    written match {
      case Left(error) => throw new IllegalStateException("fixture write failed: " + error.message)
      case Right(_) => ()
    }
  }
}

object NdjsonFixture {

  /** A fixture over a fresh temporary directory. */
  def create(): NdjsonFixture = new NdjsonFixture(Files.createTempDirectory("rag-ndjson-fixture-"))
}
