# Phase 2 amendment human gate — gaps M-2, m-2, m-3

> **SIGNED**

No constitutional change is effective before human ratification and a session
restart. This gate was prepared by `factory-engineer`; it is not a decision, and
no value below may be pre-filled by an agent.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/24/26
- Human decision: RATIFIED
- Statement recorded verbatim: I ratify the Phase 2 amendment covering gaps M-2, m-2, and m-3 as recorded in docs/agent-runs/phase-02/proposed-amendment.diff
- Diff reviewed: `docs/agent-runs/phase-02/proposed-amendment.diff`
- Diff SHA-256 (agent-computed; verify before signing):
  `31137e8012755798d4fa2df7cdc0c92d731faef2f43ffd1535d96123ca8158f4`
- Accepted commit hash: b749e56cd623aa80bdf4c9d71aebe3d4351af82d
- Signature / initials: MN

## Exact ratification statement required

Record the following statement verbatim on the `Statement recorded verbatim:`
line. Any rewording, or recording `REJECTED`, is a different decision.

> I ratify the Phase 2 amendment covering gaps M-2, m-2, and m-3 as recorded in
> `docs/agent-runs/phase-02/proposed-amendment.diff`: root build-policy test
> sources `src/test/**` and `src/contract/**` are owned by `build-engineer` and
> are explicitly outside the `tests/**` grant to `test-engineer`; generated,
> gitignored test markers are a documented non-authoritative carve-out; and both
> `verify-tests-ran.sh` path sets monitor root `src/**`. I accept the four limits
> and conditions below, and I understand that the amendment changes no role's
> tools, model, or routing and takes effect only after this ratification is
> committed and a fresh session starts.

## Four limits and conditions

1. **No tool, model, or routing change.** The diff touches no
   `.github/agents/**` or `.claude/agents/**` file. Every role keeps its current
   `tools:` field, every role stays bound to exactly `deepseek-flash`, and
   routing is unchanged. Agent-body parity is preserved: the documented
   `factory-engineer` adapted-mirror exception remains the sole body-parity
   exception. Hook byte-equivalence rests on the identical diff hunks applied to
   both hook files and on the matching SHA-256 in the factual record below, not
   on `validate-agent-files.sh`: that script's parity comparison covers only
   `.claude/agents` vs `.github/agents` bodies (`:255-273`), and its hook checks
   cover only executability and `bash -n` (`:380-393`). It does **not** detect
   hook drift between the two path sets.
2. **The test-gate envelope is broader than the grant.** Adding `src` to
   `verify-tests-ran.sh` means any file under root `src/**` newer than the
   marker triggers the Stop/SubagentStop gate, not only `src/test/**` and
   `src/contract/**`. The envelope requires a fresh marker; it grants no write
   authority to any role.
3. **The ownership grant is narrow.** `build-engineer` receives root
   `src/test/**` and `src/contract/**` only, as build-policy assertions. Any
   root `src/main/**` or other root `src/**` path remains unassigned and requires
   a separate ratified amendment. `test-engineer`'s `tests/**` grant is not
   widened.
4. **The marker carve-out is narrow.** The carve-out covers only the generated,
   gitignored marker and gate-state files. It does not authorize any other write
   under `.github/**` or `.claude/**`, and hand-editing a marker remains
   forbidden. `guard-dangerous.sh` rule 6 (`:186-200`) is an enumerated-path
   fence, not a tree-wide one: it names `.mcp.json`, `.vscode/settings.json`,
   `CLAUDE.md`, `docs/agents.md`, `.claude/{settings.json,agents/,hooks/,commands/}`
   and `.github/{settings.json,agents/,hooks/,commands/}`, and it does **not**
   match `.github/.last-test-run`, `.github/workflows/**`, or
   `.claude/.last-test-run`. For those paths the ownership rule is policy-level
   (documented in `docs/agents.md`), not backed by an executable fence; closing
   that gap would be a separate guard amendment, outside this one. Live hook
   enforcement remains **UNVERIFIED** until a post-restart probe.

## Agent-assembled factual record (not approval)

Assembled by `factory-engineer` on 2026-10-24 from deterministic command output.
No item here is a human decision.

- **Diff shape.** Three files, six hunks total:
  - `.claude/hooks/verify-tests-ran.sh` — 1 hunk, +1/−1 (adds `"src"` to
    `source_paths`).
  - `.github/hooks/verify-tests-ran.sh` — 1 hunk, +1/−1 (identical change).
  - `docs/agents.md` — 4 hunks, +31/−3: `build-engineer` matrix row, two
    one-writer clarifications (root build-policy test ownership and the
    generated-marker carve-out), the `verify-tests-ran.sh` hook-policy
    description, and proposed authority-matrix entry 10.
- **Applicability.** `git apply --check -v
  docs/agent-runs/phase-02/proposed-amendment.diff` exits 0 with no warning.
- **Live control plane unmodified.** `git status --short -- docs/agents.md
  .github/hooks/verify-tests-ran.sh .claude/hooks/verify-tests-ran.sh` is empty.
  SHA-256 of each working-tree file equals its `git show HEAD:<path>` value:
  - `docs/agents.md` — `80a5403bbf496e8bebd1b05e1b97727158bf1e79b3332bdb79aa2888dc069890`
  - `.github/hooks/verify-tests-ran.sh` — `4110fb24d13f4a8efaca2ee9d3b894021da7e7c4f05ec32f57253cd793d69bd8`
  - `.claude/hooks/verify-tests-ran.sh` — `4110fb24d13f4a8efaca2ee9d3b894021da7e7c4f05ec32f57253cd793d69bd8`
- **Copy-only validation.** The patch was applied to `/tmp/phase02-amend/validate-root`,
  never in place. `validate-agent-files.sh` there exits 0 with **30 PASS**,
  **1 WARN** (the documented `factory-engineer` adapted-mirror exception), and
  **0 FAIL**.
- **Bounded hook probe.** In an isolated probe root with a marker at 12:00 and
  `src/test/Probe.scala` at 13:00: the pre-amendment hook exits 0 (envelope does
  not include `src`); the post-amendment hook exits 2 with
  `Newest source: .../src/test/Probe.scala`; after refreshing the marker to
  14:00 it exits 0. The change is effective and does not fabricate a pass.
- **Hook parity.** The two amended hook files are byte-identical after the
  change (SHA-256 `368ca5b3f11ddc569fdb3a7b144c76a9886f7581327e46a3258bda39961b17d6`).
- **Mode note.** `core.fileMode=false` in this checkout; the index records the
  hooks as `100644` while the working-tree files are `0755`. The patch carries
  `100644` metadata and changes content only; it does not alter executable
  permissions.
- **Working-tree context.** Unrelated Phase 2 artifacts remain untracked in the
  repository. This amendment authorizes no change to them.

## Post-ratification obligations

- Apply `proposed-amendment.diff` exactly; do not hand-edit the three files.
- Commit the change under the human-owned commit hash recorded above.
- Restart the session before treating the amendment as effective.
- Re-run `.github/hooks/validate-agent-files.sh` after applying and expect
  30 PASS / 1 WARN / 0 FAIL.
- Run one post-restart Stop-hook probe against an edited `src/test/**` file to
  move live enforcement from UNVERIFIED to verified.
