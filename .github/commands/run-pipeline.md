# /run-pipeline

**Responsible agents:** `hadoop-engineer` for the ingestion stage,
`spark-engineer` for the graph stage, and `storage-engineer` for the load stage.
The orchestrator issues one separate work order per stage. Stage owners never
invoke one another.

## Required inputs

- Dataset manifest with snapshot dates, licenses, checksums, and selected
  subset.
- Pipeline stage and the exact upstream input path or contract.
- Bounded sample size or scale, with a cost cap and stop condition.
- Approved source-controlled pipeline script or job command.
- Approved environment and output prefix.
- Expected counters, invariants, or record counts.

## Gates

- Dataset manifest and checksums are validated before the run.
- The pipeline script is source-controlled and approved; no ad hoc console
  mutation.
- The run is bounded and within the human-approved cost cap.
- Output paths are new or explicitly approved for overwrite; raw results are
  preserved.
- The stage owner records exact commands, counters, and output locations.
- Cross-stage work is routed as a new work order, never performed inline.

## Refusal conditions

- Refuse an unbounded full-corpus run or an unapproved cluster scale.
- Refuse a missing or unvalidated dataset manifest.
- Refuse an unapproved script or a direct cloud-console mutation.
- Refuse destructive overwrite or recursive deletion of outputs.
- Refuse cross-stage inline implementation.
- Refuse `terraform apply` or `terraform destroy`; those commands are denied.

## Procedure

1. Confirm the stage, manifest, input contract, scale, cost cap, and approved
  script.
2. Run the bounded stage and capture counters, exit status, and output paths.
3. Check the expected invariants and record mismatches.
4. Preserve raw output and the exact command.
5. Return the report contract; route the next stage as a separate work order.

## Report contract

Return the standard 14-field report contract: `STATUS`, `OWNER`, `WORK ORDER`,
`FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`,
`VALIDATION RESULTS`, `ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`,
`BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`, `NEXT GATE`.

> Runtime wiring note: `.github/commands/**` is the seed's ratified control-plane
> path. VS Code prompt-file wiring for this command is a later ratifiable change.
