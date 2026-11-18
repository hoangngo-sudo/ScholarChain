#!/usr/bin/env bash
#
# scripts/cleanup/cleanup.sh - destroy TEMPORARY BILLABLE resources, preserving
# state and evidence.
#
# HUMAN GATE: destructive. Phase 12 condition C5 (2026-11-17) forbids
# agent-executed destructive operations, and CLAUDE.md denies `terraform
# destroy` to every agent. NO AGENT MAY EXECUTE THIS SCRIPT.
#
# WHAT IT DESTROYS (and nothing else):
#   - ECS tasks: services under clusters named <prefix>* are scaled to
#     desired_count 0 and their running tasks stopped;
#   - EMR: ACTIVE clusters named <prefix>* are terminated;
#   - Neptune: destroyed through `terraform destroy -target=module.neptune`,
#     using a HARDCODED allow-list of targets. No target path can be supplied
#     from the command line.
#   - egress compute: NONE EXISTS. modules/network provides no egress path
#     (D10/E4 is selected but not approved or built), so there is nothing to
#     destroy. The report states this rather than implying it was cleaned.
#
# WHAT IT NEVER DESTROYS (D3: "Preserve Terraform state and designated
# evidence; do not destroy them as routine teardown"):
#   - infra/terraform/bootstrap/ state, in any form. That root is not touched,
#     and this script refuses to run if pointed at it.
#   - the state bucket and the lock table created by bootstrap/;
#   - S3 evidence: no S3 call is made at all. raw/, curated/, semantic-context/
#     and reports/ are preserved prefixes (D6, no expiry);
#   - CloudWatch log groups and the budget, which cost nothing while idle and
#     are the record of the session.
#
# Requires: terraform ~> 1.17.2, awscli v2, git
#
# Usage:
#   scripts/cleanup/cleanup.sh --confirm [--targets neptune,emr,ecs] \
#     [--prefix scholarchain-dev] [--region us-east-2] [--profile NAME]
#
#   Without --confirm the script prints the inventory it WOULD destroy and
#   exits 2 without changing anything. With --confirm it prints the same
#   inventory, performs the teardown, and prints what it preserved.

set -euo pipefail

readonly MARKER_START="PHASE12_CLEANUP_START"
readonly MARKER_EXIT="PHASE12_CLEANUP_EXIT"

usage() {
  sed -n '2,40p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
TF_DIR="${REPO_ROOT}/infra/terraform"
BOOTSTRAP_DIR="${TF_DIR}/bootstrap"

CONFIRMED=0
TARGETS="neptune,emr,ecs"
PREFIX="scholarchain-dev"
REGION="us-east-2"
PROFILE=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --confirm)  CONFIRMED=1; shift ;;
    --targets)  [ "$#" -ge 2 ] || { echo "ERROR: --targets needs a value" >&2; exit 2; }; TARGETS="$2"; shift 2 ;;
    --prefix)   [ "$#" -ge 2 ] || { echo "ERROR: --prefix needs a value" >&2; exit 2; }; PREFIX="$2"; shift 2 ;;
    --region)   [ "$#" -ge 2 ] || { echo "ERROR: --region needs a value" >&2; exit 2; }; REGION="$2"; shift 2 ;;
    --profile)  [ "$#" -ge 2 ] || { echo "ERROR: --profile needs a value" >&2; exit 2; }; PROFILE="$2"; shift 2 ;;
    -h|--help)  usage; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done

# The teardown trap is not used here: this script must stop at the FIRST
# failure so the operator sees exactly how far it got, rather than continuing
# to destroy more after an error.
finish() {
  local rc=$?
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap finish EXIT

echo "${MARKER_START}"
echo "CLEANUP_TIMESTAMP_UTC=$(date -u +%Y-%m-%dT%H:%M:%SZ)"

command -v terraform >/dev/null 2>&1 || { echo "ERROR: terraform not found on PATH" >&2; exit 2; }
command -v git >/dev/null 2>&1 || { echo "ERROR: git not found on PATH" >&2; exit 2; }
command -v aws >/dev/null 2>&1 || { echo "ERROR: awscli v2 not found on PATH" >&2; exit 2; }

# Hard guard: never operate on the bootstrap root, whose state creates the
# state bucket every other root depends on.
case "${TF_DIR}" in
  *bootstrap*) echo "ERROR: resolved Terraform directory is the bootstrap root; refusing" >&2; exit 2 ;;
esac
[ -d "${TF_DIR}" ] || { echo "ERROR: ${TF_DIR} does not exist" >&2; exit 2; }

if [ -n "$(git -C "${REPO_ROOT}" status --porcelain)" ]; then
  echo "ERROR: refusing to destroy resources from a dirty git tree." >&2
  git -C "${REPO_ROOT}" status --short >&2
  exit 4
fi

AWS=("aws" "--region" "${REGION}")
if [ -n "${PROFILE}" ]; then
  AWS+=("--profile" "${PROFILE}")
fi

has_target() {
  case ",${TARGETS}," in
    *",$1,"*) return 0 ;;
    *) return 1 ;;
  esac
}

# ---------------------------------------------------------------------------
# Inventory. Everything printed here is what the script will act on.
# ---------------------------------------------------------------------------
echo "--- CLEANUP INVENTORY (exactly what would be destroyed) ---"
echo "CLEANUP_PREFIX=${PREFIX}"
echo "CLEANUP_TARGETS=${TARGETS}"

