package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.RejectedRecord

class EmbeddingWorkQueueSpec extends munit.FunSuite {

  private val researcherA = "sch1:" + ("a" * 64)
  private val researcherB = "sch1:" + ("b" * 64)
  private val researcherC = "sch1:" + ("c" * 64)
  private val modelVersion = "local-hashing-v1"
  private val otherModel = "local-hashing-v2"
  private val runId = "s1b-local-001"
  private val index = "researcher-profile-v1"
  private val documentType = "researcher-profile"
  private val text = "Researcher profile for Ada Lovelace."

  private def item(
      entityId: String = researcherA,
      body: String = text,
      model: String = modelVersion,
      entityKind: String = documentType,
      primaryIdAttribute: String = "researcherId",
      indexName: String = index,
      docType: String = documentType,
      source: String = "openalex",
      yearStart: Option[Int] = Some(2015),
      yearEnd: Option[Int] = Some(2024),
      entityKey: Option[String] = None
  ): EmbeddingWorkItem =
    EmbeddingWorkItem(
      entityKind = entityKind,
      entityId = entityId,
      primaryIdAttribute = primaryIdAttribute,
      index = indexName,
      documentType = docType,
      sourceDataset = source,
      modelVersion = model,
      runId = runId,
      text = body,
      yearStart = yearStart,
      yearEnd = yearEnd,
      entityKey = entityKey
    )

  private def planned[A](result: Either[StorageError, A]): A =
    result.fold(error => fail("planning failed: " + error.message), identity)

  private def fingerprintOf(
      body: String = text,
      model: String = modelVersion,
      entityId: String = researcherA
  ): EmbeddingFingerprint =
    planned(
      EmbeddingFingerprint
        .fingerprint(
          documentType,
          entityId,
          model,
          EmbeddingFingerprint.textHashOf(body)
        )
    )

  private def ledgerWith(
      entityKey: String,
      fingerprint: EmbeddingFingerprint
  ): ContentHashLedger = {
    val ledger: ContentHashLedger = new InMemoryContentHashLedger
    assertEquals(ledger.record(entityKey, fingerprint), Right(()))
    ledger
  }

