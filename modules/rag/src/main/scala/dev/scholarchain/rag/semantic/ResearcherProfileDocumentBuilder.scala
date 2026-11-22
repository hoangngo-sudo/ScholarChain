package dev.scholarchain.rag.semantic

import dev.scholarchain.rag.runtime.source.NdjsonRelationReader
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.runtime.source.RelationError
import dev.scholarchain.storage.model.Row

/** Typed failures of the exported-relations -> [[SemanticDocument]] build.
  *
  * Every case is disjoint and names the exact defect, so an ingestion caller never receives an
  * empty document vector that it could mistake for "there was nothing to ingest". `message` is
  * human-readable but is not a programmatic contract: callers branch on the case.
  */
sealed trait ResearcherBuildError extends Product with Serializable {

  /** A human-readable description. Never used for programmatic decisions. */
  def message: String
}

object ResearcherBuildError {

  /** A required relation was not exported under the selected run and version. */
  final case class MissingRelation(relation: String, detail: String) extends ResearcherBuildError {
    def message: String = "relation '" + relation + "' is missing: " + detail
  }

  /** A required relation could not be read for a reason other than absence. */
  final case class UnreadableRelation(relation: String, detail: String)
      extends ResearcherBuildError {
    def message: String = "relation '" + relation + "' could not be read: " + detail
  }

  /** No profile row survived construction, so there is nothing to ingest. */
  final case class EmptyInput(detail: String) extends ResearcherBuildError {
    def message: String = "no researcher profile can be built: " + detail
  }

  /** One exported row cannot be decoded without guessing a value. */
  final case class MalformedRow(relation: String, rowIndex: Int, detail: String)
      extends ResearcherBuildError {
    def message: String =
      "malformed row in relation '" + relation + "' at row " + rowIndex.toString + ": " + detail
  }

  /** Two profile rows claim the same researcher entity id. */
  final case class DuplicateIdentity(researcherId: String, detail: String)
      extends ResearcherBuildError {
    def message: String = "duplicate researcher id '" + researcherId + "': " + detail
  }

  /** A profile row has no matching identity-node row, so its name provenance is unknown. */
  final case class MissingNodeRow(researcherId: String) extends ResearcherBuildError {
    def message: String =
      "profile '" + researcherId + "' has no row in the exported researcher-nodes relation"
  }
}

