# DynamoDB tables (README Phase 12 item 6).
#
# The catalogue arrives from the root module's locals.tf, the single place the
# seven names are written. The map key IS the table name and is written to
# DynamoDB verbatim: NO project or environment prefix. The application resolves
# these exact names itself (DynamoTables.scala / StorageNames), so a prefixed
# table would silently become a second, empty table while the application kept
# reading and writing the unprefixed one.
#
# Every table has a String partition key `pk` and a String sort key `sk`.
# No GSI is declared in DynamoTables.scala and none is added here: an index is
# an application access-pattern decision, not an infrastructure default. The
# `global_secondary_index` block exists in the provider schema and is
# deliberately never written.
#
# Resource arguments verified on 2026-11-16 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   - name (required), billing_mode, hash_key, range_key, read_capacity,
#     write_capacity, deletion_protection_enabled (optional);
#   - ttl { attribute_name, enabled } (list block, max 1);
#   - point_in_time_recovery { enabled (required), recovery_period_in_days }.
# No argument is guessed or omitted.

locals {
  # The optional table(s) exist only when the caller turns them on. The root
  # default is false: DynamoTables.scala justifies ResearcherMetricCache only
  # "if a measured hot read pattern for researcher metrics exists", and no such
  # measurement exists. The assignment naming six tables is not a measurement.
  enabled_tables = {
    for name, definition in var.tables : name => definition
    if definition.required || var.create_optional_tables
  }
}

resource "aws_dynamodb_table" "this" {
  for_each = local.enabled_tables

  name         = each.key
  billing_mode = var.capacity.mode
  hash_key     = "pk"
  range_key    = "sk"

  # Fixed throughput exists only in PROVISIONED mode. The variable validation
  # rejects a half-specified or non-positive pair before this is evaluated, so
  # PROVISIONED can never silently fall back to the provider default here.
  read_capacity  = var.capacity.mode == "PROVISIONED" ? var.capacity.read_capacity_units : null
  write_capacity = var.capacity.mode == "PROVISIONED" ? var.capacity.write_capacity_units : null

  attribute {
    name = "pk"
    type = "S"
  }

  attribute {
    name = "sk"
    type = "S"
  }

  # TTL only for tables whose TableDefinition carries a ttlAttribute: caches,
  # sessions and evidence bundles expire; RunLedger, ArtifactRegistry and
  # AuditRecord are durable provenance and get no TTL block at all.
  dynamic "ttl" {
    for_each = each.value.ttl_attribute == null ? [] : [each.value.ttl_attribute]

    content {
      attribute_name = ttl.value
      enabled        = true
    }
  }

  # Rendered for every table with an explicit boolean, including false:
  # omitting the block would leave PITR unmanaged and able to drift, so a table
  # removed from the D5 set is actively turned off instead.
  point_in_time_recovery {
    enabled = contains(var.point_in_time_recovery_tables, each.key)
  }

  # Off in dev because scripts/cleanup/cleanup.sh must be able to destroy the
  # course environment; on everywhere else so `terraform destroy` cannot remove
  # a staging or prod table by accident.
  deletion_protection_enabled = var.deletion_protection_enabled

  tags = {
    Name  = each.key
    Table = each.key
  }
}
