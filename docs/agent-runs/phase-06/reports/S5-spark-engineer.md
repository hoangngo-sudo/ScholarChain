# S5 — shortest paths on the coauthorship graph (spark-engineer)

Order: `docs/agent-runs/phase-06/work-order.md`, routing row **S5** (bounded shortest paths in both
identity scopes, with an honest outcome for every pair).

Binding inputs read before the first line of code: the S5 routing row and identity rules **1, 1a, 8,
9** of the work order; conditions **C1** and **C2** and review note **n3** of
`review-findings-round-2.md`; the S5 requirements in the dispatch message (resolved vs provisional
separation, scope-correct paths, disconnected/isolated/unreachable handling, deterministic
tie-breaking, distributed execution, focused tests including equal-length multiple shortest paths);
and the current contents of `graph/CanonicalTables.scala`, `graph/CoauthorshipGraph.scala`,
`components/ConnectedComponents.scala`, `metrics/IdentityScope.scala` and `model/IdentityStatus.scala`
on disk — not from a report.

**STATUS: COMPLETE, with one defect found and repaired during this order (see §2).**

---

## 1. Files added and modified

Main — twelve sources under `modules/spark/src/main/scala/dev/scholarchain/spark/paths/`:

```
BoundedPathSearch.scala          300 lines   distributed bounded BFS over all queries at once
PathQueryBuilder.scala           609 lines   query intake, join to the search, outcome assignment,
                                             path decoding, both scopes, coverage and counters
PathQueryConfig.scala            267 lines   window, partition count, depth bound, checkpoint dir,
                                             fixture depth; validation before any Spark job runs
PathQuerySet.scala                54 lines   live query set and pair intake
PathInvariants.scala             266 lines   invariant checks over the path frames
PathCounters.scala               235 lines   every measured counter, identities, requireReconciled()
ComponentDiameterEstimate.scala  216 lines   component-level diameter/depth context for the report
PathSchemas.scala                138 lines   explicit StructTypes for every path frame
PathOutcome.scala                124 lines   the closed outcome set and PathOutcomes.classify
ScopedPaths.scala                112 lines   one scope's result value and table names
PathCoverage.scala                93 lines   the one-row coverage block and its caveat sentence
PathScope.scala                   39 lines   the two scope values
```

Test:

```
test/scala/dev/scholarchain/spark/BoundedPathSearchSpec.scala   30 tests (27 at S5 close, +3 in round 4)
test/scala/dev/scholarchain/spark/CoauthorshipFixture.scala     MODIFIED (see §2)
```

No new dependency was added. `spark-graphx` is not in the dependency ledger and was **not** added;
the search is implemented on DataFrames.

---

## 2. The defect found in this order, and what was actually wrong

The path specification failed with **three failing tests** on its first run. The cause was **not** the
search algorithm.

**It was the fixture.** `CoauthorshipFixture` documented a chain `c1 - c2 - c3 - c4` but never
constructed it: each `c*` chain work had exactly one author, so no edge existed between consecutive
`c` nodes. A second defect compounded it: `meaningOf(23)` had no entry in the mentions vector, so the
`m23` mention was unresolved and `c3` was never reachable at all.

**Repair performed by the orchestrator, not the owner.** The `spark-engineer` subagent terminated
without returning a final message (the same silent-termination pattern seen at S1, S3 and S4). The
orchestrator therefore performed the fixture repair directly, using a temporary diagnostic suite to
print the adjacency, the reachable set and the component membership on each iteration; that
diagnostic file was deleted each time and is **not** part of the deliverable.

**The repair, precisely:**

- added mentions **21–26** (`21` W6/Ivy, `22` W8/Kim, `23` W9/Hal, `24` W9/Jo, `25` W9/Hal,
  `26` W7/Jo) with matching `paperLine`s, so the intended coauthorship edges exist;
- extended the clusters: `c1 = {m11}`, `c2 = {m12, m13, m21}`, `c3 = {m14, m15, m22, m23, m25, m26}`,
  `c4 = {m16, m24}`);
- final verified edge set: `c1<->c2`, `c3<->c4`, `d1<->d2`, `d1<->d3`, `d2<->d3`, `d2<->d4`,
  `d3<->d4`, plus the provisional node's edges to `q1`/`q2`.

**The algorithm was not changed to make a test pass.** The search produced the correct result for the
graph it was given; the graph was not the documented graph.

