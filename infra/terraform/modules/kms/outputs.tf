output "data_lake_key_arn" {
  description = "ARN of the data-lake customer-managed KMS key."
  value       = aws_kms_key.data_lake.arn
}

output "data_lake_key_id" {
  description = "Key id of the data-lake customer-managed KMS key."
  value       = aws_kms_key.data_lake.key_id
}

output "data_lake_alias_name" {
  description = "Alias name of the data-lake key."
  value       = aws_kms_alias.data_lake.name
}
