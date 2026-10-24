# Repair 02 human gate

> **SIGNED**

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 2026-10-24
- Statement recorded verbatim: I ratify repair-02
- **Decision: RATIFIED**
- Diff reviewed: `proposed.diff` (SHA-256
  `d4b42b9b3fc00e7d02351c5cc408607787358e275c41cd221e326a178b346f3b`)
- Files ratified, with SHA-256 at time of review:
  - `.github/hooks/guard-dangerous.sh`
    `9ef68a9ad67b335e1ada250e57ad3ca62537b52f8d0cec316350cc42a5214a1d`
  - `.claude/hooks/guard-dangerous.sh`
    `9ef68a9ad67b335e1ada250e57ad3ca62537b52f8d0cec316350cc42a5214a1d`
  - `.github/hooks/validate-agent-files.sh`
    `b0eacc28b631bdc85d1d4d558fd910253732cf715b97c7a00fe361fa10e5cde3`
  - `.claude/hooks/validate-agent-files.sh`
    `b0eacc28b631bdc85d1d4d558fd910253732cf715b97c7a00fe361fa10e5cde3`
  - `.vscode/settings.json`
    `df5cc8a94c4cef96dae1f9d4400990b7a994b624339ef0b316078a922371d2ca`
  - `docs/agents.md`
    `80a5403bbf496e8bebd1b05e1b97727158bf1e79b3332bdb79aa2888dc069890`
- Accepted commit hash: b88c75a0da1ed88c2bdbca315347d624952e58fb
- Signature / initials: MN
- Conditions recorded: The four limits

## Agent-assembled factual record (not approval)

Assembled by the orchestrator on 2026-10-24 from the agent's returned report and
independent re-verification. No item here is a human decision.

- Governing instructions: `work-order.md` (issued 2026-10-23, status set to
  RATIFIED by the human) and `addendum-01.md` (A1–A3, issued 2026-10-23, status
  set to RATIFIED by the human). The addendum wins for A1–A3 only.
- Responsible agent: `factory-engineer`. No other agent wrote to the control
  plane.
- Change set is uncommitted and unstaged at time of assembly:
  `git diff --cached --name-only` empty; `git status --short` shows the five
  modified tracked files plus untracked `.vscode/` and this evidence directory.
- Validator: `validate-agent-files.sh` exits 0 with **30 PASS**, 1 WARN (the
  documented `factory-engineer` adapted-mirror exception), 0 FAIL — identical on
  both path copies. Validator evidence: `validation.txt`.
- Acceptance matrix: 54 rows, 0 failures (tests 1–13 and 17–24 on both path
  sets; 16 probe-replay rows). Raw output: `command-output.txt`.
- Drift test: removing the `.claude/agents` suppression fails validation with a
  named assertion (5/5 cases). Restoring it returns 30 PASS.
- Hash pairs: both hook pairs are byte-identical within their pair, as required.
- `.vscode/` contains exactly `settings.json`; nothing under `.vscode/` was
  staged or committed. Ratified evidence under `probes/raw/**` was not modified;
  `inventory_probe.py` was not re-run.
- Effective runtime consequence, independently observed in session: the agent
  registry dropped from 36 entries to **18 unique roles**, and
  `factory-engineer` resolves to the `.github` body.

## Known limits the human is accepting

Recorded so the gate is not read as a completeness claim:

1. **Inline interpreter writes remain unfenced.** `python3 -c`, `node -e`, and
   `bash -c` heredocs can still mutate build-definition or constitutional paths
   for a non-owner role (exit 0). Documented in `docs/agents.md` under "Known
   limits of the guard". Closing it needs an OS-level or container boundary, not
   this hook.
2. **Deliberate over-breadth.** Any path with a `project` segment is treated as a
   build directory, so e.g. `docs/project/notes.md` is denied for non-build
   roles. Fails closed by intent.
3. **Tree-wide restore is denied to every non-human role**, including
   `build-engineer` and `factory-engineer`. They restore owned paths only.
4. **Live runtime role attribution remains UNVERIFIED.** Probe 6 verified
   declared fences; no probe forced a specialist write through the live runner
   under this new rule 8.

## Post-commit obligations

- Fresh session before the change is effective.
- After restart, confirm the registry still shows 18 unique roles and that
  `factory-engineer` resolves to the `.github` body.
- If the human accepts limit 1, no further work is required. If not, it becomes
  a new work order, not an edit to this one.
