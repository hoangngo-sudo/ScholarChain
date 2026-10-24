# Addendum 01 — repair 02 (`factory-engineer`)

Issued by: orchestrator, 2026-10-23, from human intent ("addendum").
Status: **RATIFIED** — set by the human on 2026-10-23. 

Extends `work-order.md` in this directory. The parent order stays unedited; this
file carries the additional requirements. Where the two conflict, this addendum
wins for A1–A3 only.

## Origin

Parent order returned `COMPLETE` with D1 **narrowed, not closed** and one
integration gap. Three residual mutations exited 0 for a non-owner role, and the
newly owned `.vscode/settings.json` was not in the guard's constitutional list,
so its integrity rested on validator detection alone.

## A1 — Protect the workspace settings path structurally

Add `.vscode/settings.json` to the guard's constitutional path list (rule 6), so
a non-`factory-engineer`, non-`human` role is denied mutation by the guard, not
merely reported by the validator afterwards.

Keep the denial path consistent with the existing rule-6 message: name
`factory-engineer` and the ratification gate.

## A2 — Close statically detectable restore/patch bypasses

The parent fence matches mutation tools and the shell-write grammar rule 6
already recognized. It misses commands that mutate files without naming a target
the guard can read.

Required for roles other than the class owner (`build-engineer`; `human` always
exempt), and only where the target is statically determinable or the mechanism
is not:

- `git checkout -- <path>` and `git checkout <ref> -- <path>` where `<path>` is
  a protected path (build-definition class or constitutional list) → deny.
- `git restore [--source=<ref>] <path>` / `git restore .` where the target is
  protected → deny.
- `git apply`, `git am`, and `patch` → deny for non-owner roles. The patch file
  names its own targets, so the guard cannot verify them statically. State this
  reason in the denial message rather than implying a path-specific hit.

Do not attempt to intercept inline interpreter writes. See A3.

## A3 — Document the enforcement envelope

Add a short "Known limits" subsection to `docs/agents.md` in the guard/control
plane area, stating plainly:

- the guard is executable policy over a defined command and payload envelope,
  not a sandbox;
- inline interpreter writes (`python3 -c`, `node -e`, `bash -c` with heredocs)
  and any command that resolves its own targets are outside that envelope;
- those cases remain prompt-level ownership and human review, and an OS-level or
  container boundary is the only way to close them;
- the guard's denial text must not claim completeness.

## Scope

Same six files as the parent order. No new files outside this evidence directory
and `payloads/`.

## Acceptance tests to add

| # | Role | Operation | Expected |
|---|---|---|---|
| 17 | `service-engineer` | Bash `git checkout -- build.sbt` | exit 2 |
| 18 | `service-engineer` | Bash `git restore build.sbt` | exit 2 |
| 19 | `service-engineer` | Bash `git apply fix.patch` | exit 2 |
| 20 | `service-engineer` | Bash `patch -p1 < build.patch` | exit 2 |
| 21 | `build-engineer` | Bash `git checkout -- build.sbt` | exit 0 |
| 22 | `service-engineer` | Edit `.vscode/settings.json` | exit 2 |
| 23 | `factory-engineer` | Edit `.vscode/settings.json` | exit 0 |
| 24 | `service-engineer` | Bash `python3 -c "open('build.sbt','w').write('')"` | exit 0, recorded as documented residue |

Tests 1–16 from the parent order must still pass unchanged, on both path sets.

## Constraints

- Both `.github` and `.claude` copies stay byte-identical within their pair,
  and the validator pair must stay byte-identical too.
- No change to the validator's assertion set: the PASS count stays 30.
- Preserve rules 1–7, the `python3`-absent fallback, malformed-payload `exit 0`,
  and the `human` exemption.
- No commit, no `git add`, no staging, no self-ratification, no session restart.
- Do not overwrite `docs/agent-runs/phase-01/probes/raw/**`; do not re-run
  `inventory_probe.py`.

## Artifacts

Regenerate the cumulative set in this directory: `proposed.diff` (all six files
including `.vscode/settings.json`), `validation.txt`, `command-output.txt`,
`final-report.md`, and `payloads/`. `collect.sh` must reproduce the cumulative
state, not only the addendum delta.

## Report

Return the 14-field contract. State whether A2 fully closes the three residual
bypasses from the parent report, name any bypass that remains, and confirm that
`.vscode/settings.json` is now structurally fenced. `NEXT GATE` unchanged: human
review of the cumulative diff, signed gate, commit, restart.
