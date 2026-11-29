# Order 17-A-R6 — documentation-engineer, post-cleanup status (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-29. The human ran the cleanup on 2026-11-29;
the record is `docs/agent-runs/phase-17/cleanup-record.md`, with the verbatim outputs
`cleanup-rehearsal.txt`, `cleanup-confirmed.txt` and `cleanup-egress-proxy.txt` beside it. The
deployed service no longer exists. Several documents still describe it as running and the cleanup as
not yet done. Status only; cite the record; add no new claim.

```text
Use the documentation-engineer agent for a post-cleanup status pass. Read
docs/agent-runs/phase-17/cleanup-record.md first; take every fact below from it. Edit only
README.md, docs/deliverables.md, docs/runbook.md, docs/threat-model.md and reports/final-report.md;
no other change; no commit. Do not edit docs/agent-runs/**.

Facts (from cleanup-record.md): rehearsal 2026-11-29T06:37:12Z, exit 2, nothing destroyed;
confirmed cleanup started 2026-11-29T06:38:21Z, exit 0, 6 resources destroyed (the Neptune
cluster, instance and subnet group; the ECS service scholarchain-dev-runner; task definitions
scholarchain-dev-runner:14 and scholarchain-dev-neptune-load:1); the egress-proxy EC2 instance,
which the script did not inventory, was terminated afterwards (2026-11-29T07:11:44Z). Kept: Terraform
state, S3 buckets, DynamoDB tables, the S3 Vectors bucket, the ECR repository, two secrets, one KMS
key, CloudWatch logs, the VPC and an empty ECS cluster. The final cost has not posted yet.

1. README.md "Submission links" table, row "Deployed application": "Removed by the cleanup on
   2026-11-29 (`docs/agent-runs/phase-17/cleanup-record.md`); no longer available. The demo video
   shows it running."
2. README.md "Submission links" table, row "Resource inventory and cleanup": "Done 2026-11-29:
   `docs/agent-runs/phase-17/cleanup-record.md` (what was destroyed, what was kept and why, the
   after-state check); planned cleanup date was the same day."
3. README.md Phase 17 status row: "Documentation, final test run (17-B), final review (APPROVE),
   demo video and cleanup done; release tag pending (human)".
4. README.md Cleanup section: after the paragraph that ends "(`scripts/cleanup/cleanup.sh:182-183`)."
   add one paragraph: "Run by the human on 2026-11-29: rehearsal exit 2, confirmed cleanup exit 0,
   6 resources destroyed; the egress proxy the script missed was terminated afterwards. Record,
   kept resources and five script gaps: `docs/agent-runs/phase-17/cleanup-record.md`."
5. README.md Known limitations, the bullet "The service was left running for the demo video at the
   time of writing; cleanup is a human step.": replace with "The deployed service was removed by the
   cleanup on 2026-11-29. `scripts/cleanup/cleanup.sh` has five recorded gaps (it misses the egress
   proxy, its inventory omits Terraform dependents, it does not pass required Terraform variables,
   untracked files block it, and `$0` expands in its closing note); owner infra-engineer, not
   repaired; `docs/agent-runs/phase-17/cleanup-record.md`."
6. docs/deliverables.md section 9.1 row "Cleanup script has been rehearsed in a safe environment":
   "Met, with recorded gaps: rehearsal and confirmed cleanup by the human on 2026-11-29
   (`docs/agent-runs/phase-17/cleanup-record.md`)".
7. docs/deliverables.md section 10, the bullet beginning "The demo video is recorded": "The demo
   video is recorded (https://youtu.be/5EVMVBh2nho) and the cleanup is done
   (`docs/agent-runs/phase-17/cleanup-record.md`). The push and tag are human steps and had not been
   done when this index was written."
8. docs/runbook.md, the sentence "The rehearsal and the confirmed cleanup are human steps and were not
   executed before this document was written.": replace with "The human ran the rehearsal and the
   confirmed cleanup on 2026-11-29; record, retained resources and script gaps:
   `docs/agent-runs/phase-17/cleanup-record.md`."
9. docs/threat-model.md, the sentence "The rehearsal and the confirmed cleanup were not executed
   before this document was written (they are human steps after the demo video).": replace with "The
   rehearsal and the confirmed cleanup were run by the human on 2026-11-29
   (`docs/agent-runs/phase-17/cleanup-record.md`)."
10. reports/final-report.md, the bullet "Neptune and the other AWS resources were left running after
    the demo video (recorded 2026-11-29) at the time of writing; cleanup is a human step.": replace
    with "The deployed resources were removed by the cleanup on 2026-11-29; state, data, images and
    logs were kept (`docs/agent-runs/phase-17/cleanup-record.md`). The cleanup script has five
    recorded gaps, not repaired."
11. reports/final-report.md section 5.8 Costs: after the table, add "Costs after 2026-11-23, including
    the cleanup days, had not posted when this report was written; billing data lags, so they are not
    claimed here."

Report in the report contract, with the diff of every file.
```
