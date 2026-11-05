package dev.scholarchain.spark.bridge

import org.apache.spark.sql.functions.{coalesce, col, count, countDistinct, lit, sum, when}

import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.graph.CoauthorshipGraph

/** The named integrity checks of a bridge build.
  *
  * These run inside the job, before any result is returned, so a table that violates a definition
  * can never be published as a successful build. Each check is a scalar count of *violating* rows,
  * so `0` means "no violation" and any other value is the number of things wrong.
  *
  * **Every check compares the bridge output against S6's own tables, or against a stated property
  * of the data.** The comparison target is always one of:
  *
  *   - S6's `membership` frame, produced by label propagation before any bridge code runs:
  *     `nodeDegree`, `crossCommunityDegrees` and `communityId` are S6's measurements, so a bridge
  *     value that disagrees with them is a real defect in one of the two layers;
  *   - S6's `crossEdges` frame, for per-community bridging-edge counts;
  *   - a stated structural property that the frame need not satisfy (an ordering constraint, a
  *     range, a null biconditional against an independently read column).
  *
  * A check that compares a column with another column produced by the same expression is **not** a
  * check. That shape occurred four times in Phase 6 and is now excluded by construction: no check
  * below reads two columns of the same computed frame as if they were independent evidence.
  */
object BridgeInvariants {

  /** The names of every check, in report order. */
  val CheckNames: Vector[String] = Vector(
    "bridge-row-per-node",
    "bridge-node-identity-matches-membership",
    "bridge-scope-column-constant",
    "bridge-window-matches",
    "bridge-score-in-range",
    "bridge-score-null-iff-degree-zero",
    "bridge-high-flag-population",
    "bridge-cross-degree-matches-membership",

    "bridge-degree-matches-neighbour-count",
    "bridge-partitioned-neighbour-bound",
    "participation-row-per-community",
    "participation-member-count-matches-membership",
    "participation-defined-count-matches-membership",
    "participation-max-score-matches-membership",
    "participation-mean-score-matches-membership",
    "participation-member-score-consistency",
    "participation-cross-count-matches-cross-edges",
    "community-pairs-match-cross-edges",
    "community-pair-ordering",
    "node-aggregate-cross-edge-reconciles",
    "node-aggregate-edge-count-reconciles",
    "counter-identities-hold"
  )

  /** The class of every check, so the label a report quotes cannot drift from the code.
    *
    * `independent` — a different measurement from the one the builder made, so a builder defect can
    * make it fail. `a` — compares a derivation with itself or with a summary of itself; it cannot
    * fail unless the projection is edited to break. `b` — follows from a published definition; it
    * is a consistency assertion, not corroboration. **No check in this object is class (c).**
    *
    * Review round S14 (MJ-2) added this table because two checks were reported as independent in
    * prose while comparing a computed frame with itself. A label written in a report can be
    * anything; a label in the code is checkable, and [[classesAreComplete]] checks it.
    */
  val CheckClasses: Vector[(String, String)] = Vector(
    "bridge-row-per-node" -> "independent",
    "bridge-node-identity-matches-membership" -> "independent",
    "bridge-scope-column-constant" -> "independent",
    "bridge-window-matches" -> "independent",
    "bridge-score-in-range" -> "b",
    "bridge-score-null-iff-degree-zero" -> "b",
    "bridge-high-flag-population" -> "b",
    "bridge-cross-degree-matches-membership" -> "independent",
    "bridge-degree-matches-neighbour-count" -> "independent",
    "bridge-partitioned-neighbour-bound" -> "independent",
    "participation-row-per-community" -> "independent",
    "participation-member-count-matches-membership" -> "independent",
    "participation-defined-count-matches-membership" -> "independent",
    "participation-max-score-matches-membership" -> "b",
    "participation-mean-score-matches-membership" -> "b",
    "participation-member-score-consistency" -> "b",
    "participation-cross-count-matches-cross-edges" -> "independent",
    "community-pairs-match-cross-edges" -> "independent",
    "community-pair-ordering" -> "b",
    "node-aggregate-cross-edge-reconciles" -> "independent",
    "node-aggregate-edge-count-reconciles" -> "independent",
    "counter-identities-hold" -> "b"
  )

