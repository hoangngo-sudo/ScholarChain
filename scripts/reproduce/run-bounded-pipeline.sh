#!/usr/bin/env bash
#
# scripts/reproduce/run-bounded-pipeline.sh - submit the bounded Hadoop+Spark
# pipeline to a TRANSIENT EMR cluster and record D9 evidence.
#
# HUMAN GATE: this creates billable AWS activity and terminates an EMR cluster.
# It runs only under the Phase 12 C5 gate, with deploy-engineer or the human as
# operator, and only inside a test session that already has a recorded shutdown
# deadline (D3). NO AGENT MAY EXECUTE IT.
#
# D9 EVIDENCE: the ONLY thing that can support an EMR claim is a recorded run
# with release label, instance types, exact command, raw output and a UTC
# timestamp. This script writes exactly that, verbatim, into --evidence-dir. It
# makes no claim itself; a failed run is preserved as evidence too.
#
# D3 TEARDOWN: the cluster is terminated from an EXIT trap, so a failure, an
# interrupt or a timeout still triggers cleanup. There is deliberately no
# `--keep-cluster` flag.
#
# D3 DEADLINE REFUSAL: --deadline-utc is the operator's session budget deadline
# and --max-duration-minutes is the worst case this run may take. If
# now + max-duration would pass the deadline, the script refuses BEFORE
# submitting anything, because a cluster that outlives the session is exactly
# what D3 forbids.
#
# Requires: terraform ~> 1.17.2, awscli v2, date (GNU), git
#
# Usage:
#   scripts/reproduce/run-bounded-pipeline.sh \
#     --cluster-id j-XXXXXXXXXXXXX --step-spec-dir DIR --evidence-dir DIR \
#     --deadline-utc 2026-11-18T03:00:00Z [--max-duration-minutes 60] \
#     [--region us-east-2] [--profile NAME]
#
#   DIR/hadoop.json and DIR/spark.json are `aws emr add-steps` step
#   specifications (the `--steps file://...` document). They are authored, not
#   generated here, so the exact command is reviewable before it runs.

set -euo pipefail

readonly MARKER_START="PHASE12_PIPELINE_START"
readonly MARKER_EXIT="PHASE12_PIPELINE_EXIT"

usage() {
  sed -n '2,34p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

CLUSTER_ID=""
STEP_SPEC_DIR=""
EVIDENCE_DIR=""
DEADLINE_UTC=""
MAX_DURATION_MINUTES=60
REGION="us-east-2"
PROFILE=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --cluster-id)           [ "$#" -ge 2 ] || { echo "ERROR: --cluster-id needs a value" >&2; exit 2; }; CLUSTER_ID="$2"; shift 2 ;;
    --step-spec-dir)        [ "$#" -ge 2 ] || { echo "ERROR: --step-spec-dir needs a path" >&2; exit 2; }; STEP_SPEC_DIR="$2"; shift 2 ;;
    --evidence-dir)         [ "$#" -ge 2 ] || { echo "ERROR: --evidence-dir needs a path" >&2; exit 2; }; EVIDENCE_DIR="$2"; shift 2 ;;
    --deadline-utc)         [ "$#" -ge 2 ] || { echo "ERROR: --deadline-utc needs an ISO-8601 value" >&2; exit 2; }; DEADLINE_UTC="$2"; shift 2 ;;
    --max-duration-minutes) [ "$#" -ge 2 ] || { echo "ERROR: --max-duration-minutes needs a value" >&2; exit 2; }; MAX_DURATION_MINUTES="$2"; shift 2 ;;
    --region)               [ "$#" -ge 2 ] || { echo "ERROR: --region needs a value" >&2; exit 2; }; REGION="$2"; shift 2 ;;
    --profile)              [ "$#" -ge 2 ] || { echo "ERROR: --profile needs a value" >&2; exit 2; }; PROFILE="$2"; shift 2 ;;
    -h|--help)              usage; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done

echo "${MARKER_START}"

[ -n "${CLUSTER_ID}" ] || { echo "ERROR: --cluster-id is required" >&2; exit 2; }
[ -n "${STEP_SPEC_DIR}" ] || { echo "ERROR: --step-spec-dir is required" >&2; exit 2; }
[ -n "${EVIDENCE_DIR}" ] || { echo "ERROR: --evidence-dir is required" >&2; exit 2; }
[ -n "${DEADLINE_UTC}" ] || { echo "ERROR: --deadline-utc is required (D3: no run without a recorded shutdown deadline)" >&2; exit 2; }

