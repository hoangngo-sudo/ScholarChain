# Phase 11 raw evidence

Bounded evidence for the Phase 11 full gate and focused tests. Large raw logs are **not** committed;
the full `check.sh` console lives at `/tmp/p11-gate.log` during the run and is summarised here by
SHA-256, line count and totals.

| File | Contents |
|---|---|
| `run-gate.sh` | The detached gate runner (runs `bash scripts/build/check.sh` once on the frozen tree). |
| `gate-start.txt` / `gate-end.txt` | UTC start/end timestamps. |
| `gate-exit.txt` | Exit code of `check.sh`. |
| `gate-error-count.txt` | Count of `^[error]` lines. |
| `gate-lines.txt` | Line count of the full log. |
| `gate-sha256.txt` | SHA-256 of the full log. |
| `gate-totals.txt` | `Passed: Total` / `Failed: Total` / `recorded_at=` lines. |
| `gate-tail.txt` | Last 40 log lines. |
| `gate-marker.txt` / `gate-marker-claude.txt` | Copied `.github/.last-test-run` and `.claude/.last-test-run`. |
| `gate.done` | Present only after the runner finished all captures. |
| `focused-test-reports/` | XML reports for the 16 Phase 11 tests (proves the focused run). |

Freshness is checked separately with
`find build.sbt project modules tests datasets infra experiments src -type f -newer .github/.last-test-run`;
`docs/` is outside that set, so the documentation corrections applied after the gate started do not
affect gate freshness or the buildable tree.
