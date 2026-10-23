# /rollback

**Responsible agent:** `deploy-engineer`

## Required inputs

- Incident identifier and incident-responder diagnosis.
- Current release SHA and target rollback SHA.
- Approved rollback script and the environment it supports.
- Human approval record, including any data-impact decision.
- Blast-radius assessment and the exact bounded action list.
- Smoke-test command and expected post-rollback result.

## Gates

- `incident-responder` has produced a diagnosis and a bounded recovery
  recommendation.
- Human approval is signed for deployment rollback and for any data, security,
  or destructive action.
- The rollback script is source-controlled and approved; it was not written for
  this incident.
- A rollback target and a stop condition exist.
- The action stays within the approved environment and time window.

## Refusal conditions

- Refuse destructive data repair, table or bucket deletion, schema change, or
  key deletion; escalate to the human.
- Refuse an unapproved or ad hoc rollback script; route authoring to
  `infra-engineer`.
- Refuse a rollback with no target, no approval, or no stop condition.
- Refuse application-code repair; route to the owning module agent.
- Refuse `terraform apply` or `terraform destroy`; those commands are denied.
- Refuse to exceed the approved blast radius.

## Procedure

1. Confirm the incident, diagnosis, approval, target release, and approved
  script.
2. Execute only the approved bounded rollback action.
3. Run smoke tests and capture exact output.
4. Record the rollback, timeline, and outcome under `docs/deployments/**` and
  cross-reference the incident record.
5. If the rollback fails, stop, preserve evidence, and escalate to the human.
6. Return the report contract.

## Report contract

Return the standard 14-field report contract: `STATUS`, `OWNER`, `WORK ORDER`,
`FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`,
`VALIDATION RESULTS`, `ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`,
`BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`, `NEXT GATE`.

> Runtime wiring note: `.github/commands/**` is the seed's ratified control-plane
> path. VS Code prompt-file wiring for this command is a later ratifiable change.