/** Builds the `researcher-profile-v1` documents from the relations Phase 6 actually exports.
  *
  * ## Why this exists
  *
  * The renderer, the chunker and the write path existed for `researcher-profile-v1`, but nothing
  * turned an exported artefact into the typed [[ResearcherProfileInput]] the renderer needs. This
  * builder is that missing first link. It reads only relations that the export manifest declares,
  * and it derives every field from a column that exists rather than from a default.
  *
  * ## The one row per researcher rule
  *
  * `semantic-researcher-profile` carries one row per `(identityId, identityScope)` pair: a resolved
  * identity appears once under `resolved-only` and again under `including-provisional`, while a
  * provisional identity appears only under `including-provisional`. The vector key is derived from
  * the entity id alone, so ingesting both copies of a resolved identity would offer two different
  * texts under one key. The builder therefore keeps exactly the row whose scope is the one the
  * identity status belongs to: `resolved` from `resolved-only`, `provisional` from
  * `including-provisional`. That is a selection among exported rows, not a derived value.
  *
  * ## Field provenance, and what is not invented
  *
  * | Input field             | Source                                                                |
  * |:------------------------|:----------------------------------------------------------------------|
  * | `researcherId`          | `semantic-researcher-profile.researcherId`                            |
  * | `identityScope`         | `semantic-researcher-profile.identityScope`                           |
  * | `displayName`           | `researcher-nodes.displayName` (nullable; `null` becomes an omission) |
  * | `publicationCount`      | `semantic-researcher-profile.workCount`                               |
  * | `yearStart` / `yearEnd` | `semantic-researcher-profile.firstYear` / `lastYear`                  |
  * | `evidenceWorkIds`       | `authored-edges.workId` for this researcher                           |
  * | `sourceDataset`         | the distinct `authored-edges.source` values for this researcher       |
  * | `coauthorNames`         | `coauthored-with` endpoints named by `researcher-nodes.displayName`   |
  * | `distinctCoauthorCount` | `researcher-metrics.distinctCoauthorCount<Scope>`                     |
  * | `weightedDegree`        | `researcher-metrics.weightedDegree<Scope>`                            |
  *
  * **Unavailable, not assumed empty:**
  *
  *   - `topics` has no exported source: Phase 6 never reads the Phase 4 topic table for this frame
  *     (D7 section 3), and no relation in the export carries a topic per researcher. It is left
  *     empty and renders as "none recorded".
  *   - `institutions` has no exported source: `CanonicalSchemas.Researcher` does not export
  *     `affiliationInstitutionIds` (only the unexported `AuthorMention` record carries it), so no
  *     relation can supply an affiliation for an identity. It is left empty.
  *   - `componentId` has no source reachable from the profile location: `components` is exported
  *     under the per-scope directories (`resolved-only`, `including-provisional`) while
  *     `semantic-researcher-profile` lives under `all`. A single `ReadPortLocation` cannot list
  *     both, so a component id would have to come from a second location this builder is not given.
  *     It is left as `None`.
  *   - `maxTeamSize` cannot be filled without misstating the measure: the only candidate column is
  *     `maxCoauthorsOnOneWork<Scope>`, which counts *coauthors* on one work, one fewer than the
  *     team. `NdjsonMetricStore` already refuses to map `max-team-size` for this reason, so the
  *     builder leaves it as `None` instead of quoting a coauthor count as a team size.
  *
  * `sourceDataset` is a derived attribution, not a profile column: the profile frame has no dataset
  * column, so the builder reports the dataset(s) recorded on the researcher's authored edges. An
  * identity with no authored edge has an empty attribution, which is the measured absence.
  *
  * ## Determinism
  *
  * No clock, locale, random source or environment value is read. Documents are returned sorted by
  * `researcherId`, so the same inputs always produce the same document order.
  */
object ResearcherProfileDocumentBuilder {

  // Relation names are the exported TABLE names from Spark's load manifest, which carry the
  // identity scope (`-all`), and are the names the runtime read stores use
  // (NdjsonResearcherDirectory, NdjsonMetricStore). The bare names were never exported, so
  // ingestion over a real upload failed before this (Phase 15, 2026-11-21).

  /** The exported relation holding the profile rows. */
  val ProfilesRelation: String = "semantic-researcher-profile-all"

  /** The exported relation holding the identity nodes and the derived `displayName`. */
  val NodesRelation: String = "researcher-nodes-all"

  /** The exported relation holding author -> work edges. */
  val AuthoredEdgesRelation: String = "authored-edges-all"

  /** The exported relation holding coauthorship edges. */
  val CoauthorEdgesRelation: String = "coauthored-with-all"

  /** The exported relation holding the per-researcher metrics. */
  val MetricsRelation: String = "researcher-metrics-all"

  /** The resolved-only identity scope, as Phase 6 writes it. */
  val ResolvedOnlyScope: String = "resolved-only"

  /** The including-provisional identity scope, as Phase 6 writes it. */
  val IncludingProvisionalScope: String = "including-provisional"

  /** The identity status of a resolved node. */
  val ResolvedStatus: String = "resolved"

  /** The identity status of a provisional node. */
  val ProvisionalStatus: String = "provisional"

  /** The relations this builder consumes, already read as store-neutral rows. */
  final case class Sources(
      profiles: Vector[Row],
      nodes: Vector[Row],
      authoredEdges: Vector[Row],
      coauthorEdges: Vector[Row],
      metrics: Vector[Row]
  )

