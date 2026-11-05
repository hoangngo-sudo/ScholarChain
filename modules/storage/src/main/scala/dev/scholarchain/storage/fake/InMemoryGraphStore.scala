package dev.scholarchain.storage.fake

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.GraphLoadOutcome
import dev.scholarchain.storage.port.GraphStore
import dev.scholarchain.storage.port.VertexSpec

/** An in-memory [[GraphStore]] for contract tests and local runs.
  *
  * It records vertices and edges by identifier, so a second identical load overwrites rather than
  * duplicating — the idempotency property Neptune's upsert provides. It performs **no** validation
  * beyond what the port enforces structurally; identifier and evidence validation is asserted
  * against [[dev.scholarchain.storage.neptune.NeptuneCsv]] directly.
  */
final class InMemoryGraphStore extends GraphStore {

  private val vertexStore = mutable.LinkedHashMap.empty[String, Vector[(String, String)]]
  private val edgeStore = mutable.LinkedHashMap.empty[String, Vector[(String, String)]]

  def vertexCount: Int = vertexStore.size

  def edgeCount: Int = edgeStore.size

  def loadVertices(
      spec: VertexSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome] = {
    val offered = rows.size.toLong
    val accepted = rows.count(row => row.text(spec.idColumn).exists(_.nonEmpty)).toLong
    val rejected = rows.zipWithIndex.collect {
      case (row, offset) if !row.text(spec.idColumn).exists(_.nonEmpty) =>
        RejectedRecord("row-" + offset.toString, "missing vertex id '" + spec.idColumn + "'")
    }.toVector
    rows.foreach { row =>
      row.text(spec.idColumn).foreach { id =>
        vertexStore.update(id, spec.properties.map(name => name -> render(row, name)))
      }
    }
    Right(GraphLoadOutcome(spec.label, offered, accepted, rejected, artifactKey, "merge"))
  }

  def loadEdges(
      spec: EdgeSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome] = {
    val offered = rows.size.toLong
    val accepted = rows.count(row => row.text(spec.idColumn).exists(_.nonEmpty)).toLong
    val rejected = rows.zipWithIndex.collect {
      case (row, offset) if !row.text(spec.idColumn).exists(_.nonEmpty) =>
        RejectedRecord("row-" + offset.toString, "missing edge id '" + spec.idColumn + "'")
    }.toVector
    rows.foreach { row =>
      row.text(spec.idColumn).foreach { id =>
        edgeStore.update(id, spec.properties.map(name => name -> render(row, name)))
      }
    }
    Right(GraphLoadOutcome(spec.relType, offered, accepted, rejected, artifactKey, "merge"))
  }

  def query(cypher: String, params: Map[String, StorageValue]): Either[StorageError, Vector[Row]] =
    Right(
      Vector(
        Row.of(
          "cypher" -> StorageValue.Text(cypher),
          "paramCount" -> StorageValue.Number(BigDecimal(params.size))
        )
      )
    )

  def readOnly: Boolean = true

  private def render(row: Row, column: String): String = row.get(column) match {
    case Some(StorageValue.Text(value)) => value
    case Some(StorageValue.Number(value)) => value.bigDecimal.stripTrailingZeros().toPlainString
    case Some(StorageValue.Bool(value)) => value.toString
    case Some(StorageValue.TextList(values)) => values.mkString(";")
    case _ => ""
  }
}
