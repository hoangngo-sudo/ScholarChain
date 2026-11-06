package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.model.VectorMetadataPolicy
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.s3vectors.VectorBatchPlanner
import dev.scholarchain.storage.s3vectors.VectorIndexSchema

class EmbeddingMetadataSpec extends munit.FunSuite {

  private val id = "sch1:" + ("a" * 64)
  private val topicKeyId = "sch1:" + ("c" * 64)
  private val textHash = "0123456789abcdef" * 4
  private val modelVersion = "local-hashing-v1"
  private val runId = "s1a-local-001"

  /** A pointer shaped exactly like `SemanticDocumentStore.put` renders one. */
  private def semanticRefOf(documentType: String): String =
    "semantic-context/openalex/run=" + runId + "/v=" + modelVersion + "/" + documentType + "-" +
      id + "-c0.txt"

  private val semanticTextRef = semanticRefOf("researcher-profile")

  private def keyFor(entityKind: String, stableId: String): String =
    EmbeddingFingerprint.vectorKey(entityKind, stableId, modelVersion, textHash).toOption.get

  private def profile(
      primaryIdAttribute: String = "researcherId",
      entityId: String = id,
      vectorKey: Option[String] = None,
      yearStart: Option[Int] = Some(2015),
      yearEnd: Option[Int] = Some(2024),
      topicId: Option[String] = Some("topic-1"),
      institutionId: Option[String] = Some("inst-1"),
      documentType: String = "researcher-profile",
      sourceDataset: String = "openalex",
      textRef: Option[String] = None
  ): EmbeddingMetadata =
    EmbeddingMetadata(
      vectorKey = vectorKey.getOrElse(keyFor("researcher-profile", entityId)),
      entityId = entityId,
      entityKind = "researcher-profile",
      primaryIdAttribute = primaryIdAttribute,
      documentType = documentType,
      sourceDataset = sourceDataset,
      modelVersion = modelVersion,
      textHash = textHash,
      runId = runId,
      yearStart = yearStart,
      yearEnd = yearEnd,
      topicId = topicId,
      institutionId = institutionId,
      textRef = textRef
    )

  /** One bundle per Phase 8 index, carrying the fields the rag pipeline supplies. */
  private def fiveIndexBundles: Vector[(String, EmbeddingMetadata)] =
    Vector(
      ("researcher-profile-v1", "researcher", "researcherId", "researcher-profile"),
      ("collaboration-community-v1", "community", "communityId", "collaboration-community"),
      ("paper-abstract-v1", "paper", "workId", "paper-abstract"),
      ("collaboration-path-v1", "collaboration-path", "pathId", "collaboration-path"),
      (
        "topic-institution-summary-v1",
        "topic-institution-summary",
        "topicId",
        "topic-institution-summary"
      )
    ).map { case (index, entityKind, primaryIdAttribute, documentType) =>
      // `collaboration-path-v1` does not allow `institutionId`; every other index does.
      val institution = if (entityKind == "collaboration-path") None else Some("inst-1")
      index -> EmbeddingMetadata(
        vectorKey = keyFor(entityKind, id),
        entityId = id,
        entityKind = entityKind,
        primaryIdAttribute = primaryIdAttribute,
        documentType = documentType,
        sourceDataset = "openalex",
        modelVersion = modelVersion,
        textHash = textHash,
        runId = runId,
        yearStart = Some(2015),
        yearEnd = Some(2024),
        topicId = Some("topic-1"),
        institutionId = institution,
        textRef = Some(semanticRefOf(documentType))
      )
    }

  test("metadata is emitted in the fixed key order") {
    assertEquals(
      profile().toVectorMetadata.map(_._1),
      Vector(
        "researcherId",
        "source",
        "documentType",
        "modelVersion",
        "textHash",
        "runId",
        "yearStart",
        "yearEnd",
        "topicId",
        "institutionId"
      )
    )
  }

  test("metadata values are the rendered strings of the bundle") {
    val emitted = profile().toVectorMetadata.toMap
    assertEquals(emitted("researcherId"), id)
    assertEquals(emitted("source"), "openalex")
    assertEquals(emitted("documentType"), "researcher-profile")
    assertEquals(emitted("modelVersion"), modelVersion)
    assertEquals(emitted("textHash"), textHash)
    assertEquals(emitted("runId"), runId)
    assertEquals(emitted("yearStart"), "2015")
    assertEquals(emitted("yearEnd"), "2024")
    assertEquals(emitted("topicId"), "topic-1")
    assertEquals(emitted("institutionId"), "inst-1")
    assert(!emitted.contains("identityScope"))
  }

