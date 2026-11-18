package dev.scholarchain.spark

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.types.StructType

import dev.scholarchain.spark.bridge.BridgeSchemas
import dev.scholarchain.spark.community.CommunitySchemas
import dev.scholarchain.spark.io.NdjsonSink
import dev.scholarchain.spark.io.ParquetSink
import dev.scholarchain.spark.metrics.MetricsSchemas
import dev.scholarchain.spark.semantic.SemanticSchemas
import dev.scholarchain.spark.support.SparkSuite

/** A value as the storage reader would hand it to an adapter.
  *
  * This is a deliberate mirror of `dev.scholarchain.storage.model.StorageValue`. `storage` is not
  * on `sparkAnalytics`'s classpath - `sparkAnalytics` depends on `core` and `entityResolution`
  * only, and this work order forbids a build change - so the reader itself cannot be imported here.
  * The mirror exists to prove the *reader contract* over the bytes this module writes.
  */
private sealed trait StoredValue extends Product with Serializable

private object StoredValue {
  case object NullValue extends StoredValue
  final case class Text(value: String) extends StoredValue
  final case class Number(value: BigDecimal) extends StoredValue
  final case class Bool(value: Boolean) extends StoredValue
  final case class TextList(values: Vector[String]) extends StoredValue
  final case class Record(fields: Vector[(String, StoredValue)]) extends StoredValue
}

/** The rules of `NdjsonRowSource`, restated without importing `storage`.
  *
  * It is intentionally the same algorithm: a line that is not a JSON object is an error, a null is
  * `NullValue`, a string is `Text`, a number is `Number`, a boolean is `Bool`, an object is
  * `Record`, and an array is a `TextList` **only when every element is a string** - otherwise it is
  * an error, which is what makes "the array was joined into text" observable as a failure rather
  * than as a plausible scalar.
  */
private object NdjsonContract {

  final case class Row(fields: Vector[(String, StoredValue)])

  def readDirectory(directory: File): Either[String, Vector[Row]] = {
    val files = Option(directory.listFiles())
      .map(_.toVector)
      .getOrElse(Vector.empty)
      .filter(file => file.isFile && file.getName.endsWith(NdjsonSink.Extension))
      .sortBy(_.getName)
    if (files.isEmpty) Left("no ndjson file under " + directory.getAbsolutePath)
    else {
      val rows = Vector.newBuilder[Row]
      var error: Option[String] = None
      files.foreach { file =>
        if (error.isEmpty)
          readFile(file) match {
            case Left(failure) => error = Some(failure)
            case Right(parsed) => rows ++= parsed
          }
      }
      error.toLeft(rows.result())
    }
  }

  private def readFile(file: File): Either[String, Vector[Row]] = {
    val text = new String(Files.readAllBytes(file.toPath), StandardCharsets.UTF_8)
    val rows = Vector.newBuilder[Row]
    var error: Option[String] = None
    text.split("\n", -1).toVector.zipWithIndex.foreach { case (line, offset) =>
      val trimmed = line.trim
      if (error.isEmpty && trimmed.nonEmpty) {
        val location = file.getName + " line " + (offset + 1).toString
        parseObject(trimmed) match {
          case Left(detail) => error = Some(location + ": " + detail)
          case Right(row) => rows += row
        }
      }
    }
    error.toLeft(rows.result())
  }

  private def parseObject(line: String): Either[String, Row] =
    try
      ujson.read(line) match {
        case obj: ujson.Obj => fromObject(obj).map(Row)
        case other => Left("expected a JSON object, found " + other.getClass.getSimpleName)
      }
    catch {
      case scala.util.control.NonFatal(failure) => Left(failure.getMessage)
    }

  private def fromObject(obj: ujson.Obj): Either[String, Vector[(String, StoredValue)]] = {
    val fields = Vector.newBuilder[(String, StoredValue)]
    var error: Option[String] = None
    obj.value.foreach { case (name, json) =>
      if (error.isEmpty)
        toValue(json) match {
          case Left(detail) => error = Some("field '" + name + "': " + detail)
          case Right(value) => fields += (name -> value)
        }
    }
    error.toLeft(fields.result())
  }

