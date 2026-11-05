package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.VertexSpec
import dev.scholarchain.storage.source.Csv

/** The result of building a Neptune bulk-load CSV from rows. */
final case class CsvBuildResult(csv: String, accepted: Long, rejected: Vector[RejectedRecord]) {

  /** Whether every offered row was accepted or rejected. */
  def isReconciled(offered: Long): Boolean = offered == accepted + rejected.size.toLong
}

/** Builds Neptune bulk-load CSV from rows, validating identifiers and required properties.
  *
  * Neptune's bulk loader reads CSV in which `~id` names the vertex or edge identifier and `~label`
  * names its label; edges also carry `~from` and `~to`. This builder emits exactly that shape and
  * rejects, per row, anything that would break traceability:
  *
  *   - an identifier that is not a ScholarChain `sch1:` stable id where the spec says it must be;
  *   - a required property that is absent or empty;
  *   - an evidence list containing an element that is not a stable id.
  *
  * A rejected row is returned with its reason; it is never written with a blank id.
  */
object NeptuneCsv {

  val VertexIdColumn: String = "~id"
  val VertexLabelColumn: String = "~label"
  val EdgeIdColumn: String = "~id"
  val EdgeFromColumn: String = "~from"
  val EdgeToColumn: String = "~to"
  val EdgeLabelColumn: String = "~label"

  /** Multi-valued property separator Neptune uses in CSV. */
  val ListSeparator: String = ";"

  /** Build a vertex CSV. */
  def vertices(rows: Vector[Row], spec: VertexSpec): Either[StorageError, CsvBuildResult] = {
    val header = Vector(VertexIdColumn, VertexLabelColumn) ++ spec.properties
    val accepted = Vector.newBuilder[Vector[String]]
    val rejected = Vector.newBuilder[RejectedRecord]
    var acceptedCount = 0L

    rows.zipWithIndex.foreach { case (row, offset) =>
      validateVertex(row, spec, offset) match {
        case Left(reason) =>
          rejected += RejectedRecord(rowKey(row, spec.idColumn, offset), reason)
        case Right(cells) =>
          accepted += cells
          acceptedCount += 1L
      }
    }

    Right(CsvBuildResult(Csv.render(header +: accepted.result()), acceptedCount, rejected.result()))
  }

  /** Build an edge CSV. */
  def edges(rows: Vector[Row], spec: EdgeSpec): Either[StorageError, CsvBuildResult] = {
    val header =
      Vector(EdgeIdColumn, EdgeFromColumn, EdgeToColumn, EdgeLabelColumn) ++ spec.properties
    val accepted = Vector.newBuilder[Vector[String]]
    val rejected = Vector.newBuilder[RejectedRecord]
    var acceptedCount = 0L

    rows.zipWithIndex.foreach { case (row, offset) =>
      validateEdge(row, spec, offset) match {
        case Left(reason) =>
          rejected += RejectedRecord(rowKey(row, spec.idColumn, offset), reason)
        case Right(cells) =>
          accepted += cells
          acceptedCount += 1L
      }
    }

    Right(CsvBuildResult(Csv.render(header +: accepted.result()), acceptedCount, rejected.result()))
  }

  private def validateVertex(
      row: Row,
      spec: VertexSpec,
      offset: Int
  ): Either[String, Vector[String]] =
    for {
      id <- stableId(row, spec.idColumn)
      _ <- requirePresent(row, spec.requiredNonEmpty, spec.label)
      _ <- checkProperties(row, spec.properties)
    } yield Vector(id, spec.label) ++ spec.properties.map(name => render(row, name))

  private def validateEdge(
      row: Row,
      spec: EdgeSpec,
      offset: Int
  ): Either[String, Vector[String]] = {
    // Every endpoint is validated as a stable id by default, so a new relationship type cannot
    // write unvalidated endpoints. A spec may exempt a column only by naming it in
    // `opaqueEndpointColumns` (for example a raw sourceRecordId that is a provenance reference,
    // not a ScholarChain id).
    val opaque = spec.opaqueEndpointColumns.toSet
    val endpoints = Set(spec.fromColumn, spec.toColumn)
    val strayOpaque = spec.opaqueEndpointColumns.filterNot(endpoints.contains)
    val idColumns =
      ((Vector(spec.idColumn, spec.fromColumn, spec.toColumn) ++ spec.stableIdColumns).distinct)
        .filterNot(opaque.contains)
    for {
      // The exemption is only meaningful for an endpoint. Naming the edge id or a stable-id
      // property would exempt a column the schema requires to be validated, so such a spec
      // rejects every row instead of silently weakening the invariant.
      _ <-
        if (strayOpaque.isEmpty) Right(())
        else
          Left(
            spec.relType + " exempts non-endpoint column(s) " +
              strayOpaque.map(name => "'" + name + "'").mkString(", ") + "; only '" +
              spec.fromColumn + "' and '" + spec.toColumn + "' may be opaque"
          )
      _ <- firstFailure(idColumns)(column => stableIdAsUnit(row, column))
      // An opaque endpoint is exempt from the stable-id shape, but it is not exempt from being
      // present: a blank or missing reference would otherwise be written as an empty `~to`.
      _ <- requirePresent(
        row,
        (spec.requiredNonEmpty ++ spec.opaqueEndpointColumns).distinct,
        spec.relType
      )
      // Nor is it exempt from being a single scalar. A list renders as a joined cell, so an
      // all-blank list would still produce an empty or ambiguous `~to`.
      _ <- firstFailure(spec.opaqueEndpointColumns)(column => scalarEndpoint(row, column))
      _ <- firstFailure(spec.stableIdListProperties.toVector)(column => stableIdList(row, column))
      _ <- checkProperties(row, spec.properties)
    } yield {
      val id = render(row, spec.idColumn)
      val from = render(row, spec.fromColumn)
      val to = render(row, spec.toColumn)
      Vector(id, from, to, spec.relType) ++ spec.properties.map(name => render(row, name))
    }
  }

