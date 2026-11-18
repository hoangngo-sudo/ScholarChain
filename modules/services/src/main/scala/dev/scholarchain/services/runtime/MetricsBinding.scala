package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.metrics.{DatasetCatalogue, MetricStore, NdjsonMetricStore}
import dev.scholarchain.rag.runtime.source.ReadPortLocation

/** The `metrics` binding the AWS composition root builds, with the location and catalogue it uses.
  *
  * ## Why three values are recorded
  *
  * [[dev.scholarchain.rag.runtime.metrics.NdjsonMetricStore]] keeps its location and its
  * [[dev.scholarchain.rag.runtime.metrics.DatasetCatalogue]] private, so the composed
  * [[MetricStore]] alone cannot show which exported metric relation a figure came from or which run
  * metadata travels beside it. Recording all three makes the provenance checkable at the
  * composition boundary.
  *
  * The catalogue is part of the answer surface, not decoration: a metric answer quotes run
  * coverage, and a catalogue that says it recorded nothing must travel with the figure. See
  * [[DatasetCatalogueWiring]] for the one value a deployment can honestly state today.
  *
  * ## Redaction
  *
  * `location` and `catalogue` are deployment topology and run metadata, so `toString` renders
  * neither field; use the typed accessors.
  *
  * @param metrics
  *   the composed metric store, populated into `AwsPorts.metrics`
  * @param location
  *   the exported metric relation the store reads
  * @param catalogue
  *   the run metadata the store reports alongside a reading
  */
final case class MetricsBinding(
    metrics: MetricStore,
    location: ReadPortLocation,
    catalogue: DatasetCatalogue
) {

  /** A redacted rendering: the location, the catalogue and the store are omitted. */
  override def toString: String = "MetricsBinding(details=redacted)"
}

object MetricsBinding {

  /** Build the production metric store over exactly the supplied relation location and catalogue.
    *
    * @param location
    *   the exported metric relation
    * @param catalogue
    *   the run metadata recorded beside every reading; never synthesised from rows
    */
  def over(location: ReadPortLocation, catalogue: DatasetCatalogue): MetricsBinding =
    MetricsBinding(new NdjsonMetricStore(location, catalogue), location, catalogue)
}
