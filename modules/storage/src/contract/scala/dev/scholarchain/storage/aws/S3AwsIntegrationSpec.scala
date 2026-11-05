package dev.scholarchain.storage.aws

import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.s3.S3BlobStore
import dev.scholarchain.storage.util.Sha256

/** Bounded, gated live-AWS check of the ordinary-S3 adapter.
  *
  * It writes a handful of objects under a unique `selftest/` prefix in an **existing** bucket and
  * reads them back. It does not create a bucket and **does not delete** anything: deletion is a
  * Phase 7 non-goal, so a human removes the `selftest/` prefix afterwards. Skipped by default.
  */
class S3AwsIntegrationSpec extends munit.FunSuite {

  private def resourcesOrSkip(): AwsIntegrationGate.Resources = {
    assume(AwsIntegrationGate.enabled, AwsIntegrationGate.skipReason)
    val resources = AwsIntegrationGate.resources
    assume(resources.isDefined, "AWS resource names are not fully configured")
    resources.get
  }

  test("put, get, hash, exists and list round-trip against a real bucket") {
    val resources = resourcesOrSkip()
    val store = new S3BlobStore(S3BlobStore.buildClient(resources.region))
    val runId = java.util.UUID.randomUUID().toString
    val key = "selftest/" + runId + "/object.bin"
    val bytes = ("scholarchain-selftest-" + runId).getBytes(java.nio.charset.StandardCharsets.UTF_8)
    val ref = ObjectRef(resources.bucket, key)

    val stored = store.put(ref, bytes, "application/octet-stream")
    assert(stored.isRight, stored.toString)
    assertEquals(stored.toOption.map(_.sha256), Some(Sha256.hex(bytes)))

    assertEquals(store.exists(ref), Right(true))
    assertEquals(
      store.get(ref).map(read => new String(read, java.nio.charset.StandardCharsets.UTF_8)),
      Right(new String(bytes, java.nio.charset.StandardCharsets.UTF_8))
    )
    assertEquals(store.contentHash(ref), Right(Sha256.hex(bytes)))

    val listed = store.list(resources.bucket, "selftest", runId).getOrElse(Vector.empty)
    assert(listed.exists(_.key == key))
  }
}
