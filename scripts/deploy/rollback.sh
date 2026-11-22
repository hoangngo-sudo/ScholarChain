#!/usr/bin/env bash
#
# scripts/deploy/rollback.sh - revert to a NAMED previous plan.
#
# HUMAN GATE: governed by Phase 12 condition C5 (2026-11-17 ratification).
# A rollback applies a previously saved plan and is therefore a mutating
# operation. `terraform apply` is denied to every agent. NO AGENT MAY EXECUTE
# THIS SCRIPT.
#
# WHAT IT CANNOT DO: it CANNOT restore destroyed data. If the failed plan
# destroyed a DynamoDB table, an S3 object, a Neptune cluster snapshot or an ECR
# image, applying the previous plan recreates an EMPTY resource of the same
# shape. Data recovery is a separate exercise (DynamoDB PITR on RunLedger and
# ArtifactRegistry only, S3 versioning, and whatever was captured as evidence).
# The script states this before it runs and refuses to proceed silently.
#
# It takes a PLAN FILE, not a state reference. Rolling back by moving a state
# pointer (terraform state push) can silently desynchronise Terraform from
# reality; applying a reviewed plan is the only reversal this script performs.
#
# Requires: terraform ~> 1.17.2, awscli v2, git, sha256sum
#
# Usage:
#   scripts/deploy/rollback.sh --plan PATH --reason TEXT --confirm [--evidence PATH]
#
#   --plan PATH     a previously saved plan file to re-apply
#   --reason TEXT   why the rollback is happening (recorded verbatim)
#   --confirm       explicit confirmation; without it the script refuses
#   --evidence PATH optional file to append the evidence block to

set -euo pipefail

readonly MARKER_START="PHASE12_ROLLBACK_START"
readonly MARKER_EXIT="PHASE12_ROLLBACK_EXIT"

usage() {
  sed -n '2,30p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

finish() {
  local rc=$?
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap finish EXIT

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
TF_DIR="${REPO_ROOT}/infra/terraform"

PLAN_FILE=""
REASON=""
EVIDENCE_FILE=""
CONFIRMED=0

while [ "$#" -gt 0 ]; do
  case "$1" in
    --plan)
      [ "$#" -ge 2 ] || { echo "ERROR: --plan needs a path" >&2; exit 2; }
      PLAN_FILE="$2"
      shift 2
      ;;
    --reason)
      [ "$#" -ge 2 ] || { echo "ERROR: --reason needs text" >&2; exit 2; }
      REASON="$2"
      shift 2
      ;;
    --evidence)
      [ "$#" -ge 2 ] || { echo "ERROR: --evidence needs a path" >&2; exit 2; }
      EVIDENCE_FILE="$2"
      shift 2
      ;;
    --confirm)
      CONFIRMED=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "ERROR: unknown argument: $1" >&2
      exit 2
      ;;
  esac
done

echo "${MARKER_START}"

[ -n "${PLAN_FILE}" ] || { echo "ERROR: --plan is required" >&2; exit 2; }
[ -n "${REASON}" ] || { echo "ERROR: --reason is required and is recorded verbatim" >&2; exit 2; }
[ "${CONFIRMED}" -eq 1 ] || { echo "ERROR: --confirm is required; refusing to roll back without explicit confirmation" >&2; exit 2; }

command -v terraform >/dev/null 2>&1 || { echo "ERROR: terraform not found on PATH" >&2; exit 2; }
[ -f "${PLAN_FILE}" ] || { echo "ERROR: plan file not found: ${PLAN_FILE}" >&2; exit 2; }
[ -d "${TF_DIR}" ] || { echo "ERROR: ${TF_DIR} does not exist" >&2; exit 2; }

if [ -n "$(git -C "${REPO_ROOT}" status --porcelain)" ]; then
  echo "ERROR: refusing to roll back from a dirty git tree." >&2
  git -C "${REPO_ROOT}" status --short >&2
  exit 4
fi

echo "WARNING: a rollback cannot restore destroyed data."
echo "WARNING: applying a previous plan recreates deleted resources EMPTY. Recover data separately: DynamoDB PITR applies only to RunLedger and ArtifactRegistry (D5); S3 objects rely on versioning within the lifecycle window (D6)."

terraform -chdir="${TF_DIR}" show -json "${PLAN_FILE}" >/dev/null

PLAN_SHA256=""
if command -v sha256sum >/dev/null 2>&1; then
  PLAN_SHA256="$(sha256sum "${PLAN_FILE}" | cut -d' ' -f1)"
fi

ROLLBACK_EXIT=0
terraform -chdir="${TF_DIR}" apply -input=false -no-color "${PLAN_FILE}" || ROLLBACK_EXIT=$?

EVIDENCE_BLOCK="$(cat <<EOF
--- PHASE12 ROLLBACK EVIDENCE ---
plan_file: ${PLAN_FILE}
plan_sha256: ${PLAN_SHA256:-unavailable}
git_head: $(git -C "${REPO_ROOT}" rev-parse HEAD)
reason: ${REASON}
finished_utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)
rollback_exit: ${ROLLBACK_EXIT}
data_recovery: not performed by this script; destroyed data is not restorable here.
--- END PHASE12 ROLLBACK EVIDENCE ---
EOF
)"

echo "${EVIDENCE_BLOCK}"
if [ -n "${EVIDENCE_FILE}" ]; then
  printf '%s\n' "${EVIDENCE_BLOCK}" >>"${EVIDENCE_FILE}"
fi

if [ "${ROLLBACK_EXIT}" -ne 0 ]; then
  echo "ERROR: rollback apply exited ${ROLLBACK_EXIT}" >&2
  exit "${ROLLBACK_EXIT}"
fi

echo "ROLLBACK_STATUS=APPLIED"
