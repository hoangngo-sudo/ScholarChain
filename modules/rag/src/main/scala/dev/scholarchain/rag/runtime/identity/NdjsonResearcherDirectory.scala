package dev.scholarchain.rag.runtime.identity

import dev.scholarchain.rag.runtime.source.NdjsonRelationReader
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.runtime.source.RelationError
import dev.scholarchain.storage.model.Row

/** A [[ResearcherDirectory]] over the exported `researcher-nodes` relation.
  *
  * ## What the relation actually carries
  *
  * The Phase 6 export writes one row per Phase 5 identity node with the resolved columns
  * `identityId`, `identityStatus`, `clusterId`, `memberCount`, `memberMentionIds`,
  * `clusterPolicyVersion`, `windowStartYear` and `windowEndYear`. **It carries no display name and
  * no alias column**: `CanonicalSchemas.Researcher` declares neither, the semantic profile quotes
  * counts and a template sentence, and `authored-edges` carries only mention and identity ids. The
  * alias-bearing `CanonicalResearcher` record is a Phase 4 input and is not exported by
  * `GraphExporter`.
  *
  * The store therefore does not invent a name. If a future export adds `displayName` and `aliases`
  * columns beside the identity columns, the reader uses them; if they are absent, `displayName` is
  * the empty string and `aliases` is empty, and `findByNormalizedName` returns no candidate because
  * there is no recorded name to normalise. That is a recorded absence, not a match failure the
  * resolver should read as "no such person".
  *
  * ## Scope
  *
  * `identityScope` is derived from `identityStatus` with the closed two-population mapping the
  * Phase 6 rules state: `resolved` is the `resolved-only` population, `provisional` is the
  * `including-provisional` population. A provisional node is never presented as a resolved
  * researcher.
  *
  * ## Immutability
  *
  * Every row is read and indexed once, in the constructor. No read touches the store afterwards,
  * the constructor never throws, and the outcome is exposed as [[loadResult]] so a wiring or
  * operations reader can tell a missing relation from an empty one from a malformed line.
  *
  * @param location
  *   where the run's exported relations live
  * @param relation
  *   the relation name; defaults to the exported identity-node table
  */
final class NdjsonResearcherDirectory(
    location: ReadPortLocation,
    relation: String = NdjsonResearcherDirectory.ResearcherNodesRelation
) extends ResearcherDirectory {

  private val loaded: Either[RelationError, Vector[DirectoryResearcher]] =
    new NdjsonRelationReader(location).read(relation).flatMap(rows => decodeRows(rows))

  private val researchers: Vector[DirectoryResearcher] =
    loaded.getOrElse(Vector.empty).sortBy(_.canonicalId)

  private val byId: Map[String, DirectoryResearcher] =
    researchers.map(researcher => researcher.canonicalId -> researcher).toMap

  private val byName: Map[String, Vector[DirectoryResearcher]] = {
    val pairs = for {
      researcher <- researchers
      name <- (researcher.displayName +: researcher.aliases)
    } yield NameNormaliser.normalise(name) -> researcher
    pairs
      .filter(pair => pair._1.nonEmpty)
      .groupBy(_._1)
      .view
      .mapValues(entries => entries.map(_._2).sortBy(_.canonicalId).distinctBy(_.canonicalId))
      .toMap
  }

  /** The typed outcome of the construction-time read. */
  def loadResult: Either[RelationError, Vector[DirectoryResearcher]] = loaded

  /** Every researcher the relation recorded, ascending by canonical id. */
  def all: Vector[DirectoryResearcher] = researchers

  /** The researcher with that canonical id, or `None`. */
  def findById(canonicalId: String): Option[DirectoryResearcher] =
    if (canonicalId == null) None else byId.get(canonicalId)

  /** Every researcher whose recorded display name or alias normalises to the same value.
    *
    * Empty when the export records no name, which is the shipped schema's situation; see the class
    * documentation.
    */
  def findByNormalizedName(normalizedName: String): Vector[DirectoryResearcher] =
    if (normalizedName == null) Vector.empty
    else byName.getOrElse(NameNormaliser.normalise(normalizedName), Vector.empty)

  private def decodeRows(
      rows: Vector[Row]
  ): Either[RelationError, Vector[DirectoryResearcher]] = {
    val decoded = Vector.newBuilder[DirectoryResearcher]
    var failure: Option[RelationError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        row.text("identityId").filter(_.trim.nonEmpty) match {
          case None =>
            failure = Some(
              RelationError.MalformedRow(relation, index, "required column 'identityId' is absent")
            )
          case Some(identityId) =>
            // `identityStatus` is non-nullable and closed in the producing schema. A missing or
            // unknown value is a row the reader cannot classify, so it is refused rather than
            // guessed: marking a row resolved would assert a Phase 5 identity claim, and marking
            // it provisional would deny one.
            scopeOf(row.text("identityStatus").getOrElse("")) match {
              case None =>
                failure = Some(
                  RelationError.MalformedRow(
                    relation,
                    index,
                    "column 'identityStatus' is absent or not one of resolved, provisional"
                  )
                )
              case Some(scope) =>
                decoded += DirectoryResearcher(
                  canonicalId = identityId,
                  displayName = row.text("displayName").getOrElse(""),
                  aliases = row.textList("aliases").getOrElse(Vector.empty),
                  affiliations = row.textList("affiliationInstitutionIds").getOrElse(Vector.empty),
                  identityScope = scope
                )
            }
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(decoded.result())
    }
  }

  private def scopeOf(identityStatus: String): Option[String] =
    if (identityStatus == NdjsonResearcherDirectory.ResolvedStatus)
      Some(DirectoryResearcher.ResolvedOnly)
    else if (identityStatus == NdjsonResearcherDirectory.ProvisionalStatus)
      Some(DirectoryResearcher.IncludingProvisional)
    else None
}

object NdjsonResearcherDirectory {

  /** The exported identity-node relation name. */
  val ResearcherNodesRelation: String = "researcher-nodes-all"

  /** The status value of a resolved identity node, as `IdentityStatus` writes it. */
  val ResolvedStatus: String = "resolved"

  /** The status value of a provisional identity node. */
  val ProvisionalStatus: String = "provisional"
}
