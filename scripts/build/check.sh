#!/usr/bin/env bash
#
# ScholarChain approved test wrapper -- the only supported way to record the
# Stop/SubagentStop test marker.
#
# Owner: build-engineer (scripts/build/**).
#
# WHY THIS WRAPPER EXISTS
# -----------------------
# `sbt check` ends with `markTestRun`, which writes .github/.last-test-run and
# .claude/.last-test-run. sbt then flushes ~40 generated stream files under
# `*/target/streams/**` DURING ITS OWN SHUTDOWN, i.e. 10-20 ms AFTER
# `markTestRun` returned. The Stop hook (verify-tests-ran.sh) scans
# project/modules/tests/src/... with `find -newer <marker>` and does not prune
# `target/`, so a marker written inside the sbt task graph is always older than
# sbt's own last writes and the gate is structurally unsatisfiable.
#
# The sbt-side gate is NOT weakened: `markTestRun` still runs last inside
# `sbt check` and still refuses to write a marker unless every listed suite
# passed and the same-run Scala 2.12 Spark evidence is present. This wrapper
# only re-stamps both markers AFTER the sbt process has exited, so the marker
# mtime is newer than everything sbt wrote.
#
# CONTRACT
# --------
#   * no arguments (a caller can never supply a marker path)
#   * no flags, no --force, no environment bypass, no skip path
#   * toolchain is exported here, so callers need no shell setup
#   * markers are written only when `sbt check` exits 0; on failure both stale
#     markers are left exactly as they were and the script exits non-zero
#
# Usage, from anywhere:
#   bash scripts/build/check.sh
#
set -euo pipefail

readonly SELF="scripts/build/check.sh"

die() {
  printf '%s: %s\n' "$SELF" "$*" >&2
  exit 1
}

