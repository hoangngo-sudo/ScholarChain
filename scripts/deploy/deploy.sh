#!/usr/bin/env bash
#
# scripts/deploy/deploy.sh - apply a PREVIOUSLY SAVED and human-reviewed plan.
#
# HUMAN GATE: governed by Phase 12 condition C5 (2026-11-17 ratification).
# `terraform apply` is denied to every agent; deploy-engineer runs this only
# under the explicit human approval recorded for the plan file it applies.
# NO AGENT MAY EXECUTE IT.
#
# It applies ONLY a plan file. It cannot create a plan, and it refuses to apply
# a plan older than the newest Terraform source change: a stale plan describes
# configuration that no longer exists, and applying it would deploy something
# nobody reviewed.
#
# Requires: terraform ~> 1.17.2, awscli v2, git, sha256sum
#
# Usage:
#   scripts/deploy/deploy.sh --plan PATH --evidence PATH [--approval REF]
#
#   --plan PATH       a plan file produced by scripts/deploy/plan.sh
#   --evidence PATH   file to append the evidence block to (see EVIDENCE below)
#   --approval REF    free-text reference to the recorded human approval
#                     (gate id, date, initials). Required by policy; the script
#                     records it verbatim and cannot verify it.
#
# EVIDENCE: the block is printed to stdout AND appended to --evidence. Choose a
# path that is gitignored. Note that infra/terraform/.gitignore ignores
# `*.tfstate`, `*.tfplan` and `*.tfvars`, but it does NOT ignore arbitrary log
# paths: if you write evidence inside the repository, confirm with
# `git check-ignore -v <path>` that it is ignored before committing anything
# else. Nothing here commits or stages anything.

set -euo pipefail

readonly MARKER_START="PHASE12_DEPLOY_START"
readonly MARKER_EXIT="PHASE12_DEPLOY_EXIT"

usage() {
  sed -n '2,32p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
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
EVIDENCE_FILE=""
APPROVAL_REF=""
APPROVED=0

while [ "$#" -gt 0 ]; do
  case "$1" in
    --plan)
      [ "$#" -ge 2 ] || { echo "ERROR: --plan needs a path" >&2; exit 2; }
      PLAN_FILE="$2"
      shift 2
      ;;
    --evidence)
      [ "$#" -ge 2 ] || { echo "ERROR: --evidence needs a path" >&2; exit 2; }
      EVIDENCE_FILE="$2"
      shift 2
      ;;
    --approval)
      [ "$#" -ge 2 ] || { echo "ERROR: --approval needs a reference" >&2; exit 2; }
      APPROVAL_REF="$2"
      shift 2
      ;;
    --approve)
      # Explicit confirmation flag. Both the flag and the reviewer's reference
      # are required: a flag alone records no approval, and an approval alone
      # cannot prove the operator meant to run it.
      APPROVED=1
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

[ -n "${PLAN_FILE}" ] || { echo "ERROR: --plan is required; deploy applies a saved plan only" >&2; exit 2; }
[ -n "${EVIDENCE_FILE}" ] || { echo "ERROR: --evidence is required" >&2; exit 2; }
[ "${APPROVED}" -eq 1 ] || { echo "ERROR: --approve is required; refusing to apply without explicit confirmation" >&2; exit 2; }
[ -n "${APPROVAL_REF}" ] || { echo "ERROR: --approval is required; record the human approval reference" >&2; exit 2; }

command -v terraform >/dev/null 2>&1 || { echo "ERROR: terraform not found on PATH" >&2; exit 2; }
command -v git >/dev/null 2>&1 || { echo "ERROR: git not found on PATH" >&2; exit 2; }

[ -f "${PLAN_FILE}" ] || { echo "ERROR: plan file not found: ${PLAN_FILE}" >&2; exit 2; }
[ -d "${TF_DIR}" ] || { echo "ERROR: ${TF_DIR} does not exist" >&2; exit 2; }

# A deploy is a mutating operation: refuse a dirty tree so the applied plan
# cannot be attributed to a commit that does not contain its source.
if [ -n "$(git -C "${REPO_ROOT}" status --porcelain)" ]; then
  echo "ERROR: refusing to deploy from a dirty git tree. Commit or stash first:" >&2
  git -C "${REPO_ROOT}" status --short >&2
  exit 4
fi

# Staleness: any .tf file newer than the plan means the plan does not describe
# the current source.
NEWER_TF="$(find "${TF_DIR}" -name '*.tf' -newer "${PLAN_FILE}" -print -quit || true)"
if [ -n "${NEWER_TF}" ]; then
  echo "ERROR: the plan is older than a Terraform source change: ${NEWER_TF}" >&2
  echo "       Re-run scripts/deploy/plan.sh and re-review; refusing to apply a stale plan." >&2
  exit 5
fi

# The file must actually be a Terraform plan, not an arbitrary .tfplan-named
# file.
terraform -chdir="${TF_DIR}" show -json "${PLAN_FILE}" >/dev/null

PLAN_SHA256=""
if command -v sha256sum >/dev/null 2>&1; then
  PLAN_SHA256="$(sha256sum "${PLAN_FILE}" | cut -d' ' -f1)"
fi

GIT_HEAD="$(git -C "${REPO_ROOT}" rev-parse HEAD)"
STARTED_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

echo "DEPLOY_PLAN_FILE=${PLAN_FILE}"
echo "DEPLOY_PLAN_SHA256=${PLAN_SHA256:-unavailable}"
echo "DEPLOY_GIT_HEAD=${GIT_HEAD}"
echo "DEPLOY_APPROVAL_REFERENCE=${APPROVAL_REF}"
echo "DEPLOY_STARTED_UTC=${STARTED_UTC}"

# Apply the saved plan. No `-auto-approve` is needed (a saved plan needs no
# confirmation), and no plan-less path exists in this script.
APPLY_EXIT=0
terraform -chdir="${TF_DIR}" apply -input=false -no-color "${PLAN_FILE}" || APPLY_EXIT=$?

FINISHED_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

EVIDENCE_BLOCK="$(cat <<EOF
--- PHASE12 DEPLOY EVIDENCE ---
plan_file: ${PLAN_FILE}
plan_sha256: ${PLAN_SHA256:-unavailable}
git_head: ${GIT_HEAD}
approval_reference: ${APPROVAL_REF}
started_utc: ${STARTED_UTC}
finished_utc: ${FINISHED_UTC}
apply_exit: ${APPLY_EXIT}
note: evidence recorded by scripts/deploy/deploy.sh; the plan output above is authoritative and unfiltered.
--- END PHASE12 DEPLOY EVIDENCE ---
EOF
)"

echo "${EVIDENCE_BLOCK}"
printf '%s\n' "${EVIDENCE_BLOCK}" >>"${EVIDENCE_FILE}"

if [ "${APPLY_EXIT}" -ne 0 ]; then
  echo "ERROR: terraform apply exited ${APPLY_EXIT}; evidence appended to ${EVIDENCE_FILE}" >&2
  exit "${APPLY_EXIT}"
fi

echo "DEPLOY_STATUS=APPLIED"
echo "NEXT_STEP=run scripts/smoke/smoke-test.sh against the deployed endpoint, then record the D3 shutdown deadline before starting any billable resource"