**A leftover scaffold was also removed.** After the fixture repair the gate passed, but the
completion marker showed `dev.scholarchain.spark.S5DiagnosticSpec` in the `sparkAnalytics/Test`
suite list: the diagnostic file had not in fact been deleted (sha256 `95ce6b17…b50df45`, mtime
`2026-11-01 23:37:53 -0600`). It was scaffolding for the repair, is not part of the S5 deliverable,
and its own scaladoc said so. It was deleted and the approved wrapper was re-run so the marker
reflects the final tree. Run-04 (which still contained it) is preserved but is **superseded**.

---

## 3. The requirements, and where each is met

**Resolved vs provisional are separate populations, never merged.**

`PathScope` has exactly two values. `resolved-only` searches only the Phase 5 identity claims;
`including-provisional` additionally admits `provisional` nodes (disputed mentions). Every result is
emitted per scope, so a consumer cannot compare a path from one scope with a path from the other.

`PathOutcome`'s scaladoc states the consequence explicitly: in `including-provisional`, a `FOUND`
path **may** pass through a provisional node, and such a path is a path through a *disputed mention*,
never a verified researcher-level connection. Each row therefore carries
`pathProvisionallyConnected` and `pathProvisionalNodeCount`, so such a path cannot be presented
without saying so.

**Shortest paths are scope-correct.** A path is a path *in the named scope and nothing more*. The
scope test asserts exactly this separation: the pair `q1-q2` is `FOUND` in `including-provisional`
and `UNREACHABLE` in `resolved-only`, and the `including-provisional` row reports
`pathProvisionallyConnected = true`.

**Disconnected, isolated and unknown endpoints are distinguishable answers.**

The outcome set is **closed** — `FOUND`, `SELF`, `UNREACHABLE`, `UNKNOWN_ENDPOINT`,
`AMBIGUOUS_ENDPOINT` — and every submitted pair produces exactly one row. No pair is silently
dropped. Classification happens in exactly one function, `PathOutcomes.classify`, with the precedence
`AMBIGUOUS_ENDPOINT > UNKNOWN_ENDPOINT > SELF > FOUND > UNREACHABLE`, and the build, the invariants
and the tests all obtain the value from it (so there cannot be two restatements of the rule).

An isolated node with no in-scope edge has no adjacency row; its frontier extends to nothing and the
pair is finished `UNREACHABLE` after exactly one executed depth — no special case, no null
dereference, no unbounded loop. A `SELF` pair is classified before any Spark job runs.

The depth bound produces its **own** answer rather than a false one: a query still looking for its
target when `maxSearchDepth` is reached is reported `UNREACHABLE` **with `depthLimitReached = true`**,
because a cut-off is not a proof of disconnection. The cut-off set is the plan's own live set, so a
reached target is never confused with a cut-off one.

**Deterministic tie-breaking.** Among equal-length shortest paths the returned path is the
lexicographically smallest sequence of node ids. It is implemented by carrying the smallest *encoded
path string* per `(query, node)` at each depth: ids joined by `\u0000`, a character no id can contain
(ids are `system:body` over `[A-Za-z0-9._:/-]`), which sorts before every character a body can
contain; and every sequence of one depth has the same number of fields, so `min` over encoded strings
is exactly the lexicographic order of the id sequences. The test fixture contains an equal-length
diamond so this rule is actually exercised, not merely asserted.

**Distributed; nothing is collected.** `SearchPlanResult.reached` is a `DataFrame` consumed by
`PathQueryBuilder` inside the cluster and never collected. All pairs are searched **together**, one
depth at a time: a frontier row is `(queryKey, nodeId, depth, encodedPath)`, and each depth costs one
shuffle join against the adjacency, one anti-join against the reached set, one `groupBy` with the
tie-break aggregate, and one `count()`. The driver therefore executes `O(depthsExecuted)` actions,
not one per pair, with `depthsExecuted <= maxSearchDepth` always, and total shuffle work
`O(D x (|E| + |V|))`. Memory is bounded too: every frame the loop builds is checkpointed and each
round releases the three frames it replaces, so the plan holds one frontier plus the reached set,
never one materialisation per round. Checkpointing writes under a build output root supplied by
`PathQueryConfig.checkpointDirectory`, never a version-controlled path.