  private def toValue(json: ujson.Value): Either[String, StoredValue] = json match {
    case ujson.Null => Right(StoredValue.NullValue)
    case ujson.Str(value) => Right(StoredValue.Text(value))
    case ujson.Bool(value) => Right(StoredValue.Bool(value))
    case ujson.Num(value) =>
      if (value.isWhole && value >= Long.MinValue.toDouble && value <= Long.MaxValue.toDouble)
        Right(StoredValue.Number(BigDecimal(value.toLong)))
      else Right(StoredValue.Number(BigDecimal(value.toString)))
    case obj: ujson.Obj =>
      fromObject(obj).map(fields => StoredValue.Record(fields))
    case arr: ujson.Arr =>
      val texts = arr.value.collect { case ujson.Str(value) => value }.toVector
      if (texts.size == arr.value.size) Right(StoredValue.TextList(texts))
      else Left("arrays must contain only strings to map to TextList")
  }
}

/** Behavioural specification of the row-level NDJSON sibling export (Dependency D, Option A).
  *
  * Every relation below is written through [[ParquetSink.write]], which is the single write choke
  * point [[dev.scholarchain.spark.export.GraphExporter]] calls for every table it exports. The
  * fixtures are synthetic and carry the relation's real schema, so the byte contract is exercised
  * over the columns a service will actually meet, including an array and a null.
  */
class NdjsonSiblingSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  private val Partitions: Int = 2

  // -------------------------------------------------------------------------
  // Fixtures: one frame per covered relation, with the relation's real schema.
  // -------------------------------------------------------------------------

  private def frameOf(rows: Vector[Row], schema: StructType): DataFrame =
    session.createDataFrame(session.sparkContext.parallelize(rows, Partitions), schema)

  private def researcherProfile(): DataFrame =
    frameOf(
      Vector(
        Row(
          "r1",
          "resolved-only",
          "resolved",
          2L,
          2000,
          2001,
          1L,
          "v1",
          "Venue One",
          2L,
          "2 work(s) in 2000-2001 across 1 venue(s)",
          "pv",
          2000,
          2026
        ),
        Row(
          "r2",
          "including-provisional",
          "provisional",
          0L,
          null,
          null,
          0L,
          null,
          null,
          0L,
          "0 works in this window",
          "pv",
          2000,
          2026
        )
      ),
      SemanticSchemas.ResearcherProfile
    )

  private def workSummary(): DataFrame =
    frameOf(
      Vector(
        Row(
          "w1",
          "First Fixture Work",
          2000,
          "v1",
          "Venue One",
          2L,
          2L,
          "work w1 has 2 author(s), 2 resolved",
          "pv",
          2000,
          2026
        ),
        Row(
          "w2",
          "Second Fixture Work",
          null,
          null,
          null,
          1L,
          0L,
          "work w2 has 1 author(s), 0 resolved",
          "pv",
          2000,
          2026
        )
      ),
      SemanticSchemas.WorkSummary
    )

  private def communityMembership(): DataFrame =
    frameOf(
      Vector(
        Row(
          "r1",
          "resolved-only",
          "resolved",
          "c1",
          2L,
          2L,
          0L,
          1L,
          0L,
          false,
          1L,
          0L,
          "pv",
          7L,
          2000,
          2026
        ),
        Row(
          "r2",
          "resolved-only",
          "resolved",
          "c1",
          2L,
          2L,
          0L,
          1L,
          0L,
          false,
          1L,
          0L,
          "pv",
          7L,
          2000,
          2026
        )
      ),
      CommunitySchemas.Membership
    )

  private def bridgeScores(): DataFrame =
    frameOf(
      Vector(
        Row(
          "r1",
          "resolved-only",
          "resolved",
          "c1",
          2L,
          2L,
          0.5d,
          0.5d,
          true,
          0L,
          false,
          "pv",
          2000,
          2026
        ),
        Row(
          "r2",
          "resolved-only",
          "resolved",
          "c1",
          0L,
          0L,
          1.0d,
          null,
          false,
          0L,
          false,
          "pv",
          2000,
          2026
        )
      ),
      BridgeSchemas.Bridge
    )

  private def bridgeParticipation(): DataFrame =
    frameOf(
      Vector(
        Row("c1", "resolved-only", 2L, 1L, 0.5d, 0.5d, 0L, 0L, "pv", 2000, 2026),
        Row("c2", "resolved-only", 0L, 0L, null, null, 0L, 0L, "pv", 2000, 2026)
      ),
      BridgeSchemas.Participation
    )

  /** The metrics relation is the one that carries both an array and a null. */
  private def researcherMetrics(): DataFrame =
    frameOf(
      Vector(
        Row(
          "r1",
          "resolved",
          true,
          3L,
          3L,
          2L,
          2L,
          5L,
          5L,
          0.5d,
          0.5d,
          2L,
          2L,
          Seq("w2", "w9"),
          Seq("w2", "w9"),
          false,
          false,
          4L,
          4L,
          "pv",
          2000,
          2026
        ),
        Row(
          "r2",
          "provisional",
          false,
          null,
          0L,
          null,
          0L,
          null,
          0L,
          null,
          0.0d,
          null,
          0L,
          null,
          Seq.empty[String],
          null,
          false,
          null,
          0L,
          "pv",
          2000,
          2026
        )
      ),
      MetricsSchemas.ResearcherMetric
    )

  // -------------------------------------------------------------------------
  // Filesystem helpers.
  // -------------------------------------------------------------------------

  private def freshTablePath(relation: String): String = {
    // Only the parent is created. The sink writes with `errorifexists`, so the table directory
    // itself must not exist yet; pre-creating it would (correctly) refuse the write.
    val root = new File("target/ndjson-sibling-spec")
    root.mkdirs()
    new File(root, relation + "-" + java.util.UUID.randomUUID().toString.take(8)).getAbsolutePath
  }

  private def filesWithSuffix(directory: String, suffix: String): Vector[File] =
    Option(new File(directory).listFiles())
      .map(_.toVector)
      .getOrElse(Vector.empty)
      .filter(file => file.isFile && file.getName.endsWith(suffix))
      .sortBy(_.getName)

  private def parquetParts(directory: String): Vector[File] =
    filesWithSuffix(directory, ".parquet")

  private def ndjsonSiblings(directory: String): Vector[File] =
    filesWithSuffix(directory, NdjsonSink.Extension)

  private def linesOf(file: File): Vector[String] = {
    val text = new String(Files.readAllBytes(file.toPath), StandardCharsets.UTF_8)
    assert(
      text.isEmpty || text.endsWith("\n"),
      "an NDJSON file must be newline-terminated: " + file.getName
    )
    text.split("\n", -1).toVector
  }

  private def objectsOf(file: File): Vector[ujson.Obj] =
    linesOf(file).filter(_.trim.nonEmpty).map { line =>
      ujson.read(line) match {
        case obj: ujson.Obj => obj
        case other =>
          fail("expected one JSON object per line, found " + other.getClass.getSimpleName)
      }
    }

  private def textField(obj: ujson.Obj, name: String): String =
    obj.value.get(name) match {
      case Some(ujson.Str(value)) => value
      case other => fail("expected a string at '" + name + "', found " + other.toString)
    }

  // -------------------------------------------------------------------------
  // The shared contract, asserted for every covered relation.
  // -------------------------------------------------------------------------

  private def assertSiblingContract(
      relation: String,
      frame: DataFrame,
      schema: StructType,
      orderKey: String
  ): String = {
    val path = freshTablePath(relation)

    ParquetSink.write(frame, path, Partitions, Vector(orderKey))

    // Parquet is unchanged: one part per requested partition, a _SUCCESS marker, and a data-file
    // count that ignores the siblings.
    val parquet = parquetParts(path)
    assertEquals(parquet.size, Partitions, relation + ": parquet part file count")
    parquet.foreach { file =>
      assert(ParquetSink.isDataFile(file.getName), "not a parquet data file: " + file.getName)
    }
    assert(new File(path, "_SUCCESS").isFile, relation + ": the _SUCCESS marker must remain")
    assertEquals(
      ParquetSink.countDataFiles(path),
      Partitions,
      relation + ": the parquet data-file count must ignore the NDJSON siblings"
    )

    // One sibling per Parquet part, with the Parquet file's stem and the .ndjson extension.
    val siblings = ndjsonSiblings(path)
    assertEquals(siblings.size, Partitions, relation + ": ndjson sibling count")
    assertEquals(
      siblings.map(_.getName).toVector,
      parquet.map(_.getName.stripSuffix(".parquet") + NdjsonSink.Extension).toVector.sorted,
      relation + ": every sibling must carry the stem of the Parquet part it accompanies"
    )

    // One line per row, and every line is a JSON object carrying exactly the schema's fields.
    val expectedFields = schema.fieldNames.toVector.sorted
    var lineCount = 0L
    siblings.foreach { file =>
      val objects = objectsOf(file)
      assert(
        objects.nonEmpty,
        relation + ": a sibling part file must not be empty: " + file.getName
      )
      objects.foreach { obj =>
        assertEquals(
          obj.value.keys.toVector.sorted,
          expectedFields,
          relation + ": every JSON object must carry the Spark schema field names"
        )
      }
      lineCount += objects.size.toLong
    }
    assertEquals(lineCount, frame.count(), relation + ": one NDJSON line per Parquet row")

    // Same values on both sides, read with the same explicit schema. Reading the Parquet with a
    // glob is required because the table directory now also holds the sibling; the Parquet parts
    // themselves are unchanged.
    val parquetRows = session.read.schema(schema).parquet(path + "/*.parquet")
    val ndjsonRows = session.read.schema(schema).json(path + "/*" + NdjsonSink.Extension)
    assertEquals(ndjsonRows.columns.toVector, schema.fieldNames.toVector)
    assertEquals(ndjsonRows.count(), parquetRows.count(), relation + ": row counts must agree")
    assertEquals(
      ndjsonRows.exceptAll(parquetRows).count(),
      0L,
      relation + ": NDJSON must not add or alter a row"
    )
    assertEquals(
      parquetRows.exceptAll(ndjsonRows).count(),
      0L,
      relation + ": NDJSON must not drop a row"
    )
    path
  }

  test("semantic-researcher-profile gets an NDJSON sibling per parquet part") {
    assertSiblingContract(
      "semantic-researcher-profile",
      researcherProfile(),
      SemanticSchemas.ResearcherProfile,
      "researcherId"
    )
  }

  test("semantic-work-summary gets an NDJSON sibling per parquet part") {
    assertSiblingContract(
      "semantic-work-summary",
      workSummary(),
      SemanticSchemas.WorkSummary,
      "workId"
    )
  }

  test("community-membership gets an NDJSON sibling per parquet part") {
    assertSiblingContract(
      "community-membership",
      communityMembership(),
      CommunitySchemas.Membership,
      "researcherId"
    )
  }

  test("bridge-scores gets an NDJSON sibling per parquet part") {
    assertSiblingContract("bridge-scores", bridgeScores(), BridgeSchemas.Bridge, "researcherId")
  }

  test("bridge-participation gets an NDJSON sibling per parquet part") {
    assertSiblingContract(
      "bridge-participation",
      bridgeParticipation(),
      BridgeSchemas.Participation,
      "communityId"
    )
  }

  test("researcher-metrics gets an NDJSON sibling per parquet part") {
    assertSiblingContract(
      "researcher-metrics",
      researcherMetrics(),
      MetricsSchemas.ResearcherMetric,
      "researcherId"
    )
  }

  // -------------------------------------------------------------------------
  // Type fidelity: nothing stringified, nothing dropped.
  // -------------------------------------------------------------------------

  test("an array stays a JSON array with string elements, never a joined string") {
    val path = freshTablePath("array-fidelity")
    ParquetSink.write(researcherMetrics(), path, Partitions, Vector("researcherId"))

    val rows = ndjsonSiblings(path).flatMap(objectsOf)
    val resolved = rows.find(obj => textField(obj, "researcherId") == "r1") match {
      case Some(obj) => obj
      case None => fail("the resolved metrics row must be present")
    }

    resolved.value.get("maxCoauthorsWorkIdsIncludingProvisional") match {
      case Some(arr: ujson.Arr) =>
        assertEquals(
          arr.value.toVector.map {
            case ujson.Str(value) => value
            case other => fail("an array element must be a JSON string, found " + other.toString)
          },
          Vector("w2", "w9")
        )
      case Some(other) =>
        fail(
          "maxCoauthorsWorkIdsIncludingProvisional must be a JSON array, found " + other.toString
        )
      case None => fail("maxCoauthorsWorkIdsIncludingProvisional must not be omitted")
    }

    // A number must be a JSON number; a boolean a JSON boolean.
    assert(
      resolved.value.contains("publicationCountIncludingProvisional"),
      "publicationCountIncludingProvisional must be present"
    )
    resolved.value("publicationCountIncludingProvisional") match {
      case _: ujson.Num => ()
      case other => fail("a long column must be a JSON number, found " + other.toString)
    }
    resolved.value("resolvedOnlyApplicable") match {
      case ujson.Bool(true) => ()
      case other => fail("a boolean column must be a JSON boolean, found " + other.toString)
    }
  }

  test("a null is written as JSON null, not omitted") {
    val path = freshTablePath("null-fidelity")
    ParquetSink.write(researcherMetrics(), path, Partitions, Vector("researcherId"))

    val rows = ndjsonSiblings(path).flatMap(objectsOf)
    val provisional = rows.find(obj => textField(obj, "researcherId") == "r2") match {
      case Some(obj) => obj
      case None => fail("the provisional metrics row must be present")
    }

    // The field exists and is null. Omission would make the reader's row lack a schema column,
    // which this asserts cannot happen.
    assert(
      provisional.value.contains("maxCoauthorsWorkIdsResolvedOnly"),
      "a null array field must still be present, not omitted"
    )
    assertEquals(provisional.value("maxCoauthorsWorkIdsResolvedOnly"), ujson.Null: ujson.Value)
    assertEquals(provisional.value("averageCoauthorsPerWorkResolvedOnly"), ujson.Null: ujson.Value)
    assert(
      provisional.value.contains("publicationCountResolvedOnly"),
      "a null numeric field must still be present, not omitted"
    )
  }

  test("the storage row contract reads the produced NDJSON, including an array and a null") {
    // The equivalent of `NdjsonRowSource.read`: the exact algorithm, over the exact bytes written.
    val path = freshTablePath("storage-contract")
    ParquetSink.write(researcherMetrics(), path, Partitions, Vector("researcherId"))

    val rows = NdjsonContract.readDirectory(new File(path)) match {
      case Right(parsed) => parsed
      case Left(failure) => fail("the storage contract must read the sibling, got: " + failure)
    }
    assertEquals(rows.size, 2, "one row per metrics row")

    def idOf(row: NdjsonContract.Row): Option[String] =
      row.fields.collectFirst { case ("researcherId", StoredValue.Text(value)) => value }

    val resolvedRow = rows.find(row => idOf(row).contains("r1")) match {
      case Some(row) => row
      case None => fail("the resolved row must round-trip")
    }
    val resolvedIds: Option[StoredValue] =
      resolvedRow.fields.toMap.get("maxCoauthorsWorkIdsIncludingProvisional")
    assertEquals(
      resolvedIds,
      Some[StoredValue](StoredValue.TextList(Vector("w2", "w9"))),
      "an array must arrive as a TextList, not as one joined string"
    )

    val provisionalRow = rows.find(row => idOf(row).contains("r2")) match {
      case Some(row) => row
      case None => fail("the provisional row must round-trip")
    }
    val provisionalIds: Option[StoredValue] =
      provisionalRow.fields.toMap.get("maxCoauthorsWorkIdsResolvedOnly")
    assertEquals(
      provisionalIds,
      Some[StoredValue](StoredValue.NullValue),
      "a null must arrive as NullValue"
    )
    val provisionalCount: Option[StoredValue] =
      provisionalRow.fields.toMap.get("publicationCountIncludingProvisional")
    assertEquals(
      provisionalCount,
      Some[StoredValue](StoredValue.Number(BigDecimal(0))),
      "a long must arrive as a number"
    )
  }

  // -------------------------------------------------------------------------
  // Wiring: the exporter reaches the shared writer for the semantic relations.
  // -------------------------------------------------------------------------

  test("the exporter writes a sibling for the semantic relations it exports") {
    import dev.scholarchain.spark.export.GraphExporter
    import dev.scholarchain.spark.metrics.IdentityCoverage
    import dev.scholarchain.spark.semantic.SemanticBuilder
    import dev.scholarchain.spark.semantic.SemanticConfig

    val root = freshTablePath("exporter-semantics")
    val semantics = SemanticBuilder.SemanticResult(
      config = SemanticConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = Partitions,
        coverage = IdentityCoverage.PhaseFiveWidened
      ),
      researcherProfiles = researcherProfile(),
      workSummaries = workSummary(),
      communitySummaries = session.emptyDataFrame,
      coverage = session.emptyDataFrame
    )

    val result = GraphExporter.export(
      session,
      GraphExporter.ExportInputs(
        tables = None,
        graph = None,
        metrics = None,
        components = None,
        communities = None,
        bridges = None,
        cores = None,
        semantics = Some(semantics)
      ),
      GraphExporter.ExportConfig(
        window = CoauthorshipFixture.CommunityWindow,
        runId = "ndjson-sibling-spec",
        exportRoot = root,
        partitionCount = Partitions
      )
    )

    val covered = result.writtenTables.filter { table =>
      table.name == "semantic-researcher-profile-all" || table.name == "semantic-work-summary-all"
    }
    assertEquals(
      covered.size,
      2,
      "both semantic relations must be written: " + result.writtenTables.map(_.name)
    )
    covered.foreach { table =>
      assertEquals(
        ndjsonSiblings(table.path).size,
        table.partitionCount,
        table.name + ": one sibling per parquet part through the exporter"
      )
    }
  }
}
