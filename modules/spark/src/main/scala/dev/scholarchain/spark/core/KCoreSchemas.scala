package dev.scholarchain.spark.core

import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the k-core output.
  *
  * Nothing is inferred. A column that appears, disappears or changes type is a visible edit here
  * rather than a silent difference between two runs.
  */
object KCoreSchemas {

  /** The **core number of each node**, one row per node of the scope.
    *
    * The core number of a node is the largest `k` such that the node survives every peeling round
    * in which nodes of degree `< k` are removed. It is a property of the node in the scope's graph,
    * not of the node globally: the resolved-only and including-provisional scopes have different
    * edge sets and therefore, in general, different core numbers.
    *
    * `shellSize` is the number of nodes sharing this core number, and `shellShare` its share of the
    * scope population. Both are derived from the same grouping as `coreNumber`, so neither is
    * independent corroboration of it — the invariant pass says which of its checks are
    * corroboration and which are definitions.
    */
  val NodeShell: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("coreNumber", LongType, nullable = false),
      StructField("shellSize", LongType, nullable = false),
      StructField("shellShare", DoubleType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The node-shell column names, in schema order. */
  val NodeShellColumns: Vector[String] = NodeShell.fieldNames.toVector

  /** The **peeling summary of each core**, one row per distinct core number present.
    *
    * `aliveNodeCount` is the number of nodes whose core number is at least this `k`, kept so that a
    * reader can join two reports that quote different thresholds without recomputing. A core number
    * with no node is absent from the table rather than present with a zero count, because a gap in
    * the core numbers is itself a fact a report should be able to see.
    */
  val CoreSummary: StructType = StructType(
    Seq(
      StructField("coreNumber", LongType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("nodeCount", LongType, nullable = false),
      StructField("aliveNodeCount", LongType, nullable = false),
      StructField("nodeShare", DoubleType, nullable = false),
      StructField("isPlural", BooleanType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The core-summary column names, in schema order. */
  val CoreSummaryColumns: Vector[String] = CoreSummary.fieldNames.toVector

  /** The one-row coverage block.
    *
    * It states the degeneracy note and the degeneracy rule in words next to the measured counts, so
    * a consumer that reads only the coverage cannot mistake the 0-core population for a result or
    * the maximum core number for a diameter.
    */
  val Coverage: StructType = StructType(
    Seq(
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("coverageSource", StringType, nullable = false),
      StructField("resolvedResearcherNodes", LongType, nullable = false),
      StructField("provisionalResearcherNodes", LongType, nullable = false),
      StructField("resolvedOnlyNodes", LongType, nullable = false),
      StructField("includingProvisionalNodes", LongType, nullable = false),
      StructField("resolvedOnlyMaxCoreNumber", LongType, nullable = false),
      StructField("includingProvisionalMaxCoreNumber", LongType, nullable = false),
      StructField("resolvedOnlyIterations", IntegerType, nullable = false),
      StructField("includingProvisionalIterations", IntegerType, nullable = false),
      StructField("zeroCoreNote", StringType, nullable = false),
      StructField("degeneracyRule", StringType, nullable = false)
    )
  )

  /** The coverage-block column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
