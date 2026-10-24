# Phase 2 amendment 03 human gate — exclude generated build state from the test gate

> **SIGNED**

No constitutional change is effective before human ratification and a session
restart. This gate was prepared by `factory-engineer`; it is not a decision, and
no value below may be pre-filled by an agent. This gate is separate from, and
additive to, `human-gate.md` (amendment 01) and `human-gate-02.md` (amendment
02). Neither earlier gate is modified by this one.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/24/26
- Human decision: I ratified
- Statement recorded verbatim: I ratify amendment 03 as recorded in docs/agent-runs/phase-02/proposed-amendment-03.diff
- Diff reviewed: `docs/agent-runs/phase-02/proposed-amendment-03.diff`
- Diff SHA-256 (agent-computed; verify before signing):
  `22d59b5a7de6a73d7cd7b3db6451105ef1251dbdac240e7ed3f93b993b120ab1`
- Accepted commit hash: ceaa7a4fd734c48da39d72953ed70c17338f800d
- Signature / initials: MN

## Exact ratification statement required

Record the following statement verbatim on the `Statement recorded verbatim:`
line. Any rewording, or recording `REJECTED`, is a different decision.

> I ratify amendment 03 as recorded in
> `docs/agent-runs/phase-02/proposed-amendment-03.diff`: both
> `verify-tests-ran.sh` hooks enumerate freshness candidates with
> `git ls-files --cached --others --exclude-standard`, making `.gitignore`
> authoritative for excluding generated build state such as `target/`, `.bsp/`,
> `.metals/`, `.bloop/`, and `.scala-build/` from the Stop and SubagentStop test
> gate, while a new untracked source file still counts as a source change; and
> `docs/agents.md` records that exclusion. I accept the six limits and
> conditions below. I understand that this amendment changes no role's tools,
> model binding, or routing, that it changes no gate decision other than the
> exclusion of generated state, and that it takes effect only after this
> ratification is applied, committed, and a fresh session starts.

## Six limits and conditions

1. **No tool, model, or routing change.** The diff touches no
   `.github/agents/**` or `.claude/agents/**` file. Every role keeps its current
   `tools:` field, every role stays bound to exactly `deepseek-flash`, and
   routing is unchanged. No agent body changes, so the documented
   `factory-engineer` adapted-mirror exception and the normalized-body result
   are unaffected.
2. **`.gitignore` becomes load-bearing for the gate.** This is the deliberate
   trade in the work order: instead of hard-coded prune rules, `.gitignore`
   decides what is generated state. `.gitignore` is owned by `build-engineer`
   under the ratified matrix. A future `.gitignore` change that ignores a real
   source tree would silently narrow the gate. The human accepts that gate
   correctness now depends on `.gitignore` accuracy, and that any ignore rule
   covering `build.sbt`, `project/**`, `modules/**`, `tests/**`, `datasets/**`,
   `infra/**`, `experiments/**`, or root `src/**` is a gate-affecting change
   requiring review as such. No executable fence in this amendment enforces
   that; tightening `guard-dangerous.sh` for `.gitignore` would be a separate
   guard amendment.
3. **Ignored files no longer count, including ignored files inside a source
   path.** A locally ignored file under `src/**` that is not tracked will not
   trigger the gate. Tracked files always count, even if a later ignore rule
   matches them, because `--cached` is included in the enumeration.
4. **A readable Git work tree is required for the primary path.** The pruned
   `find` fallback keeps the gate blocking when the root is not a Git work tree
   (for example an unpacked archive), but it prunes by directory name only and
   cannot read `.gitignore`, so the two paths can disagree about a file that is
   ignored for a reason other than one of the five pruned directory names.
5. **Every existing gate decision is unchanged.** `MAX_BLOCKS`, the failure
   record, exit 0 on pass, exit 2 on block, exit 0 after bounded exhaustion,
   the missing-marker block in the pre-first-run state, and the `rm -f` of gate
   state on a pass are the same code paths, untouched. A missing
   `source_paths` entry does not error: `git ls-files` ignores unmatched
   pathspecs and the fallback only receives existing paths. The only textual
   behaviour change is which path is named when several candidates are newer:
   `git ls-files` order is deterministic and lexicographic, whereas `find`
   returned an arbitrary match. Pass/fail is unchanged.
6. **Amendment 03 stacks on uncommitted amendments 01 and 02.** At preparation
   time `CLAUDE.md`, `docs/agents.md`, `.gitignore`, and both hooks already
   carry applied-but-uncommitted amendment 01/02 changes, and no accepted
   commit hash is recorded for either gate. The human must decide the commit
   order and must not commit 01, 02, and 03 as one undifferentiated change.
   The ratified order of operations ("commit the amendment, then restart") is
   not yet satisfied for amendments 01 and 02.

## Agent-assembled factual record (not approval)

Assembled by `factory-engineer` on 2026-10-24 from deterministic command
output. No item here is a human decision.

