# ScholarChain architecture

Owner: `documentation-engineer`. This page describes the build and the runtime that the
repository actually contains. Every component listed here has a source path; components that were
designed but never deployed are listed at the end and in `reports/final-report.md`.

Sources: `build.sbt`, `CLAUDE.md` ("Module dependency boundaries and version compatibility"),
`modules/*/src/main/**`, `infra/terraform/**`, `docs/hadoop/job-contracts.md`,
`docs/agent-runs/phase-14/deployment-report.md`, `docs/agent-runs/phase-15/runtime-aws-runbook.md`,
and the Phase 16 repair reports under `docs/agent-runs/phase-16/reports/`.

## 1. Build-time architecture

### 1.1 The sbt cross-build

The build is one sbt build with a one-way, acyclic module graph. `core` and `entityResolution`
compile under both Scala 3.3.9 and Scala 2.12.21 because `sparkAnalytics` is Scala 2.12 only;
Spark 3.5.8 publishes no Scala 3 artifacts. The other modules are Scala 3.3.9 only.

```mermaid
flowchart LR
  subgraph Cross["Cross-built: Scala 3.3.9 and 2.12.21"]
    CORE["core"]
    ER["entityResolution"]
  end
  subgraph Scala3["Scala 3.3.9 only"]
    HAD["hadoop"]
    STO["storage"]
    RAG["rag"]
    SVC["services"]
    TST["tests"]
  end
  SPK["sparkAnalytics<br/>Scala 2.12.21 only"]

  HAD --> CORE
  ER --> CORE
  SPK --> CORE
  SPK --> ER
  STO --> CORE
  RAG --> CORE
  RAG --> STO
  SVC --> CORE
  SVC --> RAG
  SVC --> STO
  TST --> CORE
  TST --> HAD
  TST --> ER
  TST --> STO
  TST --> RAG
  TST --> SVC
```

Boundary laws enforced by the build and by review:

- `sparkAnalytics` may depend only on `core` and `entityResolution`. It must not depend on
  `storage`, `rag` or `services`.
- `services` may not import Hadoop or Spark job internals.
- `core` may not import AWS SDK clients, service routes or distributed-execution code.
- `tests` is Scala 3.3.9 and depends on every production module except `sparkAnalytics`; Spark
  graph assertions live in `modules/spark/src/test/scala/**` and run under Scala 2.12.21.
- Source in a cross-built module uses no Scala 3-only construct (`enum`, `given`/`using`, union or
  intersection types, `*` varargs, `extension` methods) and no Scala 2-only construct.

Module source directories:

| Module | Directory | Main packages (count of source files) |
|---|---|---|
| core | `modules/core` | `config` 4, `domain` 3, `validation` 2, `json` 2, `ids` 2, `version` 1 |
| hadoop | `modules/hadoop` | `job` 11, `contract` 11, `normalize` 7, `io` 5, `ids` 3, `dblp` 3, `config` 2, `cli` 1 |
| entityResolution | `modules/entity-resolution` | `eval` 4, `adjudication` 4, `policy` 3, `features` 3, `input` 2, `cluster` 1, `cli` 1 |
| sparkAnalytics | `modules/spark` | `paths` 12, `io` 10, `metrics` 9, `community` 9, `model` 8, `graph` 8, `bridge` 8, `components` 7, `temporal` 5, `core` 5, `semantic` 4, `export` 4, `cli` 3 |
| storage | `modules/storage` | `embedding` 7, `port` 6, `fake` 6, `s3vectors` 4, `neptune` 4, `s3` 3, `dynamodb` 3, `source` 3 |
| rag | `modules/rag` | `runtime` 42, `semantic` 12, `remote` 3 |
| services | `modules/services` | `runtime` 16, `http` 5, `api` 5, `service` 4, `core` 3, `workflow` 1, `config` 1, `cli` 1, `auth` 1 |

### 1.2 Data build pipeline

