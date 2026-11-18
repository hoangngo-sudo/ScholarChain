package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.community.{CommunityStore, NdjsonCommunityStore}
import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue
import dev.scholarchain.rag.runtime.source.ReadPortLocation

/** The `communities` binding the AWS composition root builds, with the location and catalogue it
  * uses.
  *
  * ## Why three values are recorded
  *
  * [[dev.scholarchain.rag.runtime.community.NdjsonCommunityStore]] keeps its location and its
  * [[dev.scholarchain.rag.runtime.metrics.DatasetCatalogue]] private, so the composed
  * [[CommunityStore]] alone cannot show which exported community relation a membership came from or
  * which run metadata travels beside it. Recording all three makes the provenance checkable at the
  * composition boundary, exactly as [[MetricsBinding]] does for the metric store.
  *
  * A community answer is only evidence-backed if the community it names belongs to the graph of the
  * run this deployment serves; a store over another export would be indistinguishable at the API
  * boundary.
  *
  * ## Redaction
  *
  * `location` and `catalogue` are deployment topology and run metadata, so `toString` renders
  * neither field; use the typed accessors.
  *
  * @param communities
  *   the composed community store, populated into `AwsPorts.communities`
  * @param location
  *   the exported community relation the store reads
  * @param catalogue
  *   the run metadata the store reports alongside a reading
  */
final case class CommunitiesBinding(
    communities: CommunityStore,
    location: ReadPortLocation,
    catalogue: DatasetCatalogue
) {

  /** A redacted rendering: the location, the catalogue and the store are omitted. */
  override def toString: String = "CommunitiesBinding(details=redacted)"
}

object CommunitiesBinding {

  /** Build the production community store over the supplied relation location and catalogue.
    *
    * @param location
    *   the exported community relation
    * @param catalogue
    *   the run metadata recorded beside every reading; never synthesised from rows
    */
  def over(location: ReadPortLocation, catalogue: DatasetCatalogue): CommunitiesBinding =
    CommunitiesBinding(new NdjsonCommunityStore(location, catalogue), location, catalogue)
}
