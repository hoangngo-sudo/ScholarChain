#!/bin/sh
# datasets/scripts/validate_manifest.sh
#
# Offline, deterministic validation entry point. Wraps validate_manifest.py so
# the required command form works unchanged:
#
#   sh datasets/scripts/validate_manifest.sh
#
# It never touches the network and never writes to the repository.

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

if ! command -v python3 >/dev/null 2>&1; then
  printf 'FAIL  C00  python3 is required for offline manifest validation\n' >&2
  exit 1
fi

exec python3 "$SCRIPT_DIR/validate_manifest.py" "$@"
