#!/usr/bin/env bash
#
# scripts/deploy/upload-export.sh - upload one Spark export's NDJSON relations
# to the RAG bucket in the layout the runtime=aws read ports expect.
#
# Layout (RelationSource / S3BlobStore.list / StorageKeys):
#   s3://<bucket>/<prefix-root>/<dataset>/<tableName>/run=<runId>/v=<version>/<part>.ndjson
# <tableName> comes from the export's own manifests/s3/*.csv (for example
# researcher-nodes-all, community-membership-resolved-only), so the relation
# names are exactly the ones Spark exported.
#
# HUMAN GATE: --confirm writes to S3. Without it the script is a dry run that
# prints every planned key and the totals and touches nothing. Agents may run
# the dry run only.
#
# Requires: awscli v2 (only with --confirm), sha256sum
#
# Usage:
#   scripts/deploy/upload-export.sh --export DIR --bucket NAME --dataset ID \
#     --run-id ID --version V [--prefix-root semantic-context] [--profile P] \
#     [--region us-east-2] [--evidence FILE] [--confirm]
#
# Exit: 0 on success (or a clean dry run), 1 on an upload failure, 2 on usage
#       error.

set -euo pipefail

readonly MARKER_START="UPLOAD_EXPORT_START"
readonly MARKER_EXIT="UPLOAD_EXPORT_EXIT"

usage() { sed -n '2,27p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }
finish() { local rc=$?; echo "${MARKER_EXIT}=${rc}"; exit "${rc}"; }
trap finish EXIT
die_usage() { echo "ERROR: $*" >&2; exit 2; }

EXPORT=""; BUCKET=""; DATASET=""; RUN_ID=""; VERSION=""
PREFIX_ROOT="semantic-context"; PROFILE=""; REGION="us-east-2"; EVIDENCE=""; CONFIRM=0
need() { [ "$1" -ge 2 ] || die_usage "$2 needs a value"; }
while [ "$#" -gt 0 ]; do
  case "$1" in
    --export)      need "$#" "$1"; EXPORT="$2"; shift 2 ;;
    --bucket)      need "$#" "$1"; BUCKET="$2"; shift 2 ;;
    --dataset)     need "$#" "$1"; DATASET="$2"; shift 2 ;;
    --run-id)      need "$#" "$1"; RUN_ID="$2"; shift 2 ;;
    --version)     need "$#" "$1"; VERSION="$2"; shift 2 ;;
    --prefix-root) need "$#" "$1"; PREFIX_ROOT="$2"; shift 2 ;;
    --profile)     need "$#" "$1"; PROFILE="$2"; shift 2 ;;
    --region)      need "$#" "$1"; REGION="$2"; shift 2 ;;
    --evidence)    need "$#" "$1"; EVIDENCE="$2"; shift 2 ;;
    --confirm)     CONFIRM=1; shift ;;
    -h|--help)     usage; exit 0 ;;
    *) die_usage "unknown argument: $1" ;;
  esac
done

seg='^[A-Za-z0-9._=-]+$'
[ -d "${EXPORT}" ] || die_usage "--export must be a Spark export directory"
MANIFEST="$(ls "${EXPORT}"/manifests/s3/part-*.csv 2>/dev/null | head -1 || true)"
[ -n "${MANIFEST}" ] || die_usage "no manifests/s3/part-*.csv under ${EXPORT}"
[[ "${BUCKET}" =~ ^[a-z0-9.-]{3,63}$ ]] || die_usage "--bucket is not a valid bucket name"
for pair in "dataset:${DATASET}" "run-id:${RUN_ID}" "version:${VERSION}"; do
  [[ "${pair#*:}" =~ ${seg} ]] || die_usage "--${pair%%:*} must match ${seg}"
done
[ "$(printf '%s' "${VERSION}" | tr '[:upper:]' '[:lower:]')" != "latest" ] || die_usage "--version may not be 'latest'"
[[ "${PREFIX_ROOT}" =~ ^[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*$ ]] || die_usage "--prefix-root is not a valid prefix path"
AWS_ARGS=(--region "${REGION}")
[ -n "${PROFILE}" ] && AWS_ARGS+=(--profile "${PROFILE}")
if [ "${CONFIRM}" -eq 1 ]; then command -v aws >/dev/null 2>&1 || die_usage "aws CLI not found"; fi

echo "${MARKER_START}"
echo "mode=$([ "${CONFIRM}" -eq 1 ] && echo UPLOAD || echo DRY-RUN)"
echo "target=s3://${BUCKET}/${PREFIX_ROOT}/${DATASET}/<tableName>/run=${RUN_ID}/v=${VERSION}/"
echo "manifest=${MANIFEST}"

TOTAL_FILES=0; TOTAL_BYTES=0; TABLES=0
LISTING="$(mktemp)"; trap 'rm -f "${LISTING}"; finish' EXIT
# manifests/s3 columns: tableName,prefix,rowCount,fileCount,loadState,policyVersion
while IFS=, read -r table prefix rows _files _state _policy; do
  [ "${table}" = "tableName" ] && continue
  [[ "${table}" =~ ${seg} ]] || { echo "ERROR: manifest table name not a valid segment: ${table}" >&2; exit 1; }
  # The manifest records the Spark run's absolute path; resolve it under --export
  # so the export can be moved without editing the manifest.
  rel="${prefix#*/spark/export/}"
  dir="${EXPORT}/${rel}"
  [ -d "${dir}" ] || { echo "ERROR: ${table}: directory not found: ${dir}" >&2; exit 1; }
  n=0
  for f in "${dir}"/*.ndjson; do
    [ -e "${f}" ] || continue
    name="$(basename -- "${f}")"
    key="${PREFIX_ROOT}/${DATASET}/${table}/run=${RUN_ID}/v=${VERSION}/${name}"
    bytes="$(stat -c %s "${f}")"
    printf '%s %s %s %s\n' "$(sha256sum "${f}" | cut -d' ' -f1)" "${bytes}" "${key}" "${f}" >> "${LISTING}"
    n=$((n + 1)); TOTAL_BYTES=$((TOTAL_BYTES + bytes))
  done
  [ "${n}" -gt 0 ] || { echo "ERROR: ${table}: no .ndjson files in ${dir}" >&2; exit 1; }
  echo "TABLE ${table} rows=${rows} files=${n}"
  TOTAL_FILES=$((TOTAL_FILES + n)); TABLES=$((TABLES + 1))
done < "${MANIFEST}"
echo "PLAN tables=${TABLES} files=${TOTAL_FILES} bytes=${TOTAL_BYTES}"

if [ -n "${EVIDENCE}" ]; then
  { echo "# sha256 bytes key source"; cat "${LISTING}"; } > "${EVIDENCE}"
  echo "evidence=${EVIDENCE}"
fi

if [ "${CONFIRM}" -ne 1 ]; then
  echo "DRY-RUN: nothing uploaded; re-run with --confirm to upload"
  exit 0
fi

UPLOADED=0
while read -r sum _bytes key src; do
  # Upload, recording the content hash as object metadata. One attempt each:
  # a failure stops the run rather than retrying a write.
  timeout 300 aws s3api put-object "${AWS_ARGS[@]}" --bucket "${BUCKET}" --key "${key}" \
    --body "${src}" --content-type application/x-ndjson --metadata "sha256=${sum}" > /dev/null ||
    { echo "UPLOAD FAILED key=${key}" >&2; exit 1; }
  UPLOADED=$((UPLOADED + 1))
done < "${LISTING}"
echo "UPLOADED files=${UPLOADED}"
