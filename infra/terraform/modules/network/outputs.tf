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

output "egress_proxy_security_group_id" {
  description = "Security group of the D10/E4 proxy (port 3128), or null when the proxy is disabled. Application modules attach their egress rules to this group; a null value means there is no egress path and no external API call can succeed."
  value       = var.egress_proxy_enabled ? aws_security_group.egress_proxy[0].id : null
}

output "egress_proxy_instance_id" {
  description = "Instance id of the egress proxy, or null when disabled. Used by the runtime to configure HTTP(S)_PROXY."
  value       = var.egress_proxy_enabled ? aws_instance.egress_proxy[0].id : null
}

output "egress_proxy_private_ip" {
  description = "Private IP of the egress proxy, or null when disabled. This is the address the application subnets route through (all inside the VPC, so no default route is needed on the private side)."
  value       = var.egress_proxy_enabled ? aws_instance.egress_proxy[0].private_ip : null
}

output "public_subnet_ids" {
  description = "The proxy's public subnet, or [] when the proxy is disabled. Exposed because the ECS task currently runs here (option A): Fargate image pulls cannot traverse the Squid proxy, so the task needs a public subnet with an internet-gateway route."
  value       = var.egress_proxy_enabled ? [aws_subnet.proxy_public[0].id] : []
}
