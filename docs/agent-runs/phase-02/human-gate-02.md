# Phase 2 amendment 02 human gate — cross-build version compatibility

> **SIGNED**

No constitutional change is effective before human ratification and a session
restart. This gate was prepared by `factory-engineer`; it is not a decision, and
no value below may be pre-filled by an agent. This gate is separate from, and
additive to, `human-gate.md` (amendment 01). Neither gate modifies the other.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/24/26
- Human decision: RATIFIED
- Statement recorded verbatim: I ratify amendment 02 as recorded in docs/agent-runs/phase-02/proposed-amendment-02.diff
- Diff reviewed: `docs/agent-runs/phase-02/proposed-amendment-02.diff`
- Diff SHA-256 (agent-computed; verify before signing):
  `7aa0ff912199d92ce078cede9a9ad203f8a3f9b01f68c449e05f612ac5eb235a`
- Accepted commit hash: 3c22e25fa15b9f7cf18613d9b759646efa74a9ff
- Signature / initials: MN

## Exact ratification statement required

Record the following statement verbatim on the `Statement recorded verbatim:`
line. Any rewording, or recording `REJECTED`, is a different decision.

> I ratify amendment 02 as recorded in
> `docs/agent-runs/phase-02/proposed-amendment-02.diff`: the ScholarChain build
> is a cross-build; `core` and `entityResolution` compile for both Scala 3.3.x
> and Scala 2.12.x; `sparkAnalytics` is fixed to Scala 2.12.21 because Spark
> 3.5.8 publishes no Scala 3 artifacts; `hadoop`, `storage`, `rag`, `services`,
> and `tests` remain Scala 3.3.x; source in a cross-built module must compile
> under both compilers and every library it uses must publish for both binary
> versions; a Scala 3 module must never depend on a Scala 2.12-only module and a
> Scala 2.12 module must never depend on a Scala 3-only module, so
> `sparkAnalytics` must not depend on `services`, `rag`, or `storage`; and
> `tests` is Scala 3.3.x only, depends on all production modules except
> `sparkAnalytics`, and Spark graph assertions live in
> `modules/spark/src/test/scala/**` owned by `spark-engineer`. I accept the five
> limits and conditions below. I understand that this amendment changes no
> role's tools, model, or routing; that `project/Dependencies.scala` gains only
> the `scala212` version value under `dependency-updater`'s existing ownership;
> that the build change itself is a separate work order for `build-engineer` and
> `dependency-updater`; and that the amendment takes effect only after this
> ratification is committed and a fresh session starts.

## Five limits and conditions

1. **No tool, model, or routing change.** The diff touches no
   `.github/agents/**` or `.claude/agents/**` file. Every role keeps its current
   `tools:` field, every role stays bound to exactly `deepseek-flash`, and
   routing is unchanged. `validate-agent-files.sh` parity compares agent bodies
   only; since no body changes, the normalized-body result and the documented
   `factory-engineer` adapted-mirror exception are unaffected.
2. **Constitutional text only; implementation is deferred and separately
   owned.** This diff changes no `build.sbt`, `project/**`, or source file. At
   audit time the working-tree `build.sbt` still declared `spark-core_2.13` and
   `spark-sql_2.13` and still built `sparkAnalytics` as a Scala 3 project.
   After ratification the
   text is ahead of the code until `build-engineer` changes the build structure
   and `dependency-updater` confirms the `scala212` value. No agent may cite the
   ratified text as evidence that the build already cross-builds.
3. **Permanent source-narrowing in `core` and `entityResolution`.** Those two
   modules lose all Scala 3-only syntax (`enum`, `given`/`using`, union and
   intersection types, `*` varargs, `extension` methods) and all Scala 2-only
   syntax (for example procedure syntax, `do`/`while`, existential types), and
   every library they use must publish for both binary versions. This is a
   durable restriction on how domain code is written, not a one-time migration.
   Any proposed library addition to those modules requires an artifact check for
   both binary versions before it is accepted.
4. **`tests` no longer covers `sparkAnalytics`, and one JVM cannot link both.**
   `tests` stays Scala 3.3.x because it depends on `services`, which is Scala 3
   only. Scala 3 and Scala 2.12 artifacts are binary incompatible, so no single
   test classpath can contain both `services` and `sparkAnalytics`. The human
   accepts that end-to-end assertions spanning both sides must be split into two
   suites with on-disk fixtures or contract records, and that `test-engineer`
   must never add a `tests` → `sparkAnalytics` edge to recover a single-JVM
   test.