  /** Reject property values that cannot be represented without changing their meaning.
    *
    * A nested record has no Neptune CSV scalar form, and a scalar containing the `;` list separator
    * would be read back as several values. Both are rejected rather than silently flattened or
    * split.
    */
  private def checkProperties(row: Row, columns: Vector[String]): Either[String, Unit] =
    columns
      .collectFirst {
        case column if row.get(column).exists {
              case StorageValue.Record(_) => true
              case _ => false
            } =>
          "property '" + column + "' is a nested record; Neptune properties must be scalar or a list"
        case column if row.get(column).exists {
              case StorageValue.Text(value) => value.indexOf(ListSeparator) >= 0
              case _ => false
            } =>
          "property '" + column + "' contains the list separator '" + ListSeparator + "'"
      }
      .toLeft(())

  private def firstFailure(columns: Vector[String])(
      check: String => Either[String, Unit]
  ): Either[String, Unit] = {
    val failures = columns.map(column =>
      check(column) match {
        case Left(reason) => Some(reason)
        case Right(_) => None
      }
    )
    failures.collectFirst { case Some(reason) => Left(reason) }.getOrElse(Right(()))
  }

  private def stableIdAsUnit(row: Row, column: String): Either[String, Unit] =
    stableId(row, column).map(_ => ())

  private def stableId(row: Row, column: String): Either[String, String] = {
    val value = render(row, column)
    StorageKeys
      .requireStableId(value)
      .left
      .map(error => "column '" + column + "' is not a stable id: " + error.message)
  }

  private def stableIdList(row: Row, column: String): Either[String, Unit] =
    row.textList(column) match {
      case None => Left("column '" + column + "' must be a list of stable ids")
      case Some(values) =>
        values
          .collectFirst {
            case value if StorageKeys.requireStableId(value).isLeft =>
              "column '" + column + "' contains a non-stable id '" + value + "'"
          }
          .toLeft(())
    }

  private def requirePresent(
      row: Row,
      columns: Vector[String],
      label: String
  ): Either[String, Unit] = {
    val missing = columns.filterNot(column => isPresent(row, column))
    if (missing.isEmpty) Right(())
    else Left(label + " requires non-empty " + missing.map(name => "'" + name + "'").mkString(", "))
  }

  /** Reject an opaque endpoint that is not exactly one non-blank scalar value.
    *
    * The endpoint is exempt from the stable-id shape, so this is the only remaining guarantee that
    * the value written into `~to` is a single, non-empty reference.
    */
  private def scalarEndpoint(row: Row, column: String): Either[String, Unit] =
    row.get(column) match {
      case Some(StorageValue.Text(value)) if value.trim.nonEmpty => Right(())
      case Some(StorageValue.TextList(_)) =>
        Left(
          "column '" + column + "' is an opaque endpoint and must be a single value, not a list"
        )
      case _ =>
        Left(
          "column '" + column + "' is an opaque endpoint and must be one non-blank scalar value"
        )
    }

  private def isPresent(row: Row, column: String): Boolean = row.get(column) match {
    case Some(StorageValue.Text(value)) => value.trim.nonEmpty
    case Some(StorageValue.Number(_)) => true
    case Some(StorageValue.Bool(_)) => true
    case Some(StorageValue.TextList(values)) => values.nonEmpty
    case _ => false
  }

  private def render(row: Row, column: String): String = row.get(column) match {
    case Some(StorageValue.Text(value)) => value
    case Some(StorageValue.Number(value)) => value.bigDecimal.stripTrailingZeros().toPlainString
    case Some(StorageValue.Bool(value)) => value.toString
    case Some(StorageValue.TextList(values)) => values.mkString(ListSeparator)
    case Some(StorageValue.Record(_)) => ""
    case Some(StorageValue.NullValue) => ""
    case None => ""
  }

  private def rowKey(row: Row, idColumn: String, offset: Int): String = {
    val id = render(row, idColumn)
    if (id.nonEmpty) id else "row-" + offset.toString
  }
}