command -v aws >/dev/null 2>&1 || { echo "ERROR: awscli v2 not found on PATH" >&2; exit 2; }
command -v date >/dev/null 2>&1 || { echo "ERROR: date not found on PATH" >&2; exit 2; }

for spec in "${STEP_SPEC_DIR}/hadoop.json" "${STEP_SPEC_DIR}/spark.json"; do
  [ -f "${spec}" ] || { echo "ERROR: step specification not found: ${spec}" >&2; exit 2; }
done

mkdir -p "${EVIDENCE_DIR}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
RUN_DIR="${EVIDENCE_DIR}/bounded-run-${STAMP}"
mkdir -p "${RUN_DIR}"

AWS=("aws" "--region" "${REGION}")
if [ -n "${PROFILE}" ]; then
  AWS+=("--profile" "${PROFILE}")
fi

# ---------------------------------------------------------------------------
# D3 deadline refusal, before anything is created or submitted.
# ---------------------------------------------------------------------------
DEADLINE_EPOCH="$(date -u -d "${DEADLINE_UTC}" +%s 2>/dev/null || echo "")"
if [ -z "${DEADLINE_EPOCH}" ]; then
  echo "ERROR: --deadline-utc '${DEADLINE_UTC}' is not a date GNU date can parse (expected ISO-8601, e.g. 2026-11-18T03:00:00Z)" >&2
  exit 2
fi
NOW_EPOCH="$(date -u +%s)"
PROJECTED_EPOCH=$((NOW_EPOCH + MAX_DURATION_MINUTES * 60))

echo "PIPELINE_STARTED_UTC=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "PIPELINE_DEADLINE_UTC=${DEADLINE_UTC}"
echo "PIPELINE_MAX_DURATION_MINUTES=${MAX_DURATION_MINUTES}"

if [ "${PROJECTED_EPOCH}" -gt "${DEADLINE_EPOCH}" ]; then
  echo "ERROR: refusing to start: now + ${MAX_DURATION_MINUTES}m would pass the operator deadline ${DEADLINE_UTC}." >&2
  echo "       D3 requires every billable resource to end inside the session. Shorten the run or move the deadline." >&2
  exit 3
fi

# ---------------------------------------------------------------------------
# Teardown trap. Registered BEFORE the cluster is touched, so every exit path
# (success, step failure, timeout, signal) terminates it.
# ---------------------------------------------------------------------------
CLUSTER_STATE="UNKNOWN"