if (( $# != 0 )); then
  printf '%s: refusing %d argument(s): %s\n' "$SELF" "$#" "$*" >&2
  printf '%s: this wrapper takes no arguments and no flags (no --force, no marker path).\n' "$SELF" >&2
  exit 2
fi

# Deterministic tool output; recorded_at is always UTC (see below).
export LC_ALL=C

: "${HOME:?HOME is not set; cannot resolve the ScholarChain toolchain}"

# 1. Resolve the repository root from this script's location.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)" ||
  die "cannot resolve the script directory"
root="$(cd -- "$script_dir/../.." && pwd -P)" || die "cannot resolve the repository root"
cd -- "$root" || die "cannot enter $root"
[[ -f "$root/build.sbt" ]] || die "no build.sbt at $root; not the ScholarChain repository root"

# 2. Export the toolchain so callers need no setup, then prove it is present.
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

command -v sbt >/dev/null 2>&1 ||
  die "sbt not found on PATH (expected $HOME/.local/bin/sbt)"
[[ -d "$JAVA_HOME" ]] || die "JAVA_HOME is missing: $JAVA_HOME"
[[ -x "$JAVA_HOME/bin/java" ]] || die "no executable java under JAVA_HOME: $JAVA_HOME/bin/java"

marker_gh="$root/.github/.last-test-run"
marker_claude="$root/.claude/.last-test-run"
tmp_gh=""
tmp_claude=""

cleanup() {
  # `if` rather than `[[ … ]] && rm`: under `set -e` a false test as the trap's last command would
  # replace the script's exit status with 1.
  if [[ -n "$tmp_gh" ]]; then rm -f -- "$tmp_gh"; fi
  if [[ -n "$tmp_claude" ]]; then rm -f -- "$tmp_claude"; fi
  return 0
}
trap cleanup EXIT HUP INT TERM

# 2b. Fast static gates, run BEFORE sbt so a formatting or syntax failure
#     costs seconds, not a full test run. Any failure exits non-zero here and,
#     like an sbt failure, leaves both markers untouched. (Phase 13 P0-2.)
#
#     Terraform: `init -backend=false -lockfile=readonly` needs no AWS
#     credentials, never touches state, and refuses to change the committed
#     provider lock. On a clean checkout it downloads the pinned provider once.
command -v terraform >/dev/null 2>&1 ||
  die "terraform not found on PATH (expected $HOME/.local/bin/terraform, ~> 1.17.2)"
tf_dir="$root/infra/terraform"
printf '%s: terraform fmt -check -recursive (%s)\n' "$SELF" "$tf_dir"
terraform -chdir="$tf_dir" fmt -check -recursive ||
  die "terraform fmt -check FAILED; run: terraform -chdir=infra/terraform fmt -recursive"
printf '%s: terraform init -backend=false -lockfile=readonly\n' "$SELF"
terraform -chdir="$tf_dir" init -backend=false -lockfile=readonly -input=false -no-color > /dev/null ||
  die "terraform init -backend=false FAILED"
printf '%s: terraform validate\n' "$SELF"
terraform -chdir="$tf_dir" validate -no-color ||
  die "terraform validate FAILED"

#     Shell syntax (`bash -n`) for every repository script and every hook in
#     both control-plane path sets. Syntax only: nothing is executed.
shell_files=()
while IFS= read -r -d '' f; do shell_files+=("$f"); done < <(
  find scripts .claude/hooks .github/hooks -type f -name '*.sh' -print0 2>/dev/null | sort -z
)
(( ${#shell_files[@]} > 0 )) || die "found no shell scripts to syntax-check"
for f in "${shell_files[@]}"; do
  bash -n -- "$f" || die "bash -n FAILED: $f"
done
printf '%s: bash -n PASS for %d shell files\n' "$SELF" "${#shell_files[@]}"

# 3. Run the repository definition of done. stdin is /dev/null so the wrapper
#    can never block on an interactive sbt prompt.
printf '%s: running `sbt check` in %s (JAVA_HOME=%s)\n' "$SELF" "$root" "$JAVA_HOME"
sbt_rc=0
sbt check < /dev/null || sbt_rc=$?

# 5. Failure path: report, leave both markers untouched, exit non-zero.
if (( sbt_rc != 0 )); then
  printf '%s: `sbt check` FAILED with exit code %d.\n' "$SELF" "$sbt_rc" >&2
  printf '%s: markers left UNTOUCHED (stale markers stay stale):\n' "$SELF" >&2
  printf '  %s\n  %s\n' "$marker_gh" "$marker_claude" >&2
  exit "$sbt_rc"
fi

# 4. sbt exited 0. Collect the build inputs the marker must name. The values
#    come from the marker `markTestRun` just wrote (authoritative, produced by
#    this very run); the file parsers are fallbacks only.
field() {
  local key="$1" file="$2" value=""
  if [[ -f "$file" ]]; then
    value="$(grep -m1 -E "^${key}=" -- "$file" 2>/dev/null | sed -e "s/^${key}=//" || true)"
  fi
  printf '%s' "$value"
}

sbt_version="$(field sbt_version "$marker_gh")"
if [[ -z "$sbt_version" ]]; then
  sbt_version="$(sed -n 's/^sbt\.version=//p' project/build.properties | head -n1 || true)"
fi

scala3_line="$(field scala3_line "$marker_gh")"
if [[ -z "$scala3_line" ]]; then
  scala3_line="$(sed -n 's/^[[:space:]]*val scala3: String = "\([^"]*\)".*/\1/p' project/Dependencies.scala | head -n1 || true)"
fi

scala212_line="$(field scala212_line "$marker_gh")"
if [[ -z "$scala212_line" ]]; then
  scala212_line="$(sed -n 's/^[[:space:]]*val scala212: String = "\([^"]*\)".*/\1/p' project/Dependencies.scala | head -n1 || true)"
fi

[[ -n "$sbt_version" ]] ||
  die "cannot determine sbt_version; refusing to write a marker that does not name the build inputs"
[[ -n "$scala3_line" ]] ||
  die "cannot determine scala3_line; refusing to write a marker that does not name the build inputs"
[[ -n "$scala212_line" ]] ||
  die "cannot determine scala212_line; refusing to write a marker that does not name the build inputs"

# The timestamp is taken AFTER sbt has exited, which is the whole point: it is
# later than sbt's shutdown flush of target/streams/**.
recorded_at="$(date -u +%Y-%m-%dT%H:%M:%S.%3NZ)" ||
  die "cannot produce a UTC timestamp for recorded_at"
[[ -n "$recorded_at" ]] || die "empty recorded_at"

# Rebuild the marker body: the wrapper's own header first, then every line of
# evidence `markTestRun` recorded in this run (suite lists, project matrix,
# Spark evidence timestamp), minus the header keys re-stated here.
body="$(
  printf 'status=PASS\n'
  printf 'recorded_at=%s\n' "$recorded_at"
  printf 'sbt_version=%s\n' "$sbt_version"
  printf 'scala3_line=%s\n' "$scala3_line"
  printf 'scala212_line=%s\n' "$scala212_line"
  printf 'gate=sbt check EXIT 0 via scripts/build/check.sh\n'
  printf 'terraform_fmt=PASS\n'
  printf 'terraform_validate=PASS\n'
  printf 'shell_syntax=PASS files=%d\n' "${#shell_files[@]}"
  printf 'wrapper=%s\n' "$SELF"
  if [[ -f "$marker_gh" ]]; then
    grep -vE '^(status|recorded_at|sbt_version|scala3_line|scala212_line|gate|terraform_fmt|terraform_validate|shell_syntax)=' -- "$marker_gh" || true
  fi
)" || die "cannot assemble the marker body"
[[ -n "$body" ]] || die "assembled an empty marker body"

# Write both control-plane markers with byte-identical content. Each write is
# staged in its own directory and renamed into place, so a marker is never
# observed half-written.
write_marker() {
  local target="$1" target_dir tmp
  target_dir="$(dirname -- "$target")"
  mkdir -p -- "$target_dir" || die "cannot create $target_dir"
  tmp="$target_dir/.$(basename -- "$target").tmp.$$"
  case "$target" in
    "$marker_gh") tmp_gh="$tmp" ;;
    "$marker_claude") tmp_claude="$tmp" ;;
  esac
  printf '%s\n' "$body" > "$tmp" || die "cannot write $tmp"
  mv -f -- "$tmp" "$target" || die "cannot install $target"
  case "$target" in
    "$marker_gh") tmp_gh="" ;;
    "$marker_claude") tmp_claude="" ;;
  esac
  printf '%s: recorded %s\n' "$SELF" "$target"
}

write_marker "$marker_gh"
write_marker "$marker_claude"

printf '%s: PASS (sbt exit 0, recorded_at=%s)\n' "$SELF" "$recorded_at"
exit 0