5. **Definition of done expands for cross-built modules.** A cross-built module
   is done only when it compiles and tests under both compilers. `sbt check`
   remains the repository definition of done only once the build alias actually
   covers both versions; the existing Phase 2 `sbt check` result was produced
   under Scala 3.3.9 alone and is not a cross-build proof. `build-engineer` must
   extend the gate, and `verify-tests-ran.sh` already monitors `modules/**`, so
   each compile pass requires a fresh test marker.

## Agent-assembled factual record (not approval)

Assembled by `factory-engineer` on 2026-10-24 from deterministic command output.
No item here is a human decision.

- **Diff shape.** Two files, four hunks, +93/−18:
  - `CLAUDE.md` — 1 hunk, +43/−13: the module-boundary heading, the module table
    gains a `Scala versions` column and the amended `tests` row, plus the
    source-compatibility law, the binary-version boundary law, and the
    Tests/Spark edge exception.
  - `docs/agents.md` — 3 hunks, +50/−5: the status paragraph, the
    `spark-engineer` and `test-engineer` matrix rows, and a new
    `## Cross-build version compatibility` section with a
    `### Cross-build ownership` subsection.
- **Applicability.** `git apply --check
  docs/agent-runs/phase-02/proposed-amendment-02.diff` exits **0** with no
  warning.
- **Independence from amendment 01.** In two isolated copies of `HEAD`, the two
  amendments apply in either order (01 then 02, and 02 then 01), each step
  passing `git apply --check` first. The resulting changed-file set is the
  union of the two amendments.
- **Live control plane unmodified.** `git status --short CLAUDE.md docs/agents.md
  .github .claude` is empty, and `git diff --stat HEAD -- CLAUDE.md
  docs/agents.md` is empty. SHA-256 of each working-tree file equals its
  `git show HEAD:<path>` value:
  - `CLAUDE.md` — `9f2e34f00bc523f1ff5e7cc06a53314a4c2c5661f8b9510067515bb61ca1d9da`
  - `docs/agents.md` — `80a5403bbf496e8bebd1b05e1b97727158bf1e79b3332bdb79aa2888dc069890`
- **Parity unaffected.** No `.github/agents/**` or `.claude/agents/**` path
  appears in the diff. In an isolated copy of `HEAD` with amendment 02 applied,
  `.github/hooks/validate-agent-files.sh` exits **0** with **30 PASS**, **1
  WARN** (the documented `factory-engineer` adapted-mirror exception), and **0
  FAIL**. The `git archive` copy records the hooks as `100644` because
  `core.fileMode=false` in this checkout, so the hook scripts were given the
  working tree's executable bits before the validator run; amendment 02 touches
  no hook and changes no mode.
- **Library availability probe.** Maven Central returns **200** for
  `upickle_2.12/4.4.3` and `munit_2.12/1.3.6`, so the current `core` pins are
  satisfiable under Scala 2.12. This is an artifact-availability check only,
  not a compile run.
- **Spark publication probe.** Maven Central returns **200** for
  `spark-core_2.12/3.5.8` and `spark-core_2.13/3.5.8`, and **404** for
  `spark-core_3/3.5.8`, which substantiates the "no Scala 3 artifacts" reason
  for the 2.12.21 pin.
- **Working-tree context observed at audit time.** `build.sbt` and
  `project/Dependencies.scala` are untracked Phase 2 artifacts. The ledger
  already contained `val scala212: String = "2.12.21"` when read at
  `2026-10-24T20:17:21Z`; this work order did not write or modify it. `build.sbt`
  still carries the single-version Spark configuration described in condition 2.
  Unrelated Phase 2 artifacts remain untracked. This amendment authorizes no
  change to them.

## Post-ratification obligations

- Apply `proposed-amendment-02.diff` exactly; do not hand-edit `CLAUDE.md` or
  `docs/agents.md`.
- Commit the amendment under the human-owned commit hash recorded above.
- Restart the session before treating the amendment as effective.
- Re-run `.github/hooks/validate-agent-files.sh` after applying and expect
  30 PASS / 1 WARN / 0 FAIL.
- Issue the separate `build-engineer` work order for the cross-build structure:
  `crossScalaVersions` for `core` and `entityResolution`, `scalaVersion
  := Dependencies.scala212` for `sparkAnalytics`, `_2.12` Spark artifacts,
  removal of the `sparkAnalytics` edge from `tests`, and the corresponding
  updates to `validateModuleGraph` and the build-policy assertions.
- `dependency-updater` confirms the `scala212` value and records the artifact
  availability evidence; version values remain its ownership.
- Record raw `+compile` and `+test` (or the ratified cross-build alias) output
  for both Scala versions before claiming the cross-build definition of done.
- Amendment 01 and amendment 02 may be applied and committed in either order;
  no hunk overlaps. Apply each patch exactly as written.
