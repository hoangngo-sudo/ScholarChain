package dev.scholarchain.spark.community

import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the community-detection output.
  *
  * Nothing is inferred. A column that appears, disappears or changes type is a compile-time-visible
  * edit here rather than a silent difference between two runs, exactly as in the canonical, graph,
  * metrics, component and path layers.
  *
  * **Three tables per identity scope.** A community is a variable-length object, so it cannot share
  * one row across scopes the way the S3 metrics table does. Each scope publishes its **own**
  * membership table, its **own** community table and its **own** cross-community edge table, and
  * every row of all three carries the `identityScope` column from
  * [[dev.scholarchain.spark.metrics.IdentityScope]]. A consumer therefore cannot obtain a community
  * figure without having chosen a scope, and no table mixes the two.
  */
object CommunitySchemas {

  /** One membership row: the community assignment of one researcher node of one scope.
    *
    * `label` is the propagated community id and `communityId` is the published id (a bijective,
    * reproducible renaming of `label`; see [[LabelPropagation.IdRelabellingRule]]).
    * `crossCommunityDegrees` is the number of the node's in-scope distinct neighbours that are in a
    * different community. A provisional node is a disputed mention; a community that contains one
    * is joined through disputed mentions, never a verified collaboration network.
    */
  val Membership: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("communityId", StringType, nullable = false),
      StructField("communitySize", LongType, nullable = false),
      StructField("communityResolvedMemberCount", LongType, nullable = false),
      StructField("communityProvisionalMemberCount", LongType, nullable = false),
      StructField("communityEdgeCount", LongType, nullable = false),
      StructField("communityCrossEdgeCount", LongType, nullable = false),
      StructField("communityIsSingleton", BooleanType, nullable = false),
      StructField("nodeDegree", LongType, nullable = false),
      StructField("crossCommunityDegrees", LongType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("seed", LongType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The membership column names, in schema order. */
  val MembershipColumns: Vector[String] = Membership.fieldNames.toVector

  /** One community row of one scope.
    *
    * `memberCount` (rows) and `communitySize` (`countDistinct` of members) are measured by
    * different aggregates, so a duplicated membership row makes them disagree and fails the build.
    *
    * `internalEdgeCount` counts undirected in-scope edges with both endpoints in the community;
    * `crossEdgeCount` counts edges with endpoints in two different communities. Their sum is the
    * scope's distinct undirected edge count, and the build asserts it.
    */
  val Community: StructType = StructType(
    Seq(
      StructField("communityId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("communitySize", LongType, nullable = false),
      StructField("memberCount", LongType, nullable = false),
      StructField("resolvedMemberCount", LongType, nullable = false),
      StructField("provisionalMemberCount", LongType, nullable = false),
      StructField("internalEdgeCount", LongType, nullable = false),
      StructField("crossEdgeCount", LongType, nullable = false),
      StructField("totalDegree", LongType, nullable = false),
      StructField("singletonCommunity", BooleanType, nullable = false),
      StructField("communityNodeShare", DoubleType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("seed", LongType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The community column names, in schema order. */
  val CommunityColumns: Vector[String] = Community.fieldNames.toVector

  /** One **cross-community** edge of one scope: an in-scope undirected coauthorship edge whose two
    * endpoints carry different community ids.
    *
    * Exactly one row per distinct bridging edge. `communityLow` is the smaller of the two community
    * ids so the row has one identity under either traversal direction, and the pair
    * `(communityLow, communityHigh)` aggregates to the number of bridging edges between two
    * communities. `provenanceLow`/`provenanceHigh` are the endpoint identity statuses of the
    * underlying S2 edge, and `jointPublicationCount` and `firstCollaborationYear` are copied from
    * it, so a bridging edge keeps the evidence of the edge it came from.
    */
  val CrossEdge: StructType = StructType(
    Seq(
      StructField("researcherA", StringType, nullable = false),
      StructField("researcherB", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("communityLow", StringType, nullable = false),
      StructField("communityHigh", StringType, nullable = false),
      StructField("provenanceLow", StringType, nullable = false),
      StructField("provenanceHigh", StringType, nullable = false),
      StructField("jointPublicationCount", LongType, nullable = false),
      StructField("firstCollaborationYear", IntegerType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The cross-edge column names, in schema order. */
  val CrossEdgeColumns: Vector[String] = CrossEdge.fieldNames.toVector

  /** The one-row coverage block carried next to both community scopes.
    *
    * It repeats the recorded identity-coverage figures (RR3) and adds the community counts
    * **measured** in each scope, the rounds each scope actually ran, the configured bound and the
    * seed, plus the caveat sentence that names every reading hazard of these tables.
    */
  val Coverage: StructType = StructType(
    Seq(
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("coverageSource", StringType, nullable = false),
      StructField("decidedPairRows", LongType, nullable = false),
      StructField("authorCandidatePairs", LongType, nullable = false),
      StructField("workCandidatePairs", LongType, nullable = false),
      StructField("acceptedAuthorPairs", LongType, nullable = false),
      StructField("conflictedAuthorPairs", LongType, nullable = false),
      StructField("unresolvedAuthorPairs", LongType, nullable = false),
      StructField("recordedAcceptedSharePercent", DoubleType, nullable = false),
      StructField("resolvedResearcherNodes", LongType, nullable = false),
      StructField("provisionalResearcherNodes", LongType, nullable = false),
      StructField("researcherNodes", LongType, nullable = false),
      StructField("provisionalNodesSuppressedByResolvedClaim", LongType, nullable = false),
      StructField("resolvedOnlyCommunities", LongType, nullable = false),
      StructField("includingProvisionalCommunities", LongType, nullable = false),
      StructField("resolvedOnlySingletonCommunities", LongType, nullable = false),
      StructField("includingProvisionalSingletonCommunities", LongType, nullable = false),
      StructField("resolvedOnlyIterations", IntegerType, nullable = false),
      StructField("includingProvisionalIterations", IntegerType, nullable = false),
      StructField("resolvedOnlyConvergence", StringType, nullable = false),
      StructField("includingProvisionalConvergence", StringType, nullable = false),
      StructField("maxIterations", IntegerType, nullable = false),
      StructField("seed", LongType, nullable = false),
      StructField("caveat", StringType, nullable = false)
    )
  )

  /** The coverage-block column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
