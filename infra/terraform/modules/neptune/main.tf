# Neptune (README Phase 12 item 7; decision D4).
#
# One Neptune cluster plus one instance, in the private subnets only. There is
# no public endpoint and no path to one: the instance is not publicly
# accessible, the subnet group contains only private subnets from
# modules/network, and the module creates no internet gateway or NAT.
#
# D4 DECIDED 2026-11-17 (MN): `db.t4g.medium`, per-test-window use only, never
# always-on. Any larger instance class requires separate approval (condition
# C4). The per-window lifetime is OPERATIONAL DISCIPLINE, NOT A VARIABLE:
# there is deliberately no `lifetime`, `ttl` or `schedule` input here, because a
# variable would let a caller express an always-on cluster while still claiming
# to have honoured D4. Teardown is scripts/cleanup/cleanup.sh under the human
# gate, and it must run in the same session as creation.
#
# Whether db.t4g.medium sustains the bounded loader and graph queries at the
# planned size is UNPROVEN. That is a Phase 14 measurement, not a claim of this
# module and not something a Terraform validation can establish.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_neptune_cluster:        cluster_identifier, engine, iam_database_
#                               authentication_enabled, neptune_subnet_group_name,
#                               vpc_security_group_ids, storage_encrypted,
#                               backup_retention_period, skip_final_snapshot,
#                               deletion_protection, apply_immediately, tags.
#   aws_neptune_cluster_instance: cluster_identifier (required), instance_class
#                               (required), publicly_accessible, apply_immediately,
#                               promotion_tier, tags.
#   aws_neptune_subnet_group:   name, subnet_ids (required), description, tags.
# No argument is guessed.

resource "aws_neptune_subnet_group" "this" {
  name        = "${var.name_prefix}-neptune"
  description = "Private subnets for the ScholarChain Neptune cluster. No public subnet is a member."
  subnet_ids  = var.subnet_ids

  tags = {
    Name = "${var.name_prefix}-neptune"
  }
}

resource "aws_neptune_cluster" "this" {
  cluster_identifier = "${var.name_prefix}-neptune"

  engine = "neptune"

  # IAM database authentication: the caller is an IAM principal, so no database
  # password exists to store, rotate or leak. Enabling it does not grant access
  # by itself; the neptune-db IAM actions are scoped in modules/iam.
  iam_database_authentication_enabled = true

  neptune_subnet_group_name = aws_neptune_subnet_group.this.name
  vpc_security_group_ids    = var.security_group_ids

  # Encryption at rest is mandatory. The key is deliberately NOT the data-lake
  # CMK: that key's policy (modules/kms) delegates only to the account root, so
  # the Neptune service principal could not use it without a key-policy
  # statement this slice does not author. Omitting kms_key_arn lets Neptune
  # use the AWS-managed `aws/neptune` key, which needs no grant and costs
  # nothing.
  storage_encrypted = true

  # Ephemeral by decision (D4). The shortest supported backup retention keeps
  # the cluster reconstructible from a bad load within the test window without
  # paying for retained backups after teardown.
  backup_retention_period = 1

  # No final snapshot: the cluster exists for one test window and its contents
  # are rebuilt from the data lake. `skip_final_snapshot` is a literal, not a
  # variable, so no caller can quietly leave a retained snapshot billing after
  # teardown.
  skip_final_snapshot = true

  # Deletion protection mirrors modules/dynamodb: OFF in dev so
  # scripts/cleanup/cleanup.sh can destroy the course environment, ON for
  # staging and prod so `terraform destroy` cannot remove a cluster by
  # accident. It does not replace the human gate.
  deletion_protection = var.deletion_protection

  # The cluster is created and destroyed within a session; waiting for the next
  # maintenance window would outlive it.
  apply_immediately = true

  tags = {
    Name    = "${var.name_prefix}-neptune"
    Purpose = "per-test-window"
  }
}

resource "aws_neptune_cluster_instance" "this" {
  identifier         = "${var.name_prefix}-neptune-1"
  cluster_identifier = aws_neptune_cluster.this.id
  instance_class     = var.instance_class
  engine             = "neptune"

  # No public endpoint, by construction. A publicly accessible instance in a
  # private subnet would still be unreachable, but it would also be a standing
  # invitation to attach an internet gateway later. Keep it false.
  publicly_accessible = false

  apply_immediately = true
  promotion_tier    = 1

  tags = {
    Name    = "${var.name_prefix}-neptune-1"
    Purpose = "per-test-window"
  }
}
