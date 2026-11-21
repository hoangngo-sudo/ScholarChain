# Phase 13 P0-3 — `scripts/reproduce/run-local-pipeline.sh`: evidence

Recorded 2026-11-20. Uncommitted, on top of `fbe3b14`. Owner of `scripts/**`: `infra-engineer`; the
orchestrator session wrote it under the human-approved Phase 13 scope.

## What it does

It runs the three stages recorded in Phases 4–6, through sbt and **locally**: Hadoop
`LocalPipelineMain`, then `EntityResolutionMain`, then `SparkAnalyticsMain`. This is the declared
substitute for EMR (work order §4 D-1). It makes no AWS calls. For every stage it records the UTC
start and end, elapsed seconds, exit code and peak RSS in `run-summary.txt`.

## Defects found by running it on real data, and fixed

| # | Defect | Found in | Fix |
|---|---|---|---|
| 1 | Unforked entity resolution hit `OutOfMemoryError` on an sbt background thread, and sbt still exited 0. **Silent false success.** | `phase-15/run-p15-dblp10500-001.md` attempt 1 | ER runs in a forked JVM with `--er-heap`, set by session-only `set` commands (`build.sbt` unchanged); a forked JVM returns non-zero on an uncaught error |
| 2 | The runner trusted exit codes alone | same | It requires `PIPELINE status=OK` in the Hadoop log and `er/identity-cluster/part-*` after ER |
| 3 | Peak RSS was misparsed when GNU time prefixes "Command exited with non-zero status" | same | Read the last line of the time file |
| 4 | No way to resume after a late-stage failure, so every retry repeated about 10 minutes of Hadoop | same | `--from-stage er\|spark`; checks that the staged input is byte-identical |
| 5 | The Spark driver JVM ran with the default heap | `run-p15-dblp10500-002.md` attempt 1 | `--spark-heap`, as a session-only `set sparkAnalytics / Test / javaOptions` |
| 6 | `--from-stage` overwrote the previous attempt's `logs/<stage>.log` and `.time`. **Lost most of the attempt-2 Spark log**; only an excerpt survives. Reported by the Spark-fix session. | `run-p15-dblp10500-002.md` attempt 3 | Before each stage, an existing log and time file are renamed to `logs/<stage>.<UTC>.log/.time` |

Rotation logic check: an existing `x.log`/`x.time` pair became `x.20261120T191939Z.log`/`.time`.

## Gate

`bash scripts/build/check.sh` → `PASS (sbt exit 0, recorded_at=2026-11-20T19:55:07.293Z)`, `bash -n`
PASS for 16 shell files, 0 `[error]` lines.

## Not shown

- **No end-to-end run has completed.** Stages 1–2 succeed at 2,000 and 10,500 works. Stage 3 (Spark)
  fails in Spark code, being fixed separately: see `phase-15/run-p15-dblp10500-002.md`.
