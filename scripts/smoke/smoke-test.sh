#!/usr/bin/env bash
#
# scripts/smoke/smoke-test.sh - READ-ONLY smoke test against a deployed endpoint.
#
# HUMAN GATE: run by deploy-engineer under the Phase 12 C5 gate after a deploy,
# or by the human before a live test window. NO AGENT MAY EXECUTE IT against a
# live environment; it makes network and AWS read calls.
#
# Default checks are READ-ONLY:
#   - GET /healthz (no token).
#   - Optional AWS checks: `s3api head-bucket` and `dynamodb describe-table`.
#
# --with-query adds the Phase 13 API checks. They are NOT read-only: each
# POST /v1/query runs the query workflow, which writes an audit record and an
# idempotency entry (to DynamoDB when SCHOLARCHAIN_RUNTIME=aws). Checks:
#   readyz          GET  /readyz                               -> 200
#   auth-required   POST /v1/query with no token               -> 401
#   query-sync      POST /v1/query, Idempotency-Key K          -> 200, an ev-* id
#   idempotent      same request, same K                       -> Idempotency-Replayed: true
#   evidence        GET  /v1/evidence/<first ev-* id>          -> 200
#   query-async     POST /v1/query {"mode":"async"}            -> 202, a job-* id
#   job-result      GET  /v1/jobs/<id>/result (bounded poll)   -> 200
# The bearer token is read from SCHOLARCHAIN_API_TOKEN, passed to curl through
# a mode-600 header file so it never appears in argv or output, and is never
# printed.
#
# None of this establishes end-to-end function. The 2026-11-16 supervisor
# ruling (phase-12/work-order.md §0.2, ruling 3) is explicit: "A passing
# Terraform deployment and infrastructure smoke test does not establish
# end-to-end function." Under SCHOLARCHAIN_RUNTIME=local the service binds no
# graph store, so a passing query check proves the HTTP contract, not Graph-RAG.
#
# Requires: curl (7.55+ for header files); awscli v2 only for --bucket/--table
#
# Usage:
#   scripts/smoke/smoke-test.sh --base-url URL [options]
#
#   --base-url URL      deployed service root, for example http://host:8080
#   --health-path PATH  path used for the liveness check (default: /healthz)
#   --with-query        run the API checks above; needs SCHOLARCHAIN_API_TOKEN
#   --question TEXT     question for the query checks
#                       (default: "How many publications does Ada Lovelace have?")
#   --poll-attempts N   job-result poll attempts, 2 s apart (default: 15)
#   --bucket NAME       optional: head this S3 bucket (read-only)
#   --table NAME        optional: describe this DynamoDB table (read-only)
#   --region REGION     AWS Region for the read-only checks (default us-east-2)
#   --profile NAME      optional AWS profile for the read-only checks
#
# Exit: 0 when every requested check passed, 1 when any check failed, 2 on
#       usage error.

set -euo pipefail

readonly MARKER_START="SMOKE_START"
readonly MARKER_EXIT="SMOKE_EXIT"

usage() {
  sed -n '2,53p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

WORK_DIR=""
finish() {
  local rc=$?
  [ -n "${WORK_DIR}" ] && rm -rf "${WORK_DIR}"
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap finish EXIT

BASE_URL=""
HEALTH_PATH="/healthz"
WITH_QUERY=0
QUESTION="How many publications does Ada Lovelace have?"
POLL_ATTEMPTS=15
BUCKET=""
TABLE=""
REGION="us-east-2"
PROFILE=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --base-url)   [ "$#" -ge 2 ] || { echo "ERROR: --base-url needs a value" >&2; exit 2; }; BASE_URL="$2"; shift 2 ;;
    --health-path) [ "$#" -ge 2 ] || { echo "ERROR: --health-path needs a value" >&2; exit 2; }; HEALTH_PATH="$2"; shift 2 ;;
    --with-query) WITH_QUERY=1; shift ;;
    --question)   [ "$#" -ge 2 ] || { echo "ERROR: --question needs a value" >&2; exit 2; }; QUESTION="$2"; shift 2 ;;
    --poll-attempts) [ "$#" -ge 2 ] || { echo "ERROR: --poll-attempts needs a value" >&2; exit 2; }; POLL_ATTEMPTS="$2"; shift 2 ;;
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
HTTP_CODE="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 10 "${HTTP_URL}" 2>/dev/null)" || true
HTTP_CODE="${HTTP_CODE:-000}"
if [ "${HTTP_CODE}" = "200" ]; then
  record_pass "GET ${HTTP_URL} -> HTTP 200"
else
  record_fail "GET ${HTTP_URL} -> HTTP ${HTTP_CODE} (expected 200)"
fi

