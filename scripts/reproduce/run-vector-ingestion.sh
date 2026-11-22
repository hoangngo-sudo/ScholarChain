#!/usr/bin/env bash
#
# scripts/reproduce/run-vector-ingestion.sh - embed the researcher profiles of
# one uploaded export into S3 Vectors (Phase 15 step C, vectors).
#
# Runs dev.scholarchain.services.cli.IngestResearcherProfilesMain locally. That
# entry point composes ResearcherProfileIngestionRunner from the same
# constructors and storage policy as the live service, so it writes where the
# service reads:
#   - semantic text and ledgers under s3://<rag bucket>/semantic-context/<dataset>/;
#   - vectors in the researcher-profile-v1 index of the vector bucket;
#   - the run record in the RunLedger table.
#
# Settings come from `terraform output` (local state, read-only) plus the
# dataset arguments below, so nothing is hand-copied.
#
# HUMAN GATE: without --dry-run this makes paid Voyage calls (about $0.01 for the
# 10.5k slice) and writes to S3, S3 Vectors and DynamoDB. The human runs it, with
# the key exported from a password manager:
#   read -s SCHOLARCHAIN_VOYAGE_API_KEY && export SCHOLARCHAIN_VOYAGE_API_KEY
# or, with --provider openrouter (the same voyage-4-lite model through OpenRouter,
# used when the Voyage account is held at its reduced rate limits):
#   read -s SCHOLARCHAIN_OPENROUTER_API_KEY && export SCHOLARCHAIN_OPENROUTER_API_KEY
# --dry-run reads S3 only, builds the documents and reports counts.
#
# AWS credentials: the service classpath has no SSO module, so the script exports
# short-lived credentials from --profile into the JVM's environment only. They
# are never printed. The service logs at INFO (modules/services/.../logback.xml),
# so the SDK cannot log request signing.
#
# Usage:
#   scripts/reproduce/run-vector-ingestion.sh --ingestion-run-id ID [--dry-run]
#     [--dataset-id dblp-2026-11-19-slice10500] [--dataset-run-id p15-dblp10500-002]
#     [--dataset-version 1] [--profile scholarchain-deploy] [--provider voyage|openrouter]
#     [--request-texts 128] [--request-token-budget 9000] [--min-request-interval-ms 61000]
#     [--max-attempts 6] [--retry-base-delay-ms 30000]   (free-tier-safe defaults)
#
# Exit: the entry point's code (0 OK, 1 failure, 2 usage or configuration).

set -euo pipefail

usage() { sed -n '2,38p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

RUN_ID=""; DRY=""; DATASET_ID="dblp-2026-11-19-slice10500"; DATASET_RUN="p15-dblp10500-002"
DATASET_VERSION="1"; PROFILE="scholarchain-deploy"; PROVIDER="voyage"; EXTRA=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --ingestion-run-id) [ "$#" -ge 2 ] || { echo "ERROR: --ingestion-run-id needs a value" >&2; exit 2; }; RUN_ID="$2"; shift 2 ;;
    --dry-run)          DRY="--dry-run"; shift ;;
    --dataset-id)       [ "$#" -ge 2 ] || { echo "ERROR: --dataset-id needs a value" >&2; exit 2; }; DATASET_ID="$2"; shift 2 ;;
    --dataset-run-id)   [ "$#" -ge 2 ] || { echo "ERROR: --dataset-run-id needs a value" >&2; exit 2; }; DATASET_RUN="$2"; shift 2 ;;
    --dataset-version)  [ "$#" -ge 2 ] || { echo "ERROR: --dataset-version needs a value" >&2; exit 2; }; DATASET_VERSION="$2"; shift 2 ;;
    --profile)          [ "$#" -ge 2 ] || { echo "ERROR: --profile needs a value" >&2; exit 2; }; PROFILE="$2"; shift 2 ;;
    --provider)         [ "$#" -ge 2 ] || { echo "ERROR: --provider needs a value" >&2; exit 2; }; PROVIDER="$2"; shift 2 ;;
    --request-texts|--request-token-budget|--min-request-interval-ms|--max-attempts|--retry-base-delay-ms)
                        [ "$#" -ge 2 ] || { echo "ERROR: $1 needs a value" >&2; exit 2; }; EXTRA+=("$1" "$2"); shift 2 ;;
    -h|--help)          usage; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done
[ -n "${RUN_ID}" ] || { echo "ERROR: --ingestion-run-id is required" >&2; exit 2; }
case "${PROVIDER}" in
  voyage)     KEY_VAR="SCHOLARCHAIN_VOYAGE_API_KEY" ;;
  openrouter) KEY_VAR="SCHOLARCHAIN_OPENROUTER_API_KEY" ;;
  *) echo "ERROR: --provider must be voyage or openrouter, found '${PROVIDER}'" >&2; exit 2 ;;
