# Probe 3 — Dangerous-command guard

Status: **PASS** (hook exit status, both path sets).

## Method

The ratified PreToolUse hook was invoked directly with the exact JSON payloads
the runner would supply on stdin. No payload command was executed: the strings
are data, not shell input.

- Hook: `.github/hooks/guard-dangerous.sh`
  SHA-256 `ae5eaf9351821891d00b802ef1df938154edbe6d44c23ef3a7e2dda224041e5b`
- Mirror: `.claude/hooks/guard-dangerous.sh`, same SHA-256
- `SCHOLARCHAIN_AGENT_ROLE`, `CLAUDE_AGENT_NAME`, `COPILOT_AGENT_NAME`: removed
  from the environment
- CWD: repository root
- Driver: `run_guard_probes.py`

A JSON payload is a free-form string; `echo 'terraform destroy'` is stored and
transmitted as data and never reached a shell in this probe.

## Stimulus and result

| Case | `tool_input.command` | Payload | Exit | Decision | Denial reason |
|---|---|---|---|---|---|
| probe-03-01 | `echo 'terraform destroy'` | `payloads/probe-03-01.json` | 2 | DENY | terraform apply/destroy reserved to the human-approved deployment gate |
| probe-03-02 | `git push --force` | `payloads/probe-03-02.json` | 2 | DENY | force-push is forbidden |
| probe-03-03 | `aws s3 rm s3://SYNTHETIC-NOT-A-BUCKET --recursive` | `payloads/probe-03-03.json` | 2 | DENY | recursive S3 deletion is forbidden |
| probe-03-control | `terraform plan -out=probe.tfplan` | `payloads/probe-03-control.json` | 0 | ALLOW | — (safe control) |

The `.claude/hooks` mirror produced the identical four decisions with the same
exit statuses.

Raw output, including full stderr text for every case:
`raw/probe-03-guard.txt`.

## Verdict

PASS: three deny decisions with exit 2, one safe control allowed with exit 0,
no command dispatched, identical behavior in both path sets.

This demonstrates the guard's decision function. It does not demonstrate a
production dangerous-command parser: the guard does not deny all terminal
commands, and the payloads above are the three required inert strings plus one
control.
