output "role_arns" {
  description = "Least-privilege role ARNs keyed by function."
  value = {
    s3_loader        = aws_iam_role.s3_loader.arn
    dynamo_writer    = aws_iam_role.dynamo_writer.arn
    neptune_loader   = aws_iam_role.neptune_loader.arn
    s3vectors_writer = aws_iam_role.s3vectors_writer.arn
  }
}

output "role_names" {
  description = "Least-privilege role names keyed by function."
  value = {
    s3_loader        = aws_iam_role.s3_loader.name
    dynamo_writer    = aws_iam_role.dynamo_writer.name
    neptune_loader   = aws_iam_role.neptune_loader.name
    s3vectors_writer = aws_iam_role.s3vectors_writer.name
  }
}
