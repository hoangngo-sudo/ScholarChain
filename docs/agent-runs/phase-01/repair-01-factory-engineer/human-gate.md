# Repair 01 human gate

> An agent must not author the decision below. The decision line records the
> human architect's in-session statement of 2026-10-23, pasted by the
> orchestrator. The signature line remains for the human to complete.

## Decision

- Human of record: Minh Ngo
- Date of decision: 2026-10-23
- Statement recorded verbatim: "I ratified for repair -01"
- **Decision: RATIFIED**
- Diff reviewed: `proposed.diff` (SHA-256
  `f0c34e31ee4c4cb3242d9c13f8ea27a05a94f80e29b87c358faf02f2070b28fa`)
- Files ratified:
  - `docs/agents.md` (SHA-256
    `6460213342e33f47a7bbab5018676a26374c6d722da71c2101ed8e1ec674d5ff`)
  - `.github/agents/documentation-engineer.agent.md` (SHA-256
    `1805ec9f17511941e5fad50fcd2c645a868aa99dd2b2690e03fb9c023bf9411b`)
  - `.claude/agents/documentation-engineer.md` (SHA-256
    `7ed6b884eeffc613824c175989d2b622397a91091aecca3c15a1d844f383aae2`)
- Accepted commit hash: `4c2abd629498ef0e6a70b83312e3b1ca121b944b`
  (recorded by the orchestrator at the human's direction, 2026-10-23)
- Signature / initials: 
- Conditions recorded: none

## Agent-assembled factual record (not approval)

- Work order: `work-order.md` in this directory; its status line was set to
  `RATIFIED` by the human on 2026-10-23.
- Validator evidence: `validation.txt` (SHA-256
  `ead3e326cb11aabc8da2a156cf6df389b986b7cf0e5b635d50241cf13dc703a3`).
  `validate-agent-files.sh` exits 0 with 29 PASS and the single documented
  `factory-engineer` parity WARN.
- Body parity: `documentation-engineer` bodies equal at 2629 normalized
  characters in both path sets.
- Authority change: `documentation-engineer` owns updates to
  `docs/agent-runs/README.md` only. All other `docs/agent-runs/**` remains
  human-owned evidence assembled by the orchestrator. `factory-engineer`'s row
  records the one-time bootstrap creation of the guide.
- No tool fence, permission, model binding, hook, or other authority changed.
- Amendment committed at `4c2abd629498ef0e6a70b83312e3b1ca121b944b` on
  2026-10-23. Nothing was pushed. No session restart has been observed.

## Effect

Per `docs/agents.md`, a constitutional change is effective only after the human
ratification record and a session restart. Until the restart, this session must
not treat the amended rows as permission.

Remaining after ratification:

1. Restart the session so the ratified text is loaded.
