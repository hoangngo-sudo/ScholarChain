package dev.scholarchain.storage.model

/** Internal policy limits for vector metadata.
  *
  * These are **ScholarChain policy**, not AWS service quotas. They are set far below the S3 Vectors
  * documented limits so that a metadata payload which satisfies this policy is guaranteed to fit.
  * The S9 report cites the current AWS documentation for the real service limits and the date it
  * was read; this object deliberately does not restate a service limit it cannot verify.
  */
object VectorMetadataPolicy {

  /** Maximum number of filterable metadata keys per vector. */
  val MaxKeys: Int = 20

  /** Maximum UTF-8 byte length of a single metadata value. */
  val MaxValueBytes: Int = 512

  /** Maximum total UTF-8 byte length of all metadata for one vector.
    *
    * S3 Vectors documents **filterable metadata per vector: up to 2 KB** (read 2026-11-04,
    * https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html). Every
    * metadata key Phase 7 writes is filterable, so the policy total is capped below that limit to
    * leave margin for service-side accounting.
    */
  val MaxTotalBytes: Int = 1900
}

/** One vector to write to a vector index.
  *
  * `textRef` is an ordinary-S3 object key that holds the long text (a researcher profile or a work
  * abstract). The long text itself is **never** carried in `metadata`. The gate requires that long
  * text is not stuffed into vector metadata, so the type makes the safe shape the only shape:
  * metadata is a flat list of short scalar strings, and the text lives behind a reference.
  */
final case class VectorRecord(
    key: String,
    embedding: Vector[Float],
    metadata: Vector[(String, String)],
    textRef: Option[String]
) {

  /** Policy violations in this record's metadata, empty when it is acceptable. */
  def metadataProblems: Vector[String] = {
    val problems = Vector.newBuilder[String]
    if (metadata.size > VectorMetadataPolicy.MaxKeys)
      problems += "metadata has " + metadata.size.toString + " keys, policy maximum is " +
        VectorMetadataPolicy.MaxKeys.toString
    metadata.foreach { case (name, value) =>
      if (name.trim.isEmpty) problems += "metadata contains an empty key"
      val bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
      if (bytes > VectorMetadataPolicy.MaxValueBytes)
        problems += "metadata value for '" + name + "' is " + bytes.toString +
          " bytes, policy maximum is " + VectorMetadataPolicy.MaxValueBytes.toString
    }
    val totalBytes =
      metadata.map { case (name, value) =>
        name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length +
          value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
      }.sum
    if (totalBytes > VectorMetadataPolicy.MaxTotalBytes)
      problems += "metadata total is " + totalBytes.toString + " bytes, policy maximum is " +
        VectorMetadataPolicy.MaxTotalBytes.toString
    problems.result()
  }

  /** True when [[metadataProblems]] is empty. */
  def isWellFormed: Boolean = metadataProblems.isEmpty
}
