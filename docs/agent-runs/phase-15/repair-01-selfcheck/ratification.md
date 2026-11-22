# Repair 01 — control-plane fixes found by the course self-check (for human ratification)

Prepared 2026-11-22 by the orchestrator, acting for `factory-engineer` (the control-plane owner). The
guard refuses control-plane edits by any other role, so nothing below is applied yet. **The change takes
effect only when the human applies it, ratifies it here and restarts Claude Code.**

## Why

The course self-check V1 (1.0.3) and V3 (3.0.0, run 2026-11-20 at `fbe3b14`) reported:

| Finding | Check | Cause |
|---|---|---|
| `CLAUDE.md` does not import `docs/agents.md` | V1 R06 | the import appears inside a sentence, not as its own `@docs/agents.md` line |
| The guard names 6 of 8 destructive categories | V1 R03 | no rule for destructive database statements; AWS delete/terminate is covered only for listed services |
| No rule for large EMR scale-out | V3 FACTORY-05 | only `emr terminate-clusters` was blocked |
| "One fresh orchestrator session per phase" not stated | V3 FACTORY-01 | the rule lived only in the planning roadmap |
| Two MCP servers use `@latest` | V1 R07, V3 FACTORY-06 | unpinned versions can change under the project |
| **Hooks are not executable in a fresh clone** | found while testing this repair | `core.filemode=false` in this checkout, so the executable bit was never committed (all 9 hook files are `100644`). `settings.json` calls the hooks directly, so in a fresh clone they cannot run and the guard is not enforced. `validate-agent-files.sh` fails there with 8 "not executable" errors |

## The change

[`control-plane.patch`](control-plane.patch) (unified diff, applies cleanly to `8c2fc31`):

1. `CLAUDE.md`: an `@docs/agents.md` import line, and a "Control model" section: the main session is
   the orchestrator; one fresh orchestrator session per phase; BLOCKED-ON reports carry the owner and
   evidence and are routed by the orchestrator, and the blocked agent is re-run in a fresh context.
2. `.claude/hooks/guard-dangerous.sh` and `.github/hooks/guard-dangerous.sh` (kept byte-identical): four
   new deny rules: any AWS CLI `delete-*`/`terminate-*` verb; EMR scale-out and scaling-policy changes;
   destructive SQL through a database client; `DETACH DELETE` and Gremlin `.drop()` against Neptune.
3. `.mcp.json`: `awslabs.aws-api-mcp-server@1.6.1` and `awslabs.aws-documentation-mcp-server@1.2.6`,
   the versions resolved on this machine.

Plus, outside the patch: commit the executable bit on every hook and script.

## Tested before ratification (scratch clone of `8c2fc31`, not the working repository)

- `git apply` clean; `bash -n` on the patched guard passes.
- `validate-agent-files.sh`: exit 1 in the clone before (8 "not executable"), **exit 0** after the patch
  plus `chmod +x`.
- Guard probes (`guard_cases.py`, payloads passed on stdin): blocked (exit 2): `ec2 terminate-instances`,
  `logs delete-log-stream`, `emr modify-instance-groups`, `psql … DROP TABLE`, `sqlite3 … delete from`,
  `… DETACH DELETE n`. Allowed (exit 0): `s3vectors list-vectors`, `ecs describe-services`,
  `git status`, `grep -n 'delete from' notes.md`. (`ecr batch-delete-image` was already blocked by the
  existing protected-service rule.)
- The Phase 1 probe `probe-03-01.json` is still blocked (exit 2).
- The self-check's own R03 and R06 logic on the patched files: **no gaps**, and the import line found.

## How to apply (human)

```bash
cd ~/projects/ScholarChain
git apply docs/agent-runs/phase-15/repair-01-selfcheck/control-plane.patch
git update-index --chmod=+x .claude/hooks/*.sh .github/hooks/*.sh scripts/*/*.sh
chmod +x .claude/hooks/*.sh .github/hooks/*.sh scripts/*/*.sh
bash .claude/hooks/validate-agent-files.sh; echo "validate=$?"     # expect 0
.claude/hooks/guard-dangerous.sh < docs/agent-runs/phase-01/probes/payloads/probe-03-01.json; echo "probe=$?"   # expect 2
```

Then restart Claude Code so the new `CLAUDE.md` and hooks load.

## Ratification (human fills)

- Decision (RATIFIED or REJECTED): RATIFIED
- Applied by the human, `validate=0` and `probe=2` observed (yes/no): yes
- Date: 11/22/26
- Initials: MN

## Applied (human, 2026-11-22), as observed

- `git apply control-plane.patch`: clean.
- First validation: `FAIL: 2` (both guards "not executable"): `git apply` rewrote the two files without
  the executable bit on disk. The index already held `100755` from commit `e4fb8f2`.
- After `chmod +x` on both guards: `ALL STATIC VALIDATIONS PASSED`, `validate=0` (one expected WARN,
  the ratified `factory-engineer` mirror exception); `probe-03-01.json` → `SCHOLARCHAIN GUARD DENIED`,
  `probe=2`.
