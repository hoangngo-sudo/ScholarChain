# Review round 4 — S5 (shortest paths)

Reviewer: `code-reviewer` (read-only, separate session and context, same `deepseek-flash` family).
**This is not cross-model validation.** Shared blind spots are possible and are disclosed here.

Scope: the S5 order — `modules/spark/src/main/scala/dev/scholarchain/spark/paths/**` (12 files),
`BoundedPathSearchSpec` (27 tests), the modified `CoauthorshipFixture`, the report
`reports/S5-spark-engineer.md`, the raw evidence `raw/S5-command-output.txt`, and the gate captures in
`target/phase-06-spark/s5-gate-run-01…05/`.

## VERDICT: REQUEST CHANGES

The gate evidence is real, complete and self-consistent; nothing false was claimed about it. The
blocking problems are a latent termination defect in the search loop and three findings where the
report or the code asserts a safeguard that does not exist. Two of the reviewer's own blockers did
**not** survive orchestrator verification and are withdrawn below — recording that is part of the
record, not a courtesy.

---

## Blocker

### B-2 — the search loop does not terminate on exhaustion when the frontier is non-empty

**Confirmed by orchestrator at `BoundedPathSearch.scala:196-235`.**

When `nextCount != 0L` — which can happen purely because *another* query in the batch produced
candidates — the round does not test whether *this* query's frontier died. It only tests
`depthsExecuted >= maxSearchDepth` and `liveRemaining == 0L`. A query whose component is exhausted at
depth `d < maxSearchDepth` therefore stays in `liveKeys`, the loop keeps consuming depths, and if the
bound is reached first that query is reported `depthLimitReached = true` although it was **provably
disconnected**. That is the inverse of the error the requirement forbids, and it is the same class:
a cut-off flag that does not mean what it says.

The comment at the `_ = liveRemaining` branch claims the next round's zero-count branch will record
exhaustion. It will — but only if the *whole batch* produces nothing, and only if the depth bound has
not already fired. Exhaustion is a per-query property tracked as a plan-level boolean.

On the fixture this never shows, because the slowest query (`c1->c4`, depth 3) drives every other
query's frontier to empty in the same round. The fixture shape hides it.

**Fix:** track exhaustion per query key inside the round — anti-join `currentLive` against the
candidates produced by that query, and any live key with no candidate at depth `d` is exhausted at
depth `d`, removed from `liveKeys`, and recorded as exhausted. `exhausted` must then be per query, or
`queriesCutOff` must be computed from the surviving live set rather than the loop-exit condition.

---

## Major

### M-1 — `AMBIGUOUS_ENDPOINT` is claimed as covered and is covered by no test

**Confirmed.** The report §3 says the assertions cover `AMBIGUOUS_ENDPOINT`. The outcome-set test at
`BoundedPathSearchSpec.scala:278-306` asserts
`Set(Found, Self, Unreachable, UnknownEndpoint)`; the only other reference in the whole Spark test
tree is `:621`, a substring check on the rule *string*. No test constructs a doubly-assigned endpoint.
The precedence `AMBIGUOUS > UNKNOWN` is therefore also untested.

The five-value closed set behaves as a four-value set in practice, and the unexercised branch is the
one that would silently resolve an ambiguous endpoint to an arbitrary node if the join at
`PathQueryBuilder.scala:135-136` changed cardinality.

**Fix:** construct a node population where one id is assigned twice within a scope, then assert
`AMBIGUOUS_ENDPOINT`, and assert it wins over `UNKNOWN_ENDPOINT` and `SELF`.

### M-2 — the counter identity classification was reproduced, not re-derived

**Confirmed.** `PathCounters.scala:158-176` does carry the (a)/(b)/(c) classification and does state
"no (c)" and what the identities cannot catch, which is the S4 discipline. But
`searched-queries = found + unreachable` is classified **(b) theorem-derived**, while its left side is
`searchable.count()` and `searchable` is *defined as* `classified.filter(needsSearch)` — the
complement of `SELF ∪ UNKNOWN ∪ AMBIGUOUS`. It is a restatement of `PathOutcomes.classify`, i.e.
**(a) a complementary partition**, not an independent cross-frame measurement.

This matters because the identity **did** fire once (`searched-queries = found + unreachable -
depth-limit-reached: 7 != 4` in `s5-local-001/s5-spec-run-12.txt`), which is real evidence of value —
but it caught a **builder** misclassification, not a BFS defect. The scaladoc implies it can catch the
latter.

**Fix:** reclassify as (a), and state what it cannot catch: a wrongly-classified outcome, and a wrong
`pathLength` (that one is caught by `path-length-disagrees-with-array`).

### M-3 — `searchDepth` contradicts its own documented sentinel, and the invariant built on it is a tautology

**Confirmed at both sites.**

- `PathQueryConfig.scala:39` states a cut-off pair is "reported `UNREACHABLE` with
  `depthLimitReached = true` and **`searchDepth = -1`**".
