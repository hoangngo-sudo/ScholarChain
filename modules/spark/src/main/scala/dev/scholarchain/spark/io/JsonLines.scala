package dev.scholarchain.spark.io

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.input_file_name
import org.apache.spark.sql.functions.monotonically_increasing_id
import org.apache.spark.sql.functions.row_number
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

import scala.reflect.ClassTag

/** Reads JSON Lines files through Spark and decodes each line with a strict decoder.
  *
  * The read is distributed (`spark.read.text` over the path glob), and every line is addressed by
  * the file Spark read and its 1-based number inside that file, so a rejected line can be pointed
  * at in a report instead of being described vaguely.
  *
  * Line numbering costs one shuffle (`row_number()` is partitioned by file), which is acceptable
  * because the reader is used on the bounded Phase 4/5 export (RR1) and because the alternative - a
  * driver-side read - would defeat the purpose of a Spark module.
  */
object JsonLines {

  val SourceFileColumn: String = "sourceFile"

  val LineNumberColumn: String = "lineNumber"

  val LineTextColumn: String = "lineText"

  /** The explicit schema of the raw line table. Nothing is inferred from the data. */
  val Schema: StructType = StructType(
    Seq(
      StructField(SourceFileColumn, StringType, nullable = false),
      StructField(LineNumberColumn, LongType, nullable = false),
      StructField(LineTextColumn, StringType, nullable = false)
    )
  )

  /** Read `path` (a file, a directory or a Hadoop glob) as numbered JSON Lines. */
  def read(session: SparkSession, path: String): DataFrame = {
    val byFile = Window.partitionBy(col(SourceFileColumn)).orderBy(monotonically_increasing_id())
    session.read
      .text(path)
      .withColumn(SourceFileColumn, input_file_name())
      // `row_number()` is an integer in Spark SQL; the table declares a long, so cast explicitly
      // rather than relying on an implicit widening that a Row accessor does not perform.
      .withColumn(LineNumberColumn, row_number().over(byFile).cast(LongType))
      .select(col(SourceFileColumn), col(LineNumberColumn), col("value").as(LineTextColumn))
  }

  /** Decode a raw line table with `decoder`, keeping refused lines as [[Reject]]s.
    *
    * `decoder` receives the line text and a `"<file>:<line>"` path it may use in its message.
    */
  def decode[T: ClassTag](
      entity: String,
      lines: DataFrame,
      decoder: (String, String) => Either[String, T]
  ): ReadResult[T] = {
    val decoded = lines.rdd.map { row =>
      val sourceFile = row.getAs[String](SourceFileColumn)
      val lineNumber = row.getAs[Long](LineNumberColumn)
      val lineText = row.getAs[String](LineTextColumn)
      val path = sourceFile + ":" + lineNumber.toString
      decoder(lineText, path) match {
        case Right(value) => Right(value): Either[Reject, T]
        case Left(detail) => Left(Reject(entity, sourceFile, lineNumber, detail))
      }
    }
    ReadResult.from(entity, decoded)
  }

  /** Read and decode in one step. */
  def readDecoded[T: ClassTag](
      session: SparkSession,
      entity: String,
      path: String,
      decoder: (String, String) => Either[String, T]
  ): ReadResult[T] =
    decode(entity, read(session, path), decoder)
}
