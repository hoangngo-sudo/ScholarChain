# Phase 16 repair 02: S3 Vectors refused every researcher query ("Invalid filter")

STATUS: COMPLETE

OWNER: storage-engineer (`modules/storage/**`)

Executed by the Claude Code orchestrator session under a **human-approved exception** (2026-11-24, "can you
do the vector fix now?"), for the same reason as repair 01 (`16-repair-01-neptune-endpoint.md`).

WORK ORDER: repair of the "S3 Vectors `Invalid filter`" defect in `experiments/evaluation/RUN-REPORT.md` and
`docs/evaluation.md`, so that vector-only and fused retrieval can be measured.

## Evidence

- `experiments/evaluation/raw/phase16-eval-001/` and `-002/`: Q11 and Q12 (semantic questions) carry
  `semantic retrieval failed: … query index 'researcher-profile-v1': ValidationException … Invalid filter`.
  Their plans have no topic or institution, so the agent's filter is only `researcherId`.
- `RetrievalService.scopedFilter` adds the `modelVersion` scope to every query, so the store receives two
  conditions, which `S3VectorsSdkRuntime.filterDocument` rendered as two top-level fields.
- Live check by the orchestrator, read-only `s3vectors query-vectors` on `researcher-profile-v1` with the
  deploy profile (2026-11-24), researcher `sch1:0b82f134…` (Q11, Ziran Zhu):

| Filter sent | Result |
|---|---|
| none | 3 hits |
| `{"researcherId": "<id>"}` | 1 hit, that researcher |
| `{"researcherId": {"$eq": "<id>"}}` | 1 hit, that researcher |
| `{"researcherId": "<id>", "modelVersion": "voyage-4-lite-d1024"}` | **`ValidationException: Invalid filter`** |
| `{"$and": [{"researcherId": {"$eq": "<id>"}}, {"modelVersion": {"$eq": "voyage-4-lite-d1024"}}]}` | 1 hit, that researcher, `modelVersion` voyage-4-lite-d1024 |

## Change

FILES MODIFIED:
- `modules/storage/src/main/scala/dev/scholarchain/storage/s3vectors/S3VectorsSdkRuntime.scala`: one condition stays `{"key": "value"}`; several become `{"$and": [{"key": {"$eq": "value"}}, ...]}`
- `modules/storage/src/test/scala/dev/scholarchain/storage/s3vectors/S3VectorsSdkRuntimeSpec.scala`: new test

FILES CREATED:
- `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`

COMMANDS RUN:
- three read-only `aws s3vectors query-vectors` calls (above)
- `sbt "storage/testOnly *S3VectorsSdkRuntimeSpec *S3VectorsAdapterSpec; rag/testOnly *RetrievalServiceSpec *SemanticContextAgentSpec"`
- `bash scripts/build/check.sh`

TEST RESULTS: the new test fails on the old code (two top-level fields, no `$and`) and passes on the new;
storage 22/22, rag 8/8; existing single-condition test unchanged and passing.

VALIDATION RESULTS: live check after deployment, then the evaluation rerun `phase16-eval-003` (vector-only
and fused retrieval measurable), recorded below when run.

ASSUMPTIONS: the deploy role's `QueryVectors` permission was used only for the read-only diagnosis.

RISKS: semantic answers may expose further defects (as Neptune did), and add latency.

MANUAL ACTION REQUIRED: the human pushes the image and applies the new `image_tag`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: live verification, then `phase16-eval-003`.

## Live verification of 02 (2026-11-24, task definition `:12`, image `4f3a0de`)

Rollout COMPLETED, one task RUNNING. Smoke test 8/8 PASS at `2026-11-24T17:58:46Z`. The human then
sent Q11 ("Explain who the researcher Ziran Zhu is and what they work on.") twice:

| Query | Result | Cause |
|---|---|---|
| `q-78572fdb3a5e…` (right after the smoke test) | abstained; `semantic retrieval failed: embedding model 'voyage-4-lite-d1024' unavailable: HTTP status 429` | the runtime calls Voyage directly with the account still on 3 requests per minute; the smoke test had just used the allowance |
| `q-b68d7e995b77…` (after 75 s idle) | answered with metrics only; `semantic retrieval failed: … query index 'collaboration-community-v1': AccessDeniedException … not authorized to perform: s3vectors:QueryVectors` | see 02b |

"Invalid filter" no longer appears: repair 02 is confirmed live.

## Repair 02b: one refused index discarded every semantic hit

A semantic explanation queries `researcher-profile-v1` and then `collaboration-community-v1`
(`SemanticContextAgent.requestsFor`). The task role may query only `researcher-profile-v1`
(`infra/terraform/runtime_aws.tf`, statement `QueryResearcherVectorsOnly`, as approved; the community
index was never ingested). `SemanticContextAgent.retrieveContext` stopped at the first failed
request and returned it as the whole result, so the 403 on the second index discarded the profile
hits from the first.

OWNER: rag-engineer (`modules/rag/**`), same human-approved exception.

Change: each request is isolated. A failed request adds `index '<name>' failed: <reason>` to the
evidence's `missing` list and the other indexes' hits are kept; retrieval returns the failure only
when every request failed. The IAM scope is deliberately not widened.

FILES MODIFIED:
- `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/semantic/SemanticContextAgent.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/semantic/SemanticContextAgentSpec.scala`: two tests (one refused index keeps the other's hits and names the refusal; all indexes failing is still a failure)

TEST RESULTS: the first new test fails on the old code (`one refused index must not fail the whole
retrieval`) and passes on the new; `rag/testOnly *SemanticContextAgentSpec *CollaborationWorkflow*`
35/35; `bash scripts/build/check.sh` PASS (`recorded_at=2026-11-24T19:31:24.356Z`).

Known limit, not changed: the runtime embeds the query with Voyage `input_type` `document` (the
`VoyageEmbeddingModel` default) and spends one embedding call per index request, so a semantic
explanation uses two of the three requests per minute the Voyage account allows. The evaluation
rerun must space semantic questions at least 45 s apart.