- `PathQueryBuilder.scala:368` stamps `lit(planResult.depthsExecuted)` — a plan-level scalar — into
  **every** row. No row can ever carry `-1`.
- `PathSchemas.scala:54` declares `searchDepth` as `IntegerType, nullable = false`.
- `PathInvariants.scala:189` checks `results.filter(col("searchDepth") > lit(maxSearchDepth)).count()`.
  Since `searchDepth` is constant across the frame and equal to `depthsExecuted`, and `depthsExecuted
  <= maxSearchDepth` is already the loop-exit condition, this check compares a constant against a
  constant. It cannot fire, and it is presented as a per-row measurement.

**Fix:** decide which contract is true. Either stamp `-1` on cut-off rows and check the sentinel, or
correct `PathQueryConfig.scala:39` and re-scope the invariant to a plan-level assertion made in the
builder. Do not leave the row-level check presented as a measurement.

---

## Minor

- **m-1** `PathInvariants.scala:19-40` — the scaladoc list numbers five consecutive items `1.` while
  `CheckNames` has 17 entries.
- **m-2** `PathQueryBuilder.scala:243-265` — `collect_list` over path steps is bounded by
  `maxSearchDepth` per path, so it is not a hazard, but it is an unbounded-collection shape that must
  be accounted for under C2 at S11 and is currently undisclosed.
- **m-3** `PathQueryBuilder.scala:407-412` — the caller releases six frames but not
  `planResult.reached` (a third materialisation, eagerly checkpointed) or the diameter sample. Inside
  `plan` the release discipline is correct; the caller's is not. On a two-scope call the first scope's
  `reached` survives. This belongs to E7's volume accounting.
- **m-4** Report §4 misattributes run-01. **Confirmed:** `s5-gate-run-01` has 15 lines matching
  `scalafmt|isn't formatted`; it failed at `scalafmtCheck` before any test ran. The report says it
  failed on fixture defects. Run-02 is the fixture failure.
- **m-5** `PathQueryBuilder.scala:350-371` — `collect_list` over exploded path steps has no guaranteed
  order across a shuffle, and `pathStepProvenances` order is asserted nowhere.
- **m-6** `CoauthorshipFixture.scala:851-854` — the `createPaths` scaladoc still lists the pre-repair
  clusters `c2{m12,m13} c3{m14,m15} c4{m16}` and attributes `c2-c3` to `W7`. The repaired fixture has
  `c2{m12,m13,m21}`, `c3{m14,m15,m22,m23,m25,m26}`, `c4{m16,m24}`. **Confirmed.** This is the exact
  stale-scaladoc shape closed at S1 (NIT-1, round 2), recurring in the file the repair touched.

## Nits

- **N-2** `PathCounters.scala:206-213` — `provisional-path-in-resolved-only = 0` is `0 = 0` in the
  including-provisional scope. Vacuous, but counted as a passing identity.
- **N-3** `PathOutcome.scala:113-120` — `Rule` (a string) and `classify` (five branches) can drift; the
  test checks substrings, not equality.
- **N-4** `PathOutcome.scala:5-7` claims external readers report out-of-set values; no such reader
  exists.
- **N-5** `BoundedPathSearch.scala:60-62` says the plan holds "one frontier plus the reached set";
  `liveKeys` is a third eagerly checkpointed frame.
- **NEW** `PathOutcome.scala:70-77` claims the build "cannot hold two restatements of the rule", but
  `PathQueryBuilder.scala:196-210` is an independently maintained `when` chain of the same precedence
  that does not call `classify`. The two agree today; the claim is false.

---

## Blockers withdrawn on verification

**B-1 — withdrawn.** The reviewer reported the cut-off flag as untested, citing
`BoundedPathSearchSpec.scala:571-588` as one-sided. Read in full, the test is **two-sided in the way
that matters**: it sets `maxSearchDepth = 1` against the `c1->c4` chain (true distance 3), asserts
`outcome == Unreachable`, `depthLimitReached == true`, `depthLimitReachedCount == 1` **and**
`counters.reconciles`. A plan that reported exhaustion instead of a cut-off would set
`depthLimitReached = false` and fail the second assertion — which is exactly the historical failure at
`:584` the reviewer cited. The test discriminates. The reviewer correctly noted the *exhausted* side
is covered implicitly (by the `c1-d1` and isolated-node tests) rather than by a dedicated two-sided
case, and that gap is real — it is folded into B-2's fix, since a per-query exhaustion record needs a
test that an exhausted-but-co-present query is **not** reported as cut off.

**B-3 — withdrawn as stated, retained as a MINOR.** The reviewer argued the `\u0000` separator is
unsafe and that the report contradicts itself. `\u0000` is the lowest code unit in UTF-16 ordering, so
a separator-based encoding is order-preserving for any id not containing it, and the ids do come from
`core`'s `StableId` alphabet, which excludes it. The substantive part of the finding stands and is
accepted: **no runtime assertion of the alphabet exists in `paths/`**, and report §6's "This is
asserted by the identifier rules, not assumed" overstates what this module does. Correcting that
sentence is required; adding an alphabet check is recommended.

