# ECR (README Phase 12 item 10, container registry).
#
# The security invariant is IMMUTABLE Git-SHA image tags (CLAUDE.md: "Images
# use immutable Git SHA tags. No mutable `latest` deployment tag"). Two
# consequences are encoded here rather than documented elsewhere:
#
#   1. `image_tag_mutability = "IMMUTABLE"` is a LITERAL, not a variable. A
#      variable would let a caller restore mutability and then re-push a tag,
#      which is exactly the failure the invariant exists to prevent. A pushed
#      tag can never be overwritten; a rebuild must use a new tag.
#   2. `force_delete = false` so a repository holding images cannot be removed
#      by Terraform. Destroying the registry is a human-gated destructive act,
#      and the images are build provenance.
#
# Scan on push is enabled so every immutable tag carries a recorded scan
# result. It is not a gate: nothing here blocks a push on findings.
#
# Encryption: the provider default (AES256, registry-managed) is left in place.
# SSE-KMS with the data-lake CMK would need a key-policy statement for the ECR
# service that modules/kms does not author; selecting it silently would produce
# a repository that fails on first push.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_ecr_repository: name (required), image_tag_mutability, force_delete,
#   image_scanning_configuration { scan_on_push (required) }, tags.

resource "aws_ecr_repository" "this" {
  name = var.repository_name

  # Immutable by security invariant. See the header; this is not a knob.
  image_tag_mutability = "IMMUTABLE"

  # The registry holds build provenance. Terraform must not delete it.
  force_delete = false

  image_scanning_configuration {
    scan_on_push = true
  }

  tags = {
    Name     = var.repository_name
    Function = "container-registry"
  }
}
