package dev.scholarchain.storage.s3

import java.nio.file.Files

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.util.Sha256

class TableUploaderSpec extends munit.FunSuite {

  private def makeTable(dir: java.nio.file.Path): java.nio.file.Path = {
    val table = Files.createDirectories(dir.resolve("table"))
    TestSupport.write(table, "part-00000.parquet", "PAR1-one")
    TestSupport.write(table, "part-00001.parquet", "PAR1-two")
    TestSupport.write(table, "_SUCCESS", "")
    TestSupport.write(table, ".part-00000.parquet.crc", "crc")
    table
  }

  test("uploads data files under versioned keys, hashing and skipping bookkeeping") {
    TestSupport.withTempDir { dir =>
      val table = makeTable(dir)
      val store = new LocalBlobStore(dir.resolve("store"))
      val result = TableUploader.upload(
        store,
        StorageConfig.localPlaceholder,
        "graph",
        "coauthored-with",
        "run-1",
        "v1",
        table
      )
      assert(result.isRight, result.toString)
      val uploaded = result.getOrElse(Vector.empty)
      assertEquals(uploaded.size, 2)
      assert(uploaded.forall(_.key.startsWith("local/graph/coauthored-with/run=run-1/v=v1/")))
      assert(uploaded.forall(_.sha256.length == 64))
      assert(
        uploaded.exists(entry =>
          entry.key.endsWith("part-00000.parquet") &&
            entry.sha256 == Sha256.hexOfText("PAR1-one")
        )
      )
    }
  }

  test("uploading the same table twice yields identical keys and hashes (idempotent)") {
    TestSupport.withTempDir { dir =>
      val table = makeTable(dir)
      val store = new LocalBlobStore(dir.resolve("store"))
      val config = StorageConfig.localPlaceholder
      val first = TableUploader.upload(store, config, "graph", "t", "r", "v1", table)
      val second = TableUploader.upload(store, config, "graph", "t", "r", "v1", table)
      assertEquals(
        first.map(_.map(e => e.key -> e.sha256)),
        second.map(_.map(e => e.key -> e.sha256))
      )
    }
  }

  test("a run manifest renders deterministically and uploads under the reports prefix") {
    TestSupport.withTempDir { dir =>
      val table = makeTable(dir)
      val store = new LocalBlobStore(dir.resolve("store"))
      val config = StorageConfig.localPlaceholder
      val uploaded = TableUploader
        .upload(store, config, "graph", "t", "r", "v1", table)
        .getOrElse(Vector.empty)
      val rendered = S3RunManifest.render(uploaded)
      assertEquals(rendered, S3RunManifest.render(uploaded.reverse))
      assert(
        rendered.startsWith("prefix,dataset,runId,version,fileName,key,sha256,byteLength,sourceRef")
      )
      val stored = S3RunManifest.write(store, config, "r", "v1", uploaded)
      assert(stored.isRight, stored.toString)
      assert(stored.exists(_.ref.key.contains("reports/run-manifests/run=r/v=v1/manifest.csv")))
    }
  }

  test("uploads the real Phase 6 researcher-nodes table when the export is present") {
    val tableDir = TestSupport.repoRoot.map(
      _.resolve("target/phase-06-spark/s12-local-007/export/all/researcher-nodes")
    )
    assume(tableDir.exists(Files.isDirectory(_)), "Phase 6 export is not present")
    TestSupport.withTempDir { dir =>
      val store = new LocalBlobStore(dir.resolve("store"))
      val result = TableUploader.upload(
        store,
        StorageConfig.localPlaceholder,
        "graph",
        "researcher-nodes",
        "s12-local-007",
        "v1",
        tableDir.get
      )
      assert(result.isRight, result.toString)
      val uploaded = result.getOrElse(Vector.empty)
      assertEquals(uploaded.size, 4)
      assert(uploaded.forall(_.byteLength > 0L))
      assert(uploaded.forall(_.sha256.length == 64))
    }
  }
}
