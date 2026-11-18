#!/usr/bin/env bash
#
# scripts/deploy/plan.sh - Phase 12 Terraform plan generator.
#
# HUMAN GATE: governed by Phase 12 condition C5 (2026-11-17 ratification) and
# by CLAUDE.md, which denies `terraform apply` and `terraform destroy` to every
# agent. This script runs `terraform plan`, which READS real AWS state under the
# operator's identity. NO AGENT MAY EXECUTE IT. It never applies: there is no
# `terraform apply` in this file and none may be added.
#
# It prints the plan UNFILTERED. D3 and C5 depend on a human reading the whole
# thing: cost, stateful replacements, IAM changes, required actions. Nothing
# here greps, truncates, tails or summaries the plan before the human sees it.
#
# Requires: terraform ~> 1.17.2, awscli v2, git
#
# Usage:
#   scripts/deploy/plan.sh [--var-file PATH]... [--allow-local-state]
#
#   --var-file PATH      pass -var-file to plan (repeatable). The repository's
#                        .gitignore ignores *.tfvars, so a var-file is a local,
#                        uncommitted artefact; ratified decisions live as
#                        defaults in infra/terraform/variables.tf.
#   --allow-local-state  permit a plan against local state. Without it the
#                        script refuses when backend.tf has no active S3
#                        backend block, because a local-state plan at this root
#                        would silently diverge from the D2 state of record.
#
# Environment: TF_VAR_owner and TF_VAR_account_id (or a var-file) must supply
# the two un-defaulted inputs; nothing here invents them.

set -euo pipefail

readonly MARKER_START="PHASE12_PLAN_START"
readonly MARKER_EXIT="PHASE12_PLAN_EXIT"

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

ALLOW_LOCAL_STATE=0
PLAN_ARGS=()

while [ "$#" -gt 0 ]; do
  case "$1" in
    --var-file)
      [ "$#" -ge 2 ] || { echo "ERROR: --var-file needs a path" >&2; exit 2; }
      PLAN_ARGS+=("-var-file=$2")
      shift 2
      ;;
    --allow-local-state)
      ALLOW_LOCAL_STATE=1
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

command -v terraform >/dev/null 2>&1 || { echo "ERROR: terraform not found on PATH" >&2; exit 2; }
command -v git >/dev/null 2>&1 || { echo "ERROR: git not found on PATH" >&2; exit 2; }

[ -d "${TF_DIR}" ] || { echo "ERROR: ${TF_DIR} does not exist" >&2; exit 2; }

echo "${MARKER_START}"
echo "PLAN_TIMESTAMP_UTC=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "PLAN_GIT_HEAD=$(git -C "${REPO_ROOT}" rev-parse HEAD)"
echo "PLAN_GIT_BRANCH=$(git -C "${REPO_ROOT}" rev-parse --abbrev-ref HEAD)"

# A plan does not mutate anything, so a dirty tree is reported rather than
# refused. The operator still sees exactly which uncommitted files the plan
# reflects, which matters because a plan of uncommitted code is not reproducible
# from the commit.
echo "--- GIT STATUS AT PLAN TIME ---"
git -C "${REPO_ROOT}" status --porcelain

# D2 backend guard: the backend block stays commented until the human applies
# bootstrap/. A plan taken against local state at this root would not describe
# the state of record, so refuse unless explicitly overridden.
if ! grep -Eq '^[[:space:]]*backend[[:space:]]+"s3"' "${TF_DIR}/backend.tf"; then
  if [ "${ALLOW_LOCAL_STATE}" -ne 1 ]; then
    echo "ERROR: infra/terraform/backend.tf has no active 'backend \"s3\"' block." >&2
    echo "       D2 requires the remote S3 backend. Apply infra/terraform/bootstrap/" >&2
    echo "       and activate the backend under the C5 human gate first, or pass" >&2
    echo "       --allow-local-state to take an explicitly non-authoritative plan." >&2
    exit 3
  fi
  echo "WARNING: planning against LOCAL state under --allow-local-state. This plan is not the state of record."
fi

if [ -z "${TF_VAR_owner:-}" ] || [ -z "${TF_VAR_account_id:-}" ]; then
  echo "NOTE: TF_VAR_owner and/or TF_VAR_account_id are unset; supply them or a --var-file." >&2
  echo "      plan runs with -input=false, so a missing required input fails instead of prompting." >&2
fi

# 1. Formatting. -recursive is mandatory: without it modules/ and bootstrap/ are
#    silently skipped.
terraform -chdir="${TF_DIR}" fmt -check -recursive
echo "PLAN_FMT_CHECK=0"

# 2. Init and validate. Init is not a mutation of any cloud resource.
terraform -chdir="${TF_DIR}" init -input=false -no-color
terraform -chdir="${TF_DIR}" validate -no-color
echo "PLAN_VALIDATE=0"

# 3. Plan to a timestamped file under a gitignored path. `*.tfplan` is ignored
#    at every depth by infra/terraform/.gitignore.
PLANS_DIR="${TF_DIR}/plans"
mkdir -p "${PLANS_DIR}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
PLAN_RELPATH="plans/phase12-${STAMP}.tfplan"
PLAN_FILE="${TF_DIR}/${PLAN_RELPATH}"

# shellcheck disable=SC2054 # PLAN_ARGS is expanded as an array below; the
# array form is what keeps a var-file path with spaces intact.
terraform -chdir="${TF_DIR}" plan -input=false -no-color -lock-timeout=60s \
  "${PLAN_ARGS[@]}" -out="${PLAN_RELPATH}"

# 4. The saved plan, rendered in full and unfiltered, so the human reviews the
#    same object deploy.sh would apply.
echo "--- FULL PLAN (unfiltered; not summarized) ---"
terraform -chdir="${TF_DIR}" show -no-color "${PLAN_RELPATH}"

echo "--- PLAN ARTEFACT ---"
echo "PLAN_FILE=${PLAN_FILE}"
if command -v sha256sum >/dev/null 2>&1; then
  echo "PLAN_SHA256=$(sha256sum "${PLAN_FILE}" | cut -d' ' -f1)"
  echo "PLAN_SHA256_METHOD=sha256 of the saved plan file ($(basename "${PLAN_FILE}"))"
  echo "NOTE: Terraform records its own plan hash in the file; both are recorded so a"
  echo "      mismatch between the reviewed file and the applied file is detectable."
fi
echo "NEXT_STEP=human review of the plan above, then scripts/deploy/deploy.sh --plan ${PLAN_FILE} --approve --evidence <path>"
