# Order 17-A-R1 — documentation-engineer repair (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-25, from the first 17-C review
(`docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`). Then Order 17-C-R1 (scoped re-review) follows.

```text
Use the documentation-engineer agent to repair findings F1, F2, F4, F5, F6, F7 (mapping part), F8 and F9
from docs/agent-runs/phase-17/reports/17-C-code-reviewer.md. Edit only README.md, docs/** files you own
and reports/final-report.md. Do not edit docs/agents.md, docs/agent-runs/**, docs/incidents/**,
docs/deployments/** or docs/dependencies/**. No commit.

F1  README.md:105-106 and docs/runbook.md:45-46: state "14 sbt test summaries over 171 suites, 1,995
    tests, 0 failed, 0 errors; 2 skipped in the working tree, 23 in a fresh clone (tests whose
    git-ignored local inputs are absent)". Cite docs/agent-runs/phase-17/17-B-evidence/sbt-summaries.txt
    and add the 17-B fresh-clone result (commit 6878a13, exit 0, 2026-11-25T04:42:09Z).
F2  docs/api.md neighbors route: depth defaults to 1; the deployed AWS runtime pins the maximum depth
    to 1 (ServiceConfig.scala:165) while the local configuration default is 2 (ServiceConfig.scala:80);
    a depth outside the configured bound returns 400 INVALID_PARAMETER. Verify against GraphService
    and ErrorCode before writing.
F4  Where the docs say "instructor-approved", cite what is recorded: the human architect's decision of
    2026-11-12 (docs/agent-runs/phase-11/condition-traceability.md) and the student-signed instructor
    approval record docs/agent-runs/phase-17/instructor-approval.md (Voyage embeddings; use of a coding
    agent other than Claude). Claim instructor approval only for the items that record marks approved;
    for any item it leaves blank (e.g. DeepSeek as the runtime LLM), say it is the architect's decision
    with no instructor approval recorded.
F5  Wherever docs/evaluation.md is described as complete, state that the plots requirement is not met
    (no committed plot artifact). Do not create plots.
F6  Add to the README and runbook known limitations: (a) reruns are not byte-identical because records
    carry run-scoped provenance (run id hash, pipelineRunId, timestamps); counters, row counts and file
    sets match (17-B-evidence/17B-compare-002.txt); (b) scripts/reproduce/run-local-pipeline.sh resolves
    relative paths against the module directory; use absolute paths (owner infra-engineer, not repaired).
F7  In docs/deliverables.md add a table mapping each Phase 17 final-gate line to its evidence file or
    to "pending human action" (demo, cleanup rehearsal, signed gate). The plan checksum belongs to the
    release manifest (orchestrator); reference docs/agent-runs/phase-17/release-manifest.json as pending.
F8  README.md:46 Phase 17 row: documentation, final test run (17-B) done; final review and release
    pending. reports/final-report.md:4-6: repository state is commit 6878a13 (fresh-clone tested).
F9  For each command the docs call "replayed" without archived output (cleanup.sh help,
    scripts/build/package-image.sh, the ECS rollout query): either replay it now if it is local and
    read-only and quote the output, or relabel it "not replayed in Phase 17; human-run" with the recorded
    evidence it comes from. cleanup.sh must not be executed by an agent in any form.

After editing, rerun your link and number checks on the touched files and report in the report contract.
```
