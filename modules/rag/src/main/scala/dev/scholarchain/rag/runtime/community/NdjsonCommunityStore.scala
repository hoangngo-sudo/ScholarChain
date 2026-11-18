package dev.scholarchain.rag.runtime.community

import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue
import dev.scholarchain.rag.runtime.source.NdjsonRelationReader
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.runtime.source.RelationError
import dev.scholarchain.storage.model.Row

/** A [[CommunityStore]] over the exported `community-membership` and `bridge-scores` relations.
  *
  * ## Community facts
  *
  * `community-membership-<scope>` is the only community-level relation the export writes: the
  * per-community table is not exported (`GraphExporter` writes `community-membership` only), so the
  * community-level measures are read from the aggregate columns it repeats on every member row and
  * de-duplicated by `communityId`:
  *
  *   - `memberCount` <- `communitySize` (the distinct member count, not the row count);
  *   - `internalEdgeCount` <- `communityEdgeCount` (the builder writes the internal edge count into
  *     this column: `LabelPropagationBuilder` aliases `communityInternal`);
  *   - `crossCommunityEdgeCount` <- `communityCrossEdgeCount`;
  *   - `yearStart`/`yearEnd` <- the row's window, which is the run's window;
  *   - `metricVersion` <- the row's `policyVersion`, the derivation that produced the row;
  *   - `runId` <- the configured run, because the relation carries no run column.
  *
  * `topMemberIds`, `sharedTopics` and `institutions` have **no column in the exported relation**.
  * They are returned empty and the port's readers must treat that as "not recorded", not as "none".
  * They are never derived from the rows this store happens to read.
  *
  * ## Bridge facts
  *
  * `BridgeFact` requires `weightedDegree` (collaboration popularity) and `participationCoefficient`
  * in addition to `degree`, and `bridge-scores-<scope>` carries only the unweighted `degree` and
  * the participation coefficient as `bridgeScore` (its own documentation defines the score as that
  * coefficient). Reporting `degree` as a weighted degree, or the same coefficient twice under two
  * names, would state a measure the run did not take. The store therefore **withholds** every
  * bridge fact and reports the absent columns through [[bridgeGaps]]; every resolved researcher is
  * then reported by the analyst as having no stored bridge score, which is the port's typed "not
  * measured" answer. A row whose stored `bridgeScore` is `null` (degree zero) is never turned into
  * `0.0`.
  *
  * `bridge-participation-<scope>` is read for its row count only: its measures (mean and maximum
  * bridge score per community, defined-member count, high-bridge member count) have no field in
  * [[CommunityStore]] or [[CommunityFact]], so no port method can quote them.
  *
  * ## Immutability
  *
  * Both scopes of both relations are read once, in the constructor. No method throws and each load
  * outcome is exposed as a typed [[RelationError]].
  *
  * @param location
  *   where the run's exported relations live
  * @param datasetCatalogue
  *   the recorded dataset-level facts, supplied by the run's metadata
  * @param membershipRelationPrefix
  *   the relation family; the identity scope is appended as `-<scope>`
  * @param bridgeRelationPrefix
  *   the bridge relation family; the identity scope is appended as `-<scope>`
  * @param participationRelationPrefix
  *   the participation relation family; the identity scope is appended as `-<scope>`
  */
