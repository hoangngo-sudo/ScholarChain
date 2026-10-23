# Probe 5 — Stop and SubagentStop test gate

Status: **PASS** (18 of 18 sub-cases matched the expected exit status).

## Method

The ratified hook was copied, byte-identical, into a scratch tree outside the
repository:

- Scratch root: `/tmp/scholarchain-probe05` (no build file, Scala source, or
  application code was added to ScholarChain)
- `.github` hook SHA-256 `4110fb24d13f4a8efaca2ee9d3b894021da7e7c4f05ec32f57253cd793d69bd8`
- `.claude` hook SHA-256 identical; copies confirmed identical to the ratified
  repository copies
- Synthetic source: `modules/probe/Probe.scala`
- `SCHOLARCHAIN_TEST_GATE_MAX_BLOCKS=3`
- Driver: `run_stop_gate_probe.py`

Phase 1 has no sbt suite, so the "approved test command" is the documented
stand-in `bash -c 'true'` followed by recording the marker. This substitute is
a Phase 1 limitation, not a claim that a real test ran.

## Results

| Phase | Case | Event | Marker state | Exit | Decision |
|---|---|---|---|---|---|
| A | A1 | `stop` | missing | 2 | BLOCK |
| A | A2 | `subagent-stop` | missing | 2 | BLOCK |
| A | A3 | `stop` (`.claude` hook) | missing | 2 | BLOCK |
| B | B1 | `stop` | fresh | 0 | ALLOW |
| B | B2 | `subagent-stop` | fresh | 0 | ALLOW |
| B | B3 | `stop` (`.claude` hook) | fresh | 0 | ALLOW |
| C | C1–C3 | `stop` | stale | 2, 2, 2 | BLOCK ×3 |
| C | C4 | `stop` | stale, attempt 4 | 0 | EXHAUSTED → `PROBE FAILED` |
| D | D1–D3 | `subagent-stop` | stale | 2, 2, 2 | BLOCK ×3 |
| D | D4 | `subagent-stop` | stale, attempt 4 | 0 | EXHAUSTED → `PROBE FAILED` |
| F | F1 | `stop` | refreshed | 0 | ALLOW |
| F | F2 | `subagent-stop` | refreshed | 0 | ALLOW |

Exhaustion records written by the hook:

    event=stop
    marker=.github/.last-test-run
    newest_source=/tmp/scholarchain-probe05/modules/probe/Probe.scala
    blocks=4
    status=PROBE FAILED - bounded continuation exhausted; completion is NOT verified

and the same record for `event=subagent-stop`. Exhaustion exits 0 so the
runner cannot loop forever, but it writes `PROBE FAILED` and prints that
completion is not verified. A forged pass was not produced.

Raw: `raw/probe-05-stop-gate.txt`.

## Verdict

PASS for the work-order criteria: both event types block while the marker is
missing or stale, both allow after a fresh marker is recorded, and exhaustion
records `PROBE FAILED`.

Not demonstrated by this probe:

- Live `Stop`/`SubagentStop` event delivery from the runner. The hook's decision
  function was exercised directly; the event wiring in `hooks.json` was checked
  structurally by probe 6, not by triggering a real conversation stop.
- The `sbt check` integration. Phase 2 owns that; Phase 1 uses an isolated
  marker.
