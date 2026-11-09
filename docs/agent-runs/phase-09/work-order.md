# Phase 9 work order — runtime collaboration-analysis agents

Prepared by the orchestrator, 2026-11-05. This is the planning and ordering record for
Phase 9. It is **not** a gate, not an approval, and not evidence that any stage ran.

The Phase 9 requirements live in `README.md` §"Phase 9" (lines 1484-1580). The requested
`S1`…`S10` labels in the phase brief are implementation *sequence* labels; they map onto the
ten numbered requirement blocks of that Phase 9 work order. This file fixes the mapping so
no later record can confuse the two numberings.

## 0. Baseline

| Item | Value |
|---|---|
| HEAD at Phase 9 start | `940c84f` — `docs(phase-08): record the accepted commit hash in the gate` |
| Phase 8 accepted implementation | `feea562` — `feat(phase-08): add semantic embeddings and S3 Vectors ingestion` |
| Phase 7 accepted implementation | `e078865` |
| `origin/master` | `940c84f` — nothing pushed |
| Working tree | clean except the untracked `.vscode/tasks.json` that every prior phase excluded |
| Phase 8 decision | APPROVE WITH CONDITIONS (MN, 11/05/26) — see `phase-08/human-gate.md` §6 |
| AWS ingestion | **PENDING — NOT SATISFIED** (`phase-08/pending-aws-ingestion.md`) |
| `DERIVED_FROM` target model | **OPEN** — carried forward unchanged |

Phase 9 adds to the tree; it does not amend any accepted Phase 6/7/8 artifact. No Phase 6,
Phase 7 or Phase 8 source file is edited by this phase.

## 1. Scope and owner

| Item | Value |
|---|---|
| Sole implementing role | `rag-engineer` |
| Write envelope | `modules/rag/**` (sources under `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/**`, tests under `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/**`) and `docs/agent-runs/phase-09/**` |
| Read-only inputs | `modules/storage/**` ports and fakes, `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/**`, `modules/spark/**` metrics/community/bridge/paths/export **source** (schemas only, for column names), `modules/entity-resolution/**` (identity outputs) |
| Forbidden | any edit to `modules/core`, `modules/storage`, `modules/spark`, `modules/entity-resolution`, `modules/services`, `build.sbt`, `project/**`, `infra/**`, `.github/**`, `.claude/**`; any AWS provisioning or live call |
| Review | `code-reviewer`, read-only, after the implementation and the gate |

`modules/rag` already depends on `core` and `storage` on Scala 3.3.x. Phase 9 needs **no new
dependency and no build change**. `sparkAnalytics` is Scala 2.12.21 only, so `rag` must never
depend on it; the runtime reads the exported metric tables through a storage-neutral port
(§4), exactly as Phase 7 handled the Parquet boundary (`phase-07/decisions.md` D1).

## 2. Stage numbering (authoritative)

| Requested label | Formal WO stage | Implementation sub-order | Deliverable |
|---|---|---|---|
| S1 | 1 — QueryPlannerAgent | `P9-1` | `QueryPlan`, `QueryOperation` allow-list, `QueryPlannerAgent` |
| S2 | 2 — ResearcherResolverAgent | `P9-2` | `ResearcherResolverAgent`, `CandidateResearcher`, `ResolutionConfidence` |
| S3 | 3 — CollaborationMetricsAgent | `P9-3` | `MetricStore` port, `InMemoryMetricStore`, `CollaborationMetricsAgent` |
| S4 | 4 — PathFinderAgent | `P9-4` | `GraphQueryTemplate` bounded templates, `PathFinderAgent` |
| S5 | 5 — CommunityAnalystAgent | `P9-5` | `CommunityAnalystAgent` |
| S6 | 6 — SemanticContextAgent | `P9-6` | `SemanticContextAgent` over the Phase 8 `RetrievalService` |
| S7 | 7 — EvidenceBuilderAgent | `P9-7` | `EvidenceBundle`, `EvidenceItem`, `EvidenceBuilderAgent` |
| S8 | 8 — AnswerSynthesisAgent | `P9-8` | `AnswerDraft`, `AnswerClaim`, `AnswerSynthesisAgent` |
| S9 | 9 — ClaimVerificationAgent | `P9-9` | `VerificationOutcome`, `ClaimVerificationAgent` |
| S10 | 10 — Audit stage | `P9-10` | `AuditRecord`, `AuditStore`, `CollaborationWorkflow` (end-to-end) |

Required controls from the Phase 9 block (versioned prompts and schemas, validated model
output, bounded retry, untrusted retrieved text, context/token budgets, abstention, no hidden
chain-of-thought) are cross-cutting and are owned by `P9-10` with per-stage assertions.

## 3. Non-negotiable design constraints

1. **User text never becomes database code.** A `QueryPlan` is a closed ADT. Its operation
   field is an enum of allow-listed operations. Graph access goes only through
   `GraphQueryTemplate`, a closed set of parameterised templates. There is no API on any
   Phase 9 type that accepts a raw Cypher string, a raw S3 Vectors request or an AWS
   operation from user text.
2. **Numbers never originate in a model.** Every numeric or structural claim traces to a
   `MetricRecord` or a graph path produced by a deterministic port. The synthesis stage
   receives already-measured values and may only *reference* them by evidence id.
3. **Semantic retrieval is descriptive only.** A `SemanticEvidence` item can never be
   promoted to a `MetricEvidence` or `PathEvidence` item, and the type system prevents it.
4. **Identity abstention.** If resolution cannot reach the stated confidence, the workflow
   returns an abstaining answer naming the candidates. It never picks one silently.
