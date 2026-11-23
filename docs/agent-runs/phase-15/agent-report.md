# Phase 15 agent report

STATUS: BLOCKED-ON

OWNER: experiment-engineer, storage-engineer, rag-engineer, service-engineer, infra-engineer, spark-engineer, build-engineer, factory-engineer

Notes on roles: the human ran every AWS-mutating step. `factory-engineer` covers commit `e4fb8f2`
(executable bit on hooks and scripts), committed by the human.

WORK ORDER: the README Phase 15 work order as narrowed by supervisor ruling 1; see `prompt.md`.

FILES CREATED:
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

VALIDATION RESULTS: (README Phase 15 gate)
- Raw experiment data preserved, failures reported: met for the pipeline, Neptune and vector runs.
- Costs and limits stated: partly (`scale-comparison.md`); the ruling-2 cost record is still to write.
- At least one scale-out and one scale-in event, with synchronized metrics: **not met**. No autoscaling
  policy exists yet and no load test has run.

ASSUMPTIONS: the local runner stands in for EMR (Phase 13 deviation D-1); OpenRouter serves the same
`voyage-4-lite` model, so its vectors are interchangeable with direct Voyage vectors.

RISKS: whether OpenRouter forwards `input_type` is not verified; the 50k size could not be completed
locally; author-name identity splits (210 of 2,697 names) affect answers.

MANUAL ACTION REQUIRED: approve and apply ECS target-tracking autoscaling and its permissions; run the
load and failure experiments; read the billing figures for the cost record.

BLOCKED-ON OWNER: human (autoscaling apply and permission-set change), experiment-engineer (load test).

BLOCKED-ON EVIDENCE: a scale-out and a scale-in event with synchronized CloudWatch metrics.

NEXT GATE: Phase 15 human gate, after the elasticity experiment.
