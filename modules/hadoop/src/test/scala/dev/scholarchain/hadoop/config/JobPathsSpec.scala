package dev.scholarchain.hadoop.config

import java.nio.file.Files

import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.job.JobTestSupport

class JobPathsSpec extends munit.FunSuite {

  private val base = Files.createTempDirectory("scholarchain-jobpaths-")
  private val manifest = JobTestSupport.manifest(base)
  private val paths = JobPaths(manifest)
  private val conf = JobTestSupport.localConf(manifest)

  override def afterAll(): Unit = JobTestSupport.deleteTree(conf, base)

  private def runBase: String = base.toString + "/run-b2a/snapshot-b2a"

  test("the run base is outputBase/runId/snapshotId") {
    assertEquals(paths.runBase.toString, runBase)
  }

  test("a job directory and a named output directory nest under the run base") {
    assertEquals(paths.jobDir("DblpExtractJob").toString, runBase + "/DblpExtractJob")
    assertEquals(
      paths.outputDir("DblpExtractJob", JobOutputs.Work).toString,
      runBase + "/DblpExtractJob/work"
    )
    assertEquals(
      paths.outputDir("DblpExtractJob", JobOutputs.AuthorMention).toString,
      runBase + "/DblpExtractJob/author-mention"
    )
  }

  test("the reject directory carries the schema version and the reason code") {
    val reject = paths.rejectDir("DblpExtractJob", "DBLP_TRUNCATED_RECORD")
    assertEquals(
      reject.toString,
      runBase + "/rejects/DblpExtractJob/schema-version=" + SchemaVersion.Current.toString +
        "/reason=DBLP_TRUNCATED_RECORD"
    )
    assertEquals(paths.rejectRoot("DblpExtractJob").toString, runBase + "/rejects/DblpExtractJob")
    val versioned = paths.rejectDir("DblpExtractJob", "DBLP_MISSING_KEY", "2.0.0")
    assert(versioned.toString.contains("schema-version=2.0.0"))
  }

  test("the export directory is partitioned by entity type and source") {
    assertEquals(
      paths.exportDir("researcher", "ORCID").toString,
      runBase + "/export/entity=researcher/source=ORCID"
    )
  }

  test("the multiple-output relative paths resolve inside the matching directories") {
    val workRelative = paths.outputRelative("DblpExtractJob", JobOutputs.Work)
    assertEquals(workRelative, "DblpExtractJob/work/part")
    assertEquals(
      new org.apache.hadoop.fs.Path(paths.runBase, workRelative).getParent.toString,
      paths.outputDir("DblpExtractJob", JobOutputs.Work).toString
    )

    val rejectRelative = paths.rejectRelative("DblpExtractJob", "DBLP_MALFORMED_XML")
    assertEquals(
      rejectRelative,
      "rejects/DblpExtractJob/schema-version=" + SchemaVersion.Current.toString +
        "/reason=DBLP_MALFORMED_XML/part"
    )
    assertEquals(
      new org.apache.hadoop.fs.Path(paths.runBase, rejectRelative).getParent.toString,
      paths.rejectDir("DblpExtractJob", "DBLP_MALFORMED_XML").toString
    )

    val exportRelative = paths.exportRelative("work", "DBLP")
    assertEquals(exportRelative, "export/entity=work/source=DBLP/part")
    assertEquals(
      new org.apache.hadoop.fs.Path(paths.runBase, exportRelative).getParent.toString,
      paths.exportDir("work", "DBLP").toString
    )
  }

