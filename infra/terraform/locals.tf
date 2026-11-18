# Shared locals. This file is the SINGLE source of truth for names, the
# four-bucket/six-prefix mapping, the five vector indexes, the six required
# DynamoDB table names, and the D6 encryption wiring.

locals {
  # Lower-case name stem used for every resource name. Tag values stay
  # `ScholarChain` in providers.tf; names use the lower-case form.
  name_prefix = "scholarchain-${var.environment}"

  # Ratified D2 backend identifiers (DECIDED 2026-11-17, MN). This local is the
  # documented single source of truth. The `backend "s3"` block in backend.tf
  # CANNOT reference it - backend configuration cannot interpolate values - so
  # the same literals appear there. The check block in main.tf fails the plan
  # if var.state_bucket diverges from this local.
  state_backend = {
    bucket     = "scholarchain-tfstate-183691668206"
    key        = "scholarchain/terraform.tfstate"
    region     = "us-east-2"
    lock_table = "scholarchain-tfstate-lock"
  }

  # -------------------------------------------------------------------------
  # Four standard S3 buckets.
  #
  # DECIDED 2026-11-12 (docs/agent-runs/phase-11/s3-bucket-decision.md,
  # Dependency E): four buckets — raw, curated, graph, rag — with the S3
  # Vectors vector bucket kept SEPARATE. The account id suffix makes the
  # globally unique bucket names deterministic without a literal account id.
  # -------------------------------------------------------------------------
  bucket_names = {
    raw     = "${local.name_prefix}-raw-${var.account_id}"
    curated = "${local.name_prefix}-curated-${var.account_id}"
    graph   = "${local.name_prefix}-graph-${var.account_id}"
    rag     = "${local.name_prefix}-rag-${var.account_id}"
  }

  # -------------------------------------------------------------------------
  # The six assignment prefixes and the bucket that hosts each one.
  #
  # This is the ONLY place the mapping is encoded. It is load-bearing: the IAM
  # module renders S3 object ARNs through it (`prefix_bucket` is passed to the
  # module), so a change here changes both layout and least-privilege scope.
  #
  #   prefix              bucket
  #   raw                 raw
  #   curated             curated
  #   graph               graph
  #   semantic-context    rag
  #   reports             rag
  #   logs                rag
  #
  # Prefix root names are fixed by modules/storage/.../StorageNames.scala; the
  # object key scheme is `<prefix>/<dataset>/run=<runId>/v=<version>/<file>`
  # (phase-11/phase-12-handoff.md §3).
  # -------------------------------------------------------------------------
  prefix_bucket = {
    "raw"              = "raw"
    "curated"          = "curated"
    "graph"            = "graph"
    "semantic-context" = "rag"
    "reports"          = "rag"
    "logs"             = "rag"
  }

  # Derived, human-readable prefix -> concrete bucket name map. Exported so the
  # mapping is reviewable in `terraform output` without reading this file.
  prefix_bucket_name = {
    for prefix, bucket_key in local.prefix_bucket : prefix => local.bucket_names[bucket_key]
  }

  # -------------------------------------------------------------------------
  # S3 Vectors.
  #
  # The five index names are a contract from
  # modules/core/src/main/resources/scholarchain-config.conf (s3Vectors.indexes)
  # and StorageNames.RequiredVectorIndexes. The dimension 1024 is DECIDED
  # (2026-11-12: voyage-4-lite output_dimension default and the existing
  # five-index schema). Metric cosine is DECIDED. Neither is a variable: a
  # per-environment drift here would silently break retrieval.
  # -------------------------------------------------------------------------
  vector_index_names = toset([
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1",
  ])
  vector_dimension       = 1024
  vector_distance_metric = "cosine"
  vector_bucket_name     = "${local.name_prefix}-vectors-${var.account_id}"

  # -------------------------------------------------------------------------
  # The DynamoDB catalogue — the ONLY place the tables are listed.
  #
  # Map keys are the EXACT table names from
  # modules/storage/src/main/scala/dev/scholarchain/storage/dynamodb/
  # DynamoTables.scala (and StorageNames.RequiredDynamoTables). They carry NO
  # project or environment prefix: the application resolves these names itself,
  # so a prefixed table would silently become a second, empty table while the
  # application kept reading and writing the unprefixed one.
  #
  # Every table has a String partition key `pk` and a String sort key `sk`.
  # No GSI is declared in code and none may be added: an index is an
  # application access-pattern decision, not an infrastructure default.
  #
  # `ttl_attribute` mirrors TableDefinition.ttlAttribute: null for the durable
  # tables, the epoch-seconds attribute for disposable caches, sessions and
  # evidence bundles.
  #
  # `ResearcherMetricCache` is OPTIONAL (`required = false`). DynamoTables.scala
  # records it as "Justified only if a measured hot read pattern for researcher
  # metrics exists"; no such measurement exists, so the module creates it only
  # when dynamodb_create_optional_researcher_metric_cache is true (default
  # false). The assignment mentioning six tables is not a justification.
  #
  # `AuditRecord` is REQUIRED (`required = true`) even though it is not one of
  # the assignment's five, because the aws runtime refuses to start without a
  # production audit sink: DynamoTables.scala records it as a startup
  # precondition, not an optimisation. `ttl_attribute` is null on purpose, since
  # an audit record is provenance and expiring it would destroy the ability to
  # reproduce an answer. The required catalogue therefore holds six tables, and
  # the whole catalogue seven once the optional cache is counted.
  # -------------------------------------------------------------------------
  dynamodb_tables = {
    RunLedger = {
      ttl_attribute = null
      required      = true
    }
    EntityLinkCache = {
      ttl_attribute = "expiresAtEpochSeconds"
      required      = true
    }
    QuerySession = {
      ttl_attribute = "expiresAtEpochSeconds"
      required      = true
    }
    EvidenceBundle = {
      ttl_attribute = "expiresAtEpochSeconds"
      required      = true
    }
    ArtifactRegistry = {
      ttl_attribute = null
      required      = true
    }
    ResearcherMetricCache = {
      ttl_attribute = "expiresAtEpochSeconds"
      required      = false
    }
    AuditRecord = {
      ttl_attribute = null
      required      = true
    }
  }

  # The optional fixed-throughput pair flattened for the module. null when
  # dynamodb_provisioned_capacity is unset, which is the PAY_PER_REQUEST shape;
  # the module validation rejects PROVISIONED with null units.
  dynamodb_provisioned_capacity = {
    read_capacity_units  = var.dynamodb_provisioned_capacity == null ? null : var.dynamodb_provisioned_capacity.read_capacity_units
    write_capacity_units = var.dynamodb_provisioned_capacity == null ? null : var.dynamodb_provisioned_capacity.write_capacity_units
  }

  # Deletion protection is ON outside dev and OFF in dev. scripts/cleanup/
  # cleanup.sh must be able to destroy the course environment, and DynamoDB
  # refuses to delete a table with deletion protection enabled; a staging or
  # prod table must not disappear because `terraform destroy` hit the wrong
  # workspace.
  dynamodb_deletion_protection_enabled = var.environment != "dev"

  # The same rule for the other stateful resources (Neptune). Named once so a
  # future resource does not re-derive it with a different expression.
  deletion_protection_enabled = var.environment != "dev"

  # -------------------------------------------------------------------------
  # CloudWatch log groups.
  #
  # Key is the short name (the group is `<name_prefix>-<key>`); value is the
  # retention in days. Retention is REQUIRED per group: CloudWatch Logs keeps
  # data forever when it is omitted, which is an unbounded charge against the
  # $25 ceiling. Both values are short because the application logs request
  # metadata, not evidence, and evidence lives in S3 where D6 preserves it.
  # -------------------------------------------------------------------------
  log_groups = {
    ecs_runner = 14
    service    = 30
  }

  # -------------------------------------------------------------------------
  # D6 wiring.
  #
  # s3_encryption_mode selects one of three documented outcomes:
  #   SSE-KMS-CMK          -> the kms module's customer-managed key
  #   SSE-KMS-AWS-MANAGED  -> the AWS-managed `alias/aws/s3` key
  #   SSE-S3               -> AES256, no KMS key
  #
  # The AWS-managed choice is rendered as a full alias ARN built from
  # variables (not the bare string `alias/aws/s3`), because S3 accepts a KMS
  # alias ARN unambiguously across API and CLI paths.
  #
  # `s3_kms_master_key_id` is what the storage module passes to
  # `kms_master_key_id`. `iam_kms_key_arn` is non-null ONLY for the CMK mode:
  # the AWS-managed key needs no IAM grant, and SSE-S3 needs no key at all.
  # -------------------------------------------------------------------------
  s3_sse_algorithm = var.s3_encryption_mode == "SSE-S3" ? "AES256" : "aws:kms"

  s3_kms_master_key_id = (
    var.s3_encryption_mode == "SSE-KMS-CMK" ? module.kms.data_lake_key_arn :
    var.s3_encryption_mode == "SSE-KMS-AWS-MANAGED" ? "arn:aws:kms:${var.region}:${var.account_id}:alias/aws/s3" :
    null
  )

  iam_kms_key_arn = (
    var.s3_encryption_mode == "SSE-KMS-CMK" ? module.kms.data_lake_key_arn : null
  )
}