EMR_CLUSTERS=()
if has_target emr; then
  while IFS= read -r line; do
    [ -n "${line}" ] && EMR_CLUSTERS+=("${line}")
  done < <("${AWS[@]}" emr list-clusters --active \
      --query "Clusters[?starts_with(Name, '${PREFIX}')].[Id,Name,Status.State]" \
      --output text 2>/dev/null || true)
  if [ "${#EMR_CLUSTERS[@]}" -eq 0 ]; then
    echo "INVENTORY_EMR=none active"
  else
    printf 'INVENTORY_EMR=%s\n' "${EMR_CLUSTERS[@]}"
  fi
else
  echo "INVENTORY_EMR=skipped (not in --targets)"
fi

ECS_CLUSTERS=()
if has_target ecs; then
  while IFS= read -r line; do
    [ -n "${line}" ] && ECS_CLUSTERS+=("${line}")
  done < <("${AWS[@]}" ecs list-clusters \
      --query "clusterArns[?contains(@, '${PREFIX}')]" --output text 2>/dev/null || true)
  if [ "${#ECS_CLUSTERS[@]}" -eq 0 ]; then
    echo "INVENTORY_ECS=none active"
  else
    for cluster_arn in "${ECS_CLUSTERS[@]}"; do
      echo "INVENTORY_ECS_CLUSTER=${cluster_arn}"
      "${AWS[@]}" ecs list-services --cluster "${cluster_arn}" --output text 2>/dev/null || true
      "${AWS[@]}" ecs list-tasks --cluster "${cluster_arn}" --output text 2>/dev/null || true
    done
  fi
else
  echo "INVENTORY_ECS=skipped (not in --targets)"
fi

NEPTUNE_TARGETS=()
if has_target neptune; then
  while IFS= read -r line; do
    case "${line}" in
      module.neptune.*) NEPTUNE_TARGETS+=("${line}") ;;
    esac
  done < <(terraform -chdir="${TF_DIR}" state list 2>/dev/null || true)
  if [ "${#NEPTUNE_TARGETS[@]}" -eq 0 ]; then
    echo "INVENTORY_NEPTUNE=none in state"
  else
    printf 'INVENTORY_NEPTUNE=%s\n' "${NEPTUNE_TARGETS[@]}"
  fi
else
  echo "INVENTORY_NEPTUNE=skipped (not in --targets)"
fi

echo "INVENTORY_EGRESS_COMPUTE=none: modules/network provides no egress path (D10/E4 selected, not built)"

echo "--- CLEANUP WILL PRESERVE ---"
echo "PRESERVE=terraform state and the D2 state bucket/lock table (bootstrap/ is never touched)"
echo "PRESERVE=S3 prefixes raw/, curated/, semantic-context/, reports/ (no S3 call is made by this script)"
echo "PRESERVE=CloudWatch log groups, alarms, budget and SNS topic"
echo "PRESERVE=evidence directories written by scripts/reproduce and scripts/deploy"

if [ "${CONFIRMED}" -ne 1 ]; then
  echo "CLEANUP_STATUS=REFUSED (no --confirm; nothing was destroyed)"
  exit 2
fi

# ---------------------------------------------------------------------------
# Teardown.
# ---------------------------------------------------------------------------
if has_target ecs; then
  for cluster_arn in "${ECS_CLUSTERS[@]:-}"; do
    [ -n "${cluster_arn}" ] || continue
    services="$("${AWS[@]}" ecs list-services --cluster "${cluster_arn}" --query 'serviceArns[]' --output text 2>/dev/null || true)"
    # Word splitting is intentional: the CLI returns space-separated ARNs, which
    # cannot contain whitespace.
    # shellcheck disable=SC2086
    for service_arn in ${services}; do
      "${AWS[@]}" ecs update-service --cluster "${cluster_arn}" --service "${service_arn}" \
        --desired-count 0 --output text >/dev/null
      echo "ECS_SCALED_TO_ZERO=${service_arn}"
    done
    tasks="$("${AWS[@]}" ecs list-tasks --cluster "${cluster_arn}" --query 'taskArns[]' --output text 2>/dev/null || true)"
    # Word splitting is intentional, as above.
    # shellcheck disable=SC2086
    for task_arn in ${tasks}; do
      "${AWS[@]}" ecs stop-task --cluster "${cluster_arn}" --task "${task_arn}" --output text >/dev/null
      echo "ECS_TASK_STOPPED=${task_arn}"
    done
  done
fi

if has_target emr; then
  for cluster_line in "${EMR_CLUSTERS[@]:-}"; do
    [ -n "${cluster_line}" ] || continue
    cluster_id="$(printf '%s' "${cluster_line}" | awk '{print $1}')"
    "${AWS[@]}" emr terminate-clusters --cluster-id "${cluster_id}" >/dev/null
    echo "EMR_TERMINATED=${cluster_id}"
  done
fi

if has_target neptune && [ "${#NEPTUNE_TARGETS[@]}" -gt 0 ]; then
  # Only the hardcoded module path is targeted. A caller cannot widen this.
  terraform -chdir="${TF_DIR}" destroy -target=module.neptune -auto-approve -input=false -no-color
  echo "NEPTUNE_DESTROYED=module.neptune"
fi

echo "CLEANUP_STATUS=COMPLETE"
echo "CLEANUP_NOTE=billing data lags; a $0 balance is not evidence that consumption has stopped (2026-11-16 supervisor ruling 4)"
