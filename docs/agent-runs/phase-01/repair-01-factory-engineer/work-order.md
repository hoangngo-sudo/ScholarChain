# Work order — repair 01 (`factory-engineer`)

Issued by: orchestrator, 2026-10-23.
Status: **RATIFIED**

## Defect

`docs/agent-runs/README.md` (the phase-evidence guide) had no single
accountable owner in the ratified text:

1. `docs/agents.md:67` granted `documentation-engineer` `docs/**` **except**
   `docs/agent-runs/**`.
2. Both `documentation-engineer` agent files excluded `docs/agent-runs/**` and
   routed it to the human architect or orchestrator.
3. `docs/agents.md:147-149` (ratified authority-matrix entry 2) and the Phase 1
   human gate both state that after ratification `documentation-engineer` owns
   updates to the guide.

Observed consequence: `documentation-engineer` would refuse a legitimate guide
update.

## Scope

Exactly three files:

- `docs/agents.md`
- `.github/agents/documentation-engineer.agent.md`
- `.claude/agents/documentation-engineer.md`

## Required outcome

- `documentation-engineer` owns updates to `docs/agent-runs/README.md` only.
- All other `docs/agent-runs/**` stays human-owned evidence assembled by the
  orchestrator; human decisions, signed gates, commit hashes, and failed probe
  records remain untouchable by any agent.
- `factory-engineer`'s row records only the Phase 1 bootstrap creation.
- No tool fence, no other authority, and no model binding changes.

## Constraints

- Both agent bodies identical after whitespace normalization.
- 14-field report contract and required sections intact.
- No commit, no `git add`, no self-ratification, no session restart.
- `docs/agent-runs/phase-01/human-gate.md` and all other evidence untouched.

## Validation required

`bash .github/hooks/validate-agent-files.sh` exits 0 with only the documented
`factory-engineer` parity WARN.

## Artifacts

| File | Content |
|---|---|
| `proposed.diff` | Deterministic `git diff` of the three files |
| `validation.txt` | Validator output, diff stat, body parity, file hashes |
| `collect.sh` | Regenerates both artifacts |
