output "vector_bucket_name" {
  description = "S3 Vectors vector bucket name."
  value       = aws_s3vectors_vector_bucket.this.vector_bucket_name
}

output "vector_bucket_arn" {
  description = "S3 Vectors vector bucket ARN."
  value       = aws_s3vectors_vector_bucket.this.vector_bucket_arn
}

output "index_names" {
  description = "The five index names."
  value       = sort(var.index_names)
}

output "index_arns" {
  description = "Index ARNs keyed by index name."
  value       = { for name, index in aws_s3vectors_index.this : name => index.index_arn }
}
