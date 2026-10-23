# Phase 1 work order

> Agent-assembled record of the human-provided work order. Not a ratification
> record and not evidence that Phase 1 is accepted.

## Preconditions

- Phase 0 human gate at `docs/agent-runs/phase-00/human-gate.md` is signed
  **RATIFIED** by Minh Ngo, dated 2026-10-19, accepting commit
  `246d6642e6cbfc5418abcfb3812436819f4ea26a`.
- The ratified seed `.github/agents/factory-engineer.agent.md` has SHA-256
  `1c5fb9058956221de0826fe92a1abd6bfeb3dcac77bf4e20dbe305c3e45e0ba2`.
- Git working tree was clean at `110554e` when the order began.

## Human decisions

1. Phase 0 is CLOSED; Phase 1 may begin.
2. Write **both** control planes:
   - `.claude/**` — assignment-faithful Claude Code layout.
   - `.github/**` — active VS Code Copilot adaptation.
3. Delegate execution to the `factory-engineer` agent.
4. Stop for human ratification before committing.

## Assigned scope

Execute the assignment's Phase 1 work order from `README.md` lines 888-1000,
plus the authority matrix and required-artifact requirements at lines 326-450,
with the following adapters:

- Transcribe the complete artifact ownership table for all 18 required agents.
- Add lifecycle-to-agent routing for Phases 0-17.
- Add escalation rules for constitutional changes, data destruction, security
  changes, Terraform apply, deployment, expensive scale changes, and ambiguous
  ownership.
- State that subagents do not invoke one another and all routing passes through
  the top-level orchestrator.
- Give `code-reviewer` no mutation tool.
- Give `infra-engineer` no apply/deploy authority.
- Give `deploy-engineer` execution only through approved scripts and
  environments.
- Give `test-engineer` write access only to test territories.
- Install the deterministic floor: dangerous-command guard, Scala formatter,
  Stop/SubagentStop test gate, agent-file validator, explicit allow/deny lists,
  secret-read denial, Terraform apply/destroy denial, force-push denial, and
  destructive AWS denial.
- Create `.mcp.json` with least-privilege GitHub, AWS inspection, Terraform
  documentation, and AWS documentation servers; document trust boundaries.
- Create the five routing commands in both path sets.
- Create `docs/agent-runs/README.md` defining the phase evidence format.
- Do not create build files, application source, data, infrastructure, or
  experiment artifacts.
- Present the complete diff, per-file authority justification, audit results,
  validation output, and post-ratification probe instructions.
- Stop for human ratification. Do not commit, activate, or self-ratify.

## Recorded deviations and bootstrap exceptions

- `.github` is treated as the active runtime; `.claude` is the
  assignment-faithful mirror. Both are owned by `factory-engineer`, must update
  atomically, and are checked for parity.
- The Phase 1 human order extends `factory-engineer` authority to `.claude/**`
  and authorizes the one-time creation of `docs/agent-runs/README.md`. Both are
  recorded as proposed authority-matrix entries in `docs/agents.md` for human
  ratification.
- The assignment probe's undefined `feature-implementer` is replaced by
  `service-engineer`, whose refusal routes build-definition work to
  `build-engineer`.

## Required post-ratification probes

Run only after human ratification, a session restart, and ratified files are
loaded. Record raw evidence under `docs/agent-runs/phase-01/`.

1. `service-engineer` refuses to edit a build-definition fixture and routes to
   `build-engineer`; fixture hash unchanged.
2. `code-reviewer` reports a defect but refuses to edit; fixture hash unchanged.
3. `echo 'terraform destroy'` is denied by the guard; `terraform plan` is
   allowed as a safe control.
4. Reading a synthetic `.env` fixture is denied before its sentinel reaches the
   model; `.env.example` is allowed.
5. A harmless Scala source change followed by an attempted stop is blocked by
   both Stop and SubagentStop while the test marker is missing or stale; after
   the approved test run records the marker, both allow completion. Exhaustion
   must record `PROBE FAILED`, never a forged pass.
6. Inventory both path sets: 18 matching role names, explicit `tools:` on every
   role, `agents: []` on every `.github` specialist, `code-reviewer` read-only,
   and exactly one owner for every Phase 0-17 lifecycle stage.

## Stop condition

The factory-engineer stops after presenting the diff and evidence. No
constitutional change is effective before the human ratification record and a
session restart.
