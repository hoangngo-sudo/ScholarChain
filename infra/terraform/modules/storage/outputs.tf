output "bucket_names" {
  description = "Concrete bucket names keyed raw/curated/graph/rag."
  value       = { for key, bucket in aws_s3_bucket.this : key => bucket.bucket }
}

output "bucket_ids" {
  description = "Bucket ids keyed raw/curated/graph/rag."
  value       = { for key, bucket in aws_s3_bucket.this : key => bucket.id }
}

output "bucket_arns" {
  description = "Bucket ARNs keyed raw/curated/graph/rag."
  value       = { for key, bucket in aws_s3_bucket.this : key => bucket.arn }
}
