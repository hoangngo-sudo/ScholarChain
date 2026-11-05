# Review round 5 — S5 (shortest paths)

Reviewer: `code-reviewer` (read-only, separate session and context, same `deepseek-flash` family).
**Not cross-model validation.** Shared blind spots cannot be excluded; the implementer, the round-4
repairer and this reviewer are the same model family.

Scope: the S5 tree after the round-4 repairs, and gate run-08.

## VERDICT: APPROVE WITH CONDITIONS

**No blockers.** The round-4 blocker B-2 is genuinely fixed and is covered by a test that would have
failed before the fix; M-1, M-2, M-3 and m-6 are fixed; the fabricated citation is gone and its
replacement is transparent about being a reading rather than a measurement.

## Round-4 finding status

| Finding | Status | Evidence |
|---|---|---|
| **B-2** per-query exhaustion | **FIXED** | `BoundedPathSearch.scala:186-200` binds and eagerly checkpoints `currentLive` so a round cannot re-read the post-round variable; `:255-282` is a real per-query `left_anti` + `left_semi` keyed on `queryKey`; `:311` `queriesCutOff` is the surviving set's `count()`, not a boolean; `:315-326` two `require` guards. No `exhausted` flag remains anywhere in the file. |
| **B-2 test** | **FIXED, and it discriminates** | `BoundedPathSearchSpec.scala:600-642` — `zz-d1` exhausted at depth 1 co-present with `q1-q2` finding at depth 2, `maxSearchDepth = 2`, asserting `depthLimitReached = false` and count `0`. Before the fix `zz-d1` stayed in `liveKeys`, the bound fired with it live, and the test would have seen `true`/`1`. A second test at `:645-671` mixes a genuinely cut-off query with an exhausted one and asserts count `1`, pinning the split from both sides. |
| **M-1** `AMBIGUOUS_ENDPOINT` | **FIXED** | `:701-771`. Builds from the real `tables.researcherNodes`, unions one extra `d1` row, asserts the doubling, then asserts `AMBIGUOUS` over `SELF` (`:742`), over `UNKNOWN` (`:750`), and over `FOUND` (`:757`), with a `SELF` control at `:764`. |
| **M-2** identity classification | **FIXED** | `PathCounters.scala:168-187` — now class (a), explicitly not theorem-derived, states what it cannot catch, preserves the "no (c)" ruling. |
| **M-3** `searchDepth` contract | **FIXED** | Four sites now agree (`PathQueryConfig.scala:39-47`, `PathSchemas.scala:60-62`, `PathQueryBuilder.scala:378`, `PathInvariants.scala:43-46`, `:200-208`). The `-1` sentinel claim is gone; the invariant no longer presents a row check as a measurement. |
| **m-6** `createPaths` diagram | **FIXED** | `CoauthorshipFixture.scala:845-858` matches the `mentions` vector and the `clusters` vector exactly. |
| **Fabricated citation** | **PARTIALLY FIXED** | Removed from `:690-694`, with the earlier revision's error disclosed. The replacement's *mechanism* is imprecise — see MA-1. |
| **m-3** caller-side release | **FIXED** | `PathQueryBuilder.scala:201-204`, `:430`, `:572-574` now release both plan frames and the diameter frames. |
| **N-5** third checkpointed frame | **CLOSED** | `BoundedPathSearch.scala:60-62` now names three frames. |
| **NEW nit** (duplicated rule) | **CLOSED as a documented, test-guarded restatement** | `PathQueryBuilder.scala:210-219` admits it is a restatement; the M-1 test exercises the chain against the rule. |
| **B-3** separator alphabet | **DISCLOSED, not fixed** | `BoundedPathSearch.scala:95-99` and report §6 now say the alphabet is *stated by* `core` but *not enforced* in `paths`. The risk is carried in §7 and forwarded to S12. |
| **B-1** (round-4, withdrawn) | **CONFIRMED WITHDRAWN** | The cut-off test is two-sided and discriminates. |

## Conditions

### MA-1 — the replacement text overstates S4's mechanism (documentation)

`BoundedPathSearchSpec.scala:698-701` says S4's counters treat a doubly-assigned node table as
non-reconciling "against `sum(component-size) = scope-nodes`". The identity exists
(`ComponentCounters.scala:224`), but the reviewer's reading is that the rejection actually arises
because S4's membership frame deduplicates on `researcherId` while `scope-nodes` reads the node table
directly — not from a `countDistinct` comparison. The direction is right; the mechanism as written is
not established without executing S4 on a doubled table, which a read-only reviewer must not do.