The local build pipeline is the declared substitute for EMR (Phase 13 deviation D-1). It runs in
three stages through sbt, driven by `scripts/reproduce/run-local-pipeline.sh`:

```mermaid
flowchart TD
  RAW["DBLP XML snapshot<br/>dblp.xml.gz"] --> SLICE["slice_dblp_dump.py<br/>deterministic prefix slice"]
  SLICE --> H1["J01 DblpExtractJob"]
  H1 --> H2["J02 ExternalNormalizeJob"]
  H2 --> H3["J03 IdentifierJoinPrepJob"]
  H3 --> H4["J04 BlockingJob"]
  H4 --> H5["J05 MatchCandidateJob"]
  H5 --> H6["J06 PublicationTeamJob"]
  H6 --> H7["J07 GraphExportPrepJob"]
  H7 --> ERX["EntityResolutionMain<br/>cluster, decide, adjudicate"]
  ERX --> SPK["SparkAnalyticsMain<br/>temporal graph, metrics, communities, paths"]
  SPK --> EXP["Export: Parquet tables and NDJSON siblings"]
  EXP --> UP["scripts/deploy/upload-export.sh<br/>human-run upload"]
  UP --> NEP["Neptune bulk load"]
  UP --> SV["S3 Vectors ingestion"]
```

Hadoop contract details, counters, reject codes and idempotency rules are in
`docs/hadoop/job-contracts.md`. Each job writes JSON lines through `RunOutputFormat`; reducers
default to 1 and are set per run in the manifest; every reducer sorts its values so output does
not depend on task order or the clock.

Entity resolution reads the Hadoop export, builds blocking and match features, applies policy
thresholds and writes identity clusters, decided pairs and match decisions. Spark consumes the
entity-resolution output, not raw DBLP, and produces the temporal coauthorship graph, metrics,
components, communities, bridges, k-core, path evidence and semantic tables.

### 1.3 Export layout

Spark writes the tables listed in `docs/hadoop/job-contracts.md` and in the assignment layout:
`works`, `researchers`, `authorship`, `coauthor-pair-candidates`, `match-decisions`, graph nodes
and edges, metrics, path evidence and semantic summaries. The 10.5k run exported 18 tables and
104,424 rows (`docs/agent-runs/phase-15/scale-comparison.md`). The export directory is git-ignored
and produced under `target/phase-15-runs/<run-id>/spark/export/`.

Two views are produced: Parquet originals and NDJSON siblings. The loaders and the evaluation read
the NDJSON view. The conversion chain from Parquet to NDJSON is not covered by the benchmark
checksums (recorded as review finding 5 in `docs/evaluation.md` section 6).

Loaders and writers, by target:

| Target | Loader | Wrapper |
|---|---|---|
| S3 raw/curated/graph/rag buckets | `modules/storage/src/main/scala/dev/scholarchain/storage/s3/**` | `scripts/deploy/upload-export.sh` |
| Neptune | `scripts/deploy/export-to-neptune-csv.py` plus the one-off ECS load task | `scripts/deploy/export-to-neptune-csv.py`; `infra/terraform/neptune_load.tf` |
| S3 Vectors | `ResearcherProfileIngestionRunner` and `modules/storage/src/main/scala/dev/scholarchain/storage/s3vectors/**` | `scripts/reproduce/run-vector-ingestion.sh`; `modules/services/src/main/scala/dev/scholarchain/services/cli/IngestResearcherProfilesMain.scala` |
| DynamoDB | `modules/storage/src/main/scala/dev/scholarchain/storage/dynamodb/**` | `modules/services` runtime and CLI |

### 1.4 Build gates

`bash scripts/build/check.sh` is the repository gate. It exports the toolchain, runs
`terraform fmt -check -recursive`, `terraform init -backend=false`, `terraform validate`, `bash -n`
over the shell scripts, and `sbt check`, then writes the test markers the Stop hook reads. A fresh
clone passed the gate at commit `8c2fc31` with 1,978 tests, 0 failed, 23 skipped
(`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md`).

## 2. Runtime architecture

