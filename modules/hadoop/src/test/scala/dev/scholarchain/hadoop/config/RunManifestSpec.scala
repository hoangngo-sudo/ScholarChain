package dev.scholarchain.hadoop.config

import java.time.Instant

import dev.scholarchain.hadoop.job.JobTestSupport

class RunManifestSpec extends munit.FunSuite {

  private def entries(pairs: (String, String)*): java.util.Map[String, String] = {
    val map = new java.util.LinkedHashMap[String, String]()
    pairs.foreach { case (key, value) => map.put(key, value) }
    map
  }

  private def valid: Seq[(String, String)] =
    Seq(
      RunManifest.RunIdKey -> "run-1",
      RunManifest.SnapshotIdKey -> "snap-1",
      RunManifest.SnapshotDateKey -> "2026-10-24",
      RunManifest.RetrievedAtKey -> "2026-10-24T00:00:00Z",
      RunManifest.TransformVersionKey -> "phase-4-b2a/test-1",
      RunManifest.OutputBaseKey -> "/tmp/scholarchain-run",
      RunManifest.ReducersKey -> "DblpExtractJob=4,default=1",
      RunManifest.MaxBlockSizeKey -> "500",
      RunManifest.MaxAuthorTeamSizeKey -> "100",
      RunManifest.BlockSeedKey -> "42",
      RunManifest.OverwriteKey -> "true"
    )

  private def withOverride(pairs: Seq[(String, String)], key: String, value: String) =
    pairs.map { case (existing, existingValue) =>
      if (existing == key) key -> value else existing -> existingValue
    }

  private def without(pairs: Seq[(String, String)], key: String) =
    pairs.filterNot { case (existing, _) => existing == key }

  test("a complete manifest parses every field") {
    val manifest = RunManifest.fromMap(entries(valid*)).toOption.get
    assertEquals(manifest.runId, "run-1")
    assertEquals(manifest.snapshotId, "snap-1")
    assertEquals(manifest.snapshotDate, "2026-10-24")
    assertEquals(manifest.retrievedAtUtc, Instant.parse("2026-10-24T00:00:00Z"))
    assertEquals(manifest.transformVersion, "phase-4-b2a/test-1")
    assertEquals(manifest.outputBase, "/tmp/scholarchain-run")
    assertEquals(
      manifest.reducerCounts,
      Map("DblpExtractJob" -> 4, RunManifest.DefaultReducerKey -> 1)
    )
    assertEquals(manifest.maxBlockSize, 500)
    assertEquals(manifest.maxAuthorTeamSize, 100)
    assertEquals(manifest.blockSeed, 42L)
    assert(manifest.overwrite)
  }

  test("reducer counts select by job, then by default, then by fallback") {
    val manifest = RunManifest.fromMap(entries(valid*)).toOption.get
    assertEquals(manifest.reducersFor("DblpExtractJob"), 4)
    assertEquals(manifest.reducersFor("OtherJob"), 1)
    assertEquals(manifest.reducersFor("OtherJob", 9), 1)
    val withoutDefault =
      RunManifest
        .fromMap(entries(withOverride(valid, RunManifest.ReducersKey, "Job=2")*))
        .toOption
        .get
    assertEquals(withoutDefault.reducersFor("Job"), 2)
    assertEquals(withoutDefault.reducersFor("Other", 7), 7)
  }

  test("a single reducer count applies to every job as the default") {
    val manifest =
      RunManifest.fromMap(entries(withOverride(valid, RunManifest.ReducersKey, "3")*)).toOption.get
    assertEquals(manifest.reducerCounts, Map(RunManifest.DefaultReducerKey -> 3))
    assertEquals(manifest.reducersFor("Anything"), 3)
  }

  test("a missing required key names the key and nothing else fails") {
    val result = RunManifest.fromMap(entries(without(valid, RunManifest.SnapshotIdKey)*))
    assert(result.isLeft)
    val problem = result.swap.toOption.get
    assert(problem.contains(RunManifest.SnapshotIdKey), problem)
    assert(problem.contains("missing required key"), problem)
  }

  test("a blank required value is treated as missing") {
    val result =
      RunManifest.fromMap(entries(withOverride(valid, RunManifest.RunIdKey, "   ")*))
    assert(result.isLeft)
    assert(result.swap.toOption.get.contains(RunManifest.RunIdKey))
  }

  test("several missing keys are reported together") {
    val stripped = without(without(valid, RunManifest.RunIdKey), RunManifest.TransformVersionKey)
    val problem = RunManifest.fromMap(entries(stripped*)).swap.toOption.get
    assert(problem.contains(RunManifest.RunIdKey), problem)
    assert(problem.contains(RunManifest.TransformVersionKey), problem)
    assert(problem.contains(";"), problem)
  }

  test("a malformed snapshot date is rejected with the expected shape") {
    for (bad <- Vector("2026-13-01", "2026-02-30", "24-10-2026", "2026/10/24", "20261024")) {
      val result =
        RunManifest.fromMap(entries(withOverride(valid, RunManifest.SnapshotDateKey, bad)*))
      assert(result.isLeft, "expected a reject for '" + bad + "'")
      val problem = result.swap.toOption.get
      assert(problem.contains("YYYY-MM-DD"), problem)
    }
  }

