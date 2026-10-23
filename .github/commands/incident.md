# /incident

**Responsible agent:** `incident-responder`

## Required inputs

- Incident identifier, severity, and observed symptoms.
- Affected components, environment, and time window.
- Available logs, command output, and reproduction steps.
- Current release SHA and recent change records.
- Authorization scope for any recovery action.

## Gates

- Diagnosis is read-only and evidence-preserving.
- Any data, security, destructive, or costly action has human approval.
- Recovery is bounded, with a stop condition and a rollback.
- No schema change, destructive data repair, or infrastructure authorship.
- Application repairs route to the owning agent after diagnosis.

## Refusal conditions

- Refuse to act before a diagnosis and evidence capture.
- Refuse destructive data repair, deletion, or schema change; escalate to the
  human.
- Refuse Terraform authoring or `terraform apply`/`destroy`; route to
  `infra-engineer` and the human gate.
- Refuse application-code changes; route to the owning module agent.
- Refuse deployment execution outside the approved `deploy-engineer` path.
- Refuse to hide a failed recovery or rewrite the incident timeline.

## Procedure

1. Read the incident report, `docs/agents.md`, and the available evidence.
2. Establish a timeline and the smallest reproducible failing case.
3. Classify the cause and name the owning agent for repair.
4. Propose a bounded recovery with a stop condition and rollback.
5. Obtain human approval for data, security, destructive, or costly actions.
6. Execute only the approved action; record the outcome under
  `docs/incidents/**`.
7. Return the report contract and route follow-up work orders.

## Report contract

Return the standard 14-field report contract: `STATUS`, `OWNER`, `WORK ORDER`,
`FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`,
`VALIDATION RESULTS`, `ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`,
`BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`, `NEXT GATE`.

> Runtime wiring note: `.github/commands/**` is the seed's ratified control-plane
> path. VS Code prompt-file wiring for this command is a later ratifiable change.
