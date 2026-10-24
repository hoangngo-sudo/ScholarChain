# Phase 2 gate review — round 1 (read-only)

Reviewer: `code-reviewer` (separate session, separate context, read-only tool fence)
Model: `deepseek-flash` (DeepSeek V4.1 Flash) — same family as implementation.
**This is not cross-model validation.** Shared blind spots are disclosed.

Verdict: **REQUEST CHANGES**

## Findings raised

### MAJOR

**M-1 — `Contract/test` was a proven no-op, and the orchestrator's evidence claim was wrong.**
`config("contract") extend Test` plus `Contract / sourceDirectory` assigned after
`inConfig(Defaults.configSettings)` meant the contract configuration compiled
nothing and inherited `Test/test-classes`.

Observed evidence:
- `/tmp/verify-check.log` had exactly two `Test run … BuildDefinitionSpec … 4 total`
  blocks (the alias's `Test/test` and `markTestRun`'s internal re-run). No contract run.
- `target/streams/contract/_global/_global/definedTestNames/data` == `[]`.
- `target/streams/contract/compileIncremental/.../out` — `current source = Set()`.
- `target/streams/contract/dependencyClasspath/.../export` contained `test-classes`.

Correction recorded: the orchestrator's statement "`Contract/test` 4/4 pass" was
false and is retracted. The two 4/4 blocks were `Test/test` and its re-run.

Owner: `build-engineer`. Also: orchestrator evidence correction.

**M-2 — the only test sources sat outside every ratified ownership grant.**
`docs/agents.md` grants `build-engineer` build paths only and `test-engineer`
`tests/**` only; root `src/test/**` and `src/contract/**` were unassigned.
Owner: `factory-engineer` prepares the amendment; human architect ratifies.

### MINOR

- **m-1** `validateModuleGraph` discarded `dep.configuration`, so scope direction
  (`test->compile`) was unenforced.
- **m-2** the Stop/SubagentStop envelope (`build.sbt project modules tests datasets
  infra experiments`) did not cover root `src/`, so editing the build-policy tests
  did not require a fresh marker.
- **m-3** `markTestRun` writing `.github/.last-test-run` needs an explicit
  generated-state carve-out against `CLAUDE.md`'s "sole writer" wording.
- **m-4** `scalafmt 3.11.5` and `sbt 1.13.0` are pinned outside the ledger
  (both compiler/launcher-forced); `validateVersionLedger` guards only the plugin pin.
- **m-5** `check` executed each suite twice.
- **m-6** `dockerLocal` asserts only the `:latest` rule, not pinned JRE / non-root /
  memory limits.
- **m-7** no `docs/agent-runs/phase-02/` record existed; the ledger report's
  `STATUS: BLOCKED-ON` was stale.

### NIT
`-Dscholarchain.scala.version` duplicated across configs; `validateVersionLedger`
name overstates its scope; `0.1.0-SNAPSHOT` is a project version not a dependency
version; the Scala-3-consumes-2.13-binary rule is comment-only.

## Six-condition gate

| Condition | Round 1 |
|---|---|
| No application logic | PASS |
| `sbt Test/compile` succeeds | PASS |
| `sbt check` has a stable definition | PASS with M-1 caveat |
| Module graph acyclic | PASS |
| Versions in one ledger | PASS with m-4 caveat |
| Code review APPROVE | **FAIL** |
