# Order 17-A-R8 — documentation-engineer, cost source citations (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-29, from the residual risk the 17-A-R7 report
named: two provenance tables in `reports/final-report.md` still give only the Phase 15 cost record as
the source of the cost figures, which now come from the Phase 17 record. Citation only.

```text
Use the documentation-engineer agent to repoint two cost citations. Edit only reports/final-report.md
lines 130 and 526; no other change; no commit. Do not edit docs/agent-runs/**.

1. Line 130, row "| Costs | provider console figures, gross of credits | ... |": the source cell becomes
   "`docs/agent-runs/phase-17/cost-record.md` (2026-11-29, after cleanup); earlier reading
   `docs/agent-runs/phase-15/cost-record.md` (2026-11-23)".
2. Line 526, row "| Costs | ... |": the source cell becomes the same text as item 1.

Confirm both paths exist before writing. Report in the report contract, with the diff.
```
