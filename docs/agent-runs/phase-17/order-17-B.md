# Order 17-B — test-engineer (paste into VS Code Copilot)

Prepared by the Phase 17 orchestrator session, 2026-11-25, after the 17-A verification
(`docs/agent-runs/phase-17/17-A-orchestrator-verification.md`).

```text
Use the test-engineer agent to carry out Order 17-B in docs/agent-runs/phase-17/prompt.md
(section "## Order 17-B"), using the commands in docs/agent-runs/phase-17/HANDOFF.md sections 3.5 and 3.6.
No production, build, docs or infrastructure edits; no commit; no AWS calls.

Run and record, each with the exact command, UTC start and end timestamps, exit code and a durable log
path under target/phase-17-test/ (not /tmp):
1. bash scripts/build/check.sh (in the working tree).
2. Fresh clone of the committed HEAD: rm -rf /tmp/sc-fresh && git clone ~/projects/ScholarChain /tmp/sc-fresh
   && cd /tmp/sc-fresh && sbt "clean; check" < /dev/null. Record the cloned commit SHA. Note: the
   Phase 17 docs are uncommitted, so the clone tests HEAD; say so.
3. terraform -chdir=infra/terraform fmt -check -recursive and terraform -chdir=infra/terraform validate.
4. Bounded pipeline rerun, local only: scripts/reproduce/run-bounded-pipeline.sh (or run-local-pipeline.sh)
   on the 2k slice with a new run id such as p17-dblp2000-001 and --out-root target/phase-17-runs.
   Record row counts and output checksums and compare them with the Phase 15 2k run.

Report exact pass/fail/skip counts per sbt test summary and in total, for both the working tree and the
fresh clone. Defects are reported, not repaired. Return the report contract (STATUS, OWNER, WORK ORDER,
FILES CREATED, FILES MODIFIED, COMMANDS RUN, TEST RESULTS, VALIDATION RESULTS, ASSUMPTIONS, RISKS,
MANUAL ACTION REQUIRED, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE).
```
