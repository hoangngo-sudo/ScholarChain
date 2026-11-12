# Phase 11 work order — integration, adversarial testing, and AWS readiness

> **SUPERSEDED (provider choice) 2026-11-12 (human decision):** the AI providers are now **Voyage AI**
> (`voyage-4-lite`) for embeddings and **DeepSeek Flash** for answer synthesis. **Bedrock/Titan is
> removed.** References to Bedrock below record the original Phase 11 plan; the authoritative current
> state is `aws-readiness-matrix.md` and `phase-12-handoff.md`.

Prepared by the orchestrator, 2026-11-12, from the human request that opened Phase 11 and from
`README.md` §"Phase 11: adversarial testing and full repository review" (lines 1660–1740). This is a
planning and ordering record. It is **not** a gate, **not** an approval, and **not** evidence that
any test, adapter, document or gate ran. The human decision lives only in `human-gate.md`, which
this phase leaves with every human-only field blank.

Phase 11 spans two workstreams:

- **P0 (mandatory Phase 11):** cross-phase integration tests, adversarial/security tests, regression
  repairs, full verification, independent review, human-gate preparation.
- **P1/P2 (parallel AWS readiness):** the application-level blockers that must clear before Phase 12
  Terraform authoring. AWS readiness is explicitly **secondary**; it never replaces a P0 acceptance
  criterion.

## 0. Accepted Phase 10 baseline

| Item | Value |
|---|---|
| HEAD at Phase 11 start | `be8a744` — `docs(phase-10): record the accepted commit hash in the gate` |
| Phase 10 accepted implementation | `cbd04f61da37bd5ff0d5f230d7b033b9487846df` — `feat(phase-10): add RESTful microservices` |
| Phase 10 hash-record commit | `be8a744` (exists; edits one line of `human-gate.md` §6) |
| `origin/master` | `be8a744` — nothing pushed by any phase |
| Phase 10 decision | APPROVE WITH CONDITIONS (MN, 11/09/26) |
| Phase 10 gate run | PASS, exit 0, 0 errors, 59 service + 5 contract + 332 Spark tests, marker `2026-11-09T16:02:12.541Z` |
| Working tree at start | clean except untracked `.vscode/tasks.json` and `docs/agent-runs/phase-12-prep/`, both excluded by every prior phase |
| AWS ingestion | **PENDING — NOT SATISFIED** (`phase-08/pending-aws-ingestion.md`) |
| ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** |

Baseline verification and the Phase 10 gate's internal inconsistencies are recorded separately in
`baseline-verification.md`. **No accepted Phase 6–10 source file is edited** except where a P0 defect
requires a repair routed to that file's owner, and any such repair is recorded with a regression
test. No push, amend, reset, rebase or history rewrite is performed. No human gate is signed.

## 1. Ownership and write envelopes

Authority is `docs/agents.md`; the table there is normative. This phase adds one artifact class per
owner and routes every edit through the owner named here.

| Workstream | Owner | Write envelope |
|---|---|---|
| Cross-phase integration tests | `test-engineer` | `tests/**` (Scala 3.3.x only) |
| Adversarial/security tests | `test-engineer` | `tests/**` |
| Spark graph assertions (2.12) | `spark-engineer` | `modules/spark/src/test/scala/**` |
| Module-level unit/regression tests | owning module agent | that module's `modules/<m>/src/test/**` |
| Real Neptune runtime adapter | `storage-engineer` | `modules/storage/**` |
| Real S3 Vectors runtime adapter | `storage-engineer` | `modules/storage/**` |
| Bedrock embedding client | `rag-engineer` | `modules/rag/**` |
| Bedrock SDK artifact declaration | `build-engineer` | `build.sbt` |
| Parquet→row-level compatibility | `spark-engineer` (export) / `storage-engineer` (reader) | `modules/spark/**`, `modules/storage/**` |
| 10k-vector ingestion prep | `test-engineer` (local simulation, `tests/**`) | `tests/**`; `experiment-engineer` would own `experiments/**` / `scripts/reproduce/**` for any live-run harness |
| Phase 12 handoff | `infra-engineer` | `docs/agent-runs/phase-11/**` (assembled by orchestrator) |
| Phase 9 residual R8/R9/R3/U2 | `rag-engineer` | `modules/rag/**` |
| Independent review | `code-reviewer` | none (read-only) |
| Evidence, status, gates, matrices | orchestrator | `docs/agent-runs/phase-11/**` |

Forbidden for all roles: `terraform apply`/`destroy`, AWS resource creation/deletion, billable AWS
calls, live Neptune/S3 Vectors/Bedrock operations, container or EMR deployment, commit, push,
amend/reset/rebase, signing or pre-filling a human gate, or editing `CLAUDE.md`, `docs/agents.md`,
`.github/**`, `.claude/**`, `.mcp.json`, `project/Dependencies.scala` version values (except by
`dependency-updater` for a new value — none is expected: `awsSdk` already covers the SDK modules).