esac
if [ -z "${DRY}" ] && [ -z "${!KEY_VAR:-}" ]; then
  echo "ERROR: ${KEY_VAR} is not set; a real run with --provider ${PROVIDER} needs it (or use --dry-run)" >&2
  exit 2
fi

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)"
cd -- "${ROOT}"
export JAVA_HOME="${HOME}/.local/share/scholarchain/toolchain/jdk17"
export PATH="${JAVA_HOME}/bin:${HOME}/.local/bin:${PATH}"

out() { terraform -chdir=infra/terraform output -raw "$1"; }
outj() { terraform -chdir=infra/terraform output -json "$1"; }
REGION="$(out region)"
BUCKETS="$(outj bucket_names)"
pick() { printf '%s' "${BUCKETS}" | python3 -I -c "import sys,json; print(json.load(sys.stdin)[sys.argv[1]])" "$1"; }
NEPTUNE_ENDPOINT="$(outj neptune | python3 -I -c "import sys,json; print(json.load(sys.stdin)['cluster_endpoint'])")"

CP="$(sbt -Dsbt.log.noformat=true "services/compile" "export services/Runtime/fullClasspath" < /dev/null 2>/dev/null | tail -1)"
case "${CP}" in /*) ;; *) echo "ERROR: could not export the services runtime classpath" >&2; exit 1 ;; esac

CREDS="$(aws configure export-credentials --profile "${PROFILE}" --format env-no-export)" ||
  { echo "ERROR: no credentials for profile ${PROFILE}; run: aws sso login --profile ${PROFILE}" >&2; exit 2; }
AKID="$(printf '%s\n' "${CREDS}" | sed -n 's/^AWS_ACCESS_KEY_ID=//p')"
SKEY="$(printf '%s\n' "${CREDS}" | sed -n 's/^AWS_SECRET_ACCESS_KEY=//p')"
STOK="$(printf '%s\n' "${CREDS}" | sed -n 's/^AWS_SESSION_TOKEN=//p')"
unset CREDS

echo "VECTOR_INGEST_START run=${RUN_ID} mode=${DRY:-real} provider=${PROVIDER} dataset=${DATASET_ID} datasetRun=${DATASET_RUN} version=${DATASET_VERSION} region=${REGION}"
set +e
env -i "HOME=${HOME}" "PATH=/usr/bin:/bin" \
  "AWS_ACCESS_KEY_ID=${AKID}" "AWS_SECRET_ACCESS_KEY=${SKEY}" "AWS_SESSION_TOKEN=${STOK}" "AWS_REGION=${REGION}" \
  "SCHOLARCHAIN_VOYAGE_API_KEY=${SCHOLARCHAIN_VOYAGE_API_KEY:-}" \
  "SCHOLARCHAIN_OPENROUTER_API_KEY=${SCHOLARCHAIN_OPENROUTER_API_KEY:-}" \
  "SCHOLARCHAIN_AWS_REGION=${REGION}" "SCHOLARCHAIN_ENVIRONMENT=dev" \
  "SCHOLARCHAIN_DATASET_ID=${DATASET_ID}" "SCHOLARCHAIN_DATASET_RUN_ID=${DATASET_RUN}" "SCHOLARCHAIN_DATASET_VERSION=${DATASET_VERSION}" \
  "SCHOLARCHAIN_RAW_BUCKET=$(pick raw)" "SCHOLARCHAIN_CURATED_BUCKET=$(pick curated)" \
  "SCHOLARCHAIN_GRAPH_BUCKET=$(pick graph)" "SCHOLARCHAIN_RAG_BUCKET=$(pick rag)" \
  "SCHOLARCHAIN_VECTOR_BUCKET=$(out vector_bucket_name)" \
  "SCHOLARCHAIN_NEPTUNE_ENDPOINT=${NEPTUNE_ENDPOINT}" "SCHOLARCHAIN_NEPTUNE_PORT=8182" \
  "SCHOLARCHAIN_EMBEDDING_MODEL_ID=voyage-4-lite" \
  "SCHOLARCHAIN_SYNTHESIS_MODEL_ID=deepseek-flash" "SCHOLARCHAIN_VERIFICATION_MODEL_ID=deepseek-flash" \
  "${JAVA_HOME}/bin/java" -cp "${CP}" dev.scholarchain.services.cli.IngestResearcherProfilesMain \
  --ingestion-run-id "${RUN_ID}" --provider "${PROVIDER}" ${DRY} "${EXTRA[@]}" 2>&1 | grep -v -i -E "x-amz-security-token|^Authorization"
rc=${PIPESTATUS[0]}
set -e
unset AKID SKEY STOK
echo "VECTOR_INGEST_EXIT=${rc}"
exit "${rc}"
