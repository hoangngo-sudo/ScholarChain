# Order 17-C — code-reviewer (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-25, after 17-A and 17-B and their orchestrator
verifications.

```text
Use the code-reviewer agent to carry out Order 17-C in docs/agent-runs/phase-17/prompt.md
(section "## Order 17-C"). Read-only: no write, edit, execute or delegation.

Review the repository at HEAD and the Phase 17 documentation (README.md, docs/api.md,
docs/architecture.md, docs/data-lineage.md, docs/deliverables.md, docs/demo-script.md, docs/runbook.md,
docs/service-limits.md, docs/threat-model.md, docs/evaluation.md, reports/final-report.md) against the
evidence:
- every cited number matches its raw or derived source (docs/agent-runs/phase-*/, experiments/**,
  docs/evaluation.md, docs/agent-runs/phase-17/17-B-evidence/);
- every relative link and cited path resolves;
- every assignment Phase 17 requirement (docs/assignment/README.md, "## Phase 17") maps to a file in
  docs/deliverables.md, and every component not implemented is stated as such;
- no secret values, tokens, private keys or personal addresses;
- the test evidence in docs/agent-runs/phase-17/17-A-orchestrator-verification.md and
  17-B-orchestrator-verification.md supports the claims the docs make.
Known items already recorded by the orchestrator (confirm or dispute, do not re-discover silently):
the "171 suite summaries" wording at README.md:105 and docs/runbook.md:45; the 2 skipped tests;
the run-scoped provenance that prevents byte-identical reruns; the relative-path defect in
scripts/reproduce/run-local-pipeline.sh.

Verdict APPROVE, APPROVE-WITH-FINDINGS or REJECT, with severity-ranked findings and file:line
references; each finding names the owning agent for the repair. Disclose that the review uses the same
model family as the authors (not cross-model validation). Return the report contract (STATUS, OWNER,
WORK ORDER, FILES CREATED, FILES MODIFIED, COMMANDS RUN, TEST RESULTS, VALIDATION RESULTS, ASSUMPTIONS,
RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE).
```
