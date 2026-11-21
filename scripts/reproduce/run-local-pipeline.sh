#!/usr/bin/env bash
#
# scripts/reproduce/run-local-pipeline.sh - run the bounded Hadoop -> entity
# resolution -> Spark pipeline LOCALLY on one DBLP slice and record evidence.
#
# Phase 13 P0-3. This is the declared substitute for the EMR path
# (phase-13/work-order.md §4 D-1): no job jars exist, so the three stages run
# through sbt exactly as Phases 4-6 recorded them:
#   1. hadoop/Test/runMain            ...hadoop.cli.LocalPipelineMain
#   2. entityResolution/runMain       ...entityresolution.cli.EntityResolutionMain
#   3. ++2.12.21 sparkAnalytics/Test/runMain ...spark.cli.SparkAnalyticsMain
# `Test/runMain` is required for Hadoop and Spark because both are `Provided`
# in Compile. Every path passed to sbt is absolute, because a relative path
# resolves against the module directory.
#
# It makes NO AWS calls and writes only under --out-root. Uploading outputs is
# a separate, human-run step.
#
# Evidence written to <out-root>/<run-id>/:
#   run-summary.txt   input sha256, code revision, per-stage UTC start/end,
#                     elapsed seconds, exit code, peak RSS
#   logs/<stage>.log  raw sbt output for each stage; an existing log from an
#                     earlier attempt is first renamed logs/<stage>.<UTC>.log
#   input/dblp/       the staged DBLP slice (copied, not linked)
#   hadoop/ er/ spark/  stage outputs
#
# Requires: JDK 17 at $HOME/.local/share/scholarchain/toolchain/jdk17, sbt on
#           PATH, GNU time (/usr/bin/time), sha256sum, git
#
# Usage:
#   scripts/reproduce/run-local-pipeline.sh --dblp-file PATH --run-id ID \
#     --snapshot-id ID --snapshot-date YYYY-MM-DD [options]
#
#   --dblp-file PATH       DBLP XML slice (see datasets/scripts/slice_dblp_dump.py)
#   --run-id ID            run identifier; [A-Za-z0-9._-] only
#   --snapshot-id ID       source snapshot identifier recorded in provenance
#   --snapshot-date DATE   source snapshot date, YYYY-MM-DD
#   --out-root DIR         default: <repo>/target/local-pipeline
#   --external-dir DIR     dir holding openalex/ orcid/ crossref/ opencitations/
#                          (default: <repo>/target/phase-06-input); each subdir
#                          is passed only if it exists
#   --start-year Y         Spark window start (default 1900)
#   --end-year Y           Spark window end (default 2026)
#   --reducers N           default 2
#   --max-block-size N     default 64
#   --max-author-team-size N  default 100
#   --max-pairs-per-work N    default 50000
#   --er-heap SIZE         heap for the forked entity-resolution JVM (default 10g)
#   --spark-heap SIZE      heap for the forked Spark JVM, i.e. the local driver (default 16g)
#   --from-stage STAGE     er|spark: resume an existing run directory, reusing
#                          the earlier stages' outputs (recorded in the summary)
#
# Exit: 0 when all three stages exit 0; otherwise the failing stage's code,
#       with later stages not started. 2 on usage error.

set -euo pipefail

readonly MARKER_START="LOCAL_PIPELINE_START"
readonly MARKER_EXIT="LOCAL_PIPELINE_EXIT"

usage() { sed -n '2,54p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

finish() {
  local rc=$?
  echo "${MARKER_EXIT}=${rc}"
  exit "${rc}"
}
trap finish EXIT

die_usage() { echo "ERROR: $*" >&2; exit 2; }

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)"
DBLP_FILE=""; RUN_ID=""; SNAPSHOT_ID=""; SNAPSHOT_DATE=""
OUT_ROOT="${ROOT}/target/local-pipeline"
EXTERNAL_DIR="${ROOT}/target/phase-06-input"
START_YEAR=1900; END_YEAR=2026
REDUCERS=2; MAX_BLOCK=64; MAX_TEAM=100; MAX_PAIRS=50000
ER_HEAP=10g; SPARK_HEAP=16g; FROM_STAGE=hadoop

