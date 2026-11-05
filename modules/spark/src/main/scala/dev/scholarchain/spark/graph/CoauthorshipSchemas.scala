package dev.scholarchain.spark.graph

import org.apache.spark.sql.Row
import org.apache.spark.sql.types.ArrayType
import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schema of the coauthorship edge table.
  *
  * Nothing is inferred. The builder creates the frame from [[CoauthorshipRows]] and this
  * `StructType`, so a column that changes name, order or type is a compile-time-visible edit here
  * rather than a silent difference between two runs.
  */
object CoauthorshipSchemas {

  /** One `COAUTHORED_WITH` row. Every column is non-nullable: a pair with no supporting work has no
    * row at all, and the window is stamped into every row.
    *
    * `researcherAStatus` and `researcherBStatus` carry each endpoint's node status (identity rule
    * 1a), and `identityProvenance` is their closed-set summary. A reader therefore never has to
    * join the node table to learn whether an edge relates two Phase 5 identity claims, a claim and
    * a disputed mention, or two disputed mentions.
    */
  val CoauthorEdge: StructType = StructType(
    Seq(
      StructField("pairKey", StringType, nullable = false),
      StructField("researcherA", StringType, nullable = false),
      StructField("researcherB", StringType, nullable = false),
      StructField("researcherAStatus", StringType, nullable = false),
      StructField("researcherBStatus", StringType, nullable = false),
      StructField("identityProvenance", StringType, nullable = false),
      StructField("jointPublicationCount", LongType, nullable = false),
      StructField("firstCollaborationYear", IntegerType, nullable = false),
      StructField("lastCollaborationYear", IntegerType, nullable = false),
      StructField(
        "evidenceWorkIds",
        ArrayType(StringType, containsNull = false),
        nullable = false
      ),
      StructField(
        "evidenceSnapshotIds",
        ArrayType(StringType, containsNull = false),
        nullable = false
      ),
      StructField("evidenceTruncated", BooleanType, nullable = false),
      StructField("observationCount", LongType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )
}

/** The row converter that matches [[CoauthorshipSchemas.CoauthorEdge]] field for field. */
object CoauthorshipRows {

  /** Convert one edge value into a row. */
  def coauthorEdge(value: CoauthorEdge): Row =
    Row.fromSeq(
      Vector(
        value.pairKey,
        value.researcherA,
        value.researcherB,
        value.researcherAStatus,
        value.researcherBStatus,
        value.identityProvenance,
        value.jointPublicationCount,
        value.firstCollaborationYear,
        value.lastCollaborationYear,
        value.evidenceWorkIds.toArray,
        value.evidenceSnapshotIds.toArray,
        value.evidenceTruncated,
        value.observationCount,
        value.policyVersion,
        value.window.startYear,
        value.window.endYear
      )
    )
}
