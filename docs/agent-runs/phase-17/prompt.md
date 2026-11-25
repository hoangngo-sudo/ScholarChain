# Phase 17 prompt

The work order for this phase is the assignment's Phase 17 work order ("produce documentation, final
review, and release"), `docs/assignment/README.md`, section "## Phase 17", as planned in
`docs/agent-runs/phase-17/HANDOFF.md`. Prepared by the Phase 16 orchestrator session on 2026-11-24 at
the human's request ("We need to have handoff and know-how in handoff on CLI").

Three separate orders, three separate reports; the specialists do not invoke each other. Each runs in
VS Code Copilot (model policy). Every report uses the report contract (STATUS, OWNER, WORK ORDER, FILES
CREATED, FILES MODIFIED, COMMANDS RUN, TEST RESULTS, VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL
ACTION REQUIRED, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE).

## Order 17-A — `documentation-engineer` (writes `README.md` and `docs/**` except owned paths, `reports/**`)

Create the complete documentation from verified repository state and archived evidence:

1. `README.md`: student name and university email (ask the human; never guess), project summary,
   architecture overview, prerequisites, exact build and local test commands, exact Terraform plan
   commands, deployment path, bounded data-run path, query examples, cleanup path, known limitations.
   Keep the existing agent catalog and "Reproducing the agentic workflow" sections.
2. `docs/architecture.md`: build-time (sbt cross-build, Hadoop, Spark, export, loaders) and runtime
   (ECS service, Neptune, S3 Vectors, DynamoDB, S3, Voyage, DeepSeek, egress) diagrams as Mermaid.
3. `docs/data-lineage.md`: DBLP snapshot → Hadoop output → entity resolution → Spark output and export →
   Neptune, S3 Vectors, DynamoDB/S3 → evidence bundle → verified answer, with the checksums and run ids
   recorded in the phase reports.
4. `docs/threat-model.md`: prompt injection, data poisoning, credential exposure, over-permission,
   denial of service, destructive commands, provenance tampering; each with the control that exists and
   the evidence (guard hook, IAM scopes, quoted-data handling, rate limiter, claim verifier).
5. `docs/service-limits.md`: verified limits and the us-east-2 availability used (S3 Vectors, Neptune,
   ECS Fargate, Voyage 3 requests per minute, the service's 60/min rate limit and 30 s query budget).
   Cite sources; mark anything not verified.
6. `docs/runbook.md`: deployment, smoke tests, common failures (the Phase 15 and 16 incidents and
   repairs), rollback (`scripts/deploy/rollback.sh`), incident escalation, cleanup.
7. `reports/final-report.md`: problem, motivation, architecture, implementation, agentic workflow,
   experiments, results, costs, failures, lessons, limitations. Results come from `docs/evaluation.md`,
   `experiments/elasticity/**` and the phase reports; every table links to raw or derived evidence.
8. `docs/demo-script.md`: a 5-10 minute demonstration using the commands in `HANDOFF.md` section 3
   (smoke test, a graph answer with evidence, the semantic answer, an abstention, a refused injection),
   with the 60 s spacing for semantic questions.
9. `docs/api.md`: route reference from `modules/services/**` (method, path, auth, request, response,
   status codes, idempotency, async jobs).
10. `docs/deliverables.md`: a complete deliverable index mapping each assignment requirement to files.

Rules: replay commands before documenting them (commands needing the token or AWS changes are marked
"human-run" and quoted from the recorded evidence); do not invent results; state every component not
implemented (`HANDOFF.md` section 4); do not edit `docs/agents.md`, constitutional files,
`docs/agent-runs/**`, `docs/incidents/**`, `docs/deployments/**` or `docs/dependencies/**`.

## Order 17-B — `test-engineer` (final test run; no production edits)

Run `bash scripts/build/check.sh` and the fresh-clone `sbt clean check` (`HANDOFF.md` section 3.5),
`terraform fmt -check` and `terraform validate`, and the local bounded pipeline rerun (section 3.6).
Report exact pass and fail counts, commands, timestamps and output locations. Defects route to their
owners through the orchestrator.

## Order 17-C — `code-reviewer` (read-only final review)

After 17-A and 17-B: a read-only review of the repository and the Phase 17 documentation against the
evidence (cited numbers match raw or derived files, links resolve, limitations stated, no secret
values). Verdict APPROVE, APPROVE-WITH-FINDINGS or REJECT, with file and line references. Disclose that
the review uses the same model family (not cross-model validation).

## Orchestrator, after the orders

Release manifest `docs/agent-runs/phase-17/release-manifest.json` (commit SHA, image digests from ECR,
plan checksum, dataset snapshots, run ids, prompt and model versions, test counts, artifact checksums),
Phase 17 agent report, `commit.txt`, and the gate draft for the human. Demo video, cleanup rehearsal,
cleanup, push and tag are the human's.