need() { [ "$1" -ge 2 ] || die_usage "$2 needs a value"; }
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dblp-file)      need "$#" "$1"; DBLP_FILE="$2"; shift 2 ;;
    --run-id)         need "$#" "$1"; RUN_ID="$2"; shift 2 ;;
    --snapshot-id)    need "$#" "$1"; SNAPSHOT_ID="$2"; shift 2 ;;
    --snapshot-date)  need "$#" "$1"; SNAPSHOT_DATE="$2"; shift 2 ;;
    --out-root)       need "$#" "$1"; OUT_ROOT="$2"; shift 2 ;;
    --external-dir)   need "$#" "$1"; EXTERNAL_DIR="$2"; shift 2 ;;
    --start-year)     need "$#" "$1"; START_YEAR="$2"; shift 2 ;;
    --end-year)       need "$#" "$1"; END_YEAR="$2"; shift 2 ;;
    --reducers)       need "$#" "$1"; REDUCERS="$2"; shift 2 ;;
    --max-block-size) need "$#" "$1"; MAX_BLOCK="$2"; shift 2 ;;
    --max-author-team-size) need "$#" "$1"; MAX_TEAM="$2"; shift 2 ;;
    --max-pairs-per-work)   need "$#" "$1"; MAX_PAIRS="$2"; shift 2 ;;
    --er-heap)        need "$#" "$1"; ER_HEAP="$2"; shift 2 ;;
    --spark-heap)     need "$#" "$1"; SPARK_HEAP="$2"; shift 2 ;;
    --from-stage)     need "$#" "$1"; FROM_STAGE="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) die_usage "unknown argument: $1" ;;
  esac
done