# 1b. API checks (--with-query). See the header for what each one asserts.
if [ "${WITH_QUERY}" -eq 1 ]; then
  [ -n "${SCHOLARCHAIN_API_TOKEN:-}" ] || { echo "ERROR: --with-query needs SCHOLARCHAIN_API_TOKEN in the environment" >&2; exit 2; }
  case "${POLL_ATTEMPTS}" in ''|*[!0-9]*) echo "ERROR: --poll-attempts must be a positive integer" >&2; exit 2 ;; esac
  WORK_DIR="$(mktemp -d)"
  umask 077
  printf 'Authorization: Bearer %s\n' "${SCHOLARCHAIN_API_TOKEN}" > "${WORK_DIR}/auth.hdr"
  ROOT="${BASE_URL%/}"
  # JSON-escape the question: backslash and double quote are the only
  # characters a shell argument can carry that break a JSON string here.
  Q_JSON="$(printf '%s' "${QUESTION}" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')"
  RUN_TAG="smoke-$(date -u +%Y%m%dT%H%M%SZ)-$$"

  # call NAME METHOD PATH [auth|noauth] [BODY] [EXTRA_HEADER]
  #   writes WORK_DIR/NAME.body and WORK_DIR/NAME.hdr, prints the HTTP code.
  call() {
    local name="$1" method="$2" path="$3" auth="$4" body="${5:-}" extra="${6:-}"
    local args=(-sS -o "${WORK_DIR}/${name}.body" -D "${WORK_DIR}/${name}.hdr"
      -w '%{http_code}' --max-time 30 -X "${method}")
    [ "${auth}" = "auth" ] && args+=(-H "@${WORK_DIR}/auth.hdr")
    [ -n "${extra}" ] && args+=(-H "${extra}")
    [ -n "${body}" ] && args+=(-H 'Content-Type: application/json' --data-binary "${body}")
    # curl prints 000 through -w on a connection failure; only supply it when
    # curl printed nothing at all.
    local code
    code="$(curl "${args[@]}" "${ROOT}${path}" 2>/dev/null)" || true
    printf '%s' "${code:-000}"
  }
  first_match() { grep -o -E "$1" "$2" 2>/dev/null | head -1 || true; }

  CODE="$(call readyz GET /readyz noauth)"
  [ "${CODE}" = "200" ] && record_pass "readyz GET /readyz -> HTTP 200" \
    || record_fail "readyz GET /readyz -> HTTP ${CODE} (expected 200)"

  BODY="{\"question\":\"${Q_JSON}\"}"
  CODE="$(call unauth POST /v1/query noauth "${BODY}")"
  [ "${CODE}" = "401" ] && record_pass "auth-required POST /v1/query without token -> HTTP 401" \
    || record_fail "auth-required POST /v1/query without token -> HTTP ${CODE} (expected 401)"

  KEY="${RUN_TAG}-sync"
  CODE="$(call sync POST /v1/query auth "${BODY}" "Idempotency-Key: ${KEY}")"
  EV_ID="$(first_match '"ev-[A-Za-z0-9_.:-]+"' "${WORK_DIR}/sync.body" | tr -d '"')"
  if [ "${CODE}" = "200" ] && [ -n "${EV_ID}" ]; then
    record_pass "query-sync POST /v1/query -> HTTP 200, evidence id ${EV_ID}"
  else
    record_fail "query-sync POST /v1/query -> HTTP ${CODE}, evidence id '${EV_ID}' (expected 200 and an ev-* id)"
    echo "  body (first 300 chars): $(head -c 300 "${WORK_DIR}/sync.body" 2>/dev/null | tr '\n' ' ')"
  fi

  CODE="$(call replay POST /v1/query auth "${BODY}" "Idempotency-Key: ${KEY}")"
  if [ "${CODE}" = "200" ] && grep -qi '^Idempotency-Replayed: *true' "${WORK_DIR}/replay.hdr"; then
    record_pass "idempotent replay with the same key -> HTTP 200, Idempotency-Replayed: true"
  else
    record_fail "idempotent replay with the same key -> HTTP ${CODE}, no 'Idempotency-Replayed: true' header"
  fi

  if [ -n "${EV_ID}" ]; then
    CODE="$(call evidence GET "/v1/evidence/${EV_ID}" auth)"
    [ "${CODE}" = "200" ] && record_pass "evidence GET /v1/evidence/${EV_ID} -> HTTP 200" \
      || record_fail "evidence GET /v1/evidence/${EV_ID} -> HTTP ${CODE} (expected 200)"
  else
    record_fail "evidence: no ev-* id was returned by query-sync, nothing to fetch"
  fi

  ABODY="{\"question\":\"${Q_JSON}\",\"mode\":\"async\"}"
  CODE="$(call async POST /v1/query auth "${ABODY}" "Idempotency-Key: ${RUN_TAG}-async")"
  JOB_ID="$(first_match '"job-[A-Za-z0-9_.:-]+"' "${WORK_DIR}/async.body" | tr -d '"')"
  if [ "${CODE}" = "202" ] && [ -n "${JOB_ID}" ]; then
    record_pass "query-async POST /v1/query mode=async -> HTTP 202, job ${JOB_ID}"
    RESULT_CODE="000"
    attempt=1
    while [ "${attempt}" -le "${POLL_ATTEMPTS}" ]; do
      RESULT_CODE="$(call result GET "/v1/jobs/${JOB_ID}/result" auth)"
      [ "${RESULT_CODE}" = "200" ] && break
      sleep 2
      attempt=$((attempt + 1))
    done
    [ "${RESULT_CODE}" = "200" ] && record_pass "job-result GET /v1/jobs/${JOB_ID}/result -> HTTP 200 (attempt ${attempt})" \
      || record_fail "job-result GET /v1/jobs/${JOB_ID}/result -> HTTP ${RESULT_CODE} after ${POLL_ATTEMPTS} attempts"
  else
    record_fail "query-async POST /v1/query mode=async -> HTTP ${CODE}, job '${JOB_ID}' (expected 202 and a job-* id)"
  fi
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
