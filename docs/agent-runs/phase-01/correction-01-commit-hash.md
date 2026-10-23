# Correction 01 — commit hash transcription in the Phase 1 gate

Status: correction record. The signed decision section is **not** edited.

## What is recorded

| Location | Value | Length | Resolves |
|---|---|---|---|
| `human-gate.md:36` — "Commit hash accepted" | `d0c115effaa252b194c2559a969197e69b1d34a` | 39 chars | **no** — `fatal: Needed a single revision` |
| `human-gate.md:76` — post-commit record (agent-assembled) | `0d0c115effaa252b194c2559a969197e69b1d34a` | 40 chars | yes |
| `human-gate.md:78` — post-commit record | `0d0c115effaa252b194c2559a969197e69b1d34a` | 40 chars | yes |
| `git rev-parse 0d0c115` | `0d0c115effaa252b194c2559a969197e69b1d34a` | 40 chars | yes |

The decision-cell string is the git-verified hash with the leading `0` dropped.
No second commit exists with the 39-character value.

## Deterministic evidence

    $ echo -n d0c115effaa252b194c2559a969197e69b1d34a | wc -c
    39
    $ git rev-parse --verify 'd0c115effaa252b194c2559a969197e69b1d34a^{commit}'
    fatal: Needed a single revision

    $ echo -n 0d0c115effaa252b194c2559a969197e69b1d34a | wc -c
    40
    $ git rev-parse --verify '0d0c115effaa252b194c2559a969197e69b1d34a^{commit}'
    0d0c115effaa252b194c2559a969197e69b1d34a

    $ git --no-pager log -1 --format='%H %ad %s' --date=iso 0d0c115
    0d0c115effaa252b194c2559a969197e69b1d34a 2026-10-23 00:26:45 -0500 phase-01: add ratified dual-path agent control plane

Recorded 2026-10-23 by the orchestrator.

## Effect

- The accepted commit is unchanged: `0d0c115effaa252b194c2559a969197e69b1d34a`.
- `commit.txt` and the phase index in `docs/agent-runs/README.md` cite the
  git-verified value.
- `human-gate.md:36` remains exactly as signed. The gate is immutable after
  signature; a human may append an acknowledgement, but no agent may rewrite
  the decision cell.
- The agent-assembled note at `human-gate.md:76` is imprecise: it states the
  human recorded the 40-character value in the decision section. It did not.
  The note is left unedited for the same reason.

## Residual risk

A future reader who resolves the decision cell literally will get an error. The
enclosing context (phase, date, author, subject, file count) makes the intended
commit unambiguous, and this record closes the gap.
