# Phase 14 agent report

STATUS: COMPLETE

OWNER: deploy-engineer role. In practice the **human** ran every Terraform apply, the ECR push and the
service restart; the orchestrator prepared commands and verified results read-only. See
`deployment-report.md`, deviation 3.

WORK ORDER: the README Phase 14 work order, recorded in `prompt.md`.

FILES CREATED:
- `modules/services/src/main/resources/logback.xml`
- `modules/services/src/test/scala/dev/scholarchain/services/LoggingConfigSpec.scala`
- `scripts/build/package-image.sh`
- `docs/agent-runs/phase-14/deployment-report.md`
- `docs/agent-runs/phase-14/prompt.md`
- `docs/agent-runs/phase-14/agent-report.md`
- `docs/agent-runs/phase-14/human-gate.md`
- `docs/agent-runs/phase-14/commit.txt`

FILES MODIFIED: none in this phase's commits. The Terraform for the applies was committed with Phase 15
(`8bf69e0`), as `deployment-report.md` deviation 2 records.

COMMANDS RUN (human unless noted):
- seven targeted Terraform applies, each plan reviewed on screen (`deployment-report.md`, table)
- `scripts/build/package-image.sh`, then the ECR push of image `0229f9e`
- an ECS force-new-deployment after the Voyage key rotation
- read-only checks by the orchestrator: ECS service and task descriptions, `/healthz`, `/readyz`, and a
  CloudWatch log audit for request-signing lines
- `scripts/smoke/smoke-test.sh --base-url http://3.142.194.179:8080 --with-query`

TEST RESULTS:
- `/healthz` 200 and `/readyz` 200 on task definition `:5`.
- Smoke test on `:5`: 8/8 PASS, 2026-11-22T07:49:37Z, evidence `ev-16f7785fafe85a49`.
- Log audit of the `:5` task: 0 `x-amz-security-token`, 0 `Authorization`, 0 DEBUG lines.

VALIDATION RESULTS (README Phase 14 gate): services healthy and ready, met; deployed image digest
matches the commit (`0229f9e`, `sha256:e43c5b9c…`), met; smoke query evidence-backed, met; no critical
alarm, met; deployment report archived, met.

ASSUMPTIONS: targeted applies are acceptable in place of `deploy.sh` over a saved plan (deviation 1).

RISKS: open security finding: the `:3`/`:4` log streams hold temporary session tokens from image
`9993288` until the 14-day retention removes them (about 2026-12-05) or the human deletes them.

MANUAL ACTION REQUIRED: the human decides on the old log streams and signs `human-gate.md`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 14 human gate (`human-gate.md`).
