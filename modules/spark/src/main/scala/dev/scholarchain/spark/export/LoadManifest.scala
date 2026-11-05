package dev.scholarchain.spark.export

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The load manifests for the four downstream stores.
  *
  * ## What a manifest is, and what it deliberately is not
  *
  * A manifest is a **description of a load**, not the load itself and not a claim that a load
  * happened. It says which table, from which path, with which key, and how many rows the export
  * measured. Creating AWS resources is denied to every agent and is S13/S14's human gate, so a
  * manifest that claimed "loaded" would be a fiction. Every row therefore carries
  * `loadState = "not-loaded"`.
  *
  * ## The four targets
  *
  * | Target     | Shape                                                                               |
  * |:-----------|:------------------------------------------------------------------------------------|
  * | Neptune    | Bulk-load CSV parameters per vertex/edge label, with the id and label columns named |
  * | DynamoDB   | Partition key and sort key per table, with the item count                           |
  * | S3 Vectors | One index per embedding-bearing table, with the vector column and dimension source  |
  * | S3         | The Parquet prefix per table, with the file count and the row count                 |
  *
  * Each of the four has a different key model, so each gets its own manifest rather than one
  * generic table with four nullable columns.
  */
object LoadManifest {

  /** The policy version written into every manifest row. */
  val PolicyVersion: String = "phase-06-s11-load-manifest-1"

  /** The state every row carries until a human-run load records otherwise. */
  val NotLoaded: String = "not-loaded"

  /** One source table the export wrote. */
  final case class ExportedTable(
      name: String,
      path: String,
      rowCount: Long,
      partitionCount: Int
  )

  /** The Neptune bulk-load manifest: one row per vertex or edge label.
    *
    * Neptune's bulk loader names an `~id`, a `~label` and optional property columns, so the
    * manifest names those columns rather than leaving the loader to infer them.
    */
  def neptune(
      session: SparkSession,
      tables: Vector[ExportedTable],
      idColumn: String,
      labelColumn: String
  ): DataFrame = {
    val rows = tables.map { table =>
      (table.name, table.path, table.rowCount, idColumn, labelColumn, NotLoaded, PolicyVersion)
    }
    session
      .createDataFrame(rows)
      .toDF(
        "tableName",
        "sourcePath",
        "rowCount",
        "idColumn",
        "labelColumn",
        "loadState",
        "policyVersion"
      )
  }

  /** The DynamoDB manifest: one row per table, naming its keys. */
  def dynamodb(
      session: SparkSession,
      tables: Vector[ExportedTable],
      keys: Map[String, (String, Option[String])]
  ): DataFrame = {
    val rows = tables.map { table =>
      val (partitionKey, sortKey) = keys.getOrElse(
        table.name,
        throw new IllegalArgumentException(
          "dynamodb manifest has no key definition for table '" + table.name + "'"
        )
      )
      (
        table.name,
        table.path,
        table.rowCount,
        partitionKey,
        sortKey.orNull,
        NotLoaded,
        PolicyVersion
      )
    }
    val schema = StructType(
      Seq(
        StructField("tableName", StringType, nullable = false),
        StructField("sourcePath", StringType, nullable = false),
        StructField("itemCount", LongType, nullable = false),
        StructField("partitionKey", StringType, nullable = false),
        StructField("sortKey", StringType, nullable = true),
        StructField("loadState", StringType, nullable = false),
        StructField("policyVersion", StringType, nullable = false)
      )
    )
    session.createDataFrame(
      session.sparkContext.parallelize(rows.map(Row.fromTuple), 1),
      schema
    )
  }

  /** The S3 Vectors manifest: one row per index.
    *
    * `vectorDimension` is `0` and `vectorColumn` is null for a table that carries no vector, so a
    * reader can tell "no index" from "index with an unknown dimension".
    */
  def s3Vectors(
      session: SparkSession,
      tables: Vector[ExportedTable],
      indexes: Map[String, (String, Int)]
  ): DataFrame = {
    val rows = tables.map { table =>
      indexes.get(table.name) match {
        case Some((vectorColumn, dimension)) =>
          (
            table.name,
            table.path,
            table.rowCount,
            vectorColumn,
            Integer.valueOf(dimension),
            true,
            NotLoaded,
            PolicyVersion
          )
        case None =>
          (
            table.name,
            table.path,
            table.rowCount,
            null: String,
            Integer.valueOf(0),
            false,
            NotLoaded,
            PolicyVersion
          )
      }
    }
    val schema = StructType(
      Seq(
        StructField("tableName", StringType, nullable = false),
        StructField("sourcePath", StringType, nullable = false),
        StructField("vectorCount", LongType, nullable = false),
        StructField("vectorColumn", StringType, nullable = true),
        StructField("vectorDimension", IntegerType, nullable = false),
        StructField("hasVectorIndex", org.apache.spark.sql.types.BooleanType, nullable = false),
        StructField("loadState", StringType, nullable = false),
        StructField("policyVersion", StringType, nullable = false)
      )
    )
    session.createDataFrame(session.sparkContext.parallelize(rows.map(Row.fromTuple), 1), schema)
  }

  /** The S3 manifest: one row per exported Parquet prefix. */
  def s3(
      session: SparkSession,
      tables: Vector[ExportedTable],
      fileCounts: Map[String, Int]
  ): DataFrame = {
    val rows = tables.map { table =>
      (
        table.name,
        table.path,
        table.rowCount,
        Integer.valueOf(fileCounts.getOrElse(table.name, table.partitionCount)),
        NotLoaded,
        PolicyVersion
      )
    }
    val schema = StructType(
      Seq(
        StructField("tableName", StringType, nullable = false),
        StructField("prefix", StringType, nullable = false),
        StructField("rowCount", LongType, nullable = false),
        StructField("fileCount", IntegerType, nullable = false),
        StructField("loadState", StringType, nullable = false),
        StructField("policyVersion", StringType, nullable = false)
      )
    )
    session.createDataFrame(session.sparkContext.parallelize(rows.map(Row.fromTuple), 1), schema)
  }

  /** Every target name, in report order. */
  val Targets: Vector[String] = Vector("neptune", "dynamodb", "s3-vectors", "s3")
}
