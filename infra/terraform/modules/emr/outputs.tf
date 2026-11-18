output "cluster_id" {
  description = "EMR cluster id. scripts/reproduce/run-bounded-pipeline.sh records it, and scripts/cleanup/cleanup.sh reports it before destroying anything."
  value       = aws_emr_cluster.this.id
}

output "cluster_arn" {
  description = "EMR cluster ARN."
  value       = aws_emr_cluster.this.arn
}

output "release_label" {
  description = "Release label actually requested. This module makes no claim that the application runs on it; the D9 smoke test is what would establish that."
  value       = aws_emr_cluster.this.release_label
}

output "master_instance_type" {
  description = "Master instance type applied."
  value       = var.master_instance_type
}

output "core_instance_type" {
  description = "Core instance type applied."
  value       = var.core_instance_type
}

output "core_instance_count" {
  description = "Core instance count applied."
  value       = var.core_instance_count
}

output "service_role_arn" {
  description = "EMR service role ARN."
  value       = aws_iam_role.emr_service.arn
}

output "ec2_instance_profile_arn" {
  description = "EC2 instance profile ARN used by the cluster."
  value       = aws_iam_instance_profile.emr_ec2.arn
}

output "security_group_id" {
  description = "Cluster security group. Self-referencing only; no ingress from any CIDR."
  value       = aws_security_group.emr.id
}

output "log_uri" {
  description = "S3 URI where cluster logs are written."
  value       = aws_emr_cluster.this.log_uri
}
