package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.audit.{AuditStore, DynamoAuditStore}
import dev.scholarchain.storage.dynamodb.DynamoTables
import dev.scholarchain.storage.port.KeyValueStore

/** The `audit` binding the AWS composition root builds, with the table it writes.
  *
  * ## Why the table is recorded
  *
  * [[dev.scholarchain.rag.runtime.audit.DynamoAuditStore]] keeps its store and table private, so
  * the composed [[AuditStore]] alone cannot show which table an append would write. Recording both
  * values makes that fact checkable at the composition boundary: the store in [[audit]] writes the
  * very table named in [[table]] over the DynamoDB adapter the root built.
  *
  * The table name comes from the storage module's catalogue,
  * [[dev.scholarchain.storage.dynamodb.DynamoTables.AuditRecord]], never from a literal here: the
  * name is part of the storage contract, and a service-local copy could drift from it silently.
  *
  * ## Redaction
  *
  * The table name is deployment topology, so `toString` renders neither field; use the typed
  * accessors.
  *
  * @param audit
  *   the composed audit store, populated into `AwsPorts.audit`
  * @param table
  *   the DynamoDB table every audit append is written to
  */
final case class AuditBinding(audit: AuditStore, table: String) {

  /** A redacted rendering: the table name and the store are omitted. */
  override def toString: String = "AuditBinding(details=redacted)"
}

object AuditBinding {

  /** Build the production audit store over the supplied key-value adapter.
    *
    * @param store
    *   the DynamoDB adapter the root builds; a `null` store makes every append a typed failure
    *   rather than throwing
    */
  def over(store: KeyValueStore): AuditBinding =
    AuditBinding(
      new DynamoAuditStore(store, DynamoTables.AuditRecord.name),
      DynamoTables.AuditRecord.name
    )
}