## 2. Baseline verification (human request §1)

Confirmed by the orchestrator:

- `cbd04f61da37bd5ff0d5f230d7b033b9487846df` exists and is a `commit` (`git cat-file -t` = commit).
- The hash-record commit `be8a744` exists and records the accepted hash in §6.
- `origin/master == HEAD == be8a744`; nothing has been pushed.

Documented inconsistency (does **not** alter §6): the Phase 10 gate's surrounding prose is stale —
the header and the §6 rationale footer still say the accepted hash "is intentionally blank"/"is not
set", and §9 still says "No commit … the accepted commit hash [is] left blank", even though §6
records the accepted hash. `baseline-verification.md` records each stale line and recommends a
wording-only correction. **Section §6's human decision, signature, conditions, date and accepted
hash are not touched.**

## 3. P0 mandatory work

### 3.1 Cross-phase integration matrix (human request §3)

Tests demonstrate that components from Phases 6–10 work together. Boundaries, and what is real vs
faked:

| # | Boundary | Real component(s) exercised | Fake/fixture | Test location |
|---|---|---|---|---|
| I1 | Phase 6 analytics → Phase 7 storage contracts | Phase 6 export schemas / manifest contracts; `LoadManifest`, `LoadResult`, `NeptuneCsv`, `VectorBatchPlanner` | synthetic rows; `LocalBlobStore`; `RecordingNeptuneRuntime` | `tests/**` |
| I2 | Phase 7 storage ports → Phase 8 semantic retrieval | `VectorStore`/`InMemoryVectorStore`, `SemanticDocumentStore`, `RetrievalService`, `SemanticIngestionPipeline` | deterministic hashing embedding (`LocalDeterministicEmbeddingModel`), documented as a test double | `tests/**` |
| I3 | Phase 8 retrieval → Phase 9 runtime agents | `RetrievalService` driving `SemanticContextAgent` inside `CollaborationWorkflow` | in-memory stores | `tests/**` |
| I4 | Phase 9 `CollaborationWorkflow` → Phase 10 `WorkflowGateway` | `CollaborationWorkflowGateway`, `WorkflowGateway` | in-memory stores | `tests/**` |
| I5 | Phase 10 REST through routing, auth, workflow, verification, audit | `ServiceStack`, `Router`, `ApiAuth`, `CollaborationWorkflowGateway`, `SynchronizedAuditStore` | `LocalRuntime` fixture | `tests/**` |
| I6 | Async submit → completion → result → explain | `AsyncQueryRunner`, `JobService`, `ResultRegistry`, `ExplainService` | `LocalRuntime` fixture | `tests/**` |
| I7 | Researcher resolution, ambiguity, filters, graph metrics, community evidence | `ResearcherResolverAgent`, `CollaborationMetricsAgent`, `CommunityAnalystAgent`, `PathFinderAgent` | in-memory stores | `tests/**` |
| I8 | Trace-id / query-id / evidence-id / claim / audit consistency | whole stack | `LocalRuntime` fixture | `tests/**` |

Every test states, in a leading comment, which components are production and which are local
fakes/fixtures. The suite must not claim end-to-end data ingestion: the Parquet→row-level boundary
is unsupported until Dependency D is resolved (see §4.4).

### 3.2 Adversarial/security matrix (human request §4)

Deterministic regression tests, each asserting the specific safe behaviour:

| # | Attack / scenario | Expected safe behaviour | Test location |
|---|---|---|---|
| A1 | Prompt injection into question / title / abstract | planner refuses or neutralises; allowlist of operations enforced | `tests/**`, planner-level `modules/rag/**` |
| A2 | Unauthorised access, invalid/absent bearer | `401`, no data leak | `tests/**` |
| A3 | Malformed JSON, unknown fields, oversized payload, invalid identifiers | `400`/`413`/`415`/`422` | `tests/**` |
| A4 | Injection via researcher names/filters | no code/query injection; typed rejection | `tests/**` |
| A5 | Fabricated numeric claims, measure/subject mismatch | verification removes/weakens/flag; no unverified numeric passes | `tests/**` |
| A6 | Unsupported descriptive claims, missing evidence, wrong provenance | abstain or downgrade | `tests/**` |
| A7 | Evidence truncation, contradictory evidence | bounded, disclosed, no silent drop | `tests/**` |
| A8 | Idempotency race under concurrent duplicate POSTs | exactly one execution; others get same query id / `409` | `tests/**` |
| A9 | Queue saturation, rate limit, circuit-breaker recovery, timeouts | `429`/`503`/`504`; recovery restores service | `tests/**` |
| A10 | Failed async job, partially completed request | typed job failure; no partial result presented as complete | `tests/**` |
| A11 | Unavailable retrieval/graph dependency | abstain or typed downstream failure, not a crash | `tests/**` |
| A12 | Audit persistence failure | run flagged not reproducible (`auditPersisted=false`), answer still bounded | `tests/**` |
| A13 | Sensitive information leakage via errors/logs | token/secret never in body or logs | `tests/**` |

