# Phase 2 human gate — build and repository skeleton

> **SIGNED**

This gate covers the Phase 2 build artifacts. It is separate from, and
subordinate to, `docs/agent-runs/phase-02/human-gate.md`, which governs the
control-plane amendment that must be ratified first. No value below may be
pre-filled by an agent.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/24/26
- Human decision: RATIFIED
- Statement recorded verbatim: I accept the Phase 2 build and repository skeleton
- Phase gate reviewed against: `work-order.md`, `validation.txt`,
  `review-report.md`, `re-review-report.md`, `residuals.md`
- Accepted commit hash:
- Signature / initials: MN

## Ratification statement to record

> I accept the Phase 2 build and repository skeleton as recorded in
> `docs/agent-runs/phase-02/`: `sbt Test/compile` and `sbt check` are green with
> two distinct suites executing once each; the module graph conforms to
> `CLAUDE.md`; every dependency and plugin version is pinned in
> `project/Dependencies.scala`; no application logic is present; and the residual
> findings m-4 and m-6 are accepted as recorded in `residuals.md`. I understand
> that this gate takes effect only after the Phase 2 amendment gate is ratified,
> applied, committed, and the session restarted.

## Order of operations (both gates)

1. Ratify and sign `human-gate.md` (amendment).
2. Apply `proposed-amendment.diff` exactly — no hand edits.
3. Commit the amendment; record the accepted commit hash in that gate.
4. **Restart the session.** The amendment is not effective before the restart.
5. Re-run `bash .github/hooks/validate-agent-files.sh` (expect 30 PASS / 1 WARN / 0 FAIL)
   and the post-restart Stop-hook probe against an edited `src/test/**` file.
6. Re-run `sbt check` and confirm it is still green.
7. Sign this gate and commit the Phase 2 build artifacts.

## Phase 2 verified facts (agent-assembled; verify before signing)

| Gate condition (`README.md`) | Result | Evidence |
|---|---|---|
| No application logic is present | PASS | only build-policy code: `project/Dependencies.scala`, `BuildDefinitionSpec`, `BuildPolicyContractSpec`; all module trees are `.gitkeep` |
| `sbt Test/compile` succeeds | PASS | EXIT 0 — `validation.txt` §1 |
| `sbt check` has a stable definition | PASS | single alias; deterministic order; markers written last and only on success — `validation.txt` §3-5 |
| The module graph does not create cycles | PASS | `validateModuleGraph` lists and enforces all 17 edges and their mappings — `validation.txt` §9 |
| Dependency versions appear in one ledger | PASS | nine exact pins in `project/Dependencies.scala`; no floating versions — `validation.txt` §10 |
| Code review returns APPROVE | CONDITIONAL | round 2: APPROVE WITH CONDITIONS, conditional on the amendment being ratified — `re-review-report.md` |

## Conditions

1. The amendment gate must be ratified, applied, committed, and the session
   restarted before this gate is effective.
2. Commit only the Phase 2 artifacts. Neither `.github/.last-test-run`,
   `.claude/.last-test-run`, nor any `target/` output may be committed; both
   markers and all build outputs are gitignored.
3. `project/Dependencies.scala` is committed as written by `dependency-updater`;
   no version value may be changed by another role.
4. m-4 and m-6 are accepted only as described in `residuals.md`; if the human
   rejects either, it returns to `build-engineer` before this gate is signed.
5. `sbt check` must be re-run green after the restart, and the result recorded
   before the commit hash is accepted.

## Known unverified items

- Live hook enforcement is not proven by any command in this record; the
  post-restart probe is the evidence.
- Review and implementation used the same `deepseek-flash` family; this is not
  cross-model validation.
- The build pins the compile surface to upstream Hadoop 3.4.2 / Spark 3.5.8,
  matching the documented EMR 7.x runtime. Any runtime outside JDK 17 will
  reject these artifacts.

## Update 2026-10-24 — the build is now a cross-build

The project author ratified a cross-build (Spark jobs in Scala 2.12, `core`
compiled for both lines) and the human architect chose to implement it now with
Spark on Scala 2.12.21. The facts in the table above remain true for the Scala 3
line; see `cross-build-record.md` for the full cross-build evidence and review.

| Cross-build condition | Result | Evidence |
|---|---|---|
| `core`/`entityResolution` cross-built for 3.3.9 and 2.12.21 | PASS | `scalaLine:` output in `raw-sbt-check-cross-build.log` |
| `sparkAnalytics` on 2.12.21 with `_2.12` Spark artifacts, zero `_2.13` | PASS | `raw-spark-classpath-2.12.log` |
| 2.12 compiler flags actually accepted by scalac | PASS | `scala212Probe` compiles a generated source with `-Ywarn-value-discard` |
| `check` reports source/test counts honestly instead of implying suites ran | PASS | marker lists `sparkAnalytics … tests=0` |
| Scala 3 suites run through a real aggregate, not root-only | PASS | `ScopeFilter` over projects with suites; both suites 8/8 and 6/6 |
| Spark code compiles and Spark tests pass under 2.12 | **NOT PROVEN** | no Spark source exists yet; Phase 6 obligation |

### Additional gates now required before this gate is effective

1. **Amendment 02 signature is incomplete.** `human-gate-02.md` records
   `RATIFIED` with a human of record and date, but the `Statement recorded
   verbatim:` line, `Accepted commit hash:`, and `Signature / initials:` are
   blank. The gate's own terms require the verbatim statement. Complete the
   record before the amendment is applied.
2. **Amendment 03 (hook scope) is prepared and unsigned.**
   `proposed-amendment-03.diff` prunes generated build state (`target/`, `.bsp/`,
   `.metals/`, `.bloop/`, `.scala-build/`). Without it, any `sbt` invocation
   after the marker re-trips the Stop gate and can produce a false
   `PROBE FAILED` record. See `human-gate-03.md`.
3. **Amendment 02 text is not applied.** `CLAUDE.md` and `docs/agents.md` still
   describe a single-Scala build. `build.sbt` states this honestly; no one may
   claim the constitution already encodes the cross-build.
4. **Reproducibility warning.** `sbt ++2.12.21` is mandatory for Spark work. A
   bare `sbt sparkAnalytics/Compile/compile` fails; a bare root `sbt compile`
   silently excludes `sparkAnalytics`.
