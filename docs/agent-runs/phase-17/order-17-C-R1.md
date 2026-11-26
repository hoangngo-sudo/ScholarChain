# Order 17-C-R1 — code-reviewer scoped re-review (paste into VS Code Copilot, after 17-A-R1)

```text
Use the code-reviewer agent for a scoped read-only re-review of Order 17-A-R1
(docs/agent-runs/phase-17/order-17-A-R1.md). Read-only: no write, edit, execute or delegation.

Check that findings F1-F10 in docs/agent-runs/phase-17/reports/17-C-code-reviewer.md are resolved or
correctly dispositioned: F1, F2, F4-F9 in README.md, docs/** and reports/final-report.md (use
git diff HEAD for the changed lines); F3 by the correction section of
docs/agent-runs/phase-17/17-B-orchestrator-verification.md; F10 by docs/agent-runs/phase-17/reports/.
Confirm the repairs introduce no new contradicted number, broken link or secret. Plan checksum and the
release manifest are out of scope (orchestrator, pending).

Verdict APPROVE, APPROVE-WITH-FINDINGS or REJECT with file:line references and owners. Disclose the
same-model-family limitation. Report contract as before.
```
