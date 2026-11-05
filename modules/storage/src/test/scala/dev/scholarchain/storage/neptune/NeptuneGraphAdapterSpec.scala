package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.fake.RecordingNeptuneRuntime
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.ObjectRef

class NeptuneGraphAdapterSpec extends munit.FunSuite {

  private val a = "sch1:" + ("a" * 64)
  private val b = "sch1:" + ("b" * 64)
  private val edge = "sch1:" + ("e" * 64)
  private val work = "sch1:" + ("1" * 64)
  private val config = StorageConfig.localPlaceholder

  private def validRow: Row =
    Row.of(
      "pairKey" -> StorageValue.Text(edge),
      "researcherA" -> StorageValue.Text(a),
      "researcherB" -> StorageValue.Text(b),
      "identityProvenance" -> StorageValue.Text("resolved"),
      "jointPublicationCount" -> StorageValue.Number(BigDecimal(1)),
      "firstCollaborationYear" -> StorageValue.Number(BigDecimal(2020)),
      "lastCollaborationYear" -> StorageValue.Number(BigDecimal(2020)),
      "evidenceWorkIds" -> StorageValue.TextList(Vector(work)),
      "evidenceSnapshotIds" -> StorageValue.TextList(Vector("snap")),
      "evidenceTruncated" -> StorageValue.Bool(false),
      "observationCount" -> StorageValue.Number(BigDecimal(1)),
      "windowStartYear" -> StorageValue.Number(BigDecimal(1900)),
      "windowEndYear" -> StorageValue.Number(BigDecimal(2026))
    )

  test("a valid edge is uploaded and the loader is asked to load it") {
    TestSupport.withTempDir { dir =>
      val blobs = new LocalBlobStore(dir)
      val runtime = new RecordingNeptuneRuntime()
      val adapter = new NeptuneGraphAdapter(runtime, blobs, config)

      val outcome = adapter
        .loadEdges(NeptuneSchema.CoauthorEdge, Vector(validRow), "graph/edges/coauthor.csv")
        .toOption
        .get

      assertEquals(outcome.accepted, 1L)
      assertEquals(outcome.rejected, Vector.empty)
      assertEquals(blobs.exists(ObjectRef(config.bucket, "graph/edges/coauthor.csv")), Right(true))
      assertEquals(runtime.submissionCount, 1)
      assertEquals(
        runtime.recorded.head._2,
        "s3://" + config.bucket + "/graph/edges/coauthor.csv"
      )
      assertEquals(runtime.recorded.head._3, "merge")
      assert(adapter.readOnly)
    }
  }

  test("an edge with no evidence is rejected and no loader job starts") {
    TestSupport.withTempDir { dir =>
      val blobs = new LocalBlobStore(dir)
      val runtime = new RecordingNeptuneRuntime()
      val adapter = new NeptuneGraphAdapter(runtime, blobs, config)
      val row = Row(validRow.fields.filterNot(_._1 == "evidenceWorkIds"))

      val outcome =
        adapter
          .loadEdges(NeptuneSchema.CoauthorEdge, Vector(row), "graph/edges/bad.csv")
          .toOption
          .get

      assertEquals(outcome.accepted, 0L)
      assertEquals(outcome.rejected.size, 1)
      assertEquals(runtime.submissionCount, 0)
      assertEquals(blobs.exists(ObjectRef(config.bucket, "graph/edges/bad.csv")), Right(false))
    }
  }

  test("a vertex-only rejection does not upload or submit") {
    TestSupport.withTempDir { dir =>
      val blobs = new LocalBlobStore(dir)
      val runtime = new RecordingNeptuneRuntime()
      val adapter = new NeptuneGraphAdapter(runtime, blobs, config)
      val bad = Row.of(
        "identityId" -> StorageValue.Text("not-a-stable-id"),
        "identityStatus" -> StorageValue.Text("resolved")
      )
      val outcome =
        adapter.loadVertices(NeptuneSchema.ResearcherNode, Vector(bad), "graph/v.csv").toOption.get
      assertEquals(outcome.accepted, 0L)
      assertEquals(outcome.artifactKey, "")
      assertEquals(runtime.submissionCount, 0)
      assertEquals(blobs.exists(ObjectRef(config.bucket, "graph/v.csv")), Right(false))
    }
  }

  test("a loader submission failure is returned as a typed error") {
    TestSupport.withTempDir { dir =>
      val blobs = new LocalBlobStore(dir)
      val runtime = new RecordingNeptuneRuntime(failuresBeforeSuccess = 1)
      val adapter = new NeptuneGraphAdapter(runtime, blobs, config)
      val result =
        adapter.loadEdges(NeptuneSchema.CoauthorEdge, Vector(validRow), "graph/e.csv")
      assert(
        result.left.exists(
          _.isInstanceOf[dev.scholarchain.storage.error.StorageError.BackendUnavailable]
        )
      )
      assertEquals(runtime.submissionCount, 0)
    }
  }
}
