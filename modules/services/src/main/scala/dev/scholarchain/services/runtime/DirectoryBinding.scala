package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.identity.{NdjsonResearcherDirectory, ResearcherDirectory}
import dev.scholarchain.rag.runtime.source.ReadPortLocation

/** The `directory` binding the AWS composition root builds, with the location it reads.
  *
  * ## Why the location is recorded
  *
  * [[dev.scholarchain.rag.runtime.identity.NdjsonResearcherDirectory]] keeps its
  * [[dev.scholarchain.rag.runtime.source.ReadPortLocation]] private and exposes none of it, so the
  * composed [[ResearcherDirectory]] alone cannot show which bucket, dataset, run and export version
  * a researcher lookup reads. Recording both values here makes that fact checkable at the
  * composition boundary: the directory in [[directory]] reads the very relation location in
  * [[location]] that [[AwsRuntime]] was configured with.
  *
  * That matters because an identity answer is only evidence-backed if it names the identity
  * relation of the run this deployment serves. A directory over another bucket, dataset or run - a
  * fixture, a second export, a stitched-together local snapshot - would be indistinguishable at the
  * API boundary, exactly as a hand-built retrieval service would be.
  *
  * ## Redaction
  *
  * The location carries the bucket, dataset, run id and export version the deployment reads, so
  * `toString` renders neither field; use the typed accessors.
  *
  * @param directory
  *   the composed researcher directory, populated into `AwsPorts.directory`
  * @param location
  *   the exported identity relation the directory reads
  */
final case class DirectoryBinding(directory: ResearcherDirectory, location: ReadPortLocation) {

  /** A redacted rendering: the location and the directory are omitted. */
  override def toString: String = "DirectoryBinding(details=redacted)"
}

object DirectoryBinding {

  /** Build the production directory over exactly the supplied relation location.
    *
    * The adapter is constructed here, in the binding, rather than in the composition root, so the
    * one caller that names a location is also the one that names what reads it.
    *
    * @param location
    *   the exported identity relation; a `null` location is refused by the adapter as a typed load
    *   failure rather than throwing
    */
  def over(location: ReadPortLocation): DirectoryBinding =
    DirectoryBinding(new NdjsonResearcherDirectory(location), location)
}
