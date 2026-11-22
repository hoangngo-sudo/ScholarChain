# Phase 13 — `deploy.sh` refuses without human approval

Closes the Phase 13 gate item "deployment cannot proceed without human approval" (work order §6).

Run by the **human** on 2026-11-22. The script header forbids agents from running it. The
working tree was at `8c2fc31` plus uncommitted docs. No plan file existed at the given path, so even
a missed check could not have applied anything.

Command:

```bash
bash scripts/deploy/deploy.sh --plan /tmp/none.tfplan --evidence /tmp/deploy-refusal.log; echo "DEPLOY_EXIT=$?"
```

Raw output (verbatim):

```
PHASE12_DEPLOY_START
ERROR: --approve is required; refusing to apply without explicit confirmation
PHASE12_DEPLOY_EXIT=2
DEPLOY_EXIT=2
```

The refusal comes from the argument checks (`scripts/deploy/deploy.sh` line 97), before the script
checks the plan file, the git tree or the plan's age, and before any `terraform` call. Exit 2 is the
script's usage and refusal code.

Not exercised here: the dirty-tree refusal (line 109) and the stale-plan refusal (line 119). Each
needs `--approve` plus a real saved plan, which is a human apply decision.
