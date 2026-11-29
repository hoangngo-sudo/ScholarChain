# Order 17-A-R5 — documentation-engineer, pre-cleanup accuracy pass (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-29, from a document check before cleanup.
Three items: the submission checklist (`docs/assignment/README.md:3005-3024`) asks for links that
the README has only deep inside the file or not at all; one `docs/deliverables.md` row still calls the
live query examples pending although the demo video now shows them; and the status header of
`docs/agents.md` still says two amendments are pending ratification although both have signed
ratification records. `docs/agents.md` is constitutional and owned by factory-engineer, so this order
does not edit it; it records the discrepancy instead.

```text
Use the documentation-engineer agent for a pre-cleanup accuracy pass. Edit only README.md and
docs/deliverables.md; no other change; no commit. Do not edit docs/agents.md or docs/agent-runs/**.
Verify every path exists before citing it.

1. README.md: add a section "## Submission links" directly before "## Contents", and add
   "- [Submission links](#submission-links)" as the first item of the Contents list. The section is
   a table with these rows (item | where):
   - Demonstration video | https://youtu.be/5EVMVBh2nho (recorded 2026-11-29 against the deployed
     service); the run's saved API responses are in `docs/agent-runs/phase-17/demo-evidence/`
   - Final report | `reports/final-report.md`
   - Deliverable index | `docs/deliverables.md`
   - Archived experiment results | `experiments/evaluation/` (runs phase16-eval-001 to 003, raw and
     derived) and `experiments/elasticity/`
   - Release manifest | `docs/agent-runs/phase-17/release-manifest.json`
   - Agent runs, reports and human gates | `docs/agent-runs/`
   - Instructor-approved deviations | `docs/agent-runs/phase-17/instructor-approval.md`
   - Deployed application | ECS Fargate service in us-east-2, running at the time of writing for the
     demo; it is removed by the cleanup in the Cleanup section, after which it is no longer available
   - Resource inventory and cleanup | the Cleanup section of this README; the inventory and cleanup
     records go under `docs/agent-runs/phase-17/` when the human runs them
   Keep the existing line "Demonstration video: ..." above the documentation table; do not remove it.

2. docs/deliverables.md, section 9.1 row "Query and evidence examples work" (line 195): status becomes
   "Met: shown live in the demonstration video (https://youtu.be/5EVMVBh2nho, 2026-11-29), with the
   run's saved API responses in `docs/agent-runs/phase-17/demo-evidence/` (see its README); earlier
   recorded runs: smoke 8/8 and eval-003 (`docs/agent-runs/phase-14/deployment-report.md`;
   `docs/evaluation.md`)".

3. docs/deliverables.md section 10: add one bullet: "The status header of `docs/agents.md` still says
   amendment 01 (repair-02) and amendment 02 are pending human ratification. Both were ratified:
   `docs/agent-runs/phase-01/repair-02-factory-engineer/human-gate.md` (RATIFIED, 2026-10-24) and
   `docs/agent-runs/phase-02/human-gate-02.md` (RATIFIED, 10/24/26). The header text is stale; it is
   a constitutional file owned by factory-engineer and was not edited in Phase 17."

Report in the report contract, with the diff of both files.
```
