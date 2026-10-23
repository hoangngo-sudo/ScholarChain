#!/usr/bin/env bash
# ScholarChain PostToolUse Scala formatter.
# Exits 0 harmlessly when no Scala file changed or no formatter is installed.
set -uo pipefail

payload="$(cat 2>/dev/null || true)"
export SCHOLARCHAIN_HOOK_PAYLOAD="$payload"

changed="$(python3 - <<'PY'
import json
import os
import sys

try:
    data = json.loads(os.environ.get("SCHOLARCHAIN_HOOK_PAYLOAD", "") or "{}")
except Exception:
    sys.exit(0)
if not isinstance(data, dict):
    sys.exit(0)

tool = str(data.get("tool_name") or data.get("toolName") or data.get("tool") or "").lower()
tool_input = data.get("tool_input") or data.get("toolInput") or data.get("input") or {}
if not isinstance(tool_input, dict):
    tool_input = {}
path = str(
    tool_input.get("file_path")
    or tool_input.get("filePath")
    or tool_input.get("path")
    or ""
)
if tool in {"edit", "write", "multiedit", "notebookedit", "apply_patch", "create_file"}:
    if path.endswith(".scala"):
        print(path)
PY
)"

if [[ -z "$changed" ]]; then
  exit 0
fi

changed="$(printf '%s\n' "$changed" | head -n 1)"

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd -- "$script_dir/../.." && pwd)"
if git -C "$root" rev-parse --show-toplevel >/dev/null 2>&1; then
  root="$(git -C "$root" rev-parse --show-toplevel)"
fi

case "$changed" in
  /*) target="$changed" ;;
  *) target="$root/$changed" ;;
esac

if [[ ! -f "$target" ]]; then
  exit 0
fi

if command -v scalafmt >/dev/null 2>&1; then
  if ! (cd "$root" && scalafmt --non-interactive "$target"); then
    echo "SCHOLARCHAIN FORMAT WARNING: scalafmt failed for $target; fix formatting before reporting completion." >&2
  fi
elif command -v sbt >/dev/null 2>&1; then
  if ! (cd "$root" && sbt -batch scalafmt); then
    echo "SCHOLARCHAIN FORMAT WARNING: sbt scalafmt failed; fix formatting before reporting completion." >&2
  fi
else
  echo "SCHOLARCHAIN FORMAT: scalafmt/sbt not installed; Scala formatting skipped. Phase 2 installs the toolchain." >&2
fi

exit 0