### 2.1 Deployed topology

The live deployment is one Fargate service in account `183691668206`, Region `us-east-2`,
environment `dev`, task definition `:14`, image tag `373c522`
(`docs/agent-runs/phase-17/HANDOFF.md` section 2; `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).

```mermaid
flowchart LR
  CLIENT["Client<br/>bearer token"] --> RUNNER["ECS Fargate runner<br/>1 vCPU / 2048 MiB<br/>port 8080"]
  RUNNER -->|openCypher read| NEPTUNE["Neptune<br/>db.t4g.medium<br/>3,021 nodes, 5,687 edges"]
  RUNNER -->|NDJSON read| S3RAG["S3 RAG bucket<br/>semantic-context prefix"]
  RUNNER -->|QueryVectors| SVECT["S3 Vectors<br/>researcher-profile-v1<br/>3,074 vectors"]
  RUNNER -->|PutItem audit| DDB["DynamoDB<br/>AuditRecord"]
  RUNNER -->|embeddings| VOYAGE["Voyage API<br/>voyage-4-lite, 1024 dims"]
  RUNNER -->|synthesis and verification| DEEPSEEK["DeepSeek API<br/>deepseek-flash"]
  RUNNER -->|secret ARNs| SM["Secrets Manager"]
  RUNNER -->|logs| CW["CloudWatch Logs"]
  RUNNER -->|egress| IGW["Internet gateway<br/>public subnet, public IP"]
```

The runner sits in a public subnet with a public IP (Phase 12 Option A) because Fargate image
pulls cannot traverse the not-approved egress proxy. Demo ingress on port 8080 is restricted to
the operator's current `/32`; with no ingress rule, the service is unreachable from outside the
VPC. There is no load balancer, so each task has its own IP and the load generator rediscovers
task IPs every 20 seconds (`experiments/elasticity/README.md`).

### 2.2 Runtime identity and least privilege

The container's task role (`aws_iam_role.runner_task`) can only:

- list and read `semantic-context/*` in the RAG bucket;
- `PutItem`, `GetItem` and `Query` the `AuditRecord` table;
- run read-only openCypher against the Neptune cluster;
- `QueryVectors` and `GetVectors` on `researcher-profile-v1` only (statement
  `QueryResearcherVectorsOnly` in `infra/terraform/runtime_aws.tf`);
- decrypt with the data-lake KMS key.

The community index `collaboration-community-v1` exists but is not queryable by the task role, and
that refusal is visible in semantic answers as a missing index (Phase 16 evidence kept in
`docs/evaluation.md` section 5). No S3, Neptune or S3 Vectors write permission exists on the task
role; ingestion runs separately under the operator identity.

### 2.3 Query workflow

`POST /v1/query` runs one workflow, `CollaborationWorkflow.run`, whose stage list is returned in
the response. A stage that fails is recorded in the answer's `uncertainties`; the workflow
continues only while deterministic evidence remains, otherwise it abstains.

```mermaid
flowchart TD
  Q["POST /v1/query"] --> P["plan: parse question, reject unsupported operations"]
  P --> R["resolve: researcher directory, ambiguity policy"]
  R --> M["metrics: collaboration metrics from NDJSON metric store"]
  M --> G["graph: Neptune paths and neighbourhoods"]
  G --> C["community: components, communities, bridges when the plan needs them"]
  C --> S["semantic: Voyage embedding, S3 Vectors retrieval"]
  S --> E["evidence: build bundle, assign ev- ids, quoted-data envelopes"]
  E --> Y["synthesis: DeepSeek answer with claims tied to evidence ids"]
  Y --> V["verify: claim verifier accepts, weakens or removes claims"]
  V --> A["audit: append audit record to DynamoDB"]
  A --> RESP["QueryResponse: answer, plan, resolutions, stages, evidenceIds, verificationStatus"]
```

Abstention is a normal result, not an exception: an unresolved or ambiguous researcher, an empty
deterministic bundle, or a synthesis with no claims produces an abstained answer with reasons in
`uncertainties`. Refusal is also a result: the injection guard and the answer model can both
refuse, and the refusal is recorded as an abstention with a refusal reason.

### 2.4 Storage responsibilities

| Store | What it holds | Runtime read/write | Evidence |
|---|---|---|---|
| Neptune | Researcher nodes and `COAUTHORED_WITH` edges | read-only openCypher | `infra/terraform/runtime_aws.tf`; `modules/storage/src/main/scala/dev/scholarchain/storage/neptune/**` |
| S3 RAG bucket | `semantic-context/` NDJSON metric, community and text records | read-only | `infra/terraform/runtime_aws.tf`; `modules/storage/src/main/scala/dev/scholarchain/storage/s3/**` |
| S3 Vectors | Researcher profile vectors | `QueryVectors`, `GetVectors` on one index | `infra/terraform/modules/s3vectors`; `docs/agent-runs/phase-15/vector-ingestion.md` |
| DynamoDB | `AuditRecord`; the ingestion ledger tables exist too | audit write only at runtime | `infra/terraform/locals.tf`; `modules/storage/src/main/scala/dev/scholarchain/storage/dynamodb/**` |
| Secrets Manager | Voyage and DeepSeek API keys | injected as environment references | `infra/terraform/secrets.tf`; `infra/terraform/runtime_aws.tf` |

The DynamoDB catalogue in `infra/terraform/locals.tf` declares `RunLedger`,
`EntityLinkCache`, `QuerySession`, `EvidenceBundle`, `ArtifactRegistry`, `AuditRecord` and the
optional `ResearcherMetricCache`. All tables are on-demand (`PAY_PER_REQUEST`); point-in-time
recovery is enabled only for `RunLedger` and `ArtifactRegistry`.

### 2.5 Provider calls

- Embeddings: Voyage `voyage-4-lite`, 1024 dimensions, cosine distance. The runtime sends
  `input_type` `document` for query embeddings (recorded limitation in
  `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).
- Synthesis and verification: DeepSeek `deepseek-flash` (DeepSeek-V4.1-Flash-1017, verified
  2026-11-21 in `infra/terraform/runtime_aws.tf`).
- Voyage account limit observed: 3 embedding requests per minute; one semantic question spends two
  (`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`;
  `docs/agent-runs/phase-17/HANDOFF.md`).

## 3. What is not deployed

The following were designed or scaffolded but are not part of the running system. They are stated
here and in `reports/final-report.md` as not implemented:

- Amazon EMR. Hadoop and Spark ran locally through `scripts/reproduce/run-local-pipeline.sh` at
  2,000, 10,500 and 50,000 works; the 50,000-work run failed in entity resolution
  (`docs/agent-runs/phase-15/scale-comparison.md`).
- OpenSearch. Terraform declares no OpenSearch domain; the assignment lists it as optional.
- The SQS embedding backlog and worker. The SQS queues exist in Terraform but no worker service
  was deployed; ingestion ran as one batch (`docs/agent-runs/phase-15/elasticity-gate.md`).
- The community and topic vector indexes. Five index names are declared; only
  `researcher-profile-v1` was ingested (3,074 vectors). `collaboration-community-v1` exists and is
  empty and is not queryable by the task role by design.
- Vector-only retrieval separable from fusion. The deployed `/v1/query` has no route or parameter
  that disables the deterministic stages, so no response can be attributed to vectors alone
  (`docs/evaluation.md` section 7).
- A load balancer, an egress proxy and multi-service deployment roles. One runner role `all`
  serves every route; the proxy is designed but not approved or authored.

## 4. Related documents

- `docs/data-lineage.md` for the source-to-answer chain and checksums.
- `docs/api.md` for the route reference.
- `docs/service-limits.md` for the limits used.
- `docs/runbook.md` for deploy, smoke, rollback and cleanup.
- `docs/evaluation.md` for measured runtime behavior.
- `docs/agents.md` for role ownership (factory-engineer-owned; not edited here).