  test("the idempotency guard passes when the path is absent") {
    val target = paths.jobDir("DblpExtractJob")
    val fileSystem = target.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, target, overwrite = false)
    JobPaths.idempotencyGuard(fileSystem, target, overwrite = true)
  }

  test("the idempotency guard fails when the path exists and overwrite is false") {
    val target = paths.jobDir("DblpExtractJob")
    val fileSystem = target.getFileSystem(conf)
    assert(fileSystem.mkdirs(target))
    val failure = intercept[IllegalStateException] {
      JobPaths.idempotencyGuard(fileSystem, target, overwrite = false)
    }
    assert(failure.getMessage.contains(target.toString), failure.getMessage)
    assert(failure.getMessage.contains(RunManifest.OverwriteKey), failure.getMessage)
    // ... and passes once overwrite is granted.
    JobPaths.idempotencyGuard(fileSystem, target, overwrite = true)
  }

  test("clearForOverwrite deletes only when overwrite is granted") {
    val target = paths.jobDir("DblpExtractJob")
    val fileSystem = target.getFileSystem(conf)
    assert(fileSystem.mkdirs(new org.apache.hadoop.fs.Path(target, "work")))
    JobPaths.clearForOverwrite(fileSystem, target, overwrite = false)
    assert(fileSystem.exists(target))
    JobPaths.clearForOverwrite(fileSystem, target, overwrite = true)
    assert(!fileSystem.exists(target))
  }

  test("path components that would escape the run base are refused") {
    intercept[IllegalArgumentException](paths.jobDir("../escape"))
    intercept[IllegalArgumentException](paths.rejectDir("Job", "lower-case"))
    intercept[IllegalArgumentException](paths.rejectDir("Job", "CODE", "../1.0.0"))
    intercept[IllegalArgumentException](paths.exportDir("a/b", "DBLP"))
  }

  test("a run id or snapshot id that would escape the run base is refused at construction") {
    // `clearForOverwrite` deletes below `runBase`, so these ids are the difference between a
    // reproducible-run guard and a destructive delete outside the output base.
    val cases: Vector[(String, String, String)] = Vector(
      ("../escape", "snapshot-b2a", "run id"),
      ("..", "snapshot-b2a", "run id"),
      ("run/child", "snapshot-b2a", "run id"),
      ("/tmp/escape", "snapshot-b2a", "run id"),
      ("run-b2a", "../escape", "snapshot id"),
      ("run-b2a", "snapshot/child", "snapshot id"),
      ("run-b2a", "/tmp/escape", "snapshot id")
    )
    cases.foreach { case (runId, snapshotId, kind) =>
      val failure = intercept[IllegalArgumentException] {
        JobPaths(manifest.copy(runId = runId, snapshotId = snapshotId))
      }
      assert(
        failure.getMessage.contains(kind),
        "message must name '" + kind + "': " + failure.getMessage
      )
      assert(
        failure.getMessage.contains("becomes a path component"),
        failure.getMessage
      )
    }
  }

  test("a blank run id or snapshot id is refused at construction") {
    for (pair <- Vector(("", "snapshot-b2a"), ("run-b2a", ""), ("   ", "snapshot-b2a"))) {
      val failure = intercept[IllegalArgumentException] {
        JobPaths(manifest.copy(runId = pair._1, snapshotId = pair._2))
      }
      assert(failure.getMessage.contains("becomes a path component"), failure.getMessage)
    }
  }

  test("a legal absolute run identity is accepted and becomes the run base") {
    val custom = JobPaths(manifest.copy(runId = "run-2026.10_24", snapshotId = "snap.v1"))
    assertEquals(custom.runBase.toString, base.toString + "/run-2026.10_24/snap.v1")
  }

  test("a relative output base is refused at construction") {
    val failure = intercept[IllegalArgumentException] {
      JobPaths(manifest.copy(outputBase = "relative/base"))
    }
    assert(failure.getMessage.contains("absolute"), failure.getMessage)
    assert(failure.getMessage.contains("relative/base"), failure.getMessage)
  }

  test("a blank output base is refused at construction") {
    val failure = intercept[IllegalArgumentException] {
      JobPaths(manifest.copy(outputBase = "   "))
    }
    assert(failure.getMessage.contains("output base"), failure.getMessage)
  }
}
