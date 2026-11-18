package dev.scholarchain.services.runtime

/** Pins the five approved production [[StoragePolicy]] values.
  *
  * This spec exists so a change to any of them is deliberate: the values are deployment policy with
  * recorded evidence, so drifting one silently would silently change what `aws` mode reads and
  * writes.
  *
  * ## Correction, 2026-11-18
  *
  * An earlier version of this spec pinned `vectorIndexPrefix = ""` on the belief that the adapter
  * concatenates the prefix onto index names. That belief was wrong: nothing in `modules/storage`
  * reads `vectorIndexPrefix` except its own validation, and `S3VectorsSdkRuntime` passes index
  * names verbatim. The blank value also failed `StorageConfig.problems`, so it could never have
  * worked. The value is now a non-blank `"scholarchain"` that satisfies the contract, and the
  * comment beside it records that it is inert today.
  *
  * The real defect is a required-but-unused field in the adapter configuration; the honest fix is
  * to allow blank or drop the field, owned by `storage-engineer` in `modules/storage`.
  */
class ProductionStoragePolicySpec extends munit.FunSuite {

  test("the production policy carries exactly the five approved values") {
    val policy = ProductionStoragePolicy.value
    assertEquals(policy.primaryBucket, BucketRole.Rag)
    assertEquals(policy.vectorIndexPrefix, "scholarchain")
    assertEquals(policy.batchSize, 100)
    assertEquals(policy.maxAttempts, 3)
    assertEquals(policy.baseDelayMillis, 200L)
  }

  test("the production policy satisfies the adapter contract's non-prefix bounds") {
    // The documented AWS PutVectors bound is 500 vectors per call; 100 sits inside it.
    assert(ProductionStoragePolicy.value.batchSize >= 1)
    assert(ProductionStoragePolicy.value.batchSize <= 500)
    // SdkCall caps total attempts at 3 and a configuration may lower that, never raise it.
    assert(ProductionStoragePolicy.value.maxAttempts >= 1)
    assert(ProductionStoragePolicy.value.maxAttempts <= 3)
    assert(ProductionStoragePolicy.value.baseDelayMillis > 0L)
  }

  test("aws mode no longer refuses for the storage-policy reason") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val environment = RuntimeBootstrap.AwsEnvironment(
      loadAppConfig = () => Right(AwsFixture.appConfig),
      loaderRoleArn = AwsFixture.LoaderRoleSentinel,
      storagePolicy = Some(ProductionStoragePolicy.value),
      ports = AwsPorts.none,
      clients = clients,
      transport = transport
    )
    RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "aws"),
      () => environment
    ) match {
      case Right(RuntimeBootstrap.Aws(_)) =>
        // Composition succeeds: the storage-policy refusal is gone.
        //
        // It is NOT free. The NDJSON relation stores are composed here, and they load their
        // relations in their constructors rather than lazily, so composing the runtime already
        // issues SDK calls. Measured on 2026-11-18: 8 calls before any request is served. That is
        // the known "read stores do I/O in constructors" defect; this assertion documents that it
        // happens rather than pretending startup is side-effect free. It is asserted as a bound,
        // not an exact count, so fixing the laziness does not break this test — but a regression
        // that removes the eager calls without the fix would show up as a plan/behaviour change.
        assert(
          clients.sdkCalls.get > 0,
          "expected the eagerly-loading relation stores to be visible at composition time; " +
            "if this is now zero, the stores became lazy and this test should record that instead"
        )
        // No outbound model traffic at composition: embeddings and synthesis are request-scoped.
        assertEquals(transport.sends.get, 0)
      case Right(RuntimeBootstrap.Local(_)) =>
        fail("an explicit aws value must select the aws root")
      case Left(failure) =>
        // A refusal is still possible for some other genuine reason, but it must never again be
        // the storage policy. Do not pin the next reason by string: that assertion rots the moment
        // a later defect is fixed, and an earlier version of this test pinned exactly that way.
        assert(
          !failure.render.contains("have no configuration source"),
          "the storage policy must no longer be reported as unsourced: " + failure.render
        )
        failure.render.linesIterator.foreach { line =>
          assert(!line.contains("storage setting '"), failure.render)
        }
        fail("aws composition refused for a reason beyond the storage policy: " + failure.render)
    }
  }

  test("a None policy is still refused and still names all five settings") {
    val unsourced = StorageConfigMapping.map(AwsFixture.appConfig, None) match {
      case Left(value) => value
      case Right(_) => fail("expected the mapping to refuse a None policy")
    }
    assertEquals(
      unsourced.map(_.field),
      Vector("bucket", "vectorIndexPrefix", "batchSize", "maxAttempts", "baseDelayMillis")
    )
    assertEquals(unsourced.map(_.field), StorageConfigMapping.unsourcedWhenAbsent.map(_.field))
  }
}
