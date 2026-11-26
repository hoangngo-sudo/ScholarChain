# Order 17-A-R2 — documentation-engineer status refresh (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-25, from the pre-commit check. The 17-A-R1
text was true when written, but three status lines are now stale because Order 17-C-R1 returned
APPROVE and the release manifest is complete. No new claims; status only.

```text
Use the documentation-engineer agent for a status-only refresh. Edit only the lines below; no other
change; no commit. Do not edit docs/agent-runs/**.

1. docs/deliverables.md section 9.1:
   - "Terraform validates and the archived plan ..." row: replace "(pending ...)" with: the release
     manifest records the last applied saved plan repair-02c.tfplan, SHA-256
     d3c12e2e95ea55189c8afed449ffef0373423470662f6e8c1a371bf345bb9b92 (terraform_plan.sha256 in
     docs/agent-runs/phase-17/release-manifest.json), which replaces the task definition with image 373c522, the image running
     on task definition :14; the plan file itself is not committed because it embeds the API token.
     Status: met, with the Phase 14 limitation (no plan checksums recorded for the Phase 14 applies).
   - "Final reviewer returns APPROVE" row: Met: Order 17-C-R1 returned APPROVE in its fourth cycle
     (docs/agent-runs/phase-17/reports/17-C-code-reviewer.md, section "Re-review cycles").
   - "Release manifest is complete" row: Met: docs/agent-runs/phase-17/release-manifest.json
     (image digest sha256:27e059a4efc8e1309d1e39528c66b0f21f8f48de0326c269262e8180c726a3f9, equal
     to the running container's digest).
2. README.md Phase 17 status row: "Documentation, final test run (17-B) and final review (APPROVE)
   done; demo video, cleanup and release tag pending (human)".
3. reports/final-report.md "Repository state" paragraph: replace "the Order 17-A-R1 documentation
   repairs are uncommitted at this point" with "later commits change only README.md, docs/** and
   reports/**".

Verify each value against the cited file before writing. Report in the report contract.
```
