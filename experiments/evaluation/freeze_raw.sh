#!/usr/bin/env bash
# Make a Phase 16 raw run read-only. Raw output is frozen before any conclusion
# is written and never modified afterwards.
#
# Usage:
#   bash experiments/evaluation/freeze_raw.sh --run-id <run-id>

set -euo pipefail

RUN_ID=""
while [ $# -gt 0 ]; do
  case "$1" in
    --run-id)
      RUN_ID="${2:-}"
      shift 2
      ;;
    *)
      echo "usage: bash experiments/evaluation/freeze_raw.sh --run-id <run-id>" >&2
      exit 2
      ;;
  esac
done

if [ -z "$RUN_ID" ]; then
  echo "usage: bash experiments/evaluation/freeze_raw.sh --run-id <run-id>" >&2
  exit 2
fi

cd "$(git rev-parse --show-toplevel)"
RUN_DIR="experiments/evaluation/raw/$RUN_ID"

if [ ! -d "$RUN_DIR" ]; then
  echo "ERROR raw run directory does not exist: $RUN_DIR" >&2
  exit 2
fi

find "$RUN_DIR" -type f -exec chmod a-w {} +
find "$RUN_DIR" -type d -exec chmod a-w {} +
echo "FROZEN $RUN_DIR files=$(find "$RUN_DIR" -type f | wc -l)"
