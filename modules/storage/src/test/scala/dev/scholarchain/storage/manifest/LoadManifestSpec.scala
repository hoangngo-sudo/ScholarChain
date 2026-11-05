package dev.scholarchain.storage.manifest

import java.nio.file.Files

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.error.StorageError

class LoadManifestSpec extends munit.FunSuite {

  private val s3Header = "tableName,prefix,rowCount,fileCount,loadState,policyVersion"

  test("reads a well-formed S3 manifest") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(
        dir,
        "part-00000.csv",
        s3Header + "\n" +
          "researcher-nodes-all,/x/all/researcher-nodes,20,4,not-loaded,p1\n" +
          "works-all,/x/all/works,85,4,not-loaded,p1\n"
      )
      val result = LoadManifest.readS3(dir)
      assert(result.isRight, result.toString)
      val rows = result.getOrElse(Vector.empty)
      assertEquals(rows.size, 2)
      assertEquals(rows.head.tableName, "researcher-nodes-all")
      assertEquals(rows.head.rowCount, 20L)
      assertEquals(rows.head.fileCount, 4)
      assertEquals(rows.head.loadState, "not-loaded")
    }
  }

  test("a wrong header is rejected") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part.csv", "wrong,header\n1,2\n")
      assert(LoadManifest.readS3(dir).left.exists(_.isInstanceOf[StorageError.MalformedMetadata]))
    }
  }

  test("a loadState other than not-loaded is rejected") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(
        dir,
        "part.csv",
        s3Header + "\nt,/p,1,1,LOADED,p1\n"
      )
      assert(LoadManifest.readS3(dir).isLeft)
    }
  }

  test("a negative row count is rejected") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part.csv", s3Header + "\nt,/p,-1,1,not-loaded,p1\n")
      assert(LoadManifest.readS3(dir).isLeft)
    }
  }

  test("a duplicate table name is rejected") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(
        dir,
        "part.csv",
        s3Header + "\nt,/p,1,1,not-loaded,p1\nt,/q,1,1,not-loaded,p1\n"
      )
      assert(LoadManifest.readS3(dir).isLeft)
    }
  }

  test("reads the four real Phase 6 manifests when the export is present") {
    val exportDir = TestSupport.repoRoot.map(
      _.resolve("target/phase-06-spark/s12-local-007/export/manifests")
    )
    assume(
      exportDir.exists(path => Files.isDirectory(path)),
      "Phase 6 export manifests are not present"
    )
    val root = exportDir.get

    val s3 = LoadManifest.readS3(root.resolve("s3"))
    val neptune = LoadManifest.readNeptune(root.resolve("neptune"))
    val dynamo = LoadManifest.readDynamo(root.resolve("dynamodb"))
    val vectors = LoadManifest.readVectors(root.resolve("s3-vectors"))

    assert(s3.isRight, s3.toString)
    assert(neptune.isRight, neptune.toString)
    assert(dynamo.isRight, dynamo.toString)
    assert(vectors.isRight, vectors.toString)

    // The Phase 6 run of record exported 18 tables; every manifest row must agree.
    assert(s3.map(_.size) == Right(18), s3.map(_.size).toString)
    assert(neptune.map(_.size) == Right(18), neptune.map(_.size).toString)
    assert(dynamo.map(_.size) == Right(18), dynamo.map(_.size).toString)
    assert(vectors.map(_.size) == Right(18), vectors.map(_.size).toString)
    assert(s3.map(_.map(_.loadState).distinct) == Right(Vector("not-loaded")))
  }
}
