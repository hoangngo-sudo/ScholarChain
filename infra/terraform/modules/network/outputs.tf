output "vpc_id" {
  description = "VPC id."
  value       = aws_vpc.this.id
}

output "vpc_cidr" {
  description = "VPC CIDR block."
  value       = aws_vpc.this.cidr_block
}

output "private_subnet_ids" {
  description = "Private subnet ids keyed by Availability Zone."
  value       = { for az, subnet in aws_subnet.private : az => subnet.id }
}

output "private_route_table_ids" {
  description = "Private route table ids keyed by Availability Zone."
  value       = { for az, route_table in aws_route_table.private : az => route_table.id }
}

output "security_group_ids" {
  description = "One security group per function, keyed by function name."
  value = {
    runner           = aws_security_group.runner.id
    s3_loader        = aws_security_group.s3_loader.id
    dynamo_writer    = aws_security_group.dynamo_writer.id
    neptune_loader   = aws_security_group.neptune_loader.id
    s3vectors_writer = aws_security_group.s3vectors_writer.id
    neptune          = aws_security_group.neptune.id
  }
}

output "gateway_endpoint_ids" {
  description = "Gateway endpoint ids for S3 and DynamoDB."
  value = {
    s3       = aws_vpc_endpoint.s3.id
    dynamodb = aws_vpc_endpoint.dynamodb.id
  }
}