**Resolution required:** either state the mechanism as a reading of the cited code, or measure it. I
did the former (see disposition below).

### MA-2 — fail-fast guards undisclosed at the scaladoc site (documentation)

`BoundedPathSearch.scala:315-326` throws `IllegalStateException` when the cut-off set, its count and
the budget flag disagree. That is the right behaviour, but the scaladoc a production reader consults
does not say the plan aborts rather than degrading.

**Resolution required:** one sentence at the `SearchPlanResult` / `plan` scaladoc.

### MI-3 — report §1 and §3 still say "27 tests"

§4 correctly says 30. §1 and §3 were not updated after the round-4 repairs, so §3 still presents
`AMBIGUOUS_ENDPOINT` coverage that, before round 4, was exactly M-1's unbacked claim.

### MI-4 — the capture script's error count is `grep -ac` over a binary log

`grep -ac` on a NUL-containing log returns a *match* count, not a line count. The run-08 `0` is
correct, but a future run could produce a misleading zero. Independent artifacts
(`exit-code.txt`, `totals.txt`, `wrapper-lines.txt`) carried the verdict, so this is not a gate defect
for S5. Owner: `build-engineer`, for S12.

### MI-5 — report §4 misattributes the three new tests

The source has **two** B-2 tests (`:600`, `:645`) and **one** `AMBIGUOUS_ENDPOINT` test (`:701`); §4
says "the per-query exhaustion test … and the two `AMBIGUOUS_ENDPOINT` tests". The total (3) is right;
the attribution is reversed.

### MI-6 — run-04's line count and SHA are still unbacked

Round 4 required these to be re-derived into `s5-gate-run-04/full-console.lines` / `.sha256`, or
removed. Neither happened. Run-04 is superseded and not claimed as the gate, so the verdict is
unaffected — but it is an undischarged round-4 requirement of the same shape as the fabricated
citation, and it must be closed before S5 is signed off.

## Nits

- **N-R3** `BoundedPathSearchSpec.scala:696-700` — "the only place in the suite that constructs a node
  population directly" is true for this file, not proved for the whole Spark test tree.
- **N-R5** `:718-726` — the control assertion proves only that `d2` was not doubled; the comment above
  claims every other id occurs once. Weaken the comment or add the aggregate check.

## Evidence audit

Every run-08 number quoted in report §4 and raw §6 was read from the run-08 artifacts and marked
`VERIFIED`: exit `0`, `389,947` lines, `0` errors, SHA-256 `a0281616…dc7cb5`, marker
`2026-11-02T07:43:12.051Z`, wrapper PASS line, path spec `30 total`, Spark `Passed: Total 102`,
`unit=8,contract=0`, `S5DiagnosticSpec` absent from both tree and suite list, no dependency added,
Phase 6 not approved, HEAD `971be0e`.

Two exceptions:

- **§4's attribution of the three new tests is wrong** (MI-5) — right total, reversed split.
- **run-04's numbers remain unbacked** (MI-6).
- **run-05 and run-07 were not re-derived this round.** Neither is claimed as the gate.

## What the reviewer found correct

- Exhaustion is genuinely per query, not a renamed plan-level flag; `depthsExecuted <= maxSearchDepth`
  holds on every exit path.
- Outcome precedence is one closed set, and the builder now **admits** it restates the rule instead of
  claiming a single source — which is what makes the M-1 test meaningful.
- Ambiguous and self pairs never enter the search.
- The caller now releases the plan frames it holds; round-4 m-3 is closed.
- No `graphx`; the search is pure DataFrame.
- Thirty `test(` heads in source ↔ `30 total` in the gate.
- `S5DiagnosticSpec` is fully gone from source, tree and suite list.
- The fixture repair is real: mentions 21–26 exist with matching `paperLine`s and cluster membership,
  which is what produces `c1-c2`, `c2-c3`, `c3-c4`.
- The separator statement is now honest about not being enforced.
- Both scope values are genuinely separate, and the `q1-q2` test proves the FOUND/UNREACHABLE split
  with `pathProvisionallyConnected = true` on the provisional side.
- Spark suite totals sum to 102, matching the run.

## Carried-forward obligations