  test("a malformed retrieval instant is rejected instead of silently defaulted") {
    for (bad <- Vector("2026-10-24", "not-an-instant", "2026-10-24T00:00:00")) {
      val result =
        RunManifest.fromMap(entries(withOverride(valid, RunManifest.RetrievedAtKey, bad)*))
      assert(result.isLeft, "expected a reject for '" + bad + "'")
      assert(result.swap.toOption.get.contains("ISO-8601 instant"))
    }
  }

  test("non-numeric and non-positive caps are rejected") {
    for (
      (key, bad) <- Vector(
        RunManifest.MaxBlockSizeKey -> "abc",
        RunManifest.MaxBlockSizeKey -> "0",
        RunManifest.MaxBlockSizeKey -> "-4",
        RunManifest.MaxAuthorTeamSizeKey -> "1.5"
      )
    ) {
      val result = RunManifest.fromMap(entries(withOverride(valid, key, bad)*))
      assert(result.isLeft, "expected a reject for " + key + "=" + bad)
      assert(result.swap.toOption.get.contains(key))
    }
  }

  test("a malformed block seed is rejected") {
    val result =
      RunManifest.fromMap(entries(withOverride(valid, RunManifest.BlockSeedKey, "seed")*))
    assert(result.isLeft)
    assert(result.swap.toOption.get.contains(RunManifest.BlockSeedKey))
  }

  test("the block seed defaults to a fixed literal, never to a clock or a random source") {
    val manifest =
      RunManifest.fromMap(entries(without(valid, RunManifest.BlockSeedKey)*)).toOption.get
    assertEquals(manifest.blockSeed, RunManifest.DefaultBlockSeed)
    assertEquals(manifest.blockSeed, 0L)
  }

  test("overwrite parses true and false, defaults to false, and rejects anything else") {
    assertEquals(
      RunManifest
        .fromMap(entries(withOverride(valid, RunManifest.OverwriteKey, "TRUE")*))
        .toOption
        .get
        .overwrite,
      true
    )
    assertEquals(
      RunManifest
        .fromMap(entries(withOverride(valid, RunManifest.OverwriteKey, "false")*))
        .toOption
        .get
        .overwrite,
      false
    )
    assertEquals(
      RunManifest
        .fromMap(entries(without(valid, RunManifest.OverwriteKey)*))
        .toOption
        .get
        .overwrite,
      RunManifest.DefaultOverwrite
    )
    val rejected =
      RunManifest.fromMap(entries(withOverride(valid, RunManifest.OverwriteKey, "yes")*))
    assert(rejected.isLeft)
    assert(rejected.swap.toOption.get.contains(RunManifest.OverwriteKey))
  }

  test("malformed reducer entries are rejected") {
    for (bad <- Vector("-1", "Job=abc", "Job=2,Job=3", "=2", "Job=-1")) {
      val result =
        RunManifest.fromMap(entries(withOverride(valid, RunManifest.ReducersKey, bad)*))
      assert(result.isLeft, "expected a reject for reducers='" + bad + "'")
      assert(result.swap.toOption.get.contains(RunManifest.ReducersKey))
    }
  }

  test("provenance carries the manifest values and no clock reading") {
    val manifest = RunManifest.fromMap(entries(valid*)).toOption.get
    val provenance = manifest.provenance("DBLP", "journals/x/1")
    assertEquals(provenance.sourceName, "DBLP")
    assertEquals(provenance.sourceRecordId, "journals/x/1")
    assertEquals(provenance.snapshotId, manifest.snapshotId)
    assertEquals(provenance.snapshotDate, manifest.snapshotDate)
    assertEquals(provenance.pipelineRunId, manifest.runId)
    assertEquals(provenance.retrievedAtUtc, manifest.retrievedAtUtc)
    assertEquals(provenance.transformVersion, manifest.transformVersion)
    assertEquals(provenance.checksum, None)
    assertEquals(provenance.retrievedAtUtc.toString, "2026-10-24T00:00:00Z")
  }

  test("configuration entries round-trip through fromMap") {
    val manifest = RunManifest.fromMap(entries(valid*)).toOption.get
    val roundTrip = RunManifest.fromMap(entries(RunManifest.toConfigurationEntries(manifest)*))
    assertEquals(roundTrip.toOption.get, manifest)
  }

  test("fromConfiguration reads only manifest keys and ignores unrelated entries") {
    val conf = org.apache.hadoop.conf.Configuration(false)
    valid.foreach { case (key, value) => conf.set(key, value) }
    conf.set("mapreduce.framework.name", "local")
    conf.set("scholarchain.run.id.backup", "ignored")
    assertEquals(RunManifest.fromConfiguration(conf).toOption.get.runId, "run-1")
  }

  test("a null map is rejected instead of throwing") {
    assert(RunManifest.fromMap(null).isLeft)
    assert(RunManifest.fromConfiguration(null).isLeft)
  }
}