5. **Deterministic local execution.** Every stage is exercisable without network access.
   The synthesis model is an `AnswerModel` port with a deterministic test double; the
   Bedrock descriptor is declared and disabled, mirroring `BedrockEmbeddingModel`.

## 4. Ports and local adapters

| Port | Purpose | Local implementation | Live implementation |
|---|---|---|---|
| `MetricStore` | read stored researcher, community, bridge, component and k-core metrics | `InMemoryMetricStore` (typed rows from a fixture) | Not in this phase; the exported tables are read by a future storage adapter |
| `GraphQueryTemplate` / `BoundedGraphPort` | run one of a closed template set with bound parameters | `InMemoryBoundedGraph` over the stored coauthorship edges | `TemplateGraphStore` delegating to `storage.port.GraphStore.query` with bound params only |
| `ResearcherDirectory` | name → canonical id candidates | `InMemoryResearcherDirectory` | Future Neptune/adapter implementation |
| `AnswerModel` | structured answer draft from an evidence bundle | `DeterministicAnswerModel` | `BedrockAnswerModel.disabled` |
| `AuditStore` | append-only audit records | `InMemoryAuditStore` | Future object-store implementation |
| semantic retrieval | Phase 8 retrieval | the existing `RetrievalService` + `InMemoryVectorStore` + `LocalDeterministicEmbeddingModel` | unchanged Phase 8 Bedrock path (disabled) |

`MetricRecord` carries `metricVersion` and `runId` on every value so a stored value can never
be presented without the run that produced it.

## 5. Orders

Each order is a bounded unit for `rag-engineer`. An order states its acceptance test, and a
stage is not complete until that test is green against a real build.

| Order | Stage | Acceptance |
|---|---|---|
| `P9-1` | WO1 | `QueryPlanSpec` — allow-list rejection, injection rejection, operation classification, typed filters |
| `P9-2` | WO2 | `ResearcherResolverSpec` — ambiguous names yield ≥2 candidates; unknown names abstain |
| `P9-3` | WO3 | `CollaborationMetricsSpec` — exact stored values with version and run id; no computed value |
| `P9-4` | WO4 | `PathFinderSpec` — bounded depth/results/timeout; every hop carries work evidence |
| `P9-5` | WO5 | `CommunityAnalystSpec` — size, cross-community edges, bridge score; popularity vs bridge distinction |
| `P9-6` | WO6 | `SemanticContextAgentSpec` — vector evidence typed as descriptive; cannot satisfy a numeric claim |
| `P9-7` | WO7 | `EvidenceBuilderSpec` — bounded, typed bundle; deterministic vs descriptive separation |
| `P9-8` | WO8 | `AnswerSynthesisSpec` — every material claim carries evidence ids; abstains on thin evidence |
| `P9-9` | WO9 | `ClaimVerificationSpec` — VERIFIED/PARTIALLY_SUPPORTED/UNSUPPORTED/CONFLICTING; unsupported claims removed or labelled |
| `P9-10` | WO10 | `CollaborationWorkflowSpec` + benchmark suite — one realistic question end to end, plus audit completeness |

## 6. Verification and gate

1. `sbt "rag/scalafmtAll" "rag/Test/scalafmt"` before any gate.
2. Focused suites: `sbt "rag/Test/testOnly *runtime*"`.
3. One complete `bash scripts/build/check.sh` against the final tree. The wrapper is the only
   way to advance `.github/.last-test-run`; a direct `sbt check` leaves the marker stale.
4. Capture authenticated evidence: exit code, `[error]` count, marker timestamps, the exact
   new-file inventory, and test counts per suite.
5. Independent read-only review by `code-reviewer` against the Phase 9 gate criteria.
6. Repairs for BLOCKING and MAJOR findings, then re-run the affected suites and the gate.
7. Assemble `human-gate.md` with the decision fields **blank** for the human.

A passing `check.sh` proves the tree compiles and every suite passes; it does **not** prove
the workflow answers correctly. The benchmark suite and the end-to-end run are separate
evidence, and both are cited in the gate.

## 7. Gate criteria mapping (README Phase 9 "Gate")

| Gate criterion | Evidence |
|---|---|
| User text cannot become arbitrary database code | `QueryPlannerSpec` injection suite + `PathFinderSpec` template-only construction + absence of any raw-string API (inventory check) |
| Ambiguous names do not silently resolve | `ResearcherResolverSpec` ambiguity and abstention cases |
| Every numerical and path claim has evidence ids | `AnswerSynthesisSpec` unclaimed-claim rejection + `ClaimVerificationSpec` |
| Unsupported claims removed, weakened, or labelled | `ClaimVerificationSpec` |
| Prompt-injection tests pass | `QueryPlannerSpec` + `SemanticContextAgentSpec` (retrieved text treated as data) |
| Deterministic vs semantic retrieval evaluated separately | `SemanticContextAgentSpec` + `EvidenceBuilderSpec` |
| Code review returns APPROVE | `reviews/` |

## 8. Carried obligations (unchanged, not closed by Phase 9)

- AWS ingestion PENDING — NOT SATISFIED (`phase-08/pending-aws-ingestion.md`).
- `DERIVED_FROM` target model OPEN.
- Phase 6: E7, `per-work-self-join-disclosure`, two M3 items `APPLIED, NOT EXERCISED`, n3.
- Phase 8 §4 limitations 1-13 stand as disclosed unless this phase explicitly removes one;
  Phase 9 removes none.

## 9. Constraints this order does not grant

No commit, push, deployment, AWS mutation, dependency addition, build change or control-plane
change is authorised by this file. The human gate is filled by the human, by hand.
