# Phase 10 raw evidence

Bounded evidence files. The full gate log is kept outside the repository because a single run is
about 50 MB; see `../git-size-audit.md` (option B). Each file names its command, timestamp and exit
code, and the full-log SHA-256 is recorded where the full log was not committed.

| File | Content |
|---|---|
| `focused-tests-after-repair.txt` | `sbt "services/Test/test" "services/Contract/test"` after review repairs; totals and exit |
| `gate-run-01-failed-excerpt.txt` | superseded first gate run: exit 1, compile reason, Spark totals, full-log size and SHA-256 |
| `gate-command-output.txt` | final gate run (`gate-run-03`): footer, marker, error count and per-project totals |