For every confirmed significant defect the owner adds a regression test that fails before the fix
and passes after.

### 3.3 Phase 9/10 condition traceability (human request §7)

Carry forward R8, R9, R3, U2 (owner `rag-engineer`) and every Phase 10 approval condition into
`condition-traceability.md`, each mapped to evidence, owner and remaining action. Resolve or
explicitly disposition before Phase 12 Terraform plan review.

## 4. P1/P2 AWS readiness (human request §5)

Each dependency is classified in `aws-readiness-matrix.md` as one of: **IMPLEMENTED — LOCALLY
TESTED**, **DESIGN COMPLETE — AWAITING IMPLEMENTATION**, **BLOCKED — HUMAN DECISION**, **REQUIRES
LIVE AWS VALIDATION**, **PENDING — NOT SATISFIED**. A local adapter is never described as live-AWS
validated.

| Dependency | Current state | Phase 11 action | Owner |
|---|---|---|---|
| A — Neptune runtime | OPEN | implement SDK-backed `NeptuneRuntime` (+ recording/fake tests); no live cluster | `storage-engineer` |
| B — S3 Vectors runtime | OPEN | implement SDK-backed `VectorIndexRuntime` (+ recording/fake tests) | `storage-engineer` |
| C — Bedrock embeddings | OPEN | implement `EmbeddingModel` client + mocked tests; add `bedrockruntime` artifact | `rag-engineer`, `build-engineer` |
| D — Parquet→row-level | OPEN | analysis + recommended Option A (NDJSON sibling); validate storage-side NDJSON reader; amendment request before changing the accepted Phase 6 contract | `spark-engineer`, `storage-engineer` |
| E — S3 bucket architecture | OPEN — human decision | decision proposal only | orchestrator |
| F — `DERIVED_FROM` target model | OPEN — human decision | decision proposal only | orchestrator |
| G — ≥ 10,000 live vectors | PENDING — NOT SATISFIED | reproducible ingestion procedure + local simulation; not claimed satisfied | `experiment-engineer` |

`build.sbt` gains at most one artifact line (`bedrockruntime`, reusing the existing `awsSdk` value);
`project/Dependencies.scala` gains no new version value.

## 5. Prioritisation (human request §6)

- **P0:** §3.1, §3.2, §3.3, regression repairs, full verification, independent review, human-gate
  draft.
- **P1:** Dependency D analysis + authorized fix; S3 decision; `DERIVED_FROM` decision; adapter SDK
  compatibility confirmation.
- **P2:** A, B, C adapters; local adapter contract tests; 10k-vector ingestion scripts/logic.

P2 work must not block P0 or create unreviewed changes in accepted phases.

## 6. Verification protocol (human request §9, §10)

1. Focused tests first, one sbt build at a time, `bash scripts/build/check.sh` only after the tree is
   frozen.
2. Capture exact exit status, `[error]` count, test totals, marker timestamp, freshness.
3. Preserve bounded evidence, not large raw logs.
4. Commission an independent read-only `code-reviewer`; record blocking/major/minor findings.
5. Repair blocking/major findings with regression tests; disclose same-model review limitation and
   whether the reviewer executed tests.
6. Final full gate only from evidence that describes the final tree.

## 7. Deliverables (human request §12)

1. `work-order.md` and `status.md`.
2. `integration-test-matrix.md`.
3. `adversarial-test-matrix.md`.
4. Implemented integration + regression tests (`tests/**` and module suites).
5. `defect-and-repair-report.md`.
6. `condition-traceability.md`.
7. `aws-readiness-matrix.md` + adapter implementation/local-test report.
8. `parquet-ingestion-analysis.md` (+ authorized fix if approved).
9. `s3-bucket-decision.md`.
10. `derived-from-schema-decision.md`.
11. `vector-ingestion-prep.md` + scripts/logic (≥10,000-vector plan; **not** satisfied).
12. `phase-12-handoff.md`.
13. Final gate evidence + `reviews/` independent review.
14. `human-gate.md` with all human-only fields blank.

## 8. Stopping conditions

Stop and escalate to the human architect if: the Phase 10 baseline cannot be verified; a required
change would alter an accepted human gate or an accepted Phase 6–10 contract without authorization;
an architecture decision (S3 layout, `DERIVED_FROM`) is required to proceed; or live AWS work would
be needed to complete a requirement.
