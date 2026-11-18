#!/usr/bin/env bash
#
# scripts/smoke/smoke-test.sh - READ-ONLY smoke test against a deployed endpoint.
#
# HUMAN GATE: run by deploy-engineer under the Phase 12 C5 gate after a deploy,
# or by the human before a live test window. NO AGENT MAY EXECUTE IT against a
# live environment; it makes network and AWS read calls.
#
# It NEVER MUTATES anything:
#   - HTTP checks are GET requests only.
#   - AWS checks are limited to `s3api head-bucket` and
#     `dynamodb describe-table`, both read-only.
#   None of this establishes end-to-end function. The 2026-11-16 supervisor
#   ruling (work-order §0.2, ruling 3) is explicit: "A passing Terraform
#   deployment and infrastructure smoke test does not establish end-to-end
#   function." This script is a reachability check, not an acceptance test.
#
# Requires: terraform ~> 1.17.2, awscli v2, curl, git
#
# Usage:
#   scripts/smoke/smoke-test.sh --base-url URL [options]
#
#   --base-url URL      deployed service root, for example https://host:port
#   --health-path PATH  path used for the HTTP check (default: /health)
#   --bucket NAME       optional: head this S3 bucket (read-only)
#   --table NAME        optional: describe this DynamoDB table (read-only)
#   --region REGION     AWS Region for the read-only checks (default us-east-2)
#   --profile NAME      optional AWS profile for the read-only checks
#
# Exit: 0 when every requested check passed, 1 when any check failed, 2 on
#       usage error.

set -euo pipefail

readonly MARKER_START="PHASE12_SMOKE_START"
readonly MARKER_EXIT="PHASE12_SMOKE_EXIT"

usage() {
  sed -n '2,32p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

finish() {
  local rc=$?
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap finish EXIT

BASE_URL=""
HEALTH_PATH="/health"
BUCKET=""
TABLE=""
REGION="us-east-2"
PROFILE=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --base-url)   [ "$#" -ge 2 ] || { echo "ERROR: --base-url needs a value" >&2; exit 2; }; BASE_URL="$2"; shift 2 ;;
    --health-path) [ "$#" -ge 2 ] || { echo "ERROR: --health-path needs a value" >&2; exit 2; }; HEALTH_PATH="$2"; shift 2 ;;
    --bucket)     [ "$#" -ge 2 ] || { echo "ERROR: --bucket needs a value" >&2; exit 2; }; BUCKET="$2"; shift 2 ;;
    --table)      [ "$#" -ge 2 ] || { echo "ERROR: --table needs a value" >&2; exit 2; }; TABLE="$2"; shift 2 ;;
    --region)     [ "$#" -ge 2 ] || { echo "ERROR: --region needs a value" >&2; exit 2; }; REGION="$2"; shift 2 ;;
    --profile)    [ "$#" -ge 2 ] || { echo "ERROR: --profile needs a value" >&2; exit 2; }; PROFILE="$2"; shift 2 ;;
    -h|--help)    usage; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done

echo "${MARKER_START}"
echo "SMOKE_TIMESTAMP_UTC=$(date -u +%Y-%m-%dT%H:%M:%SZ)"

[ -n "${BASE_URL}" ] || { echo "ERROR: --base-url is required" >&2; exit 2; }
command -v curl >/dev/null 2>&1 || { echo "ERROR: curl not found on PATH" >&2; exit 2; }

FAILURES=0
CHECKS=0

record_pass() { CHECKS=$((CHECKS + 1)); echo "CHECK PASS: $1"; }
record_fail() { CHECKS=$((CHECKS + 1)); FAILURES=$((FAILURES + 1)); echo "CHECK FAIL: $1"; }

# 1. HTTP reachability. GET only; the response body is not asserted, because a
#    body assertion would encode an application contract this script does not
#    own.
HTTP_URL="${BASE_URL%/}${HEALTH_PATH}"
HTTP_CODE="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 10 "${HTTP_URL}" || echo "000")"
if [ "${HTTP_CODE}" = "200" ]; then
  record_pass "GET ${HTTP_URL} -> HTTP 200"
else
  record_fail "GET ${HTTP_URL} -> HTTP ${HTTP_CODE} (expected 200)"
fi

# 2. Optional S3 read: the bucket exists and the caller may see it.
if [ -n "${BUCKET}" ]; then
  AWS_ARGS=(--region "${REGION}")
  [ -n "${PROFILE}" ] && AWS_ARGS+=(--profile "${PROFILE}")
  if command -v aws >/dev/null 2>&1 && aws s3api head-bucket --bucket "${BUCKET}" "${AWS_ARGS[@]}" >/dev/null 2>&1; then
    record_pass "s3api head-bucket ${BUCKET}"
  else
    record_fail "s3api head-bucket ${BUCKET} (bucket missing, denied, or awscli unavailable)"
  fi
fi

# 3. Optional DynamoDB read: the table exists and is ACTIVE.
if [ -n "${TABLE}" ]; then
  AWS_ARGS=(--region "${REGION}")
  [ -n "${PROFILE}" ] && AWS_ARGS+=(--profile "${PROFILE}")
  if command -v aws >/dev/null 2>&1; then
    TABLE_STATUS="$(aws dynamodb describe-table --table-name "${TABLE}" \
      "${AWS_ARGS[@]}" --query 'Table.TableStatus' --output text 2>/dev/null || echo "UNKNOWN")"
    if [ "${TABLE_STATUS}" = "ACTIVE" ]; then
      record_pass "dynamodb describe-table ${TABLE} -> ACTIVE"
    else
      record_fail "dynamodb describe-table ${TABLE} -> ${TABLE_STATUS} (expected ACTIVE)"
    fi
  else
    record_fail "dynamodb describe-table ${TABLE} (awscli unavailable)"
  fi
fi

echo "SMOKE_CHECKS=${CHECKS}"
echo "SMOKE_FAILURES=${FAILURES}"

if [ "${FAILURES}" -ne 0 ]; then
  echo "SMOKE_STATUS=FAIL"
  exit 1
fi

echo "SMOKE_STATUS=PASS"
echo "NOTE: a passing smoke test does not establish end-to-end function (2026-11-16 supervisor ruling 3)."
