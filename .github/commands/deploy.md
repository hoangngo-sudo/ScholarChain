# /deploy

**Responsible agent:** `deploy-engineer`

## Required inputs

- Release commit SHA and immutable image tag.
- Target environment and AWS account/region.
- Approved Terraform plan hash and plan summary.
- Human approval record with date, signature, and accepted plan hash.
- Code review verdict and test evidence.
- Rollback target release and approved rollback script.
- Smoke-test command and expected result.

## Gates

- Phase 14 human deployment gate is signed.
- Working tree is clean and the release SHA is the accepted commit.
- The plan was reviewed for cost and security; no apply has occurred outside the
  approved script.
- Smoke tests and rollback are defined before deployment starts.
- The environment is explicitly approved; production is never implicit.

## Refusal conditions

- Refuse if any required input or gate is missing.
- Refuse raw `terraform apply` or `terraform destroy`; those commands are denied
  to every agent.
- Refuse ad hoc cloud-console mutation or an ad hoc environment.
- Refuse authoring Terraform, deployment scripts, or smoke scripts; route to
  `infra-engineer`.
- Refuse a release with a dirty tree or an unaccepted commit.
- Refuse destructive data or schema actions; route to `incident-responder` and
  the human gate.

## Procedure

1. Verify the clean tree, release SHA, image tag, approved plan hash, and human
  approval record.
2. Execute only the approved deployment script in the approved environment.
3. Run the approved smoke tests and capture exact output.
4. Record release evidence under `docs/deployments/**`.
5. If a gate fails, stop and return `BLOCKED-ON`; do not improvise.
6. Return the report contract.

## Report contract

Return the standard 14-field report contract: `STATUS`, `OWNER`, `WORK ORDER`,
`FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`,
`VALIDATION RESULTS`, `ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`,
`BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`, `NEXT GATE`.

> Runtime wiring note: `.github/commands/**` is the seed's ratified control-plane
> path. VS Code prompt-file wiring for this command is a later ratifiable change.
