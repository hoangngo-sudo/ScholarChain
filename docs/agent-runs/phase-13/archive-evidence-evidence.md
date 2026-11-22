# Phase 13 P1-4 — `scripts/build/archive-evidence.sh`: evidence

Recorded 2026-11-21.

## What it does

It gathers the run evidence into `target/evidence/<UTC>-<shortsha>/` (git-ignored):

- the gate markers;
- `docs/agent-runs/phase-12..15`;
- every Phase 15 run summary, Spark run report and load manifest;
- any saved `*.tfplan` file, with its sha256;
- the local runner image ids;
- optionally (`--with-aws`), **read-only** ECR image digests and the ECS service's deployments.

It writes `ARCHIVE.txt` (commit, dirty flag, UTC time, what was included and what was absent) and a
`MANIFEST.sha256` over every file, then verifies the manifest. It uploads nothing: an S3 upload is an
AWS write and stays a human step.

## First run

`bash scripts/build/archive-evidence.sh --with-aws --profile scholarchain-deploy`

```
DEST /home/mngo/projects/ScholarChain/target/evidence/20261121T205208Z-0229f9e
ARCHIVE files=85 bytes=688365 manifest_sha256=302dc42a132df6814635d7bdaa296a60a825238fd60fc5f6777c4ee2b4a3a586
ARCHIVE_EVIDENCE_EXIT=0
```

- `commit=0229f9e`, `tracked_tree_dirty=no`.
- Absent items, recorded rather than fatal: `docs/agent-runs/phase-14`, which did not exist yet, and
  the Spark outputs of the failed runs `p15-dblp10500-001` and `p15-dblp2000-001`.
- A scan of the archive for credential patterns found nothing.

## Phase 13 gate, updated

| Gate item | Status |
|---|---|
| 1. A clean checkout runs all non-cloud validation through one script | `check.sh` covers it; **a fresh-clone run is still not recorded** |
| 2. Terraform planning is reproducible and the plan checksum is archived | The archiver copies any `*.tfplan` with its sha256. **No `plan.sh` plan file exists yet**, because the applies used on-screen plans (Phase 14 deviation 1) |
| 3. Deployment cannot proceed without human approval | `deploy.sh` says "NO AGENT MAY EXECUTE IT", so its refusal must be recorded by the human. Not yet recorded |
| 4. Smoke tests exercise a real bounded collaboration query | Pending: `runtime=aws` is live; the query is the next step |
| 5. The same scripts appear in the README reproduction steps and the final demo | Phase 17 |
