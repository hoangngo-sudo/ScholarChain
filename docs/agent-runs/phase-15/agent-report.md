# Phase 15 agent report

STATUS: COMPLETE

OWNER: experiment-engineer, storage-engineer, rag-engineer, service-engineer, infra-engineer, spark-engineer, build-engineer, factory-engineer

Notes on roles: the human ran every AWS-mutating step. `factory-engineer` covers commit `e4fb8f2`
(executable bit on hooks and scripts), committed by the human.

WORK ORDER: the README Phase 15 work order as narrowed by supervisor ruling 1; see `prompt.md`.

FILES CREATED:
- `experiments/elasticity/manifest-02.json`
- `experiments/elasticity/manifest-03.json`
- `experiments/elasticity/manifest-04.json`
- `experiments/elasticity/probe_routes.py`
- `infra/terraform/autoscaling.tf`
- `experiments/elasticity/manifest.json`
- `experiments/elasticity/load_test.py`
- `experiments/elasticity/collect_metrics.py`
- `experiments/elasticity/summarize.py`
- `experiments/elasticity/README.md`
- `datasets/scripts/slice_dblp_dump.py`
- `docs/assignment/README.md`
- `infra/terraform/neptune_load.tf`
- `infra/terraform/runtime_aws.tf`
- `infra/terraform/secrets.tf`
- `modules/services/src/main/scala/dev/scholarchain/services/cli/IngestResearcherProfilesMain.scala`
- `modules/services/src/test/scala/dev/scholarchain/services/IngestResearcherProfilesMainSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/KCoreLineageSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/SplitComponentLineageSpec.scala`
- `scripts/build/archive-evidence.sh`
- `scripts/deploy/export-to-neptune-csv.py`
- `scripts/deploy/upload-export.sh`
- `scripts/reproduce/run-vector-ingestion.sh`
- `docs/incidents/2026-11-23-graph-routes-502.md`
- `experiments/elasticity/derived/failure-step-20261123T163208Z.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-01-20261123T024723Z/findings.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-01-20261123T024723Z/per-minute.csv`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-01-20261123T024723Z/summary.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-02-20261123T050243Z/findings.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-02-20261123T050243Z/per-minute.csv`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-02-20261123T050243Z/summary.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-03-20261123T064645Z/findings.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-03-20261123T064645Z/per-minute.csv`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-03-20261123T064645Z/summary.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-04-20261123T150307Z/findings.md`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-04-20261123T150307Z/per-minute.csv`
- `experiments/elasticity/derived/phase15-elasticity-ecs-cpu-04-20261123T150307Z/summary.md`
- `experiments/elasticity/raw/failure-step-20261123T163208Z/describe-tasks.json`
- `experiments/elasticity/raw/failure-step-20261123T163208Z/health-check.json`
- `experiments/elasticity/raw/failure-step-20261123T163208Z/service-events.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/alarms.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/cloudwatch.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/requests.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/run.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/scaling-activities.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/service-events.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-01-20261123T024723Z/task-ips.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/alarms.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/cloudwatch.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/requests.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/run.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/scaling-activities.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/service-events.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-02-20261123T050243Z/task-ips.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/alarms.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/cloudwatch.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/requests.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/run.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/scaling-activities.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/service-events.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-03-20261123T064645Z/task-ips.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/alarms.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/cloudwatch.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/requests.csv`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/run.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/scaling-activities.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/service-events.json`
- `experiments/elasticity/raw/phase15-elasticity-ecs-cpu-04-20261123T150307Z/task-ips.csv`

FILES MODIFIED:
- `.mcp.json`
- `CLAUDE.md`
- `.claude/hooks/format-scala.sh`
- `.claude/hooks/guard-dangerous.sh`
- `.claude/hooks/validate-agent-files.sh`
- `.claude/hooks/verify-tests-ran.sh`
- `.github/hooks/format-scala.sh`
- `.github/hooks/guard-dangerous.sh`
- `.github/hooks/validate-agent-files.sh`
- `.github/hooks/verify-tests-ran.sh`
- `README.md`
- `infra/terraform/main.tf`
- `infra/terraform/modules/ecs/main.tf`
- `infra/terraform/modules/ecs/variables.tf`
- `infra/terraform/modules/iam/main.tf`
- `infra/terraform/modules/neptune/main.tf`
- `infra/terraform/modules/neptune/variables.tf`
- `infra/terraform/modules/network/main.tf`
- `modules/rag/src/main/scala/dev/scholarchain/rag/remote/SecretRef.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/graph/NeptuneBoundedGraph.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/EmbeddingModel.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/ResearcherProfileDocumentBuilder.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipeline.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/VoyageEmbeddingModel.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/graph/NeptuneBoundedGraphSpec.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/semantic/ResearcherProfileDocumentBuilderSpec.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/semantic/SemanticIngestionPipelineSpec.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/semantic/VoyageEmbeddingModelSpec.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/cli/SparkAnalyticsMain.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/LabelPropagationBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreScopes.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/semantic/SemanticInvariants.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/SemanticSpec.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedger.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/embedding/EmbeddingRunLedgerSpec.scala`
- `scripts/build/check.sh`
- `scripts/build/package-image.sh`
- `scripts/cleanup/cleanup.sh`
- `scripts/deploy/deploy.sh`
- `scripts/deploy/plan.sh`
- `scripts/deploy/rollback.sh`
- `scripts/reproduce/run-bounded-pipeline.sh`
- `scripts/reproduce/run-local-pipeline.sh`
- `scripts/smoke/smoke-test.sh`

COMMANDS RUN:
- `scripts/reproduce/run-local-pipeline.sh` at 2,000, 10,500 and 50,000 DBLP works (`scale-comparison.md`)
- `scripts/deploy/upload-export.sh`, then the one-off `neptune-load` ECS task (human)
- `scripts/reproduce/run-vector-ingestion.sh` runs `-001` to `-005` (human; `vector-ingestion.md`)
- `bash scripts/build/check.sh` after every source change
- read-only verification: RunLedger rows, `s3vectors list-vectors`, ECS and CloudWatch reads

TEST RESULTS:
- Gate PASS after the last source change (`recorded_at=2026-11-22T06:19:56Z`); fresh clone of `8c2fc31`
  PASS, 1,978 tests.
- Local pipeline: 2,000 works end to end in 433 s; 10,500 works in 1,171 s; 50,000 works failed in entity
  resolution (UTF-16 string limit), recorded as a measured limit.
- Neptune: 3,021 nodes and 5,687 edges loaded.
- Vectors: run `-005` wrote 3,074 vectors for 2,934 researchers; 87 empty provisional profiles rejected.
- Smoke test on the live service after ingestion: 8/8 PASS.

VALIDATION RESULTS: (README Phase 15 gate; per line in `elasticity-gate.md`)
- At least one scale-out and one scale-in: met in elasticity run 04 (1→2→3, then 3→2→1, all successful).
- Synchronized timestamps: met (UTC throughout, CloudWatch converted, clock offset recorded per run).
- Raw data preserved: met (four runs and the failure step under `experiments/elasticity/raw/`).
- Costs and limits stated: met with two open checks (`cost-record.md`: about $6.04 in total; Neptune not
  shown in the AWS breakdown; credits not stated).
- Failures reported: met (runs 01-03, the graph-route incident, the 50k entity-resolution failure, failed
  ingestion runs).

ASSUMPTIONS: the local runner stands in for EMR (Phase 13 deviation D-1); OpenRouter serves the same
`voyage-4-lite` model, so its vectors are interchangeable with direct Voyage vectors.

RISKS: every REST graph route returns 502 on Neptune (open incident `docs/incidents/2026-11-23-graph-routes-502.md`); CPU is a weak scaling signal for this service, so the experiment needed a 5 % target (`elasticity-gate.md`); whether OpenRouter forwards `input_type` is not verified; the 50k size could not be completed
locally; author-name identity splits (210 of 2,697 names) affect answers.

MANUAL ACTION REQUIRED: the human signs `human-gate.md`; optionally checks the two open cost points (Bills page).

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 15 human gate (`human-gate.md`).
