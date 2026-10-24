#!/usr/bin/env bash
# ScholarChain Stop/SubagentStop test gate.
# Blocks completion when source changed after the recorded test marker.
# Allows completion when no source exists or no source is newer than the marker.
# Bounded continuation: after MAX_BLOCKS, records PROBE FAILED and exits 0 so the
# runner cannot loop forever. Exhaustion is a failure record, never a pass.
set -uo pipefail

event="${1:-stop}"
marker_rel="${2:-.claude/.last-test-run}"

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd -- "$script_dir/../.." && pwd)"
if git -C "$root" rev-parse --show-toplevel >/dev/null 2>&1; then
  root="$(git -C "$root" rev-parse --show-toplevel)"
fi

# $root is resolved from this script's location and, inside a Git checkout, from
# `git rev-parse --show-toplevel`. Every Git call below uses `git -C "$root"`, so
# the gate does not depend on the caller's working directory.

marker="$root/$marker_rel"
state_dir="$(dirname -- "$marker")"
mkdir -p "$state_dir" 2>/dev/null || true
count_file="$state_dir/.test-gate-${event}.count"
fail_file="$state_dir/.test-gate-${event}.failed"
max_blocks="${SCHOLARCHAIN_TEST_GATE_MAX_BLOCKS:-3}"

source_paths=("build.sbt" "project" "modules" "tests" "datasets" "infra" "experiments" "src")
existing=()
for rel in "${source_paths[@]}"; do
  if [[ -e "$root/$rel" ]]; then
    existing+=("$root/$rel")
  fi
done

if (( ${#existing[@]} == 0 )); then
  rm -f "$count_file"
  exit 0
fi

# Generated build state is not source. Rather than hard-code prune rules that
# drift from .gitignore, candidates are enumerated with
# `git ls-files --cached --others --exclude-standard`: tracked files plus
# untracked-but-not-ignored files. `.gitignore` is therefore the single source
# of truth, so target/, .bsp/, .metals/, .bloop/, .scala-build/, the test
# markers, and other ignored artifacts never enter the freshness comparison,
# while a new untracked source file still does. The pruned `find` fallback is
# used only when $root is not a readable Git work tree, so an unpacked archive
# cannot silently pass the gate.
enumerate_candidates() {
  if git -C "$root" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    git -C "$root" ls-files -z --cached --others --exclude-standard \
      -- "${source_paths[@]}" 2>/dev/null
  else
    find "${existing[@]}" -type d \
      \( -name target -o -name .bsp -o -name .metals -o -name .bloop -o -name .scala-build \) \
      -prune -o -type f -print0 2>/dev/null
  fi
}

first_newer() {
  local candidate abs
  while IFS= read -r -d '' candidate; do
    abs="$candidate"
    [[ "$abs" == "$root"/* ]] || abs="$root/$abs"
    if [[ "$abs" -nt "$marker" ]]; then
      printf '%s' "$abs"
      return 0
    fi
  done < <(enumerate_candidates)
  return 1
}

if [[ ! -f "$marker" ]]; then
  newest="(test marker missing at $marker_rel)"
else
  newest="$(first_newer || true)"
fi

if [[ -z "$newest" ]]; then
  rm -f "$count_file" "$fail_file"
  exit 0
fi

count=0
if [[ -f "$count_file" ]]; then
  count="$(cat "$count_file" 2>/dev/null || echo 0)"
fi
case "$count" in
  ''|*[!0-9]*) count=0 ;;
esac
count=$((count + 1))
printf '%s\n' "$count" > "$count_file"

if (( count > max_blocks )); then
  {
    echo "event=$event"
    echo "marker=$marker_rel"
    echo "newest_source=$newest"
    echo "blocks=$count"
    echo "status=PROBE FAILED - bounded continuation exhausted; completion is NOT verified"
  } > "$fail_file"
  echo "SCHOLARCHAIN TEST GATE EXHAUSTED after $max_blocks blocks." >&2
  echo "PROBE FAILED: completion is NOT verified. Do not report success." >&2
  echo "The failure is recorded in $fail_file. A human must review the missing test run." >&2
  exit 0
fi

{
  echo "SCHOLARCHAIN TEST GATE BLOCKED"
  echo "Source changed at or after the last recorded test run."
  echo "Event: $event"
  echo "Marker: $marker_rel"
  echo "Newest source: $newest"
  echo "Attempt: $count of $max_blocks"
  echo "Run the approved test command (for example, sbt check), then record the"
  echo "marker only through the approved test wrapper. Do not hand-edit the marker."
} >&2
exit 2
