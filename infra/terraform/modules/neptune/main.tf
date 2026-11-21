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

  # Roles Neptune itself assumes, e.g. to read bulk-load CSVs from S3.
  iam_roles = var.iam_role_arns

  neptune_subnet_group_name = aws_neptune_subnet_group.this.name
  vpc_security_group_ids    = var.security_group_ids

  # Encryption at rest is mandatory: `storage_encrypted` is a literal true so no
  # caller can switch it off. The key is the AWS-managed `aws/neptune` key rather
  # than the data-lake CMK (tracked as follow-up X6).
  #
  # Corrected 2026-11-19. An earlier version of this comment claimed Neptune
  # needs a key-policy statement for a Neptune service principal, and that this
  # module therefore could not use the CMK. That is wrong. Per the Neptune user
  # guide ("Key permissions needed when enabling encryption"), Neptune needs no
  # service-principal statement at all. What a CMK requires is that the IAM
  # principal CREATING THE CLUSTER holds kms:Encrypt, kms:Decrypt,
  # kms:GenerateDataKey, kms:GenerateDataKeyWithoutPlaintext, kms:ReEncryptFrom,
  # kms:ReEncryptTo, kms:CreateGrant and kms:DescribeKey.
  #
  # The data-lake key already delegates kms:* to the account root, so passing
  # kms_key_arn would work for any principal whose IAM policy carries those
  # actions. That principal is the human deploy role, which is defined outside
  # this repository; its rights could not be verified when this was written. The
  # cluster is created once per test window, so an apply-time failure costs a
  # whole window. X6 wires the CMK as soon as those permissions are confirmed.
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
