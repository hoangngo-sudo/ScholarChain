#!/usr/bin/env bash
#
# scripts/build/archive-evidence.sh - gather the run evidence into one
# versioned, checksummed directory (Phase 13 P1-4).
#
# Copies, never moves, into <out-root>/<UTC>-<shortsha>/:
#   markers/        .claude/.last-test-run and .github/.last-test-run (gate results)
#   agent-runs/     docs/agent-runs/phase-12..15 records (markdown and raw/)
#   pipeline/       every target/phase-15-runs/<run>/run-summary.txt*, spark/run-report.md
#                   and spark/export/manifests/ (the per-run evidence the runner wrote)
#   plans/          any infra/terraform/*.tfplan plus its sha256 (plan.sh output)
#   images/         local image ids for the runner image tags present in Docker
#   aws/            (only with --with-aws, READ-ONLY calls) ECR image digests and the
#                   ECS service's current task definition and deployments
#   MANIFEST.sha256 sha256 of every file above, relative paths, sorted
#   ARCHIVE.txt     commit, dirty flag, UTC time, host, what was and was not included
#
# The default <out-root> is target/evidence (git-ignored). Nothing is uploaded:
# --s3-prefix is deliberately not implemented, because an upload is an AWS write
# and stays a human step.
#
# Usage: scripts/build/archive-evidence.sh [--out-root DIR] [--with-aws] [--profile P] [--region R]
#
# Exit: 0 on success, 1 on a copy or checksum failure, 2 on usage error.

set -euo pipefail

readonly MARKER_START="ARCHIVE_EVIDENCE_START"
readonly MARKER_EXIT="ARCHIVE_EVIDENCE_EXIT"
finish() { local rc=$?; echo "${MARKER_EXIT}=${rc}"; exit "${rc}"; }
trap finish EXIT

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)"
OUT_ROOT="${ROOT}/target/evidence"; WITH_AWS=0; PROFILE=""; REGION="us-east-2"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --out-root) [ "$#" -ge 2 ] || { echo "ERROR: --out-root needs a value" >&2; exit 2; }; OUT_ROOT="$2"; shift 2 ;;
    --with-aws) WITH_AWS=1; shift ;;
    --profile)  [ "$#" -ge 2 ] || { echo "ERROR: --profile needs a value" >&2; exit 2; }; PROFILE="$2"; shift 2 ;;
    --region)   [ "$#" -ge 2 ] || { echo "ERROR: --region needs a value" >&2; exit 2; }; REGION="$2"; shift 2 ;;
    -h|--help)  sed -n '2,26p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done
cd -- "${ROOT}"
command -v sha256sum >/dev/null 2>&1 || { echo "ERROR: sha256sum not found" >&2; exit 2; }

SHA="$(git rev-parse --short=7 HEAD)"
DIRTY="no"; [ -z "$(git status --porcelain --untracked-files=no)" ] || DIRTY="yes"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
DEST="${OUT_ROOT}/${STAMP}-${SHA}"
[ ! -e "${DEST}" ] || { echo "ERROR: ${DEST} already exists" >&2; exit 2; }
mkdir -p "${DEST}"
echo "${MARKER_START}"
echo "DEST ${DEST}"

INCLUDED=(); MISSING=()
copy_into() { # copy_into SUBDIR PATH...
  local sub="$1"; shift
  local p
  for p in "$@"; do
    if [ -e "${p}" ]; then
      mkdir -p "${DEST}/${sub}/$(dirname -- "${p}")"
      cp -R -- "${p}" "${DEST}/${sub}/$(dirname -- "${p}")/"
      INCLUDED+=("${sub}: ${p}")
    else
      MISSING+=("${sub}: ${p}")
    fi
  done
}

copy_into markers .claude/.last-test-run .github/.last-test-run
for d in docs/agent-runs/phase-12 docs/agent-runs/phase-13 docs/agent-runs/phase-14 docs/agent-runs/phase-15; do
  copy_into agent-runs "${d}"
done
shopt -s nullglob
for run in target/phase-15-runs/*/; do
  run="${run%/}"
  copy_into pipeline "${run}"/run-summary.txt* "${run}/spark/run-report.md" "${run}/spark/export/manifests"
done
for plan in infra/terraform/*.tfplan; do
  copy_into plans "${plan}"
  sha256sum "${plan}" > "${DEST}/plans/$(basename -- "${plan}").sha256"
done
shopt -u nullglob

mkdir -p "${DEST}/images"
if command -v docker >/dev/null 2>&1; then
  docker image ls --format '{{.Repository}}:{{.Tag}} {{.ID}} {{.CreatedAt}}' 2>/dev/null |
    grep -E '^[^ ]*scholarchain-dev-runner:' > "${DEST}/images/local-images.txt" || true
fi

if [ "${WITH_AWS}" -eq 1 ]; then
  command -v aws >/dev/null 2>&1 || { echo "ERROR: --with-aws needs the aws CLI" >&2; exit 2; }
  AWS_ARGS=(--region "${REGION}")
  [ -n "${PROFILE}" ] && AWS_ARGS+=(--profile "${PROFILE}")
  mkdir -p "${DEST}/aws"
  # Read-only calls only.
  timeout 60 aws ecr describe-images "${AWS_ARGS[@]}" --repository-name scholarchain-dev-runner \
    --query 'imageDetails[].[imageTags[0],imageDigest,imagePushedAt]' --output text > "${DEST}/aws/ecr-images.txt" ||
    echo "ecr describe-images failed" > "${DEST}/aws/ecr-images.txt"
  timeout 60 aws ecs describe-services "${AWS_ARGS[@]}" --cluster scholarchain-dev-cluster --services scholarchain-dev-runner \
    --query 'services[0].{taskDefinition:taskDefinition,running:runningCount,deployments:deployments[].[taskDefinition,rolloutState,runningCount]}' \
    --output json > "${DEST}/aws/ecs-service.json" ||
    echo "ecs describe-services failed" > "${DEST}/aws/ecs-service.json"
fi

{
  echo "commit=${SHA}"
  echo "commit_subject=$(git log -1 --format=%s)"
  echo "tracked_tree_dirty=${DIRTY}"
  echo "archived_utc=${STAMP}"
  echo "host=$(uname -srm)"
  echo "with_aws=${WITH_AWS}"
  echo "## included"; printf '%s\n' "${INCLUDED[@]}"
  echo "## not present (recorded, not an error)"; printf '%s\n' "${MISSING[@]:-none}"
} > "${DEST}/ARCHIVE.txt"

( cd "${DEST}" && find . -type f ! -name MANIFEST.sha256 -print0 | sort -z | xargs -0 sha256sum > MANIFEST.sha256 )
( cd "${DEST}" && sha256sum --quiet -c MANIFEST.sha256 ) || { echo "ERROR: manifest verification failed" >&2; exit 1; }
echo "ARCHIVE files=$(wc -l < "${DEST}/MANIFEST.sha256") bytes=$(du -sb "${DEST}" | cut -f1) manifest_sha256=$(sha256sum "${DEST}/MANIFEST.sha256" | cut -d' ' -f1)"
