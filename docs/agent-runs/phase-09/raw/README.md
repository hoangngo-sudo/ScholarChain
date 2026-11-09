# Phase 9 raw evidence index

Every file here was produced by a command whose exit code and output are recorded. Nothing in this
directory is hand-written summary presented as output.

| File | What it is | Producer |
|---|---|---|
| `S-gate-run-03-command-output.txt` | **Failed** gate run. `scalafmt` rejected 1 file in `sparkAnalytics`; the run aborted before tests. Preserved deliberately — a failed run is evidence. | `bash scripts/build/check.sh` |
| `S-gate-run-04-command-output.txt` | **Passing** gate run, 50,794,998 bytes, `EXIT_CODE=0`, `error_lines=0`, marker re-stamped `2026-11-08T06:02:24.019Z`. Tree state: after the Spark timeout change, before the round-02 residual repairs. | `bash scripts/build/check.sh` |
| `S-gate-run-05-command-output.txt` | **Abandoned** run. Stopped mid-flight because the working tree was modified while it executed. The file carries an `=== ABANDONED ===` trailer explaining why. Not evidence of anything; do not cite it as a pass. | `bash scripts/build/check.sh`, then stopped |
| `S-gate-run-06-command-output.txt` | **Passing** gate run, `EXIT_CODE=0`, `error_lines=0`, marker `2026-11-08T21:25:23.332Z`, `rag` 216. Predates the R6/R7 repairs. | `bash scripts/build/check.sh` |
| `S-gate-run-07-command-output.txt` | **Passing** gate run on the final frozen tree, `EXIT_CODE=0`, `error_lines=0`, marker `2026-11-08T23:56:11.843Z`, `rag` **221**, `sparkAnalytics` **253**, wall 1420 s, 50,515,614 bytes, sha256 `9d550e8e066b388afb04…`. **This is the run the human gate cites** — the first that covers R6/R7. | `bash scripts/build/check.sh` |
| `S-spark-community-detection-focused.log` | Focused `CommunityDetectionSpec` run on the quiet host after the runaway JVMs were killed. 26/26 passed, suite 371 s, wall 538 s. | `sbt "++2.12.21 sparkAnalytics/Test/testOnly …"` |

**Provenance gap, disclosed.** The `sparkAnalytics/scalafmtAll` correction that fixed run 03's
formatting rejection was executed inline and its console output was **not captured to a file**. What
exists as evidence is indirect but sufficient: run 03 failed on `sparkAnalytics/Test/scalafmtCheck`,
and run 04 — executed after the reformat with no other change — passed the same check. The reformat
touched only the one test file and changed no assertion: the timeout remained `Duration(900` and the
diff stayed at 14 insertions. No file is cited here that was not produced.

## Why run 05 exists and is not a pass

Run 05 was started after the round-02 residual repairs, then stopped **deliberately** on discovering
that one of the R10 tests did not discriminate (it placed a descriptive claim's digit in `value`,
which the pre-fix verifier already read) and that a test comment claimed regression coverage that did
not exist. Fixing that comment changed a file while the gate was executing. A gate whose tree changes
mid-run cannot be trusted, so the run was abandoned and preserved with its reason rather than reported
as green. Run 06 replaced it after all edits were complete.

## How the gate blocker was actually resolved

1. The failure was first diagnosed as a munit timeout and routed to `build-engineer`.
2. `build-engineer` **refused** and falsified the diagnosis against the pinned `munit_2.12-1.3.6`
   artifact: the default is 30 s (not 300 s), `munitTimeout` is a virtual suite method, and no
   build-level mechanism exists. That refusal was correct.
3. Two orphaned JVMs were then found: 19 hours old, ~105 % CPU each, both stuck in an infinite loop in
   a deleted debug probe (`FullPlanProbe`) running pre-fix bytecode of `scanNames`. They were the
   contention.
4. They were killed; host load fell 2.06 → 0.00.
5. The test was measured at **242.53 s** against a 300 s budget — passing with 19 % headroom.
6. `spark-engineer` raised the suite's own `munitTimeout` to 900 s with the measurement cited in the
   Scaladoc. `build.sbt` was not touched.

No test, assertion or fixture was weakened at any point.

## Reading the gate files

Each gate file starts with a header (start time, `git_head`, load, marker before, the timeout in force)
and ends with a footer (`end_utc`, `wall_seconds`, `EXIT_CODE`, `marker_after`, `error_lines`). Quote
from the footer, not from the console, because the console lived in a detached session.