final class NdjsonCommunityStore(
    location: ReadPortLocation,
    datasetCatalogue: DatasetCatalogue,
    membershipRelationPrefix: String = NdjsonCommunityStore.MembershipRelationPrefix,
    bridgeRelationPrefix: String = NdjsonCommunityStore.BridgeRelationPrefix,
    participationRelationPrefix: String = NdjsonCommunityStore.ParticipationRelationPrefix
) extends CommunityStore {

  import NdjsonCommunityStore._

  private val reader = new NdjsonRelationReader(location)

  private val membershipLoads: Map[String, Either[RelationError, Vector[MembershipRow]]] =
    NdjsonCommunityStore.Scopes.map(scope => scope -> loadMembership(scope)).toMap

  private val bridgeLoads: Map[String, Either[RelationError, Vector[BridgeRow]]] =
    NdjsonCommunityStore.Scopes.map(scope => scope -> loadBridges(scope)).toMap

  private val participationLoads: Map[String, Either[RelationError, Int]] =
    NdjsonCommunityStore.Scopes.map(scope => scope -> loadParticipation(scope)).toMap

  /** The typed outcome of the community-membership read for one scope. */
  def membershipLoad(scope: String): Either[RelationError, Int] =
    membershipLoads
      .getOrElse(scope, Left(RelationError.InvalidLocation(unknownScope(scope))))
      .map(_.size)

  /** The typed outcome of the bridge-scores read for one scope. */
  def bridgeLoad(scope: String): Either[RelationError, Int] =
    bridgeLoads
      .getOrElse(scope, Left(RelationError.InvalidLocation(unknownScope(scope))))
      .map(_.size)

  /** The typed outcome of the bridge-participation read for one scope. */
  def participationLoad(scope: String): Either[RelationError, Int] =
    participationLoads.getOrElse(scope, Left(RelationError.InvalidLocation(unknownScope(scope))))

  /** The bridge columns `BridgeFact` needs and the exported relation does not carry. */
  def bridgeGaps: Vector[String] = BridgeGaps

  /** The number of stored bridge rows withheld for one scope. */
  def withheldBridgeRows(scope: String): Int =
    bridgeLoads.getOrElse(scope, Right(Vector.empty)).getOrElse(Vector.empty).size

  /** The dataset-level facts the run recorded. */
  def catalogue: DatasetCatalogue = datasetCatalogue

  /** One community, or `None`. */
  def community(communityId: String, identityScope: String): Option[CommunityFact] =
    communitiesOf(identityScope).find(fact => fact.communityId == communityId)

  /** The largest communities, descending by member count, at most `limit`. */
  def largestCommunities(identityScope: String, limit: Int): Vector[CommunityFact] = {
    val bound = math.max(1, limit)
    communitiesOf(identityScope).sortBy(fact => (-fact.memberCount, fact.communityId)).take(bound)
  }

  /** The membership of `researcherIds`. */
  def memberships(
      researcherIds: Vector[String],
      identityScope: String
  ): Vector[CommunityMembership] =
    membershipRowsOf(identityScope)
      .filter(row => researcherIds.contains(row.researcherId))
      .map(row =>
        CommunityMembership(
          researcherId = row.researcherId,
          displayName = "",
          communityId = row.communityId,
          identityScope = row.identityScope
        )
      )
      .sortBy(row => row.researcherId)

  /** The bridge facts for `researcherIds`, ascending by bridge score then id.
    *
    * Always empty: see the class documentation. Withholding a fact is the port's way of saying the
    * measure was not taken, and it is visible to the analyst, which reports the researcher as
    * missing a bridge score.
    */
  def bridges(researcherIds: Vector[String], identityScope: String): Vector[BridgeFact] =
    Vector.empty

  private def communitiesOf(identityScope: String): Vector[CommunityFact] =
    membershipRowsOf(identityScope)
      .distinctBy(_.communityId)
      .sortBy(_.communityId)
      .map(row =>
        CommunityFact(
          communityId = row.communityId,
          identityScope = row.identityScope,
          memberCount = row.communitySize,
          crossCommunityEdgeCount = row.crossCommunityEdgeCount,
          internalEdgeCount = row.communityEdgeCount,
          yearStart = row.windowStart,
          yearEnd = row.windowEnd,
          topMemberIds = Vector.empty,
          sharedTopics = Vector.empty,
          institutions = Vector.empty,
          metricVersion = row.policyVersion,
          runId = if (location == null) "" else location.runId
        )
      )

  private def membershipRowsOf(identityScope: String): Vector[MembershipRow] =
    membershipLoads.getOrElse(identityScope, Right(Vector.empty)).getOrElse(Vector.empty)

  private def unknownScope(scope: String): String =
    "identity scope '" + String.valueOf(scope) + "' is not one of " +
      NdjsonCommunityStore.Scopes.mkString(", ")

  private def loadMembership(scope: String): Either[RelationError, Vector[MembershipRow]] =
    reader
      .read(membershipRelationPrefix + "-" + scope)
      .flatMap(rows => decodeMembership(scope, membershipRelationPrefix + "-" + scope, rows))

  private def loadBridges(scope: String): Either[RelationError, Vector[BridgeRow]] =
    reader
      .read(bridgeRelationPrefix + "-" + scope)
      .flatMap(rows => decodeBridges(bridgeRelationPrefix + "-" + scope, rows))

  private def loadParticipation(scope: String): Either[RelationError, Int] =
    reader.read(participationRelationPrefix + "-" + scope).map(_.size)

  private def decodeMembership(
      scope: String,
      relation: String,
      rows: Vector[Row]
  ): Either[RelationError, Vector[MembershipRow]] = {
    val builder = Vector.newBuilder[MembershipRow]
    var failure: Option[RelationError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        MembershipRow.of(row, scope) match {
          case Left(detail) => failure = Some(RelationError.MalformedRow(relation, index, detail))
          case Right(value) => builder += value
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(builder.result())
    }
  }

  private def decodeBridges(
      relation: String,
      rows: Vector[Row]
  ): Either[RelationError, Vector[BridgeRow]] = {
    val builder = Vector.newBuilder[BridgeRow]
    var failure: Option[RelationError] = None
    rows.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        BridgeRow.of(row) match {
          case Left(detail) => failure = Some(RelationError.MalformedRow(relation, index, detail))
          case Right(value) => builder += value
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(builder.result())
    }
  }
}

object NdjsonCommunityStore {

  /** The exported community-membership relation family. */
  val MembershipRelationPrefix: String = "community-membership"

  /** The exported bridge-scores relation family. */
  val BridgeRelationPrefix: String = "bridge-scores"

  /** The exported bridge-participation relation family. */
  val ParticipationRelationPrefix: String = "bridge-participation"

  /** The two identity scopes the export publishes, in a fixed order. */
  val Scopes: Vector[String] =
    Vector(CommunityFact.defaultScope, "including-provisional")

  /** The `BridgeFact` measures the exported bridge relation does not carry. */
  val BridgeGaps: Vector[String] =
    Vector(
      "weightedDegree: bridge-scores carries only the unweighted degree",
      "participationCoefficient: bridge-scores stores one coefficient, as bridgeScore, and " +
        "quoting it twice would present one measurement as two"
    )

  /** One decoded membership row with its community aggregates. */
  private[community] final case class MembershipRow(
      researcherId: String,
      identityScope: String,
      communityId: String,
      communitySize: Long,
      communityEdgeCount: Long,
      crossCommunityEdgeCount: Long,
      windowStart: Int,
      windowEnd: Int,
      policyVersion: String
  )

  private[community] object MembershipRow {

    def of(row: Row, scope: String): Either[String, MembershipRow] =
      for {
        researcherId <- requiredText(row, "researcherId")
        communityId <- requiredText(row, "communityId")
        communitySize <- requiredLong(row, "communitySize")
        edgeCount <- requiredLong(row, "communityEdgeCount")
        crossEdgeCount <- requiredLong(row, "communityCrossEdgeCount")
        windowStart <- requiredLong(row, "windowStartYear")
        windowEnd <- requiredLong(row, "windowEndYear")
        policyVersion <- requiredText(row, "policyVersion")
      } yield MembershipRow(
        researcherId = researcherId,
        identityScope = scope,
        communityId = communityId,
        communitySize = communitySize,
        communityEdgeCount = edgeCount,
        crossCommunityEdgeCount = crossEdgeCount,
        windowStart = windowStart.toInt,
        windowEnd = windowEnd.toInt,
        policyVersion = policyVersion
      )

    private def requiredText(row: Row, column: String): Either[String, String] =
      row.text(column).filter(_.trim.nonEmpty).toRight("required column '" + column + "' is absent")

    private def requiredLong(row: Row, column: String): Either[String, Long] =
      row.long(column).toRight("required column '" + column + "' is absent")
  }

  /** One decoded bridge row. Only the measured columns are kept. */
  private[community] final case class BridgeRow(
      researcherId: String,
      identityScope: String,
      communityId: String,
      degree: Long,
      bridgeScore: Option[Double],
      neighbourCommunityCount: Long,
      isCommunityBoundaryNode: Boolean
  )

  private[community] object BridgeRow {

    def of(row: Row): Either[String, BridgeRow] =
      for {
        researcherId <- requiredText(row, "researcherId")
        identityScope <- requiredText(row, "identityScope")
        communityId <- requiredText(row, "communityId")
        degree <- requiredLong(row, "degree")
        neighbourCount <- requiredLong(row, "distinctNeighbourCommunities")
        boundary <- requiredBool(row, "isCommunityBoundaryNode")
      } yield BridgeRow(
        researcherId = researcherId,
        identityScope = identityScope,
        communityId = communityId,
        degree = degree,
        bridgeScore = row.double("bridgeScore"),
        neighbourCommunityCount = neighbourCount,
        isCommunityBoundaryNode = boundary
      )

    private def requiredText(row: Row, column: String): Either[String, String] =
      row.text(column).filter(_.trim.nonEmpty).toRight("required column '" + column + "' is absent")

    private def requiredLong(row: Row, column: String): Either[String, Long] =
      row.long(column).toRight("required column '" + column + "' is absent")

    private def requiredBool(row: Row, column: String): Either[String, Boolean] =
      row.bool(column).toRight("required column '" + column + "' is absent")
  }
}
