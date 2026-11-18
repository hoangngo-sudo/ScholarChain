output "cluster_id" {
  description = "ECS cluster id."
  value       = aws_ecs_cluster.this.id
}

output "cluster_arn" {
  description = "ECS cluster ARN."
  value       = aws_ecs_cluster.this.arn
}

output "cluster_name" {
  description = "ECS cluster name, used by the observability alarms and by scripts/cleanup/cleanup.sh."
  value       = aws_ecs_cluster.this.name
}

output "service_name" {
  description = "ECS service name. With desired_count = 0 the service exists but runs nothing."
  value       = aws_ecs_service.runner.name
}

output "desired_count" {
  description = "Desired task count actually applied. Zero until Phase 14 raises it under the human gate."
  value       = aws_ecs_service.runner.desired_count
}

output "task_definition_arn" {
  description = "Task definition ARN, including the revision."
  value       = aws_ecs_task_definition.this.arn
}

output "image_reference" {
  description = "The exact immutable image reference the task definition deploys, repository URL plus Git SHA tag."
  value       = "${var.image_repository_url}:${var.image_tag}"
}

output "execution_role_arn" {
  description = "Execution role ARN created by this module."
  value       = aws_iam_role.execution.arn
}