---

## Evidence audit

| Claimed fact | Backing | Status |
|---|---|---|
| exit `0`, `389,853` lines, `0` errors, SHA `56a52afd…1284be` | `s5-gate-run-05/exit-code.txt`, `full-console.lines`, `error-lines.txt`, `full-console.sha256` | VERIFIED |
| start `06:26:45Z` / end `06:34:22Z` | `start-utc.txt`, `end-utc.txt` | VERIFIED |
| marker `recorded_at=2026-11-02T06:34:22.018Z`, `status=PASS` | `marker-after.txt:1-2` | VERIFIED |
| wrapper PASS line | `wrapper-lines.txt:4` | VERIFIED |
| `failures.txt` empty | file present, empty | VERIFIED |
| Spark `Passed: Total 99`, `unit=8,contract=0` | `full-console.log` | VERIFIED |
| path spec `27 total, 0 failed` | `full-console.log` | VERIFIED |
| `S5DiagnosticSpec` absent | grep count `0`; marker lists 8 specs | VERIFIED |
| runs 01-04 retained | all four directories present | VERIFIED |
| run-01 = scalafmt failure | `s5-gate-run-01/full-console.log` (15 matching lines) | VERIFIED — report §4 misattributes it (m-4) |
| run-04 line count `391,826` and SHA `2e988aee…` | no retained `wc`/`sha256` artifact in `s5-gate-run-04/` | **UNBACKED by artifact** — computed ad hoc at report time |
| "assertions cover `AMBIGUOUS_ENDPOINT`" | no such test | **UNBACKED** (M-1) |
| "separator … asserted by the identifier rules" | no assertion in `paths/` | **UNBACKED** (B-3, minor half) |
| `spark-graphx` absent, no dependency added | `project/Dependencies.scala`, `build.sbt` | VERIFIED |
| no `collect()` in `paths/**` | grep — only `.take(1)` | VERIFIED |
| HEAD `971be0e`, Phase 6 not approved | no gate file exists; baseline in `raw/S2-change-inventory.txt` | VERIFIED |

**Action on the audit:** run-04's line count and SHA must be re-derived from the retained log and
written to `s5-gate-run-04/full-console.lines` / `.sha256`, or the numbers must be removed from the
raw file. A number with no artifact behind it is the same defect E1/E4 closed at S3/S4.

## Checked and found correct

- One result row per submitted pair, no silent drops; `path-query-row-missing` and
  `path-query-row-duplicated` are real anti-join / group-by checks.
- Scope separation is genuine: `PathPopulations` reads `researcherNodes`, never `tables.researchers`;
  the q1-q2 test really does prove FOUND-via-provisional vs UNREACHABLE.
- `pathProvisionallyConnected` is derived from a real per-path explode-and-join count, not a flag.
- Distribution holds: no `collect()`, action count `O(depthsExecuted)`, `depthsExecuted <=
  maxSearchDepth` as the loop condition.
- Counter identities are correctly stated as non-independent, and the "no (c)" ruling from S4 is
  reproduced.

## Carried-forward obligations

| Obligation | Status |
|---|---|
| C1 (use `researcherNodes`, report both scopes + caveat) | **RESTATED** in §5 and satisfied in `PathPopulations` |
| C2 (bounded evidence, incl. S3's `collect_set`) | **RESTATED** but **WEAKENED** — m-2 adds an undisclosed unbounded-collection shape that must be folded in |
| E7 (checkpoint volume/retention) | **RESTATED** but **WEAKENED** — m-3 is a concrete leak E7 must absorb |
| n3 (work records, not distinct publications) | **RESTATED** |
| NIT-2 (negative-path gaps) | **RESTATED** |

No obligation was silently closed.

## Required before S5 can be approved

1. Fix B-2 (per-query exhaustion) and add the test that an exhausted-but-co-present query is **not**
   reported as cut off.
2. Fix M-3 (decide the `searchDepth` contract; stop presenting a constant comparison as a per-row
   measurement).
3. Add the `AMBIGUOUS_ENDPOINT` test (M-1).
4. Reclassify `searched-queries = found + unreachable` (M-2).
5. Correct report §4's run-01 attribution and §6's "asserted, not assumed" sentence; back or remove
   run-04's line count and SHA; update the `createPaths` scaladoc (m-4, m-6, B-3).
6. Fold m-2 and m-3 into the carried-forward text for C2 and E7.

## Disclosure

This review was performed by a separate role in a separate session and context, but on the **same**
model family as the implementation (`deepseek-flash`). It is **not** cross-model validation, and it
cannot rule out a blind spot shared with the implementer. Two of its own blockers were wrong on
verification — which is itself evidence that the review needed the verification step rather than being
taken on its own authority.
