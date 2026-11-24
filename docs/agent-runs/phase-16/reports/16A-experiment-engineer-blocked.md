# Order 16-A — `experiment-engineer` — BLOCKED-ON (model unavailable)

Recorded by the orchestrator, 2026-11-23, Claude Code desktop session.

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: human architect
BLOCKED-ON EVIDENCE: the subagent terminated before its first tool call with
`model_not_found` (HTTP 404, request id `req_011ChLUFCWidGGQvQhUeQPRU`, model sent to the API:
`deepseek-flash`). `.claude/agents/experiment-engineer.md:5` binds `model: deepseek-flash`, which this
Claude Code runtime cannot resolve.

Effect: no file was written (`experiments/evaluation/` does not exist; `git status` unchanged apart from
this record and `prompt.md`).

Rule applied: `CLAUDE.md` "Model policy" and `docs/agents.md` "Model policy" — if `deepseek-flash` is
unavailable, stop and escalate; no fallback or substitution. Precedent: `phase-08/reports/S2-rag-blocked.md`.

The orchestrator did not perform the specialist's work.

Routing decision (human, in session, 2026-11-23): "we can use the copilot". Phase 16 continues in the
active VS Code Copilot runtime (`.github/agents/**`), where `deepseek-flash` resolves.