  /** Read the five relations from `location`, then build the documents. */
  def fromLocation(
      location: ReadPortLocation
  ): Either[ResearcherBuildError, Vector[SemanticDocument]] =
    if (location == null)
      Left(ResearcherBuildError.MissingRelation("location", "no read port location was supplied"))
    else {
      val reader = new NdjsonRelationReader(location)
      for {
        profiles <- required(reader, ProfilesRelation)
        nodes <- required(reader, NodesRelation)
        authored <- required(reader, AuthoredEdgesRelation)
        coauthors <- required(reader, CoauthorEdgesRelation)
        metrics <- required(reader, MetricsRelation)
        documents <- documents(
          Sources(profiles, nodes, authored, coauthors, metrics)
        )
      } yield documents
    }

  /** Build the rendered documents from rows that were already read. */
  def documents(
      sources: Sources
  ): Either[ResearcherBuildError, Vector[SemanticDocument]] =
    if (sources == null)
      Left(ResearcherBuildError.EmptyInput("no relation sources were supplied"))
    else
      inputs(sources).map(_.sortBy(_.researcherId).map(ResearcherProfileRenderer.render))

  /** Build the typed renderer inputs from rows that were already read. */
  def inputs(sources: Sources): Either[ResearcherBuildError, Vector[ResearcherProfileInput]] =
    if (sources == null)
      Left(ResearcherBuildError.EmptyInput("no relation sources were supplied"))
    else
      for {
        selected <- selectedProfiles(sources.profiles)
        names <- nodeNames(sources.nodes)
        metricRows <- metricsById(sources.metrics)
        inputs <- selected.foldLeft[Either[ResearcherBuildError, Vector[
          ResearcherProfileInput
        ]]](Right(Vector.empty)) { (acc, profile) =>
          acc.flatMap(soFar => inputOf(profile, names, metricRows, sources).map(soFar :+ _))
        }
      } yield inputs

  /** One selected profile row, with the values this builder reads. */
  private final case class SelectedProfile(
      researcherId: String,
      identityScope: String,
      identityStatus: String,
      workCount: Option[Long],
      firstYear: Option[Int],
      lastYear: Option[Int]
  )

