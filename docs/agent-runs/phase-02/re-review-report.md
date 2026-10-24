# Phase 2 gate review — round 2 (re-review, read-only)

Reviewer: `code-reviewer` (separate session, separate context, read-only tool fence)
Model: `deepseek-flash` (DeepSeek V4.1 Flash)
**This is not cross-model validation.**

Verdict: **APPROVE WITH CONDITIONS**

Approval is explicitly conditional on: the human ratifying
`proposed-amendment.diff`, applying it exactly, committing it, and restarting the
session before Phase 2 is declared complete. Until then M-2, m-2, m-3 remain
**OPEN**, not closed.

## Closure status

| Finding | Status | Reviewer's evidence |
|---|---|---|
| M-1 contract config no-op | **CLOSED** | `build.sbt:48` (`config("contract") extend Compile`); `sourceDirectory`/`scalaSource` effective; `target/streams/contract/compileIncremental/.../out` shows the real contract source; `contract-classes` products exist; `dependencyClasspath` no longer contains `test-classes`; `validateContractConfiguration` (`build.sbt:339-388`) is real and fails on empty discovery, wrong source dir, shared class dir, or test-tree inclusion |
| m-1 mapping enforcement | **CLOSED** | `build.sbt:274-337` normalizes `None` to `compile->compile`, requires `test->compile` for every edge into `tests`, collects forbidden edges and mapping mismatches; the log lists all 17 edges with mappings |
| m-5 double execution | **CLOSED** | exactly two `Test run` blocks in the final log, one per suite; `markTestRun` is the sole executor |
| M-2 root `src/**` unowned | **OPEN — amendment prepared, not effective** | live `docs/agents.md` unchanged; the diff closes it and excludes `src/main/**` in three places |
| m-2 envelope omits `src` | **OPEN — amendment prepared** | both hook files still end at `experiments`; the diff adds `src` identically to both |
| m-3 marker carve-out | **OPEN — amendment prepared** | the carve-out hunk bounds writes to the two marker files via `markTestRun` only |
| m-4 / m-6 | **ACCEPTED-RESIDUAL** | accepted by the orchestrator; recorded in `residuals.md` |

No new BLOCKER or MAJOR. New MINOR/NIT items raised this round (all since closed):

1. `human-gate.md` overstated `guard-dangerous.sh` rule 6 as a tree-wide fence —
   rule 6 is enumerated-path only. **Closed** by `factory-engineer`; the gate now
   states rule 6's actual coverage and that other control-plane paths are
   policy-level only.
2. Ledger offset annotation said `+05:00`; the observed offset is `UTC-05:00`
   (CDT, `date +%z` → `-0500`). **Closed** by `dependency-updater`.
3. `BuildPolicyContractSpec` did not assert `validateContractConfiguration` or
   `Contract/compile`, so deleting either from `check` would not fail the suite.
   **Closed** by `build-engineer`.
4. `BuildPolicyContractSpec` asserted suite execution order, which is not
   guaranteed (the contract suite actually starts first). **Closed** — only
   "both suites before the marker write" is asserted.

## Six-condition gate

| Condition | Round 2 |
|---|---|
| `sbt Test/compile` passes | PASS |
| `sbt check` green and repeatable | PASS (two independent green runs) |
| Gate is hard — failing suite cannot forge a marker | PASS |
| Module graph matches `CLAUDE.md` and is enforced | PASS |
| Contract configuration is real, not a no-op | PASS |
| Every build path and test source has a ratified owner; envelope covers it | **FAIL (conditional)** — amendment unratified |

## Reviewer's independence statement

Same `deepseek-flash` family as implementation; not cross-model validation.
Shared blind spots are possible, including assumptions about sbt configuration
delegation semantics, `buildDependencies.value.classpath` reporting, and the
sufficiency of the hook envelope. Live hook enforcement remains UNVERIFIED: no
passing command in this record proves that a hook fired.
