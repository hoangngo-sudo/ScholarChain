package dev.scholarchain.spark.model

/** A bibliographic work node, one per Phase 4 source record.
  *
  * `workId` is carried from the source record. No work merge is invented: the accepted Phase 5 run
  * has zero accepted work pairs, so a work node is exactly one observed record (residual risk RR4).
  * Reporting a "merged work" count from these nodes would be false.
  */
final case class Work(
    workId: String,
    source: String,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    abstractTextRef: Option[String],
    provenance: ProvenanceRef,
    window: GraphWindow
)

/** A publication venue node, carried from the source record. */
final case class Venue(
    venueId: String,
    name: String,
    normalizedName: String,
    issn: Option[String],
    venueType: Option[String],
    publisher: Option[String],
    provenance: ProvenanceRef,
    window: GraphWindow
)

/** An affiliation institution node, carried from the source record. */
final case class Institution(
    institutionId: String,
    name: String,
    normalizedName: String,
    countryCode: Option[String],
    rorId: Option[String],
    provenance: ProvenanceRef,
    window: GraphWindow
)

/** A topic node, carried from a source record.
  *
  * The Phase 4 widened export carries no `topic` entity tree, so no topic row exists in this phase.
  * The type is declared because embedding preparation (order S10) needs a topic node shape, and an
  * empty topic table with an explicit schema is the honest representation of "the source supplied
  * none" - as opposed to inferring topics from titles.
  */
final case class Topic(
    topicId: String,
    name: String,
    normalizedName: String,
    source: String,
    provenance: ProvenanceRef,
    window: GraphWindow
)