teardown() {
  local rc=$?
  echo "PIPELINE_TEARDOWN_START=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  # Only terminate a cluster that is still alive. Terminating an already
  # terminated cluster is harmless but confusing in the evidence.
  local state
  state="$("${AWS[@]}" emr describe-cluster --cluster-id "${CLUSTER_ID}" \
    --query 'Cluster.Status.State' --output text 2>/dev/null || echo "UNKNOWN")"
  echo "PIPELINE_CLUSTER_STATE_AT_TEARDOWN=${state}"
  if [ "${state}" != "TERMINATED" ] && [ "${state}" != "TERMINATING" ] && [ "${state}" != "UNKNOWN" ]; then
    "${AWS[@]}" emr terminate-clusters --cluster-id "${CLUSTER_ID}" \
      >"${RUN_DIR}/terminate-clusters.txt" 2>&1 || true
    echo "PIPELINE_TEARDOWN_ISSUED=terminate-clusters ${CLUSTER_ID}"
  else
    echo "PIPELINE_TEARDOWN_ISSUED=none (cluster already ending or unreadable)"
  fi
  echo "PIPELINE_EXIT=${rc}"
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap teardown EXIT

# ---------------------------------------------------------------------------
# Record the cluster as found: D9 evidence needs the release label and the
# instance types actually in use, not what a plan intended.
# ---------------------------------------------------------------------------
"${AWS[@]}" emr describe-cluster --cluster-id "${CLUSTER_ID}" >"${RUN_DIR}/describe-cluster.json"
"${AWS[@]}" emr list-instance-groups --cluster-id "${CLUSTER_ID}" >"${RUN_DIR}/list-instance-groups.json"

CLUSTER_STATE="$("${AWS[@]}" emr describe-cluster --cluster-id "${CLUSTER_ID}" \
  --query 'Cluster.Status.State' --output text)"
RELEASE_LABEL="$("${AWS[@]}" emr describe-cluster --cluster-id "${CLUSTER_ID}" \
  --query 'Cluster.ReleaseLabel' --output text)"
echo "PIPELINE_CLUSTER_ID=${CLUSTER_ID}"
echo "PIPELINE_RELEASE_LABEL=${RELEASE_LABEL}"
echo "PIPELINE_CLUSTER_STATE=${CLUSTER_STATE}"

if [ "${CLUSTER_STATE}" != "WAITING" ] && [ "${CLUSTER_STATE}" != "RUNNING" ]; then
  echo "ERROR: cluster ${CLUSTER_ID} is ${CLUSTER_STATE}; refusing to submit steps. Evidence is in ${RUN_DIR}." >&2
  exit 4
fi

# ---------------------------------------------------------------------------
# Submit and wait, one step at a time. Each invocation is recorded verbatim.
# ---------------------------------------------------------------------------
submit_and_wait() {
  local label="$1"
  local spec="$2"
  local step_id state deadline_epoch remaining

  echo "PIPELINE_SUBMIT_${label}=aws emr add-steps --cluster-id ${CLUSTER_ID} --steps file://${spec}" \
    | tee "${RUN_DIR}/submit-${label}.txt"

  step_id="$("${AWS[@]}" emr add-steps --cluster-id "${CLUSTER_ID}" \
    --steps "file://${spec}" --query 'StepIds[0]' --output text)"
  echo "PIPELINE_STEP_ID_${label}=${step_id}" | tee -a "${RUN_DIR}/submit-${label}.txt"

  deadline_epoch=$(( $(date -u +%s) + MAX_DURATION_MINUTES * 60 ))
  if [ "${deadline_epoch}" -gt "${DEADLINE_EPOCH}" ]; then
    deadline_epoch="${DEADLINE_EPOCH}"
  fi

  while :; do
    state="$("${AWS[@]}" emr describe-step --cluster-id "${CLUSTER_ID}" \
      --step-id "${step_id}" --query 'Step.Status.State' --output text)"
    "${AWS[@]}" emr describe-step --cluster-id "${CLUSTER_ID}" \
      --step-id "${step_id}" >>"${RUN_DIR}/describe-step-${label}.json"
    echo "PIPELINE_STEP_STATE_${label}=${state}"
    case "${state}" in
      COMPLETED) return 0 ;;
      FAILED|CANCELLED|INTERRUPTED)
        echo "ERROR: ${label} step ended ${state}; raw output is in ${RUN_DIR}" >&2
        return 1
        ;;
    esac
    remaining=$(( deadline_epoch - $(date -u +%s) ))
    if [ "${remaining}" -le 0 ]; then
      echo "ERROR: ${label} step did not finish before the deadline; terminating." >&2
      return 1
    fi
    sleep 30
  done
}

submit_and_wait "HADOOP" "${STEP_SPEC_DIR}/hadoop.json"
submit_and_wait "SPARK" "${STEP_SPEC_DIR}/spark.json"

"${AWS[@]}" emr list-steps --cluster-id "${CLUSTER_ID}" >"${RUN_DIR}/list-steps.json"

# ---------------------------------------------------------------------------
# D9 evidence record. Explicitly states what it does and does not establish.
# ---------------------------------------------------------------------------
cat >"${RUN_DIR}/d9-smoke-evidence.txt" <<EOF
--- PHASE12 D9 EMR COMPATIBILITY SMOKE EVIDENCE ---
recorded_utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)
cluster_id: ${CLUSTER_ID}
release_label: ${RELEASE_LABEL}
region: ${REGION}
commands:
  ${AWS[*]} emr add-steps --cluster-id ${CLUSTER_ID} --steps file://${STEP_SPEC_DIR}/hadoop.json
  ${AWS[*]} emr add-steps --cluster-id ${CLUSTER_ID} --steps file://${STEP_SPEC_DIR}/spark.json
  ${AWS[*]} emr describe-step / list-steps (raw output in this directory)
instance_types: see list-instance-groups.json (verbatim AWS output)
raw_output:
  describe-cluster.json
  list-instance-groups.json
  describe-step-HADOOP.json
  describe-step-SPARK.json
  list-steps.json
session_deadline_utc: ${DEADLINE_UTC}
max_duration_minutes: ${MAX_DURATION_MINUTES}
scope: EMR 7.14.0 ships Scala 2.12.18 while sparkAnalytics compiles 2.12.21 (D9).
interpretation: This record shows the steps reached COMPLETED on this cluster at
  this time. It does NOT establish end-to-end function (2026-11-16 supervisor
  ruling 3) and it does not cover any other release label or instance type.
--- END PHASE12 D9 EMR COMPATIBILITY SMOKE EVIDENCE ---
EOF

echo "PIPELINE_EVIDENCE_DIR=${RUN_DIR}"
echo "PIPELINE_STATUS=PASS"