  test("a missing optional value is simply not emitted") {
    val emitted =
      profile(
        yearStart = None,
        yearEnd = None,
        topicId = None,
        institutionId = None
      ).toVectorMetadata
        .map(_._1)
    assertEquals(
      emitted,
      Vector("researcherId", "source", "documentType", "modelVersion", "textHash", "runId")
    )
  }

  test("no metadata key is emitted twice") {
    val bundle = EmbeddingMetadata(
      vectorKey = keyFor("topic-institution-summary", topicKeyId),
      entityId = topicKeyId,
      entityKind = "topic-institution-summary",
      primaryIdAttribute = "topicId",
      documentType = "topic-institution-summary",
      sourceDataset = "openalex",
      modelVersion = modelVersion,
      textHash = textHash,
      runId = runId,
      yearStart = Some(2018),
      yearEnd = Some(2022),
      topicId = Some("topic-1"),
      institutionId = Some("inst-1")
    )
    val keys = bundle.toVectorMetadata.map(_._1)
    assertEquals(keys.distinct.size, keys.size)
    assertEquals(keys.count(_ == "topicId"), 1)
    assertEquals(bundle.toVectorMetadata.find(_._1 == "topicId").map(_._2), Some(topicKeyId))
    assert(
      bundle.problems("topic-institution-summary-v1").isEmpty,
      bundle.problems("topic-institution-summary-v1").mkString("; ")
    )
  }

  test("a well-formed profile bundle has no problems") {
    assertEquals(profile().problems("researcher-profile-v1"), Vector.empty)
  }

  test("a metadata key the index does not allow is reported") {
    val bundle = profile()
      .copy(
        entityKind = "paper-abstract",
        primaryIdAttribute = "researcherId",
        vectorKey = keyFor("paper-abstract", id),
        documentType = "paper-abstract"
      )
    val problems = bundle.problems("paper-abstract-v1")
    assert(problems.exists(_.contains("not allowed by paper-abstract-v1")), problems.mkString("; "))
  }

  test("an unknown index is reported") {
    val problems = profile().problems("no-such-index-v1")
    assert(problems.exists(_.contains("has no declared schema")), problems.mkString("; "))
  }

  test("a year window whose start is after its end is reported") {
    val problems =
      profile(yearStart = Some(2025), yearEnd = Some(2020)).problems("researcher-profile-v1")
    assert(problems.exists(_.contains("is after")), problems.mkString("; "))
  }

  test("a blank required value is reported") {
    val problems = profile(documentType = "  ").problems("researcher-profile-v1")
    assert(
      problems.exists(_.contains("document type is missing or blank")),
      problems.mkString("; ")
    )
  }

  test("metadata whose entity id disagrees with the vector key is reported") {
    val bundle = profile(vectorKey = Some(keyFor("researcher-profile", topicKeyId)))
    val problems = bundle.problems("researcher-profile-v1")
    assert(problems.exists(_.contains("does not match entityId")), problems.mkString("; "))
  }

  test("an unparsable vector key is reported") {
    val problems = profile(vectorKey = Some("not-a-vector-key")).problems("researcher-profile-v1")
    assert(problems.exists(_.contains("vector key")), problems.mkString("; "))
  }

  test("an oversized metadata value is reported") {
    val problems = profile(sourceDataset = "x" * (VectorMetadataPolicy.MaxValueBytes + 1))
      .problems("researcher-profile-v1")
    assert(problems.exists(_.contains("policy maximum")), problems.mkString("; "))
  }

  test("every index allow-list stays within the metadata key policy") {
    VectorIndexSchema.All.foreach { definition =>
      assert(
        definition.allowedMetadataKeys.size <= VectorMetadataPolicy.MaxKeys,
        definition.name + " has " + definition.allowedMetadataKeys.size.toString + " keys"
      )
    }
  }