  test("a new item is planned for embedding and carries its fingerprint") {
    val plan = planned(EmbeddingWorkQueue.plan(Vector(item()), new InMemoryContentHashLedger, 2))
    assertEquals(plan.offered, 1L)
    assertEquals(plan.toEmbed.size, 1)
    assertEquals(plan.toEmbed.head.decision, LedgerDecision.EmbedNew)
    assertEquals(plan.toEmbed.head.fingerprint, fingerprintOf(text))
    assertEquals(plan.toEmbed.head.metadata.vectorKey, plan.toEmbed.head.fingerprint.vectorKey)
    assertEquals(plan.batches.map(_.size), Vector(1))
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("unchanged text and model version is skipped") {
    val ledger = ledgerWith(documentType + "#" + researcherA, fingerprintOf(text))
    val plan = planned(EmbeddingWorkQueue.plan(Vector(item()), ledger, 2))
    assertEquals(plan.toEmbed.size, 0)
    assertEquals(plan.skippedUnchanged.size, 1)
    assertEquals(plan.skippedUnchanged.head.decision, LedgerDecision.SkipUnchanged)
    assertEquals(plan.batches, Vector.empty)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("planning never records a fingerprint in the ledger") {
    val ledger = new InMemoryContentHashLedger
    planned(EmbeddingWorkQueue.plan(Vector(item()), ledger, 2))
    assertEquals(ledger.find(documentType + "#" + researcherA), Right(None))
  }

  test("a model change re-embeds the same text") {
    val ledger =
      ledgerWith(documentType + "#" + researcherA, fingerprintOf(text, otherModel))
    val plan = planned(EmbeddingWorkQueue.plan(Vector(item(model = modelVersion)), ledger, 2))
    assertEquals(plan.toEmbed.size, 1)
    assertEquals(
      plan.toEmbed.head.decision,
      LedgerDecision.ReembedModelChanged(otherModel)
    )
    assertEquals(plan.skippedUnchanged.size, 0)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("a content change re-embeds the item") {
    val ledger =
      ledgerWith(documentType + "#" + researcherA, fingerprintOf("An older rendering."))
    val plan = planned(EmbeddingWorkQueue.plan(Vector(item()), ledger, 2))
    assertEquals(plan.toEmbed.size, 1)
    plan.toEmbed.head.decision match {
      case LedgerDecision.ReplaceContentChanged(previousHash) =>
        assertEquals(previousHash, EmbeddingFingerprint.textHashOf("An older rendering."))
      case other => fail("expected ReplaceContentChanged, found " + other.toString)
    }
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("an unknown index is rejected with a reason") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(indexName = "no-such-index-v1")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.toEmbed.size, 0)
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("has no declared schema"))
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("blank text is rejected with a reason") {
    val plan = planned(
      EmbeddingWorkQueue.plan(Vector(item(body = "   ")), new InMemoryContentHashLedger, 2)
    )
    assertEquals(plan.rejected.size, 1)
    assertEquals(plan.rejected.head.reason, "text is missing or blank")
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("an entity id that is not a stable id is rejected with a reason") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(entityId = "researcher-1")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("must start with 'sch1:'"))
  }

  test("metadata the index does not accept is rejected with a reason") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(primaryIdAttribute = "unknownId")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("not allowed by " + index))
  }

  test("a document type that does not match the index is rejected, naming both values") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(docType = "paper-abstract")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.toEmbed.size, 0)
    assertEquals(plan.rejected.size, 1)
    val reason = plan.rejected.head.reason
    assert(reason.contains("'paper-abstract'"), reason)
    assert(reason.contains("'" + index + "'"), reason)
    assert(reason.contains("'" + documentType + "'"), reason)
    assert(reason.contains("does not match"), reason)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("a document type that matches the index is accepted") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(docType = documentType)),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.rejected, Vector.empty)
    assertEquals(plan.toEmbed.size, 1)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("an impossible year window is rejected with a reason") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(yearStart = Some(2024), yearEnd = Some(2020))),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("yearStart 2024 is after yearEnd 2020"))
  }

  test("a duplicate entity key keeps the first item and rejects the later one") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(), item(body = "A second rendering of the same entity.")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.toEmbed.size, 1)
    assertEquals(plan.rejected.size, 1)
    assertEquals(plan.rejected.head.reason, EmbeddingWorkQueue.DuplicateEntityKeyReason)
    assertEquals(plan.rejected.head.key, documentType + "#" + researcherA)
    assertEquals(plan.toEmbed.head.item.text, text)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("batches never exceed the batch size and preserve input order") {
    val items =
      Vector(
        item(entityId = researcherA),
        item(entityId = researcherB),
        item(entityId = researcherC)
      )
    val many = items ++ Vector(
      item(entityId = "sch1:" + ("d" * 64)),
      item(entityId = "sch1:" + ("e" * 64))
    )
    val plan = planned(EmbeddingWorkQueue.plan(many, new InMemoryContentHashLedger, 2))
    assertEquals(plan.toEmbed.size, 5)
    assertEquals(plan.batches.map(_.size), Vector(2, 2, 1))
    assert(plan.batches.forall(_.size <= 2))
    assertEquals(
      plan.batches.flatten.map(_.item.entityId),
      many.map(_.entityId)
    )
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("a non-positive batch size rejects every item") {
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(item(), item(entityId = researcherB)),
        new InMemoryContentHashLedger,
        0
      )
    )
    assertEquals(plan.toEmbed.size, 0)
    assertEquals(plan.skippedUnchanged.size, 0)
    assertEquals(plan.rejected.size, 2)
    assert(plan.rejected.forall(_.reason.contains("batch size must be positive, found 0")))
    assertEquals(plan.offered, 2L)
    assert(plan.isReconciled, plan.reconciliationLine)
  }

  test("offered reconciles for a mixed batch") {
    val ledger = ledgerWith(documentType + "#" + researcherB, fingerprintOf(entityId = researcherB))
    val mixed = Vector(
      item(entityId = researcherA),
      item(entityId = researcherB),
      item(entityId = "not-a-stable-id"),
      item(entityId = researcherA)
    )
    val plan = planned(EmbeddingWorkQueue.plan(mixed, ledger, 3))
    assertEquals(plan.offered, 4L)
    assertEquals(plan.toEmbed.size, 1)
    assertEquals(plan.skippedUnchanged.size, 1)
    assertEquals(plan.rejected.size, 2)
    assert(plan.isReconciled, plan.reconciliationLine)
    val summary = plan.reconciliationLine
    assert(summary.contains("offered=4"), summary)
  }

  test("rejected records keep the entity key as their label") {
    val itemWithKey = item(entityKey = Some("custom-key"))
    val plan = planned(
      EmbeddingWorkQueue.plan(
        Vector(itemWithKey.copy(text = "")),
        new InMemoryContentHashLedger,
        2
      )
    )
    assertEquals(plan.rejected, Vector(RejectedRecord("custom-key", "text is missing or blank")))
  }
}
