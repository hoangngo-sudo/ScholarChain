output "repository_name" {
  description = "ECR repository name."
  value       = aws_ecr_repository.this.name
}

output "repository_url" {
  description = "Registry URL of the repository. The ECS task definition consumes this with an immutable image tag appended."
  value       = aws_ecr_repository.this.repository_url
}

output "repository_arn" {
  description = "Repository ARN, consumed by the ECS execution role's pull grant."
  value       = aws_ecr_repository.this.arn
}

output "image_tag_mutability" {
  description = "Echoes the immutability setting so a reviewer sees it in the plan without reading main.tf."
  value       = aws_ecr_repository.this.image_tag_mutability
}