  test("a profile bundle with a small embedding and a textRef is accepted by the planner") {
    val bundle = profile()
    val textRef =
      "semantic-context/openalex/run=" + runId + "/v=" + modelVersion + "/researcher-profile-" +
        id + ".txt"
    val record = VectorRecord(
      key = bundle.vectorKey,
      embedding = Vector(0.1f, 0.2f, 0.3f),
      metadata = bundle.toVectorMetadata,
      textRef = Some(textRef)
    )
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(record), 10)
    assertEquals(plan.rejected, Vector.empty)
    assertEquals(plan.accepted.size, 1)
    assertEquals(plan.accepted.head.key, bundle.vectorKey)
    assert(plan.isReconciled(1L))
  }

  test("a paper-abstract bundle carrying a disallowed key is rejected by the planner") {
    val bundle = profile()
      .copy(
        entityKind = "paper-abstract",
        primaryIdAttribute = "identityScope",
        vectorKey = keyFor("paper-abstract", id),
        documentType = "paper-abstract",
        topicId = None,
        institutionId = None
      )
    val record = VectorRecord(
      key = bundle.vectorKey,
      embedding = Vector(0.1f, 0.2f),
      metadata = bundle.toVectorMetadata,
      textRef = Some("semantic-context/openalex/run=" + runId + "/v=" + modelVersion + "/x.txt")
    )
    val plan = VectorBatchPlanner.plan("paper-abstract-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("not allowed"))
  }

  test("a textRef is emitted last when present and omitted when absent") {
    val keys = profile().toVectorMetadata.map(_._1)
    assert(!keys.contains("textRef"))
    assertEquals(keys.last, "institutionId")

    val withRef = profile(textRef = Some(semanticTextRef)).toVectorMetadata
    assertEquals(withRef.last, ("textRef" -> semanticTextRef))
    assertEquals(withRef.count(_._1 == "textRef"), 1)
    assertEquals(
      withRef.map(_._1),
      keys :+ "textRef"
    )
  }

  test("a bundle carrying a semantic-context textRef has no problems") {
    val bundle = profile(textRef = Some(semanticTextRef))
    assertEquals(bundle.problems("researcher-profile-v1"), Vector.empty)
    assert(bundle.isWellFormedFor("researcher-profile-v1"))
  }

  test("a textRef outside the semantic-context prefix is reported") {
    val problems = profile(textRef = Some("reports/profiles/" + id + ".txt"))
      .problems("researcher-profile-v1")
    assert(
      problems.exists(_.contains("does not start with semantic-context/")),
      problems.mkString("; ")
    )
  }

  test("a textRef containing a delimiter or whitespace is reported") {
    val withDelimiter = profile(textRef = Some(semanticTextRef + "#c0"))
      .problems("researcher-profile-v1")
    assert(
      withDelimiter.exists(_.contains("must not contain '#' or whitespace")),
      withDelimiter.mkString("; ")
    )

    val withSpace = profile(textRef = Some(semanticTextRef + " copy"))
      .problems("researcher-profile-v1")
    assert(
      withSpace.exists(_.contains("must not contain '#' or whitespace")),
      withSpace.mkString("; ")
    )
  }

  test("a record with textRef metadata and a textRef field is planned for all five indexes") {
    val bundles = fiveIndexBundles
    assertEquals(bundles.map(_._1), VectorIndexSchema.All.map(_.name))
    bundles.foreach { case (index, bundle) =>
      assertEquals(bundle.problems(index), Vector.empty, index + ": " + bundle.problems(index))
      assert(bundle.toVectorMetadata.exists(_._1 == "textRef"), index)
      val record = VectorRecord(
        key = bundle.vectorKey,
        embedding = Vector(0.1f, 0.2f, 0.3f, 0.4f),
        metadata = bundle.toVectorMetadata,
        textRef = bundle.textRef
      )
      val plan = VectorBatchPlanner.plan(index, Vector(record), 10)
      assertEquals(plan.rejected, Vector.empty, index + ": " + plan.rejected.mkString("; "))
      assertEquals(plan.accepted.size, 1, index)
      assertEquals(plan.accepted.head.key, bundle.vectorKey, index)
      assert(plan.isReconciled(1L), index)
    }
  }

  test("a researcher-profile record without the record textRef is still rejected") {
    val bundle = profile(textRef = Some(semanticTextRef))
    val record = VectorRecord(
      key = bundle.vectorKey,
      embedding = Vector(0.1f, 0.2f, 0.3f, 0.4f),
      metadata = bundle.toVectorMetadata,
      textRef = None
    )
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("requires a textRef"))
  }
}
