# Handoff for Phases 16 and 17 (written 2026-11-23 by the Phase 12-15 orchestrator session)

Read this first in the new session. **Submission deadline: Wednesday 2026-11-25, 11 PM CST.**
Assignment text: `docs/assignment/README.md` (Phase 16 from "## Phase 16", Phase 17 from "## Phase 17").

## Rules that carried over (from the human, keep them)

- **No `Co-Authored-By` or any Claude attribution line in commit messages.**
- Commit only when the human asks or approves; **the human pushes** (this shell has no GitHub login).
- `terraform apply`/`destroy`, deployments, deletions and anything costing money are the human's. The
  agent prepares commands, checks saved plans read-only, and verifies results read-only.
- Never print or read secret values. The API token is loaded into the human's shell only (below).
- Run `bash scripts/build/check.sh` after any source change; the Stop hook blocks otherwise. The hook also
  treats files under `experiments/` as source, so finish writing raw data before ending a turn.
- Commit messages start with `phase-NN <role>:` (the course self-check V1 counts them).
- Each phase starts in a fresh session; this file is the bridge.

## State at handoff (commit `f69ab3e` on master; the human pushes)

| Phase | State |
|---|---|
| 0-14 | accepted at signed human gates; every phase has prompt, agent report, human gate, `commit.txt` |
| 15 | **accepted 2026-11-23** (`docs/agent-runs/phase-15/human-gate.md`, accepted `85df17c`). Gate checklist `phase-15/elasticity-gate.md`, cost record `phase-15/cost-record.md` (about $6.04 in total) |

Live AWS (us-east-2, account 183691668206), **left running for Phase 16 and the demo**:
- ECS service `scholarchain-dev-runner`, task definition `:11` (image `e3c6618`, Neptune fixed, query budget 30 s), 1 task, `runtime=aws`,
  rate limit 60/min, autoscaling **off**. Last task IP `52.14.102.177` (changes on every task restart;
  find it with `experiments/elasticity/load_test.py --dry-run` or the ECS/EC2 describe calls).
- Neptune loaded with the 10.5k slice: 3,021 researchers, 5,687 coauthor edges.
- S3 Vectors `researcher-profile-v1`: 3,074 vectors (2,934 researchers), ingestion run `emb-p15-dblp10500-002-005`.
- Demo ingress: port 8080 open only to the human's `/32` (`runner_ingress_cidrs`).

Human shell setup for each new terminal (at `~/projects/ScholarChain`):

```bash
aws sso login --profile scholarchain-deploy        # and `aws login` (ScholarChain card) for full read access
export SCHOLARCHAIN_API_TOKEN="$(AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform state pull | python3 -c 'import sys,json; s=json.load(sys.stdin); td=[r for r in s["resources"] if r["type"]=="aws_ecs_task_definition" and r.get("module")=="module.ecs"][0]; c=json.loads(td["instances"][0]["attributes"]["container_definitions"]); print(next(e["value"] for e in c[0]["environment"] if e["name"]=="SCHOLARCHAIN_API_TOKEN"))')"; echo ${#SCHOLARCHAIN_API_TOKEN}
export MYIP="$(curl -s https://checkip.amazonaws.com)/32"
```

If the IP changed, update the ingress with the plan in `experiments/elasticity/README.md` (target
`module.network.aws_vpc_security_group_ingress_rule.runner_demo_http`, autoscaling variables
`runner_autoscaling_enabled=false`, `runner_rate_limit_per_minute=60`).

Smoke check: `bash scripts/smoke/smoke-test.sh --base-url http://<ip>:8080 --with-query --question "Who are the coauthors of Nan Guan?"` (8/8 expected).

## Known facts and open issues the evaluation must use honestly

- **Identity splits:** 210 of 2,697 author names split into more than one identity in the 10.5k slice;
  "Tsung-Yi Ho" correctly abstains. "Nan Guan" (42 coauthors, one identity) answers with evidence.
- **Graph REST routes return 502** for every researcher (`docs/incidents/2026-11-23-graph-routes-502.md`,
  open). The query workflow is unaffected (depth-1 `DirectCollaborators`).
- **Query path:** about 3.3-4.4 s p50, 6.7-8.3 s p95 at 2 clients (elasticity runs 02-04); at 10+ clients
  timeouts open the circuit breaker (run 01). Raw data: `experiments/elasticity/raw/`.
- **Pipeline:** 2,000 and 10,500 works end to end locally; 50,000 failed in entity resolution
  (`phase-15/scale-comparison.md`). EMR never ran (Phase 13 D-1).
- **Entity resolution gold set:** precision/recall/F1 and the confusion matrix are in
  `docs/agent-runs/phase-05/report.md` (around line 136).
- **Vectors:** Voyage `voyage-4-lite` through OpenRouter; whether OpenRouter forwards `input_type` is
  not verified (`phase-15/vector-ingestion.md`).
- **Course self-check** (`~/projects/CS441_Autograder_For_Students`, run by the human): V1 42 pass / 1
  fail (K02, a fake test key in history, explained in `phase-01/repair-02-factory-engineer/REDACTION.md`)
  / 3-4 warn; V2 dataset 8/8, Spark 11/11, Hadoop 10/12 (HADOOP-04 reducer-side block cap, HADOOP-12
  no EMR run); V3 factory 10/10.

## Phase 16 plan (reduced scope, about one day)

Gate (README): evaluation data not produced by the same prompt that answers; questions and labels
versioned; measured facts separate from interpretation; negative results kept.

1. Work order `docs/agent-runs/phase-16/prompt.md` (experiment-engineer + documentation-engineer).
2. A versioned benchmark: about 20 questions with relevance labels over the 10.5k slice
   (`experiments/evaluation/benchmark-v1.json`), labels derived from the export tables, not from answers.
3. A scoring script: Recall@K, MRR (nDCG only if graded labels exist) for graph-only, vectors-only and
   fused retrieval; run the questions through the live API and score claim support, abstention,
   identifier accuracy and contradictions against the returned evidence. A separate reviewer session
   checks the labels.
4. Data quality from existing evidence (phase 5 gold set, Spark invariants, identity splits); system
   numbers from the elasticity runs; factory numbers counted from `docs/agent-runs/**`.
5. `docs/evaluation.md`, the Phase 16 report, gate, `commit.txt`.

## Phase 17 plan (about one day; finish with buffer before 11 PM CST Wednesday)

README deliverables: `README.md` (add the student's **name and university email**), `docs/architecture.md`,
`docs/data-lineage.md`, `docs/threat-model.md`, `docs/service-limits.md`, `docs/runbook.md`,
`docs/evaluation.md`, `reports/final-report.md`, `docs/demo-script.md`, an API route reference, a
deliverable index. Gate: fresh-clone `sbt clean check`, Terraform validates, README commands replayed,
query examples work, final `code-reviewer` APPROVE, cleanup rehearsed, release manifest.

Human-only at the end: record the **demo video** (while AWS is up), then clean up AWS (remove the demo
ingress, then the full teardown with the cleanup script under the human gate), then push and tag.

Not implemented, to be stated: EMR runs, OpenSearch, the SQS embedding backlog, the graph-route fix.
