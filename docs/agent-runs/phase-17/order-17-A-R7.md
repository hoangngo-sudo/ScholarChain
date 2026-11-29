# Order 17-A-R7 — documentation-engineer, final costs (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-29. After the cleanup the human read the final
figures from each provider's console; the orchestrator recorded them in
`docs/agent-runs/phase-17/cost-record.md` with the AWS screenshot
`docs/agent-runs/phase-17/cost-aws-breakdown-2026-11-29.png`. The documents still quote the
2026-11-23 totals (about USD 6.04). Figures only; take every value from the cost record.

```text
Use the documentation-engineer agent to update the cost figures. Read
docs/agent-runs/phase-17/cost-record.md first and take every value from it. Edit only
reports/final-report.md and docs/service-limits.md; no other change; no commit. Do not edit
docs/agent-runs/**.

Values (from the record): AWS USD 14.52, November 2026 month to date on 2026-11-29 (ECS 10.65, VPC
2.17, EC2 compute 0.91, KMS 0.30, Secrets Manager 0.21, others 0.28); DeepSeek CNY 6.67 (about USD
0.93 at roughly 7.2 CNY per USD); Voyage through OpenRouter USD 0.0214; total about USD 15.47 against
the USD 25 ceiling. Neptune still does not appear in the AWS breakdown; billing lags, so the cleanup
day may not be fully included; credits are not stated.

1. reports/final-report.md section 5.8:
   - Source line: "Source: `docs/agent-runs/phase-17/cost-record.md`, recorded from provider consoles
     on 2026-11-29 after the cleanup (the 2026-11-23 reading is kept in
     `docs/agent-runs/phase-15/cost-record.md`)."
   - Table rows: AWS "USD 14.52 month-to-date" | "November 2026, read 2026-11-29"; DeepSeek "CNY 6.67
     (about USD 0.93 at roughly 7.2 CNY per USD)" | "to 2026-11-29"; Voyage through OpenRouter
     "USD 0.0214" | "lifetime of the key"; Total "about USD 15.47 against a USD 25 ceiling".
   - Replace the sentence "Costs after 2026-11-23, including the cleanup days, had not posted when
     this report was written; billing data lags, so they are not claimed here." with "Billing data
     lags, so the cleanup day (2026-11-29) may not be fully included in these figures."
2. reports/final-report.md section 9, first paragraph: "See section 5.8. The total was about USD 15.47
   against a USD 25 ceiling. ECS at USD 10.65 was the largest AWS line; Neptune did not appear in the
   breakdown, and the console did not state whether credits were netted. Both open points are
   recorded in `docs/agent-runs/phase-17/cost-record.md`."
3. docs/service-limits.md section 4.3: the same four table rows as item 1, with the Source column
   `docs/agent-runs/phase-17/cost-record.md` on the AWS row and "same" below it; and in the paragraph
   under the table replace "`docs/agent-runs/phase-15/cost-record.md`, \"Open points\"" with
   "`docs/agent-runs/phase-17/cost-record.md`, \"Open points\"".

Do not change the DeepSeek request and token counts elsewhere in docs/service-limits.md; they are the
Phase 15 reading and are labelled with its source. Report in the report contract, with the diff.
```
