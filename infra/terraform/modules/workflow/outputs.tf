output "queue_name" {
  description = "Main work-queue name. Terraform-owned, not yet an application contract; see main.tf."
  value       = aws_sqs_queue.main.name
}

output "queue_arn" {
  description = "Main work-queue ARN."
  value       = aws_sqs_queue.main.arn
}

output "queue_url" {
  description = "Main work-queue URL."
  value       = aws_sqs_queue.main.url
}

output "dead_letter_queue_name" {
  description = "Dead-letter queue name, consumed by the observability DLQ-depth alarm."
  value       = aws_sqs_queue.dead_letter.name
}

output "dead_letter_queue_arn" {
  description = "Dead-letter queue ARN."
  value       = aws_sqs_queue.dead_letter.arn
}

output "dead_letter_queue_url" {
  description = "Dead-letter queue URL."
  value       = aws_sqs_queue.dead_letter.url
}

output "visibility_timeout_seconds" {
  description = "Visibility timeout applied, echoed for the observability alarm threshold."
  value       = aws_sqs_queue.main.visibility_timeout_seconds
}