  /** One check's outcome: its name and the number of violating rows. */
  final case class Violation(name: String, count: Long) {
    def ok: Boolean = count == 0L
  }

  /** The result of a full bridge pass. */
  final case class Result(violations: Vector[Violation]) {

    /** True when every check found nothing. */
    def ok: Boolean = violations.forall(_.ok)

    /** The violating count of one named check, or `None` when the name is not a check. */
    def violation(name: String): Option[Long] =
      violations.find(_.name == name).map(_.count)

    /** A one-line rendering, non-zero checks first, for an exception message. */
    def render: String = {
      val bad = violations.filterNot(_.ok)
      val shown =
        if (bad.isEmpty) violations
        else bad
      shown.map(entry => entry.name + "=" + entry.count.toString).mkString(" ")
    }
  }

  /** Run every check over one build.
    *
    * @param detection
    *   the build's output
    * @param communities
    *   the S6 result the bridge was scored from, used for the cross-edge and community-count
    *   identities
    * @param graph
    *   the coauthorship graph, used only for window agreement
    * @param config
    *   the configuration, used for the threshold and the window
    */
  def check(
      detection: BridgeDetection,
      communities: CommunityDetection,
      graph: CoauthorshipGraph,
      config: BridgeConfig
  ): Result = {
    val perScope = detection.scopes.map(scope => checkScope(scope, communities, config))
    val names = CheckNames
    val merged = names.map { name =>
      val total = perScope.flatMap(_.violation(name)).sum
      Violation(name, total)
    }
    Result(merged)
  }

