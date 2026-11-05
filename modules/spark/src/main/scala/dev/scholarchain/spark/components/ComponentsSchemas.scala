package dev.scholarchain.spark.components

import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the connected-components output.
  *
  * Nothing is inferred. A column that appears, disappears or changes type is a compile-time-visible
  * edit here rather than a silent difference between two runs, exactly as in the graph, metrics and
  * canonical layers.
  *
  * **Two tables per identity scope.** A component is a variable-length object — two scopes have
  * different numbers of components — so the two-column-per-metric form of the S3 metrics table
  * cannot express it. Instead each scope publishes its **own** membership table and its **own**
  * component table, and every row of both carries the `identityScope` column from
  * [[dev.scholarchain.spark.metrics.IdentityScope]]. A consumer therefore cannot obtain a component
  * figure without having chosen a scope, and no table mixes the two.
  */
object ComponentsSchemas {

  /** One membership row: the component assignment of one researcher node of one scope.
    *
    * The row carries both halves of the identity provenance required by human decision D1(b): the
    * node's own `identityStatus`, and the composition of the component the node belongs to
    * (`componentResolvedMemberCount` / `componentProvisionalMemberCount`). A provisional node is a
    * disputed mention; a component that contains one is a component connected through disputed
    * mentions, never a verified collaboration network.
    */
  val Membership: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("componentId", StringType, nullable = false),
      StructField("componentSize", LongType, nullable = false),
      StructField("componentResolvedMemberCount", LongType, nullable = false),
      StructField("componentProvisionalMemberCount", LongType, nullable = false),
      StructField("componentIsSingleton", BooleanType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The membership column names, in schema order. */
  val MembershipColumns: Vector[String] = Membership.fieldNames.toVector

  /** One component row of one scope.
    *
    * `componentSize` is measured as the number of **distinct** member node ids carrying the
    * component id; `memberCount` is the number of membership rows carrying it. The two are measured
    * by different aggregates, so a duplicated membership row makes them disagree and fails the
    * build instead of inflating a size silently.
    *
    * `componentNodeShare` is the component's share of the scope's nodes, rounded half-up to six
    * decimal places; `0.0` when the scope has no nodes. It is stated rather than left to a consumer
    * to recompute, so two reports cannot round it differently.
    */
  val Component: StructType = StructType(
    Seq(
      StructField("componentId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("componentSize", LongType, nullable = false),
      StructField("memberCount", LongType, nullable = false),
      StructField("resolvedMemberCount", LongType, nullable = false),
      StructField("provisionalMemberCount", LongType, nullable = false),
      StructField("singletonComponent", BooleanType, nullable = false),
      StructField("componentNodeShare", DoubleType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The component column names, in schema order. */
  val ComponentColumns: Vector[String] = Component.fieldNames.toVector

  /** The one-row coverage block carried next to both scopes.
    *
    * It repeats the identity-coverage figures the run records (RR3) instead of deriving one number
    * from another, and it adds the component counts **measured** in each scope. The two scopes are
    * reported side by side, never only as a total (identity rule 1a).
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
      StructField("resolvedOnlyComponents", LongType, nullable = false),
      StructField("includingProvisionalComponents", LongType, nullable = false),
      StructField("resolvedOnlySingletonComponents", LongType, nullable = false),
      StructField("includingProvisionalSingletonComponents", LongType, nullable = false),
      StructField("resolvedOnlyNodes", LongType, nullable = false),
      StructField("includingProvisionalNodes", LongType, nullable = false),
      StructField("caveat", StringType, nullable = false)
    )
  )

  /** The coverage-block column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