  /** Keep one profile per identity: resolved from `resolved-only`, provisional from
    * `including-provisional`. See the object documentation for why this is a selection, not a
    * derivation.
    */
  private def selectedProfiles(
      rows: Vector[Row]
  ): Either[ResearcherBuildError, Vector[SelectedProfile]] = {
    val kept = Vector.newBuilder[SelectedProfile]
    val seen = scala.collection.mutable.LinkedHashMap.empty[String, String]
    var failure: Option[ResearcherBuildError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        decodeProfile(row, index) match {
          case Left(error) => failure = Some(error)
          case Right(profile) =>
            scopeFor(profile.identityStatus) match {
              case None =>
                failure = Some(
                  ResearcherBuildError.MalformedRow(
                    ProfilesRelation,
                    index,
                    "identityStatus '" + profile.identityStatus +
                      "' is not one of resolved, provisional"
                  )
                )
              case Some(expectedScope) =>
                if (profile.identityScope != expectedScope) {
                  // The duplicate copy of a resolved identity under `including-provisional`, or a
                  // `resolved-only` copy of a provisional identity. It is not this identity's
                  // chosen row, so it is skipped rather than treated as a second document.
                  ()
                } else
                  seen.get(profile.researcherId) match {
                    case Some(previous) =>
                      failure = Some(
                        ResearcherBuildError.DuplicateIdentity(
                          profile.researcherId,
                          "both a '" + previous + "' and a '" + profile.identityScope +
                            "' row map to the same entity id"
                        )
                      )
                    case None =>
                      seen.update(profile.researcherId, profile.identityScope)
                      kept += profile
                      ()
                  }
            }
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None =>
        val result = kept.result()
        if (result.isEmpty)
          Left(
            ResearcherBuildError.EmptyInput(
              "relation '" + ProfilesRelation + "' held " + rows.size.toString +
                " row(s) but none is a status-appropriate profile"
            )
          )
        else Right(result)
    }
  }

  private def decodeProfile(
      row: Row,
      index: Int
  ): Either[ResearcherBuildError, SelectedProfile] =
    for {
      id <- requiredText(row, ProfilesRelation, index, "researcherId")
      scope <- requiredText(row, ProfilesRelation, index, "identityScope")
      status <- requiredText(row, ProfilesRelation, index, "identityStatus")
    } yield SelectedProfile(
      researcherId = id,
      identityScope = scope,
      identityStatus = status,
      workCount = row.long("workCount"),
      firstYear = row.long("firstYear").filter(isInt).map(_.toInt),
      lastYear = row.long("lastYear").filter(isInt).map(_.toInt)
    )

  /** The scope a status belongs to, or `None` for an unknown status. */
  private def scopeFor(status: String): Option[String] =
    status match {
      case ResolvedStatus => Some(ResolvedOnlyScope)
      case ProvisionalStatus => Some(IncludingProvisionalScope)
      case _ => None
    }

  /** Identity id -> exported display name. A `null` (or blank) name is `None`, preserved as a
    * recorded absence rather than replaced.
    */
  private def nodeNames(
      rows: Vector[Row]
  ): Either[ResearcherBuildError, Map[String, Option[String]]] = {
    val names = scala.collection.mutable.LinkedHashMap.empty[String, Option[String]]
    var failure: Option[ResearcherBuildError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        row.text("identityId").map(_.trim).filter(_.nonEmpty) match {
          case None =>
            failure = Some(
              ResearcherBuildError.MalformedRow(
                NodesRelation,
                index,
                "required column 'identityId' is absent or blank"
              )
            )
          case Some(id) =>
            if (names.contains(id))
              failure = Some(
                ResearcherBuildError.DuplicateIdentity(
                  id,
                  "relation '" + NodesRelation + "' holds more than one node for this id"
                )
              )
            else {
              val name = row.text("displayName").map(_.trim).filter(_.nonEmpty)
              names.update(id, name)
              ()
            }
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(names.toMap)
    }
  }

  /** Metrics row by researcher id; a duplicate is malformed rather than silently overwritten. */
  private def metricsById(
      rows: Vector[Row]
  ): Either[ResearcherBuildError, Map[String, Row]] = {
    val byId = scala.collection.mutable.LinkedHashMap.empty[String, Row]
    var failure: Option[ResearcherBuildError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        row.text("researcherId").map(_.trim).filter(_.nonEmpty) match {
          case None =>
            failure = Some(
              ResearcherBuildError.MalformedRow(
                MetricsRelation,
                index,
                "required column 'researcherId' is absent or blank"
              )
            )
          case Some(id) =>
            if (byId.contains(id))
              failure = Some(
                ResearcherBuildError.DuplicateIdentity(
                  id,
                  "relation '" + MetricsRelation + "' holds more than one row for this id"
                )
              )
            else {
              byId.update(id, row)
              ()
            }
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(byId.toMap)
    }
  }

  private def inputOf(
      profile: SelectedProfile,
      names: Map[String, Option[String]],
      metrics: Map[String, Row],
      sources: Sources
  ): Either[ResearcherBuildError, ResearcherProfileInput] =
    names.get(profile.researcherId) match {
      case None => Left(ResearcherBuildError.MissingNodeRow(profile.researcherId))
      case Some(maybeName) =>
        val evidence = authoredEvidence(profile.researcherId, sources.authoredEdges)
        val suffix = metricSuffix(profile.identityScope)
        val metricRow = metrics.get(profile.researcherId)
        Right(
          ResearcherProfileInput(
            researcherId = profile.researcherId,
            displayName = maybeName.getOrElse(""),
            identityScope = profile.identityScope,
            // No exported relation carries a topic per researcher: unavailable, not empty.
            topics = Vector.empty,
            // No exported relation carries an affiliation per identity: unavailable, not empty.
            institutions = Vector.empty,
            coauthorNames = coauthorNames(profile.researcherId, names, sources.coauthorEdges),
            publicationCount = profile.workCount,
            distinctCoauthorCount =
              metricRow.flatMap(row => row.long("distinctCoauthorCount" + suffix)),
            // Not `maxCoauthorsOnOneWork`: that column counts coauthors, which is one fewer than a
            // team. Quoting it as a team size would misstate the measure (NdjsonMetricStore states
            // the same rule), so it is unavailable rather than approximated.
            maxTeamSize = None,
            weightedDegree =
              metricRow.flatMap(row => row.long("weightedDegree" + suffix)).map(_.toDouble),
            // `components` is exported under the per-scope directories, not under `all` where the
            // profile lives, so a single location cannot supply it: unavailable, not empty.
            componentId = None,
            yearStart = profile.firstYear,
            yearEnd = profile.lastYear,
            sourceDataset = evidence.sources.mkString(", "),
            evidenceWorkIds = evidence.workIds
          )
        )
    }

  /** The metric column suffix for a profile scope. */
  private def metricSuffix(identityScope: String): String =
    if (identityScope == ResolvedOnlyScope) "ResolvedOnly" else "IncludingProvisional"

  /** Work ids and dataset sources recorded on this researcher's authored edges. */
  private def authoredEvidence(
      researcherId: String,
      rows: Vector[Row]
  ): Evidence = {
    val workIds = Vector.newBuilder[String]
    val sources = Vector.newBuilder[String]
    rows.foreach { row =>
      if (row.text("authorId").contains(researcherId)) {
        row.text("workId").map(_.trim).filter(_.nonEmpty).foreach(workIds += _)
        row.text("source").map(_.trim).filter(_.nonEmpty).foreach(sources += _)
      }
    }
    Evidence(workIds.result().distinct.sorted, sources.result().distinct.sorted)
  }

  private final case class Evidence(workIds: Vector[String], sources: Vector[String])

  /** Names of this researcher's coauthors, taken only from names the node relation recorded.
    *
    * The coauthorship edge carries endpoint ids, not names. A coauthor whose `displayName` is
    * `null` therefore contributes no name: the id is never substituted for it.
    */
  private def coauthorNames(
      researcherId: String,
      names: Map[String, Option[String]],
      rows: Vector[Row]
  ): Vector[String] = {
    val collected = Vector.newBuilder[String]
    rows.foreach { row =>
      val left = row.text("researcherA").map(_.trim)
      val right = row.text("researcherB").map(_.trim)
      val other =
        if (left.contains(researcherId)) right
        else if (right.contains(researcherId)) left
        else None
      other.flatMap(id => names.getOrElse(id, None)).foreach(collected += _)
    }
    collected.result().distinct
  }

  private def required(
      reader: NdjsonRelationReader,
      relation: String
  ): Either[ResearcherBuildError, Vector[Row]] =
    reader.read(relation) match {
      case Right(rows) => Right(rows)
      case Left(RelationError.MissingRelation(_, _, _)) =>
        Left(
          ResearcherBuildError.MissingRelation(
            relation,
            "no ndjson sibling was exported for this run and version"
          )
        )
      case Left(RelationError.EmptyRelation(_, _, _)) =>
        Left(
          ResearcherBuildError.EmptyInput(
            "relation '" + relation + "' was exported but holds no row"
          )
        )
      case Left(error) => Left(ResearcherBuildError.UnreadableRelation(relation, error.message))
    }

  private def requiredText(
      row: Row,
      relation: String,
      index: Int,
      column: String
  ): Either[ResearcherBuildError, String] =
    row.text(column).map(_.trim).filter(_.nonEmpty) match {
      case Some(value) => Right(value)
      case None =>
        Left(
          ResearcherBuildError.MalformedRow(
            relation,
            index,
            "required column '" + column + "' is absent or blank"
          )
        )
    }

  private def isInt(value: Long): Boolean =
    value >= Int.MinValue.toLong && value <= Int.MaxValue.toLong
}
