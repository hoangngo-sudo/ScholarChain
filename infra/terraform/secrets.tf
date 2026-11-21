# ---------------------------------------------------------------------------
# Provider API keys for runtime=aws (Phase 15 step C).
#
# Terraform declares each secret ONLY: no aws_secretsmanager_secret_version and
# no secret_string anywhere, so a key value never appears in source, plan
# output or state (phase-12/work-order.md §4, CLAUDE.md security invariants).
# The human stores each value once with `aws secretsmanager put-secret-value`
# (docs/agent-runs/phase-15/secrets-and-data-permissions-guide.md, Part 3).
#
# The application reads SCHOLARCHAIN_VOYAGE_API_KEY and
# SCHOLARCHAIN_DEEPSEEK_API_KEY through SecretRef.fromEnvironment. The ECS task
# definition will reference these ARNs in a `secrets` block, so ECS injects
# the values at start-up and the task definition holds only the ARN.
#
# Encrypted with the data-lake CMK (D6), so no AWS-managed-key finding is
# introduced. A 7-day recovery window keeps an accidental deletion reversible
# (deletion is denied to agents in any case).
# ---------------------------------------------------------------------------

resource "aws_secretsmanager_secret" "voyage_api_key" {
  name                    = "${local.name_prefix}/voyage-api-key"
  description             = "Voyage AI API key for embeddings (SCHOLARCHAIN_VOYAGE_API_KEY). Value set by the human, never by Terraform."
  kms_key_id              = module.kms.data_lake_key_arn
  recovery_window_in_days = 7

  tags = {
    Name     = "${local.name_prefix}/voyage-api-key"
    Function = "provider-key"
  }
}

resource "aws_secretsmanager_secret" "deepseek_api_key" {
  name                    = "${local.name_prefix}/deepseek-api-key"
  description             = "DeepSeek API key for answer synthesis (SCHOLARCHAIN_DEEPSEEK_API_KEY). Value set by the human, never by Terraform."
  kms_key_id              = module.kms.data_lake_key_arn
  recovery_window_in_days = 7

  tags = {
    Name     = "${local.name_prefix}/deepseek-api-key"
    Function = "provider-key"
  }
}

output "provider_key_secret_arns" {
  description = "ARNs of the provider API key secrets. ARNs only; the values are never in Terraform."
  value = {
    voyage   = aws_secretsmanager_secret.voyage_api_key.arn
    deepseek = aws_secretsmanager_secret.deepseek_api_key.arn
  }
}
