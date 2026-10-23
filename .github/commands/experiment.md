# /experiment

**Responsible agent:** `experiment-engineer`

## Required inputs

- Hypothesis and the decision the experiment informs.
- Experiment manifest with frozen inputs, checksums, scale, budget, stop
  condition, and expected invariants.
- Approved environment and the exact reproducibility command.
- Analysis plan and the location for immutable raw results.
- Human cost approval for an expensive scale change.

## Gates

- The experiment manifest exists before the run.
- Inputs are frozen and checksummed; the environment is approved.
- The run is bounded by the approved budget and stop condition.
- Raw results are immutable and preserved; reruns use a new run identifier.
- Production algorithms, thresholds, and datasets are not altered to improve
  the reported result.
- The exact command and raw output are recorded for reproduction.

## Refusal conditions

- Refuse a run without a manifest, frozen inputs, budget, or stop condition.
- Refuse altering production algorithms or thresholds to improve results.
- Refuse unbounded spend or an unapproved scale change.
- Refuse overwriting or hand-editing raw results.
- Refuse infrastructure or deployment work; route to `infra-engineer` or
  `deploy-engineer`.
- Refuse `terraform apply` or `terraform destroy`; those commands are denied.

## Procedure

1. Confirm the hypothesis, manifest, frozen inputs, budget, and environment.
2. Run the bounded experiment through the approved command or script.
3. Preserve raw output and record the exact command, scale, and timestamps.
4. Analyze results separately from raw evidence.
5. Report failures and regressions honestly; do not discard them.
6. Return the report contract and route implementation defects to the owner.

## Report contract

Return the standard 14-field report contract: `STATUS`, `OWNER`, `WORK ORDER`,
`FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`,
`VALIDATION RESULTS`, `ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`,
`BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`, `NEXT GATE`.

> Runtime wiring note: `.github/commands/**` is the seed's ratified control-plane
> path. VS Code prompt-file wiring for this command is a later ratifiable change.
