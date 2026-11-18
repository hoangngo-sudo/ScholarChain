output "cluster_id" {
  description = "Neptune cluster identifier. Used by scripts/cleanup/cleanup.sh when it reports what it will destroy."
  value       = aws_neptune_cluster.this.id
}

output "cluster_arn" {
  description = "Neptune cluster ARN."
  value       = aws_neptune_cluster.this.arn
}

output "cluster_endpoint" {
  description = "Writer endpoint. Private DNS resolution only: the cluster is not publicly accessible."
  value       = aws_neptune_cluster.this.endpoint
}

output "reader_endpoint" {
  description = "Reader endpoint."
  value       = aws_neptune_cluster.this.reader_endpoint
}

output "port" {
  description = "Port the cluster listens on (8182 unless overridden)."
  value       = aws_neptune_cluster.this.port
}

output "instance_id" {
  description = "Instance identifier of the single instance."
  value       = aws_neptune_cluster_instance.this.id
}

output "iam_database_authentication_enabled" {
  description = "Echoes the IAM database authentication setting so a reviewer sees it in the plan output without reading main.tf."
  value       = aws_neptune_cluster.this.iam_database_authentication_enabled
}
