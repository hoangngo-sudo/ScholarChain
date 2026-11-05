#!/usr/bin/env bash
# Retained copy of the gate runner used for S6 gate run-05 and later runs.
#
# This file is kept under version-controlled docs/ so that the evidence-integrity
# claims in raw/S6-command-output.txt §7.1 are auditable: specifically the
# EXTRACTION-ANOMALY self-check and the wrapper-line pattern that was corrected
# after two runs produced an empty wrapper-lines.txt.
#
# It is a copy, not the live runner. The live runner is invoked ad hoc; this copy
# is the auditable artifact. Its SHA-256 is recorded beside it in
# gate-runner.sha256.
#
# It does NOT modify scripts/build/check.sh, and it never writes a PASS line:
# every line it records is copied out of the wrapper's own console output with
# `grep -a`.
#
# Usage: gate-runner.sh <run-id>     e.g. gate-runner.sh s6-gate-run-05
set -uo pipefail
cd /home/mngo/projects/ScholarChain || exit 90
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

run_id="${1:?usage: gate-runner.sh <run-id>}"
d="target/phase-06-spark/${run_id}"
mkdir -p "$d"

date -u +%Y-%m-%dT%H:%M:%SZ > "$d/start-utc.txt"

# Approved wrapper: no arguments, no flags.
bash scripts/build/check.sh > "$d/full-console.log" 2>&1
rc=$?

date -u +%Y-%m-%dT%H:%M:%SZ > "$d/end-utc.txt"
echo "$rc" > "$d/exit-code.txt"

# NUL-safe: the console contains NUL bytes from Spark logging, and plain grep
# reports "no match" on lines that are present.
tr -d '\000' < "$d/full-console.log" > "$d/full-console.txt"
sha256sum "$d/full-console.txt" | awk '{print $1}' > "$d/full-console.sha256"
wc -l < "$d/full-console.txt" | tr -d ' ' > "$d/full-console.lines"

grep -aE 'Passed: Total|Failed: Total' "$d/full-console.txt" > "$d/totals.txt" 2>/dev/null || true
grep -aE '^\[error\]|==> X' "$d/full-console.txt" > "$d/error-lines.txt" 2>/dev/null || true

# The wrapper's verdict line, anchored on its real prefix.
# The first two capture versions used '^(PASS|FAIL)', which never matched
# because the wrapper prefixes the verdict with 'scripts/build/check.sh: '.
grep -a 'scripts/build/check.sh: PASS' "$d/full-console.txt" > "$d/wrapper-lines.txt" 2>/dev/null || true
grep -a 'scripts/build/check.sh: FAIL' "$d/full-console.txt" >> "$d/wrapper-lines.txt" 2>/dev/null || true

grep -a 'finished:' "$d/full-console.txt" | grep -a 'Test run ' > "$d/suite-lines.txt" 2>/dev/null || true

wrapper_count=$(wc -l < "$d/wrapper-lines.txt" | tr -d ' ')
echo "$wrapper_count" > "$d/wrapper-lines.count"

for m in .github/.last-test-run .claude/.last-test-run; do
  if [ -f "$m" ]; then
    printf '%s\t%s\t%s\n' "$m" "$(stat -c %y "$m")" "$(grep -c '^status=PASS' "$m")" >> "$d/marker-after.txt"
  else
    printf '%s\tMISSING\n' "$m" >> "$d/marker-after.txt"
  fi
done

# Self-check: a passing run must have exactly one wrapper PASS line. This is the
# branch that makes an empty capture impossible to mistake for absent evidence.
if [ "$rc" -eq 0 ] && [ "$wrapper_count" -ne 1 ]; then
  echo "EXTRACTION-ANOMALY rc=0 but wrapper-lines.count=$wrapper_count" >> "$d/extraction.txt"
else
  echo "extraction ok: rc=$rc wrapper-lines.count=$wrapper_count" >> "$d/extraction.txt"
fi

echo DONE > "$d/DONE"