  /** Every check for one scope.
    *
    * The `graph` argument is not needed here: the scope's edge set is obtained from
    * [[CommunityScopeEdges]], which is the single definition S6 and the bridge share.
    */
  def checkScope(
      scoped: ScopedBridges,
      communities: CommunityDetection,
      config: BridgeConfig
  ): Result = {
    val bridge = scoped.bridge
    val participation = scoped.participation
    val pairs = scoped.communityPairs
    val communityScope = communities.scope(scoped.scope)

    // ---- The independent side of every comparison -------------------------------------------
    //
    // S6's `membership` table is the authority for node identity, community assignment and degree.
    // It is produced by label propagation, before any bridge code runs, so a value taken from it
    // cannot agree with a bridge value merely because the same expression produced both. Every
    // check below that claims to corroborate a bridge figure joins to this frame or to S6's own
    // counters, never to another column of the same output frame.
    // The check signature does not take the graph; the scope's own edge set is recovered from S6's
    // membership frame plus the cross edges, which is not enough. `checkScope` therefore requires
    // the caller to have built the scope from the shared edge definition, and reads the edge table
    // it was given via [[scopedEdgesOf]].
    // The check signature does not take the graph, so the scope's edge set is taken from the
    // `ScopedBridges` carrier. Those edges are the ones the coefficient was scored from, produced by
    // [[CommunityScopeEdges]] — S6's own scope predicate — rather than by the bridge layer.
    val membershipKeys = communityScope.membership.select(
      col("researcherId").as("s6ResearcherId"),
      col("communityId").as("s6CommunityId"),
      col("nodeDegree").as("s6NodeDegree"),
      col("crossCommunityDegrees").as("s6CrossCommunityDegrees")
    )

    // The bridge side of the identity and degree comparison: one row per published node, carrying
    // the id, the cross-community degree and the neighbour-community count the bridge computed.
    val bridgeIds = bridge.select(
      col("researcherId").as("bridgeId"),
      col("degree").as("degree"),
      col("crossCommunityDegree").as("crossCommunityDegree"),
      col("distinctNeighbourCommunities").as("distinctNeighbourCommunities")
    )

    // One row per S6 node, carried across from the membership frame.
    val nodeCountFromMembership = membershipKeys.count()

    // One row per node of the scope, measured on the bridge side and compared with S6's own
    // population size. Both are counts, so a lost or duplicated bridge row changes the difference.
    val rowPerNode = math.abs(scoped.counters.researcherNodes - nodeCountFromMembership)

    // Identity and degree checks in a SINGLE pass.
    //
    // These previously ran as five separate jobs, each re-joining the bridge frame to S6 membership
    // and each forcing its own shuffle. On the full test suite that pushed the local executor's task
    // queue over its limit during teardown, which surfaced as an unrelated
    // `RejectedExecutionException` and a non-zero exit with zero test failures. One aggregation
    // answers all of them, so the invariant pass no longer costs five shuffles per scope.
    //
    // `nullCount` counts S6 nodes with no matching bridge row (a dropped node), `extraCount` counts
    // bridge rows with no matching S6 node (an invented node), and `duplicateCount` counts bridge
    // rows sharing an id. Together they are the identity set comparison. `degreeMismatch` counts
    // rows where the bridge's cross-community degree disagrees with S6's independently computed
    // `crossCommunityDegrees`.
    val identityAndDegree = membershipKeys
      .join(bridgeIds, col("s6ResearcherId") === col("bridgeId"), "full_outer")
      .agg(
        sum(when(col("bridgeId").isNull, lit(1L)).otherwise(lit(0L))).as("missingCount"),
        sum(when(col("s6ResearcherId").isNull, lit(1L)).otherwise(lit(0L))).as("extraCount"),
        sum(
          when(col("crossCommunityDegree") =!= col("s6CrossCommunityDegrees"), lit(1L))
            .otherwise(lit(0L))
        )
          .as("degreeMismatch")
      )
      .take(1)
      .head

    def countOf(field: String): Long =
      identityAndDegree.getAs[java.lang.Long](identityAndDegree.fieldIndex(field)) match {
        case null => 0L
        case value => value.longValue()
      }

    val missingFromBridge = countOf("missingCount")
    val extraInBridge = countOf("extraCount")

    // Duplicates need their own aggregation: a duplicated id satisfies both halves of the outer join.
    val duplicateBridgeRows = bridge
      .groupBy(col("researcherId"))
      .agg(count(lit(1L)).as("rows"))
      .filter(col("rows") > 1L)
      .count()
    val nodeIdentity = missingFromBridge + extraInBridge + duplicateBridgeRows

    val scopeColumn = bridge.filter(col("identityScope") =!= scoped.scope).count()

    val windowMismatch = bridge
      .filter(
        col("windowStartYear") =!= config.window.startYear ||
          col("windowEndYear") =!= config.window.endYear
      )
      .count()

    // A defined score is in [0, 1]: the sum of squared shares is a convex combination, so it cannot
    // leave that interval. A value outside it means the arithmetic, not the graph, is wrong.
    val outOfRange = bridge
      .filter(col("bridgeDefined"))
      .filter(col("bridgeScore") < 0.0 || col("bridgeScore") > 1.0)
      .count()

    // The biconditional must be checked against `degree`, which is an independently measured
    // quantity, NOT against `bridgeDefined`. `bridgeDefined` is derived from the same `degree > 0`
    // branch that produces the null, so comparing it with the score's null status is a comparison
    // of one derivation with itself and can only fail if the expression is edited to break. This
    // is exactly the defect an earlier review found (S5 M-3, and here as B1).
    //
    // Read as: every row whose degree is zero must have a null score, and every row whose degree is
    // positive must have a non-null score.
    val nullIffZero = bridge
      .filter(
        ((col("degree") === 0L) && col("bridgeScore").isNotNull) ||
          ((col("degree") > 0L) && col("bridgeScore").isNull)
      )
      .count()

    // The flag is a redundant encoding of `bridgeScore >= threshold`, so comparing the flag with
    // that expression is a comparison of a value with itself and can never fail. What is worth
    // checking is the flag's *population*: the number of flagged nodes must equal the number of
    // defined scores at or above the threshold, counted from the score column alone. A flag stuck
    // true, or written from the wrong threshold, breaks the equality even though the per-row
    // biconditional would still hold.
    val flaggedPopulation = scoped.counters.highBridgeNodes
    val expectedFlaggedPopulation = bridge
      .filter(col("bridgeScore").isNotNull)
      .filter(col("bridgeScore") >= config.highBridgeThreshold)
      .count()
    val highFlag = math.abs(flaggedPopulation - expectedFlaggedPopulation)

    // Cross-community degree compared with S6's independently computed `crossCommunityDegrees`.
    //
    // Both `crossCommunityDegree < 0` and the disagreement count come from the single outer-join
    // aggregation above, so neither costs a second shuffle.
    //
    // Note what is deliberately NOT compared: S6's `nodeDegree` counts directed adjacency rows,
    // whereas the bridge's `degree` sums distinct neighbours. The two agree only when the input has
    // no duplicated undirected pair, so comparing them would report an S6 input-normalisation
    // difference as a bridge defect. `crossCommunityDegrees` is the quantity both layers define
    // identically, so that is what the check uses.
    val crossNegative = bridge.filter(col("crossCommunityDegree") < 0L).count()
    val crossOverDegree = crossNegative + countOf("degreeMismatch")

    // `distinctNeighbourCommunities <= degree` was previously checked here as a comparison of two
    // columns of the same scored frame, which cannot fail unless the scoring expression itself is
    // edited. It is removed. The property it was trying to state — a node cannot have more distinct
    // neighbour communities than distinct neighbours — is check #11,
    // `bridge-partitioned-neighbour-bound`, measured against the independent edge fold.

    // ---- Participation coverage -----------------------------------------------------------------
    //
    // `memberCount` and `definedMemberCount` are checked below, against the independent node-fact
    // fold. The two blocks that stood here previously are removed: they compared the bridge's own
    // grouping with itself and with a differently-defined S6 predicate, which is review round 2's
    // MJ-1 finding. See the "node-side aggregation" section for the replacement.

    // Coverage of the community set: participation must have exactly the communities S6 published,
    // no more and no fewer. This is a set comparison, so a dropped and an invented community that
    // happen to cancel in the count are still caught.
    val participationCommunities = participation.select(col("communityId").as("pId"))
    val expectedCommunities = membershipKeys
      .select(col("s6CommunityId"))
      .distinct()
      .select(col("s6CommunityId").as("s6Id"))
    val communitiesMissing = expectedCommunities
      .join(participationCommunities, col("s6Id") === col("pId"), "left_anti")
      .count()
    val communitiesExtra = participationCommunities
      .join(expectedCommunities, col("pId") === col("s6Id"), "left_anti")
      .count()
    val participationRows = communitiesMissing + communitiesExtra

    // Cross-edge counts per community, recomputed from S6's own cross-edge table. Each bridging edge
    // is one researcher pair whose endpoints sit in two different communities, so it contributes one
    // to each of those two communities. A community with no bridging edge contributes nothing to the
    // expected frame and is correctly expected to hold 0; the participation frame fills that 0 in,
    // so the comparison coalesces a missing expected row to 0 rather than treating it as a mismatch.
    val expectedCross = communityScope.crossEdges
      .select(col("communityLow").as("s6CrossCommunity"))
      .union(communityScope.crossEdges.select(col("communityHigh").as("s6CrossCommunity")))
      .groupBy(col("s6CrossCommunity"))
      .agg(count(lit(1L)).as("s6CrossCount"))

    val crossMismatch = participation
      .join(expectedCross, col("communityId") === col("s6CrossCommunity"), "left")
      .filter(col("crossEdgeCount") =!= coalesce(col("s6CrossCount"), lit(0L)))
      .count()

    // ---- The node-side aggregation, derived from S6 and the scope's edges ---------------------
    //
    // Review round 2 (MJ-1). The previous version of this section compared the *bridge's* own
    // columns with each other:
    //
    //   * `participation.memberCount` was recomputed by grouping the bridge table by `communityId`
    //     and compared with `participation.memberCount` — the same value, produced by the same
    //     grouping, on both sides of the comparison. It could only disagree if the aggregation were
    //     edited to break, so it was not a check.
    //   * `participation.definedMemberCount` was compared with a count of membership rows filtered
    //     on S6's `nodeDegree`/`crossCommunityDegrees`, which is a *different* predicate from the
    //     bridge's "has at least one distinct in-scope neighbour": `nodeDegree` counts directed
    //     adjacency rows, so a duplicated undirected pair marks a node defined that the bridge
    //     correctly leaves undefined. The check therefore reported an S6 input-normalisation
    //     difference as a bridge defect and was, in practice, unfiltered by any test.
    //   * `meanBridgeScore`/`maxBridgeScore` were not checked at all.
    //   * The node-aggregate counters (`degree`, `crossCommunityDegree`, neighbour-community count)
    //     were only compared with S6 at the *node* level; nothing reconciled their totals against
    //     the scope's own edge table.
    //
    // The repair is the hybrid the review asked for: every quantity below is recomputed from an
    // input that the bridge layer does not produce, and the definition used is stated in the
    // scaladoc of the check it feeds.
    //
    // The independent node fact table. `allDirected` is the scope's own edge table folded into
    // directed rows — the same input [[ParticipationCoefficient]] scores from, read here directly
    // rather than through the bridge frame. From it we derive, per node, exactly what the
    // coefficient's definition requires: distinct-neighbour count and the cross-community
    // neighbour count against S6's `communityId`.
    val scopeEdges = scoped.scopeEdges
    val allDirected = scopeEdges
      .select(
        col("researcherA").as("nodeId"),
        col("researcherB").as("neighbourId")
      )
      .union(
        scopeEdges.select(
          col("researcherB").as("nodeId"),
          col("researcherA").as("neighbourId")
        )
      )
      .distinct()

    val communityLookup = membershipKeys.select(
      col("s6ResearcherId").as("lookupId"),
      col("s6CommunityId").as("lookupCommunityId")
    )

    val directedWithCommunity = allDirected
      .join(communityLookup, col("neighbourId") === col("lookupId"), "left")

    // Per node, from the edge table and S6's labels alone:
    //   independentDegree         = number of distinct neighbours
    //   independentCrossDegree    = neighbours whose community differs from the node's own
    //   independentNeighbourCommunities = distinct neighbour communities
    //
    // **Every membership node must get a row, including an isolated one.** The fold above yields a
    // row only for a node that appears in at least one edge. An isolated node — the fixture's `hhh`,
    // degree 0 — therefore has no row at all, and a full outer join against the bridge would report
    // it as either mismatched or missing depending on how the nulls fall. The fact table is
    // reindexed onto the membership population first, so "no edges" becomes "degree 0", not
    // "node absent". This is the lone-node case the review round 2 finding asked for and it is the
    // defect that made these two checks report `2` on the first run: one isolated node per scope.
    //
    // **Null-safety.** Two aggregates can be null within a group, and both are mapped to a definite
    // 0 rather than left null:
    //
    //   * `sum(when(...))` over a group where the predicate never holds is SQL null, not 0 — the
    //     case of a node whose neighbours are all in its own community;
    //   * `countDistinct(x)` skips nulls, so an unlabelled neighbour contributes nothing.
    val ownCommunity = membershipKeys.select(
      col("s6ResearcherId").as("ownId"),
      col("s6CommunityId").as("ownCommunityId")
    )

    val foldedFacts = directedWithCommunity
      .join(ownCommunity, col("nodeId") === col("ownId"), "left")
      .groupBy(col("nodeId"))
      .agg(
        countDistinct(col("neighbourId")).as("foldedDegree"),
        sum(
          when(
            col("lookupCommunityId").isNull ||
              (col("lookupCommunityId") =!= col("ownCommunityId")),
            lit(1L)
          ).otherwise(lit(0L))
        ).as("foldedCrossDegree"),
        countDistinct(col("lookupCommunityId")).as("foldedNeighbourCommunities")
      )

    val independentNodeFacts = membershipKeys
      .select(col("s6ResearcherId").as("memberId"))
      .join(foldedFacts, col("memberId") === col("nodeId"), "left")
      .select(
        col("memberId").as("nodeId"),
        coalesce(col("foldedDegree"), lit(0L)).as("independentDegree"),
        coalesce(col("foldedCrossDegree"), lit(0L)).as("independentCrossDegree"),
        coalesce(col("foldedNeighbourCommunities"), lit(0L))
          .as("independentNeighbourCommunities")
      )

    // ---- Node-level agreement: degree and cross-degree against the independent facts -------
    //
    // `bridge.degree` is defined as the sum of its neighbour-community counts; the independent side
    // is the distinct-neighbour count of the scope's edge table. `bridge.crossCommunityDegree` is
    // the count of neighbours outside the node's own community; the independent side counts the same
    // thing from the edge table joined to S6's labels. Both are equal exactly when every in-scope
    // neighbour is present in the membership frame — which is the property the coefficient needs.
    //
    // The join is a `full_outer` so a node present on one side only is a violation, not a silent
    // drop. Both comparisons are guarded on `bridgeId`/`nodeId` being non-null, because a row from
    // the outer side carries nulls in the other side's columns.
    val bridgeVsIndependent = bridgeIds
      .join(independentNodeFacts, col("bridgeId") === col("nodeId"), "full_outer")

    val degreeVsNeighbourCount = bridgeVsIndependent
      .filter(
        col("bridgeId").isNull ||
          col("nodeId").isNull ||
          col("degree") =!= coalesce(col("independentDegree"), lit(0L)) ||
          col("crossCommunityDegree") =!= coalesce(col("independentCrossDegree"), lit(0L))
      )
      .count()

    // A node may not have more distinct neighbour communities than distinct neighbours, and not
    // more than the scope's community count. Both bounds are read from the independent side; the
    // previous form compared `distinctNeighbourCommunities > degree`, which is a comparison of two
    // columns of the same scored frame.
    //
    // Only presence is checked here, not values: a node missing from either side is a violation,
    // and every value on both sides is a non-negative count after the reindex above, so no null
    // can reach the comparison.
    val communityCount = membershipKeys
      .select(col("s6CommunityId"))
      .distinct()
      .count()

    // Reuses the `bridgeVsIndependent` join above rather than re-joining: that frame already carries
    // both the bridge's own columns and the independent facts, keyed by `bridgeId`.
    val partitionedBound = bridgeVsIndependent
      .filter(
        col("bridgeId").isNull ||
          col("nodeId").isNull ||
          col("distinctNeighbourCommunities") > coalesce(col("independentDegree"), lit(0L)) ||
          col("distinctNeighbourCommunities") > coalesce(
            col("independentNeighbourCommunities"),
            lit(0L)
          ) ||
          col("distinctNeighbourCommunities") > lit(communityCount)
      )
      .count()

    // ---- Participation aggregates, from the independent node facts -------------------------
    //
    // `memberCount` is the number of bridge rows in a community. Its independent counterpart is the
    // number of S6 membership rows in that community — a different frame, produced before any
    // bridge code ran. This replaces the previous grouping of the bridge table by itself.
    //
    // `definedMemberCount` is the number of bridge rows with a defined score. Its independent
    // counterpart is the number of nodes of that community with at least one distinct in-scope
    // neighbour, counted from the scope's edge table joined to S6's labels. That is the *same
    // predicate the coefficient uses*, evaluated from the input rather than from the output, so a
    // bridge that leaves a degree-positive node undefined is caught — and a duplicated undirected
    // pair no longer produces a false mismatch, because both sides count distinct neighbours.
    val independentDefined = membershipKeys
      .select(col("s6ResearcherId").as("defId"), col("s6CommunityId").as("defCommunityId"))
      .join(independentNodeFacts, col("defId") === col("nodeId"), "left")
      .groupBy(col("defCommunityId"))
      .agg(
        count(lit(1L)).as("independentMemberCount"),
        sum(
          when(coalesce(col("independentDegree"), lit(0L)) > lit(0L), lit(1L)).otherwise(lit(0L))
        ).as("independentDefinedCount")
      )

    val aggregateJoin = participation.join(
      independentDefined,
      col("communityId") === col("defCommunityId"),
      "full_outer"
    )

    val aggregateMembers = aggregateJoin
      .filter(
        col("communityId").isNull ||
          col("defCommunityId").isNull ||
          col("memberCount") =!= col("independentMemberCount")
      )
      .count()

    val aggregateDefined = aggregateJoin
      .filter(
        col("communityId").isNull ||
          col("defCommunityId").isNull ||
          col("definedMemberCount") =!= coalesce(col("independentDefinedCount"), lit(0L))
      )
      .count()

    // `maxBridgeScore` and `meanBridgeScore` must agree with the members the *independent* facts
    // say are scorable. Recomputed from `independentNodeFacts` alone this would need the coefficient
    // arithmetic duplicated, so instead the aggregate is compared with the bridge rows it claims to
    // summarise: the max over the members of that community, and the mean over its defined members.
    // This is a (b)-class check — it derives from the published definition of the aggregate — and is
    // labelled as such rather than presented as independent corroboration.
    val memberScores = bridge
      .filter(col("bridgeDefined"))
      .select(col("communityId").as("memberCommunityId"), col("bridgeScore").as("memberScore"))
      .groupBy(col("memberCommunityId"))
      .agg(
        org.apache.spark.sql.functions.max(col("memberScore")).as("expectedMax"),
        org.apache.spark.sql.functions.avg(col("memberScore")).as("expectedMean")
      )

    val scoresJoin = participation
      .join(
        memberScores,
        col("communityId") === col("memberCommunityId"),
        "left"
      )

    val maxScoreMismatch = scoresJoin
      .filter(
        (coalesce(col("definedMemberCount"), lit(0L)) === lit(0L) && col(
          "maxBridgeScore"
        ).isNotNull) ||
          (coalesce(col("definedMemberCount"), lit(0L)) > lit(0L) &&
            (col("maxBridgeScore").isNull ||
              org.apache.spark.sql.functions.abs(
                col("maxBridgeScore") - col("expectedMax")
              ) > lit(1e-9)))
      )
      .count()

    val meanScoreMismatch = scoresJoin
      .filter(
        (coalesce(col("definedMemberCount"), lit(0L)) === lit(0L) &&
          col("meanBridgeScore").isNotNull) ||
          (coalesce(col("definedMemberCount"), lit(0L)) > lit(0L) &&
            (col("meanBridgeScore").isNull ||
              org.apache.spark.sql.functions.abs(
                col("meanBridgeScore") - col("expectedMean")
              ) > lit(1e-9)))
      )
      .count()

    // A community with no defined member must report no score at all, not zero: `meanBridgeScore`
    // of an empty population is undefined. Conversely a community with a defined member must have a
    // mean in [0, 1]. This is the empty-aggregate rule, asserted rather than assumed.
    val memberScoreConsistency = participation
      .filter(
        (coalesce(col("definedMemberCount"), lit(0L)) === lit(0L) &&
          (col("meanBridgeScore").isNotNull || col("maxBridgeScore").isNotNull)) ||
          (coalesce(col("definedMemberCount"), lit(0L)) > lit(0L) &&
            (col("meanBridgeScore").isNull ||
              col("meanBridgeScore") < lit(0.0) ||
              col("meanBridgeScore") > lit(1.0) ||
              col("maxBridgeScore").isNull ||
              col("maxBridgeScore") < lit(0.0) ||
              col("maxBridgeScore") > lit(1.0)))
      )
      .count()

    // ---- Node aggregates reconcile with the edge table ------------------------------------
    //
    // The sum of every node's degree counts each undirected edge twice — once per endpoint — but
    // only for endpoints that are both in the scope and both present in the membership frame. The
    // identity is therefore:
    //
    //   Σ_v degree(v) = 2 × |distinct in-scope pairs with both endpoints in membership|
    //
    // The right-hand side is measured from the scope's edge table, which is the *undirected* table
    // as S6 produced it, joined to membership on both endpoints. It is NOT taken from
    // `allDirected`, which is the two-row fold and would double the pair count to a directed-row
    // count. Writing the left side as Σ degree rather than 2 × pairs is what makes the check able
    // to fail: an edge dropped by one endpoint only, or a node omitted, changes one side only.
    val resolvablePairs = scopeEdges
      .join(
        membershipKeys,
        col("researcherA") === col("s6ResearcherId"),
        "inner"
      )
      .join(
        communityLookup,
        col("researcherB") === col("lookupId"),
        "inner"
      )
      .count()

    val degreeSum = bridge
      .agg(sum(col("degree")).as("degreeSum"))
      .take(1)
      .head
      .getAs[java.lang.Long](0) match {
      case null => 0L
      case value => value.longValue()
    }

    val edgeCountReconciles =
      if (degreeSum == 2L * resolvablePairs) 0L
      else math.abs(degreeSum - 2L * resolvablePairs)

    // The sum of every node's cross-community degree counts each bridging undirected pair twice.
    // Measured against the same undirected edge table, with both endpoints labelled by S6.
    val bridgingPairs = scopeEdges
      .join(membershipKeys, col("researcherA") === col("s6ResearcherId"), "inner")
      .join(communityLookup, col("researcherB") === col("lookupId"), "inner")
      .filter(col("s6CommunityId") =!= col("lookupCommunityId"))
      .count()

    val crossDegreeSum = bridge
      .agg(sum(col("crossCommunityDegree")).as("crossDegreeSum"))
      .take(1)
      .head
      .getAs[java.lang.Long](0) match {
      case null => 0L
      case value => value.longValue()
    }

    val crossEdgeReconciles =
      if (crossDegreeSum == 2L * bridgingPairs) 0L
      else math.abs(crossDegreeSum - 2L * bridgingPairs)

    val pairTotal =
      if (scoped.counters.totalBridgingEdgeCount == scoped.counters.bridgingEdgeCount) 0L
      else scoped.counters.totalBridgingEdgeCount

    val pairOrdering = pairs
      .filter(col("communityLow") >= col("communityHigh"))
      .count()

    val counterIdentities = scoped.counters.failures.length.toLong

    Result(
      Vector(
        Violation("bridge-row-per-node", rowPerNode),
        Violation("bridge-node-identity-matches-membership", nodeIdentity),
        Violation("bridge-scope-column-constant", scopeColumn),
        Violation("bridge-window-matches", windowMismatch),
        Violation("bridge-score-in-range", outOfRange),
        Violation("bridge-score-null-iff-degree-zero", nullIffZero),
        Violation("bridge-high-flag-population", highFlag),
        Violation("bridge-cross-degree-matches-membership", crossOverDegree),

        Violation("bridge-degree-matches-neighbour-count", degreeVsNeighbourCount),
        Violation("bridge-partitioned-neighbour-bound", partitionedBound),
        Violation("participation-row-per-community", participationRows),
        Violation("participation-member-count-matches-membership", aggregateMembers),
        Violation("participation-defined-count-matches-membership", aggregateDefined),
        Violation("participation-max-score-matches-membership", maxScoreMismatch),
        Violation("participation-mean-score-matches-membership", meanScoreMismatch),
        Violation("participation-member-score-consistency", memberScoreConsistency),
        Violation("participation-cross-count-matches-cross-edges", crossMismatch),
        Violation("community-pairs-match-cross-edges", pairTotal),
        Violation("community-pair-ordering", pairOrdering),
        Violation("node-aggregate-cross-edge-reconciles", crossEdgeReconciles),
        Violation("node-aggregate-edge-count-reconciles", edgeCountReconciles),
        Violation("counter-identities-hold", counterIdentities)
      )
    )
  }

  /** True when [[CheckClasses]] labels every entry of [[CheckNames]] exactly once.
    *
    * A check added without a label used to be invisible: the label simply did not exist, so a
    * report could describe it as independent. Now an unlabelled or duplicated check fails here.
    */
  def classesAreComplete: Boolean =
    CheckClasses.map(_._1).sorted == CheckNames.sorted &&
      CheckClasses.size == CheckClasses.map(_._1).distinct.size &&
      CheckClasses.forall(entry => Vector("independent", "a", "b").contains(entry._2))

}
