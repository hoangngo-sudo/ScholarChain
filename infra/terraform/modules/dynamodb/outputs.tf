output "table_names" {
  description = "Created table names, keyed by table name. The key equals the name: no project or environment prefix is applied."
  value       = { for name, table in aws_dynamodb_table.this : name => table.name }
}

output "table_arns" {
  description = "Created table ARNs, keyed by table name. This is the map the IAM module's dynamo-writer grant consumes, so the grant cannot name a table that does not exist."
  value       = { for name, table in aws_dynamodb_table.this : name => table.arn }
}

output "point_in_time_recovery_tables" {
  description = "The D5 point-in-time-recovery set this module applied. Every name is a created table; an empty set means PITR is explicitly off everywhere."
  value       = var.point_in_time_recovery_tables
}
