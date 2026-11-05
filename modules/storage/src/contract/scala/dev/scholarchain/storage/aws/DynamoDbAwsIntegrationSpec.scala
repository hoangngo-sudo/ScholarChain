package dev.scholarchain.storage.aws

import software.amazon.awssdk.services.dynamodb.DynamoDbClient

import dev.scholarchain.storage.dynamodb.DynamoDbAdapter
import dev.scholarchain.storage.dynamodb.DynamoKeys
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** Bounded, gated live-AWS check of DynamoDB conditional-write behaviour.
  *
  * It writes one `RUN#<uuid>` header row into an **existing** `RunLedger` table and asserts that an
  * `IfAbsent` write creates once and then skips. It does not create a table and **does not delete**
  * the row; deletion is a Phase 7 non-goal. Skipped by default.
  */
class DynamoDbAwsIntegrationSpec extends munit.FunSuite {

  private def resourcesOrSkip(): AwsIntegrationGate.Resources = {
    assume(AwsIntegrationGate.enabled, AwsIntegrationGate.skipReason)
    val resources = AwsIntegrationGate.resources
    assume(resources.isDefined, "AWS resource names are not fully configured")
    resources.get
  }

  test("an IfAbsent write creates once and then skips") {
    val resources = resourcesOrSkip()
    val client = DynamoDbClient
      .builder()
      .region(software.amazon.awssdk.regions.Region.of(resources.region))
      .build()
    val store = new DynamoDbAdapter(client)
    val runId = "selftest-" + java.util.UUID.randomUUID().toString
    val key = DynamoKeys.runMeta(runId).getOrElse(fail("could not build key"))
    val pk = key.get("pk").collect { case StorageValue.Text(text) => text }.getOrElse("")
    val sk = key.get("sk").collect { case StorageValue.Text(text) => text }.getOrElse("")
    val realItem = Row.of(
      "pk" -> StorageValue.Text(pk),
      "sk" -> StorageValue.Text(sk),
      "runId" -> StorageValue.Text(runId),
      "status" -> StorageValue.Text("selftest")
    )
    val created = store.put(resources.runLedgerTable, realItem, WriteCondition.IfAbsent)
    assertEquals(created, Right(WriteOutcome.Created))
    val skipped = store.put(resources.runLedgerTable, realItem, WriteCondition.IfAbsent)
    skipped match {
      case Right(_: WriteOutcome.Skipped) => ()
      case other => fail("expected Skipped, got " + other)
    }
    val readBack = store.get(resources.runLedgerTable, key).toOption.flatten
    assertEquals(readBack.flatMap(_.text("runId")), Some(runId))
  }
}