- **Diff shape.** Three files, five hunks, +83/−3:
  - `.claude/hooks/verify-tests-ran.sh` — 2 hunks: the working-directory note
    and the candidate enumeration plus `first_newer`.
  - `.github/hooks/verify-tests-ran.sh` — 2 identical hunks.
  - `docs/agents.md` — 1 hunk, +7/−1, recording the exclusion in the existing
    `verify-tests-ran.sh` bullet.
- **Applicability.** `git apply --check
  docs/agent-runs/phase-02/proposed-amendment-03.diff` exits **0**, and
  `git apply --check -v` reports the three paths with no warning.
- **Hook parity.** The amended hook files are byte-identical. SHA-256 of each
  amended hook is
  `8536b5d8661cd322a32c63782ef316a9240cb8d7163292d94e3666bd80b4c9ac`.
  `bash -n` exits 0 for both.
- **Live control plane unmodified by this work order.** SHA-256 of
  `.github/hooks/verify-tests-ran.sh`, `.claude/hooks/verify-tests-ran.sh`,
  `docs/agents.md`, and `.gitignore` equals the values captured before any
  command of this work order (`sha256sum -c` of the baseline file exits 0).
- **Deviation from the requested `git status` check.** `git status --short
  .github .claude docs/agents.md` is **not** empty: it lists exactly the
  pre-existing applied-but-uncommitted amendment 01/02 changes (`M` on the two
  hooks and `docs/agents.md`). This was true before this work order started.
  The check cannot be empty without committing, which the fence forbids, so
  the stronger evidence above (byte-for-byte equality to the captured
  baseline) is offered instead. This work order created no modification under
  `.github/**`, `.claude/**`, or `docs/agents.md`.
- **Probe matrix (isolated `/tmp` repositories, never the workspace).** A
  marker at 12:00, a tracked `src/main/scala/Main.scala` briefly set to 14:00,
  and `project/target/streams/compile/incOptions/_global/streams/out` at 13:00:

  | Case | Hook | Expected | Observed |
  |---|---|---|---|
  | Only ignored `target/` newer | current | exit 2, names the target file | exit 2, names `.../project/target/streams/.../out` |
  | Only ignored `target/` newer | amended | exit 0 | exit 0, no gate-state files |
  | New untracked `src/main/scala/Probe.scala` at 14:00 | amended | exit 2, names the source | exit 2, names `.../src/main/scala/Probe.scala` |
  | Tracked `Main.scala` touched at 14:00 | amended | exit 2, names the source | exit 2, names `.../src/main/scala/Main.scala` |
  | Marker absent | current | exit 2, missing-marker text | exit 2, attempt 1 |
  | Marker absent | amended | exit 2, missing-marker text | exit 2, attempt 1 |
  | Same newer source, `MAX_BLOCKS=3` | amended | 2,2,2 then 0 with failure record | 2,2,2 then 0, `blocks=4`, `PROBE FAILED` |
  | No `.git` work tree, `target/` newer | amended | exit 0 | exit 0 |
  | No `.git` work tree, source newer | amended | exit 2 | exit 2, names the source |

  The probe also confirms that absent `datasets/`, `infra/`, `experiments/`,
  and `tests/` entries do not error, because every case omits them.
- **False failure record observed at audit start.** This work order's first
  command found `.github/.test-gate-subagent-stop.failed` containing:

  ```text
  event=subagent-stop
  marker=.github/.last-test-run
  newest_source=/home/mngo/projects/ScholarChain/project/target/streams/compile/incOptions/_global/streams/out
  blocks=4
  status=PROBE FAILED - bounded continuation exhausted; completion is NOT verified
  ```

  This work order did not delete it. It was absent at the final check; the
  `.github/` directory mtime is `2026-10-24 15:41:54`, the marker mtime is
  `2026-10-24 15:39:08`, and no file under `project/target` is newer than the
  marker. That is consistent with the live Stop/SubagentStop hook later taking
  its documented pass path (`rm -f "$count_file" "$fail_file"`). The record is
  preserved verbatim above for the human record. The disappearance itself is
  a risk: a later pass erases the evidence of a real bounded-exhaustion
  failure.
- **Mode note.** `core.fileMode=false` in this checkout; the index records the
  hooks as `100644` while the working-tree files are `0755`. The patch carries
  `100644` metadata, matches the index, and changes content only.

## Post-ratification obligations

- Apply `proposed-amendment-03.diff` exactly; do not hand-edit either hook or
  `docs/agents.md`.
- Decide and record the commit order for amendments 01, 02, and 03. Commit each
  under its own human-owned commit hash; do not squash them.
- Restart the session before treating any of the three amendments as effective.
- Re-run `.github/hooks/validate-agent-files.sh` and expect the existing
  result (30 PASS / 1 WARN / 0 FAIL) with no new failure.
- Re-run a post-restart Stop-hook probe in a copy: an `sbt`-written
  `target/**` file newer than the marker must exit 0, and an edited
  `src/test/**` file must exit 2.
- Confirm `.github/hooks/verify-tests-ran.sh` and
  `.claude/hooks/verify-tests-ran.sh` remain byte-identical after application.
