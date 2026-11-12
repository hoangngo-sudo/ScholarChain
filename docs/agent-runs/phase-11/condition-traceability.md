# Phase 11 condition traceability (Phase 9 residuals + Phase 10 conditions)

Assembled by the orchestrator, 2026-11-12. Maps every carried Phase 9 residual and every Phase 10
approval condition to evidence, owner and the remaining action required before the **Phase 12
Terraform plan review**. This document does not rewrite any accepted human gate.

## Phase 9 residuals carried forward (owner: `rag-engineer`)

Verified still present in `modules/rag/src/main` on 2026-11-12:

| ID | Residual | Evidence | Owner | Required before Phase 12 plan review |
|---|---|---|---|---|
| R8 | `QueryPlan.question` contract vs disambiguation use — the field is carried but its contract (is it the raw question, or the resolution context?) is under-documented | `modules/rag/.../plan/QueryPlan.scala:51` | `rag-engineer` | Document the field contract or rename; add a test pinning it |
| R9 | `rankedTotal` is computed by the metric store but **not** written to the audit record | `metrics/MetricQueryResult.scala:15`, `metrics/CollaborationMetricsAgent.scala:178`; `audit/AuditRecord.scala` has no such field | `rag-engineer` | Add `rankedTotal` to the audit record (or disposition: state why the public `topK`/counters suffice) |
| R3 | B4 "digit in sentence" rule duplicated in `AnswerSynthesisAgent` and `ClaimVerificationAgent` | `answer/AnswerSynthesisAgent.scala:198-200`, `verify/ClaimVerificationAgent.scala:369-373` | `rag-engineer` | Extract one shared rule, or document why two copies are intentional |
| U2 | Rendered-prompt format has no production consumer (only a test-local pin, since `parseBundle` was deleted) | no `renderPlan`/`planRendered`/`renderQueryPlan` in `modules/rag/src/main` | `rag-engineer` | Either wire it to a consumer (audit/explain) or delete and remove the dead test pin |

**Status: all four remain OPEN and carried.** They are minor and do not block Phase 11 P0; they must
be resolved or explicitly dispositioned before the Phase 12 Terraform plan review. Phase 11 changed
no `modules/rag/**` file.

## Phase 10 approval conditions (human decision 11/09/26)

| # | Condition | Status after Phase 11 | Evidence / owner |
|---|---|---|---|
| 1 | Local acceptance only | Holds. Phase 11 is local-only. | this phase |
| 2 | Production security pending (TLS, service-to-service auth) | Pending. No TLS/server-to-server auth added. | `infra-engineer` / Phase 12 |
| 3 | Known limitations acknowledged (graph depth 1, local fixtures) | Holds; depth-1 bound exercised (I7). | `integration-test-matrix.md` |
| 4 | Concurrency and scaling need cloud validation | Pending; local A8 tests do not establish cloud scaling. | Phase 14/15 |
| 5 | AWS integrations incomplete (Neptune, S3 Vectors, embeddings/synthesis providers, ingestion, architecture decisions) | Pending; adapter status in `aws-readiness-matrix.md`; providers changed to Voyage AI/DeepSeek 2026-11-12 (was Bedrock); decisions D/E/F decided. | `storage-engineer`, `rag-engineer`, human |
| 6 | ≥10,000 live vectors PENDING — NOT SATISFIED | Still PENDING — NOT SATISFIED; only prep done (`vector-ingestion-prep.md`). | `experiment-engineer`, live pilot |
| 7 | Review findings remain traceable | New Phase 11 review in `reviews/`; Phase 10 findings in `phase-10/review-findings.md`. | orchestrator |
| 8 | No cloud deployment authorization | Holds. No AWS resource created or called. | this phase |

## Traceability rule

Every condition above maps to an artifact a reviewer can open. No condition is marked satisfied by a
local test where the condition requires cloud validation; those remain pending by construction.