**Tests.** `BoundedPathSearchSpec` — **30 tests, 0 failed** (27 at the first S5 close; the round-4
repairs added three). The eleven pair specifications are answered in **both** scopes, sample limit 64,
and the assertions cover: path-found in both scopes; the equal-length diamond tie-break; `SELF`;
`UNKNOWN_ENDPOINT`; `AMBIGUOUS_ENDPOINT` (added in round 4, with its precedence over `SELF`,
`UNKNOWN_ENDPOINT` and `FOUND`); `UNREACHABLE`
across components; `UNREACHABLE` for an isolated node; the depth cut-off flag; the scope separation
of `q1-q2`; per-scope coverage rows; and counter reconciliation.

---

## 4. Gate evidence

The gate is `bash scripts/build/check.sh` (no arguments, no flags). It was run **detached**
(`setsid nohup`) so the harness could not kill it, and every field below was read back from the
files the script wrote.

See `docs/agent-runs/phase-06/raw/S5-command-output.txt` for the captured command output and the
full run inventory.

**Gate run-09 — `target/phase-06-spark/s5-gate-run-09/`** (authoritative capture of the final tree,
after the round-4 repairs **and** the round-5 conditions):

| Field | Verified value | Read from |
|---|---|---|
| start (UTC) | `2026-11-02T13:36:44Z` | `start-utc.txt` |
| end (UTC) | `2026-11-02T13:44:31Z` | `end-utc.txt` |
| **exit code** | **`0`** | `exit-code.txt` |
| lines | `390,325` | `full-console.lines` |
| `^[error]` lines | `0` | `error-lines.txt` |
| SHA-256 | `b2524ab34f4e07034d9010896802bd0cb91f7277402c15ea63de2ed2e753e40f` | `full-console.sha256` |
| failures | none (`failures.txt` empty) | `failures.txt` |
| marker after | `status=PASS`, `recorded_at=2026-11-02T13:44:31.317Z` | `marker-after.txt` |
| wrapper verdict | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-02T13:44:31.317Z)` | `wrapper-lines.txt` |
| Spark suite | `[info] Passed: Total 102, Failed 0, Errors 0, Passed 102` | `full-console.log` |
| Scala 2.12 evidence | `[info] verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=8,contract=0` | `full-console.log` |

**Path specification in that run:** `0 failed, 0 ignored, 30 total` (93.984s).

**Earlier runs, all superseded.** Run-05 (`exit 0`, `389,853` lines, SHA `56a52afd…`, path spec `27`)
and run-07 (`exit 0`, `390,554` lines, SHA `aa1ef89d…`, path spec `30`) both passed but predate the
round-5 conditions. Run-08 (`exit 0`, `389,947` lines, SHA `a0281616…`, path spec `30`) passed but
predates the round-5 comment corrections. All are retained at `target/phase-06-spark/s5-gate-run-NN/`.

**Failed runs, retained and labelled.** Run-01 failed at `scalafmtCheck` (the gate never reached the
tests); run-02 failed on the fixture defects described in §2; run-03 and run-06 failed at
`scalafmtCheck` (one and two files respectively); run-04 passed (`exit 0`, `391,826` lines, SHA
`2e988aee…`, marker `06:25:55.938Z`) but its suite list still contained `S5DiagnosticSpec`, so it does
not describe the final tree. No directory is deleted, and **none of 01–08 is claimed as the S5 gate.**

---

## 5. Carried forward (must appear in the S11/S12 reports)

These are **not** closed by S5 and are restated here so they cannot be lost.

- **C1** — every S5 row and every reported statistic is computed over `researcherNodes` (the union),
  and both scopes are reported **with** the provisional caveat. A number that mixes the scopes, or
  that reports the provisional scope without the caveat, is a defect.
- **C2** — bounded evidence: top-k evidence per claim, and a per-work giant-team cap applied **after**
  provisional mapping. S3's per-node maximum-work-id `collect_set` is part of this obligation and is
  still unbounded at the node level. **S5 adds a second unbounded-collection shape to this
  obligation:** `PathQueryBuilder` builds `pathStepProvenances` with a `collect_list` over the
  exploded path steps. It is bounded in practice by `maxSearchDepth` per path (fixture 16, a positive
  configured integer), but it is a `collect_list` whose size is a per-path function, not a constant,
  and it must be accounted for in the S11/S12 bounded-collection inventory rather than left
  undisclosed.
- **E7** — checkpoint volume and retention. S5 adds checkpointing under `target/`; nothing was
  deleted. Volume and retention policy remain open and belong to S12. **Resolved within S5:** the
  caller did not release `planResult.reached` or the diameter-sample frame, so a two-scope call
  accumulated the first scope's `reached`. `PathQueryBuilder` now releases both plan frames and the
  diameter frames (`:201-204`, `:430`, `:572-574`). The E7 volume accounting remains open.
  **Also for S12 (MI-4):** the capture script computes its error count with `grep -ac` over a console
  log that contains NUL bytes, so the count is a *match* count rather than a line count. The run-08
  value (`0`) is correct and the verdict was carried by independent artifacts (`exit-code.txt`,
  `totals.txt`, `wrapper-lines.txt`), but the capture script should normalise the log before
  counting. Owner: `build-engineer`.
- **n3** — `P_r`, `T_r`, `W_r` and `jointPublicationCount` count **work records**, not distinct
  publications, so one publication present in two sources counts twice. This is a known and
  documented property, not a bug, but it must be stated wherever those metrics are reported.
- **NIT-2** — negative-path test gaps remain where a suite asserts the happy path only. S5 narrows
  this for paths (every outcome is asserted) but does not close it repo-wide.

---

## 6. Assumptions

- `provisional` nodes are disputed mentions, never verified distinct researchers, and a path through
  one is never a researcher-level connection. This is the S1/S2 reading of `IdentityStatus` and is
  stated in the `PathOutcome` scaladoc.
- The `\u0000` separator is safe because ids are `system:body` and cannot contain it. That alphabet
  is **stated by** `core`'s `StableId` identifier rules; it is **not enforced** anywhere in the
  `paths` module. No runtime assertion rejects an id containing the separator, and no invariant checks
  the alphabet. See the corresponding risk in §7.
- `FixtureMaxSearchDepth = 16` is a fixture bound, not a production default; the depth bound is a
  configuration value.

## 7. Risks

- The fixture repair changed shared fixture topology used by other Spark suites. All eight Spark
  specifications pass in the final run, but a future suite that hard-codes previously incidental node
  ids could break.
- The lexicographic tie-break is deterministic but not "shortest in hop count then earliest
  publication"; a consumer expecting the latter will disagree.
- **The id alphabet is unchecked.** The `\u0000` tie-break encoding is order-preserving only for ids
  that do not contain `\u0000`, and `paths/` never validates that. `core`'s `StableId` states the
  alphabet; nothing enforces it at the path boundary. A future id source that admits a low byte would
  silently break determinism. Adding a `require` in `PathPopulations`/`PathQuerySet` or an
  `path-encoding-ascii-alphabet` invariant is the recommended close.

## 8. Manual action required

None for S5.

## 9. Blocked on

Nothing. Repairs to any finding of the S5 review route to `spark-engineer` through the orchestrator.

## 10. Next gate

**Review round 5** (`code-reviewer`, read-only) over the S5 tree after the round-4 repairs. Phase 6 is
**not** approved, nothing is committed, and HEAD remains `971be0e`. All S5 changes are uncommitted in
the working tree for independent review.

## 11. Process record — three defects found in this stage's evidence trail

Recorded here because the same shapes have recurred across stages and must not be lost.

1. **A fabricated evidence citation.** The `AMBIGUOUS_ENDPOINT` test preamble cited
   `s5-local-002/spec-run-01.log` as the measurement showing S4's component counters reject a
   doubly-assigned node table. **No such directory or log exists**, and no retained log in
   `s5-local-001/` records that measurement. The citation was removed by the orchestrator and replaced
   with a statement that is a reading of `ComponentsInvariants` (the identity
   `sum(component-size) = scope-nodes` does exist, at `ComponentCounters.scala:224`), not a
   measurement claim.
2. **A leftover diagnostic scaffold** (`S5DiagnosticSpec.scala`) survived into gate run-04 and was
   deleted only before run-05. See §2.
3. **Silent subagent termination** — S1, S3, S4 and S5 all returned no final message. Every S5 result
   in this report was therefore verified from disk by the orchestrator, and the round-4 repairs were
   completed by the orchestrator where the owning agent stopped short (the fixture scaladoc, the
   fabricated citation, the run-01 attribution and the separator statement).
