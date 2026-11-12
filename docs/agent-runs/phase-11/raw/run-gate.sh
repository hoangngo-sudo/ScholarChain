#!/usr/bin/env bash
# Phase 11 full-gate runner (orchestrator evidence capture).
# Runs the approved wrapper once on the frozen tree and records bounded evidence.
set -u
OUT="/home/mngo/projects/ScholarChain/docs/agent-runs/phase-11/raw"
mkdir -p "$OUT"
LOG="/tmp/p11-gate.log"
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
cd /home/mngo/projects/ScholarChain || exit 1

rm -f "$OUT/gate.done"
date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/gate-start.txt"
bash scripts/build/check.sh > "$LOG" 2>&1
EXIT=$?
echo "$EXIT" > "$OUT/gate-exit.txt"
date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/gate-end.txt"
wc -l < "$LOG" > "$OUT/gate-lines.txt"
sha256sum "$LOG" | awk '{print $1}' > "$OUT/gate-sha256.txt"
grep -c '^\[error\]' "$LOG" > "$OUT/gate-error-count.txt" 2>/dev/null || echo 0 > "$OUT/gate-error-count.txt"
grep -aE 'Passed: Total|Failed: Total|recorded_at=' "$LOG" > "$OUT/gate-totals.txt" 2>/dev/null || true
tail -40 "$LOG" > "$OUT/gate-tail.txt" 2>/dev/null || true
cp .github/.last-test-run "$OUT/gate-marker.txt" 2>/dev/null || true
cp .claude/.last-test-run "$OUT/gate-marker-claude.txt" 2>/dev/null || true
echo DONE > "$OUT/gate.done"
