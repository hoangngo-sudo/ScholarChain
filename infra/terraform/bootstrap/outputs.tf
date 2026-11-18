# Bootstrap root outputs. None of these is a secret: a bucket name, a table name
# and configuration text are all public facts about this account's layout.

output "state_bucket" {
  description = "The created (or to-be-created) state bucket name. It must equal var.state_bucket in ../variables.tf."
  value       = aws_s3_bucket.state.id
}

output "state_lock_table" {
  description = "The created (or to-be-created) DynamoDB lock table name."
  value       = aws_dynamodb_table.state_lock.name
}

# Paste-ready text for the human's manual step. This root cannot write
# ../backend.tf: uncommenting that block is a human edit after this root is
# applied, because a remote backend cannot be initialized before its bucket
# exists.
output "backend_block_paste_ready" {
  description = "The exact backend \"s3\" block text to paste into ../backend.tf after this root is applied. Values are interpolated from the ratified inputs; the block is NOT activated automatically."
  value       = <<-EOF
    terraform {
      backend "s3" {
        bucket         = "${var.state_bucket}"
        key            = "scholarchain/terraform.tfstate"
        region         = "${var.region}"
        encrypt        = true
        dynamodb_table = "${var.state_lock_table}"
      }
    }
  EOF
}

output "human_gate_notice" {
  description = "Restates that this root's apply is human-gated and that no agent may run it."
  value       = "APPLYING THIS ROOT IS A HUMAN-GATED ACTION. It creates the S3 state bucket and the DynamoDB lock table that every other root depends on. No agent may run terraform apply or terraform destroy (CLAUDE.md; condition C5 of the 2026-11-17 ratification record). After a successful apply, archive the local bootstrap state as an encrypted backup OUTSIDE Git (see README.md), then paste backend_block_paste_ready into ../backend.tf and run 'terraform init -migrate-state' in ../ as a further human-gated step."
}
