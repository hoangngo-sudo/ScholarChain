#!/usr/bin/env bash
# Rebuild every Phase 16 derived table from the frozen raw run.
#
# Usage:
#   bash experiments/evaluation/regenerate.sh --run-id <run-id>
#
# It does not call the API and does not touch experiments/evaluation/raw/.
# The benchmark labels are re-derived and compared with the committed file
# first, so a table cannot be rebuilt against a benchmark that drifted.

set -euo pipefail

RUN_ID=""
while [ $# -gt 0 ]; do
  case "$1" in
    --run-id)
      RUN_ID="${2:-}"
      shift 2
      ;;
    *)
      echo "usage: bash experiments/evaluation/regenerate.sh --run-id <run-id>" >&2
      exit 2
      ;;
  esac
done

if [ -z "$RUN_ID" ]; then
  echo "usage: bash experiments/evaluation/regenerate.sh --run-id <run-id>" >&2
  exit 2
fi

cd "$(git rev-parse --show-toplevel)"

echo "REGENERATE verifying benchmark labels"
python3 -I experiments/evaluation/build_benchmark.py --check

echo "REGENERATE scoring raw run $RUN_ID"
python3 -I experiments/evaluation/score.py --run-id "$RUN_ID"

for script in entity_resolution graph_correctness performance factory_metrics reproducibility \
              retrieval_modes; do
  echo "REGENERATE derive/$script.py"
  python3 -I "experiments/evaluation/derive/$script.py" --run-id "$RUN_ID"
done

echo "REGENERATE manifest"
RUN_ARGS=()
for RUN_DIR in experiments/evaluation/raw/phase16-eval-*/; do
  [ -f "${RUN_DIR}RUN-STATUS.json" ] || continue
  RUN_ARGS+=(--run-id "$(basename "$RUN_DIR")")
done
python3 -I experiments/evaluation/write_manifest.py "${RUN_ARGS[@]}"

echo "REGENERATE done run=$RUN_ID"