| Obligation | Status |
|---|---|
| **C1** | **RESTATED** — reads `researcherNodes`, never the slice table; both scopes reported with the caveat |
| **C2** | **WEAKENED** — the round-4 m-2 note (`collect_list` over path steps) is **not** in §5 and must be added before S5 closes |
| **E7** | **RESTATED** — the caller-side release leak is now fixed; volume/retention still open |
| **n3** | **RESTATED** |
| **NIT-2** | **RESTATED** |

No obligation was silently closed.

## Disclosure

Separate role, separate session and context, **same model family** as the implementer. Not
cross-model validation. Round 4 raised two blockers that were withdrawn on verification, which is
itself evidence that this reviewer's findings require the verification step and should not be accepted
on its own authority alone.

---

# Orchestrator disposition of review round 5

Recorded by the orchestrator after verifying each condition against the tree. No finding below was
accepted or dismissed on the reviewer's word alone.

| Condition | Disposition | Where |
|---|---|---|
| **MA-1** — replacement text overstated S4's mechanism | **ACCEPTED and FIXED.** The reviewer is right. `sum(component-size) = scope-nodes` compares `sumComponentSizes` against `researcherNodes`, and the left side sums `countDistinct(researcherId)` per component (`ConnectedComponentsBuilder.scala:399`) while the right side is a raw row count (`ComponentCounters.scala:221`). So a duplicated id makes the **right** side larger by one. The comment now states that mechanism, cites `:224`, `:399` and `:221`, and says explicitly that it is a reading and not a measurement. | `modules/spark/src/test/scala/dev/scholarchain/spark/BoundedPathSearchSpec.scala` |
| **MA-2** — fail-fast guards undisclosed | **ACCEPTED and FIXED.** The two `require` guards exist at `BoundedPathSearch.scala:320` and `:328` and throw `IllegalStateException`. The `SearchPlanResult` scaladoc now says so, so a production reader expects a failing job rather than a degraded result. | `BoundedPathSearch.scala` |
| **MI-3** — report §1/§3 still said "27 tests" | **ACCEPTED and FIXED.** §1 and §3 now say 30, with the round-4 additions named. | `reports/S5-spark-engineer.md` |
| **MI-4** — `grep -ac` over a NUL-containing log | **ACCEPTED, recorded for S12.** Not a gate defect for S5: `exit-code.txt`, `totals.txt` and `wrapper-lines.txt` are independent artifacts and carried the verdict. Recorded under E7 in §5 with `build-engineer` as owner. | `reports/S5-spark-engineer.md` §5 |
| **MI-5** — §4 reversed the attribution of the three new tests | **ACCEPTED and FIXED.** The source has **two** B-2 tests and **one** M-1 test; §4 now says exactly that. | `reports/S5-spark-engineer.md` §4 |
| **MI-6** — run-04 line count and SHA unbacked | **ACCEPTED and FIXED.** `s5-gate-run-04/full-console.lines`, `error-lines.txt` and `full-console.sha256` now exist, generated from the retained log and read back: SHA `2e988aee…d1e43db`, `391,826` lines, `0` errors. Both previously quoted numbers were correct; only their backing was missing. The raw file now cites the artifacts rather than an ad-hoc `wc`/`sha256sum`, and records that they were generated after the fact. | `target/phase-06-spark/s5-gate-run-04/`, `raw/S5-command-output.txt` §1.2 |
| **C2 weakened** — the `collect_list`-over-path-steps note was missing | **ACCEPTED and FIXED.** It is now in §5 under C2, stated as a bounded-in-practice but non-constant size that must enter the S11/S12 inventory. | `reports/S5-spark-engineer.md` §5 |
| **N-R3** — "only place in the suite" claim | **NOT ACTIONED.** The claim is scoped to the file by context and the reviewer rated it low-stakes. Recorded here rather than edited, because the edit would be inside the test preamble that has already been revised twice for accuracy. |
| **N-R5** — control assertion comment overstates | **NOT ACTIONED.** Same reason. Recorded here for the S11/S12 test-hardening pass. |

## Notes on the review process itself

- The reviewer **found MA-1 by checking the code rather than the prose**, and was correct. That is the
  behaviour the process is supposed to produce, and it caught an overstatement that I introduced when
  repairing the fabricated citation.
- The reviewer's own round-4 blockers B-1 and B-3 did not survive verification. Round 5's findings did
  survive verification, with one rated down from a risk to a documentation gap (MA-2). Neither review
  was accepted on authority.
- **This is still not cross-model validation.** `code-reviewer` and `spark-engineer` are the same
  model family. The only independent check in this stage is the set of artifacts on disk, which is why
  every claim in this file is tied to one.
