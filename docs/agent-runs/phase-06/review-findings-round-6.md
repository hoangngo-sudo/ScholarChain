# Review round 6 — S6 label-propagation communities

Reviewer: `code-reviewer` (read-only, separate session and context, same
`deepseek-flash` family as the implementer — **not** cross-model validation;
shared blind spots cannot be excluded).

Reviewer verdict as returned: **REJECT**, with two BLOCKING findings, three
MAJOR, six MINOR, two NIT.

---

## 1. Orchestrator disposition of the BLOCKING findings

Both blocking findings were **re-checked by the orchestrator and found to be
factually wrong**. They were artefacts of searching a log that contains NUL
bytes without `grep -a`, which is the *known* capture fragility already recorded
as part of **E7** and as finding **MI-4** in earlier rounds.

### B-1 — "`wrapper-lines.txt` is empty; the PASS line is not evidenced"

**Half true, half false.** `wrapper-lines.txt` *was* empty — that is a real
defect in the capture script, because its pattern was `^(PASS|FAIL)` while the
wrapper's line is prefixed `scripts/build/check.sh: PASS`. But the reviewer's
further claim, that the PASS line is "absent from both captures", is false:

```
$ grep -ac 'check.sh: PASS' target/phase-06-spark/s6-gate-run-02/full-console.txt
1
$ grep -a 'check.sh: PASS' target/phase-06-spark/s6-gate-run-02/full-console.txt
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-02T21:57:30.793Z)
```

The line is present verbatim, and was read from the file before the report was
written. It is a captured line, not a reconstruction.

**Remedy applied.** `wrapper-lines.txt` was re-derived from the retained
`full-console.txt` with a NUL-safe pattern. The empty original is preserved as
`wrapper-lines.txt.empty-at-capture` so the defect is auditable rather than
erased.

- `wrapper-lines.txt`: 1 line,
  SHA-256 `7594290dcd0d9ff6b1a3c3ad9f507035b8f2892fdacd53d6a17cc3a90defec18`

### B-2 — "The authoritative run-02 capture has no per-suite evidence"

**False.** The line is in the capture:

```
$ grep -a 'CommunityDetectionSpec' target/phase-06-spark/s6-gate-run-02/full-console.txt | grep -a 'finished:'
Test run dev.scholarchain.spark.CommunityDetectionSpec finished: 0 failed, 0 ignored, 23 total 397.069s
```

**Remedy applied.** Captured to `s6-gate-run-02/s6-suite-line.txt`, 1 line,
SHA-256 `b409cc77e47c3b45c616cf5ea8ad1f1c90a50e010dd4e111ff02b1d430c07dcd`.

### Consequence

The reviewer's `BLOCKED-ON EVIDENCE` verdict does not stand: the evidence exists
and is now captured in dedicated files with checksums. The reviewer's own
tooling limitation was the cause, and the reviewer could not distinguish "grep
missed it" from "it is not there" — a distinction the orchestrator must always
test before recording a blocking finding.

**This is recorded as a defect in the process on both sides:** on the reviewer's
side for asserting absence without NUL-safe reading, and on the orchestrator's
side for shipping a `wrapper-lines.txt` whose pattern could never match, which
invited exactly this confusion.

---

## 2. Substantive findings — accepted and being repaired

These are genuine and are accepted without qualification.

### MI-2 (raised as MINOR, treated here as BLOCKING) — no invariant has ever been observed to fail

The reviewer is right, and this is the **S5 M-3 lesson repeating**: the suite
proves every invariant only on a passing fixture, so a check that has never fired
is not evidence that it *can* fire. `the counter identities are real` corrupts a
counter in memory but never drives `checkScope` with a corrupt frame.

**Action:** add a test that builds a deliberately corrupt membership frame and
asserts a specific invariant reports a non-zero violation.

### MA-1 — `CommunityConfig` states a false diameter

The scaladoc claims "the largest fixture community has diameter 4". The resolved
component `{aaa…ggg}` is a chain that needs 6 rounds to converge, per the
fixture's own table. The bound of 20 is safe because convergence and cycle
detection are independent of it, not because of the stated margin.

**Action:** replace the diameter claim with the measured fact.

### MA-2 — `LabelPropagation` history is bounded by configuration, not constant

`history += previous` retains up to `maxIterations − 1` materialised frames,
which contradicts the scaladoc's "never one materialisation per round". Not a
problem at S6 scale; a real cost for S7, which will run label propagation inside
every bridge job.

**Action:** correct the scaladoc and carry the memory consequence into C2.

### MA-3 — tie-break coverage is fixture-specific

The constant is asserted, and the hand-computed ids would change if the rule
changed, so coverage is real *for this graph*. A regression could still be
invisible if someone edited the constant to match a new rule.

**Action:** add a node pair where reversing the tie-break provably changes the
published community id.

### MI-3 — `CrossEdge` non-null fields copied from a nullable aggregation

**Action:** add a defensive default.

### MI-1, MI-4, MI-5, MI-6, NIT-1, NIT-2

MI-4 and MI-5 are **confirmations that the reported defects 1–2 and the
provisional-constant repair are real fixes, not relabelled self-comparisons** —
they need no action. MI-1, MI-6, NIT-1 and NIT-2 are documentation/naming notes
accepted as-is or folded into the C2 carry-forward.

---

## 3. What the reviewer could not verify

The reviewer is right that it could not verify the PASS line or the suite line.
That limitation is real; the orchestrator's check shows the limitation, not an
absence of evidence. The `s6-gate-run-01` deletion disclosure was accepted by the
reviewer as adequate.

---

## 4. Status

Round 6 returned REJECT. Both BLOCKING findings are disproved and remedied with
derived, checksummed artifacts. The MAJOR and the elevated MI-2 are accepted and
require source changes, which means a focused re-test and a **fresh gate** before
S6 can be declared complete. S7 does not start until that gate passes and the
repairs are re-reviewed.