[ -n "${DBLP_FILE}" ] && [ -f "${DBLP_FILE}" ] || die_usage "--dblp-file must name an existing file"
[[ "${RUN_ID}" =~ ^[A-Za-z0-9._-]+$ ]] || die_usage "--run-id must match [A-Za-z0-9._-]+"
[[ "${SNAPSHOT_ID}" =~ ^[A-Za-z0-9._-]+$ ]] || die_usage "--snapshot-id must match [A-Za-z0-9._-]+"
[[ "${ER_HEAP}" =~ ^[0-9]+[gGmM]$ ]] || die_usage "--er-heap must look like 10g or 8192m"
[[ "${SPARK_HEAP}" =~ ^[0-9]+[gGmM]$ ]] || die_usage "--spark-heap must look like 16g or 8192m"
case "${FROM_STAGE}" in hadoop|er|spark) ;; *) die_usage "--from-stage must be hadoop, er or spark" ;; esac
[[ "${SNAPSHOT_DATE}" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || die_usage "--snapshot-date must be YYYY-MM-DD"
for n in "${START_YEAR}" "${END_YEAR}" "${REDUCERS}" "${MAX_BLOCK}" "${MAX_TEAM}" "${MAX_PAIRS}"; do
  [[ "${n}" =~ ^[0-9]+$ ]] || die_usage "numeric option is not an integer: ${n}"
done

export JAVA_HOME="${HOME}/.local/share/scholarchain/toolchain/jdk17"
export PATH="${JAVA_HOME}/bin:${HOME}/.local/bin:${PATH}"
command -v sbt >/dev/null 2>&1 || die_usage "sbt not found on PATH"
[ -x /usr/bin/time ] || die_usage "GNU time not found at /usr/bin/time"

mkdir -p "${OUT_ROOT}"
OUT_ROOT="$(cd -- "${OUT_ROOT}" && pwd -P)"
RUN_DIR="${OUT_ROOT}/${RUN_ID}"
SUMMARY="${RUN_DIR}/run-summary.txt"
INPUT_COPY="${RUN_DIR}/input/dblp/$(basename -- "${DBLP_FILE}")"
if [ "${FROM_STAGE}" = "hadoop" ]; then
  [ ! -e "${RUN_DIR}" ] || die_usage "run directory already exists, refusing to overwrite: ${RUN_DIR}"
  mkdir -p "${RUN_DIR}/input/dblp" "${RUN_DIR}/logs"
  cp -- "${DBLP_FILE}" "${RUN_DIR}/input/dblp/"
else
  [ -f "${SUMMARY}" ] && [ -f "${INPUT_COPY}" ] || die_usage "--from-stage ${FROM_STAGE} needs an existing run with ${INPUT_COPY}"
  cmp -s -- "${DBLP_FILE}" "${INPUT_COPY}" || die_usage "--dblp-file differs from the input staged in ${RUN_DIR}"
  mv -- "${SUMMARY}" "${SUMMARY}.attempt-$(date -u +%Y%m%dT%H%M%SZ)"
fi
echo "${MARKER_START}"
INPUT_SHA="$(sha256sum "${INPUT_COPY}" | cut -d' ' -f1)"
REV="$(git -C "${ROOT}" rev-parse HEAD)"
[ -z "$(git -C "${ROOT}" status --porcelain --untracked-files=no)" ] || REV="${REV}+uncommitted"
RETRIEVED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

{
  echo "run_id=${RUN_ID}"
  echo "from_stage=${FROM_STAGE}"
  echo "started_utc=${RETRIEVED_AT}"
  echo "host_cpus=$(nproc)"
  echo "host_mem_kb=$(awk '/MemTotal/ {print $2}' /proc/meminfo)"
  echo "environment=local (WSL2, sbt-forked JVMs); NOT EMR"
  echo "code_revision=${REV}"
  echo "input_file=${INPUT_COPY}"
  echo "input_bytes=$(stat -c %s "${INPUT_COPY}")"
  echo "input_sha256=${INPUT_SHA}"
  echo "snapshot_id=${SNAPSHOT_ID}"
  echo "snapshot_date=${SNAPSHOT_DATE}"
  echo "spark_window=${START_YEAR}-${END_YEAR}"
  echo "bounds=reducers:${REDUCERS} max_block_size:${MAX_BLOCK} max_author_team_size:${MAX_TEAM} max_pairs_per_work:${MAX_PAIRS}"
} > "${SUMMARY}"

# stage NAME SBT_ARGS... : run sbt under GNU time, record timing, stop on failure.
stage() {
  local name="$1"; shift
  local log="${RUN_DIR}/logs/${name}.log" tfile="${RUN_DIR}/logs/${name}.time"
  local start end start_s end_s rc
  start="$(date -u +%Y-%m-%dT%H:%M:%SZ)"; start_s="$(date +%s)"
  # Keep any earlier attempt's raw evidence: a resumed run (--from-stage)
  # must never overwrite a previous log or timing file.
  local stamp; stamp="$(date -u +%Y%m%dT%H%M%SZ)"
  [ -e "${log}" ] && mv -- "${log}" "${RUN_DIR}/logs/${name}.${stamp}.log"
  [ -e "${tfile}" ] && mv -- "${tfile}" "${RUN_DIR}/logs/${name}.${stamp}.time"
  echo "STAGE ${name} start=${start}"
  set +e
  /usr/bin/time -f "%e %M" -o "${tfile}" sbt -Dsbt.log.noformat=true "$@" < /dev/null > "${log}" 2>&1
  rc=$?
  set -e
  end="$(date -u +%Y-%m-%dT%H:%M:%SZ)"; end_s="$(date +%s)"
  local rss; rss="$(tail -1 "${tfile}" 2>/dev/null | awk '{print $2}')"; rss="${rss:-unknown}"
  echo "stage_${name}=rc:${rc} start:${start} end:${end} elapsed_s:$((end_s - start_s)) peak_rss_kb:${rss}" >> "${SUMMARY}"
  echo "STAGE ${name} rc=${rc} elapsed_s=$((end_s - start_s)) peak_rss_kb=${rss} log=${log}"
  if [ "${rc}" -ne 0 ]; then
    echo "STAGE ${name} FAILED; last log lines:" >&2
    tail -20 "${log}" >&2
    echo "finished_utc=${end}" >> "${SUMMARY}"
    echo "status=FAILED stage=${name}" >> "${SUMMARY}"
    exit "${rc}"
  fi
}

# Stage 1: Hadoop MapReduce (LocalJobRunner).
EXT_ARGS=""
for src in openalex orcid crossref opencitations; do
  [ -d "${EXTERNAL_DIR}/${src}" ] && EXT_ARGS="${EXT_ARGS} --${src} ${EXTERNAL_DIR}/${src}"
done
echo "external_sources=${EXT_ARGS:- none}" >> "${SUMMARY}"
if [ "${FROM_STAGE}" = "hadoop" ]; then
stage hadoop "hadoop/Test/runMain dev.scholarchain.hadoop.cli.LocalPipelineMain \
--output-base ${RUN_DIR}/hadoop --run-id ${RUN_ID} --snapshot-id ${SNAPSHOT_ID} \
--snapshot-date ${SNAPSHOT_DATE} --retrieved-at ${RETRIEVED_AT} --transform-version phase-4/1 \
--dblp ${RUN_DIR}/input/dblp${EXT_ARGS} --reducers ${REDUCERS} --max-block-size ${MAX_BLOCK} \
--max-author-team-size ${MAX_TEAM} --max-pairs-per-work ${MAX_PAIRS}"
fi
grep -E '^\[info\] (JOB|PIPELINE) ' "${RUN_DIR}/logs/hadoop.log" | sed 's/^\[info\] /hadoop_/' >> "${SUMMARY}" || true
grep -q '^\[info\] PIPELINE status=OK' "${RUN_DIR}/logs/hadoop.log" ||
  { echo "ERROR: hadoop log has no 'PIPELINE status=OK' line" >&2; echo "status=FAILED stage=hadoop-verify" >> "${SUMMARY}"; exit 1; }

EXPORT_BASE="${RUN_DIR}/hadoop/${RUN_ID}/${SNAPSHOT_ID}"
[ -d "${EXPORT_BASE}/export" ] || { echo "ERROR: Hadoop export not found at ${EXPORT_BASE}/export" >&2; exit 1; }

# Stage 2: entity resolution.
ER_DIR="${RUN_DIR}/er"
MANIFEST="${RUN_DIR}/er-run-manifest.json"
printf '{\n  "decidedAtUtc": "%s",\n  "pipelineRunId": "%s",\n  "snapshotId": "%s",\n  "snapshotDate": "%s",\n  "transformVersion": "er/1"\n}\n' \
  "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "${RUN_ID}-er" "${SNAPSHOT_ID}" "${SNAPSHOT_DATE}" > "${MANIFEST}"
LICENSES="${ROOT}/datasets/licenses/dblp.md,${ROOT}/datasets/licenses/openalex.md,${ROOT}/datasets/licenses/orcid.md,${ROOT}/datasets/licenses/crossref.md,${ROOT}/datasets/licenses/opencitations.md"
# ER is forked with an explicit heap. Unforked, it ran inside sbt's JVM, hit
# OutOfMemoryError on a background thread, and sbt still exited 0. The forked
# JVM returns non-zero on an uncaught error. These are session-only `set`
# commands; build.sbt is not changed.
if [ "${FROM_STAGE}" != "spark" ]; then
stage er "set entityResolution / Compile / run / fork := true" \
  "set entityResolution / Compile / run / javaOptions += \"-Xmx${ER_HEAP}\"" \
  "entityResolution/runMain dev.scholarchain.entityresolution.cli.EntityResolutionMain \
--export-base ${EXPORT_BASE} --output-base ${ER_DIR} --run-manifest ${MANIFEST} \
--dataset-license ${LICENSES} --code-revision ${REV}"
fi
echo "er_heap=${ER_HEAP}" >> "${SUMMARY}"
for rel in identity-cluster; do
  ls "${ER_DIR}/${rel}"/part-* >/dev/null 2>&1 ||
    { echo "ERROR: entity resolution wrote no ${ER_DIR}/${rel}/part-* despite exit 0" >&2; echo "status=FAILED stage=er-verify" >> "${SUMMARY}"; exit 1; }
done

# Stage 3: Spark graph analytics (Scala 2.12).
# Spark already forks (Test / fork := true in build.sbt) and inherits
# Test / javaOptions; in local mode that JVM is the driver, so its heap is the
# Spark memory. Session-only `set`; build.sbt is unchanged.
echo "spark_heap=${SPARK_HEAP}" >> "${SUMMARY}"
if [ "${FROM_STAGE}" = "spark" ] && [ -e "${RUN_DIR}/spark" ]; then
  mv -- "${RUN_DIR}/spark" "${RUN_DIR}/spark.failed-$(date -u +%Y%m%dT%H%M%SZ)"
fi
stage spark "++2.12.21" "set sparkAnalytics / Test / javaOptions += \"-Xmx${SPARK_HEAP}\"" "sparkAnalytics/Test/runMain dev.scholarchain.spark.cli.SparkAnalyticsMain \
--export ${EXPORT_BASE}/export --decisions ${ER_DIR} --out ${RUN_DIR}/spark --run-id ${RUN_ID} \
--start-year ${START_YEAR} --end-year ${END_YEAR}"

echo "finished_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)" >> "${SUMMARY}"
echo "status=OK" >> "${SUMMARY}"
echo "LOCAL_PIPELINE_SUMMARY=${SUMMARY}"
