# Phase 8 status — local implementation complete, reviewed, awaiting the human decision

Recorded by the orchestrator, 2026-11-06. This is a status record, not a gate and not a
review verdict.

## Baseline verified before any change

| Check | Result |
|---|---|
| HEAD | `4b4430d` — `docs(phase-07): record the human's acceptance of the phase-7 commit` |
| Accepted Phase 7 commit | `e0788650bd554522492850f845ab27e042ae7bed` (matches gate §6.5) |
| `origin/master` | `4b4430d` — nothing pushed |
| Gate documentation uncommitted? | **No.** `git diff HEAD -- docs/agent-runs/phase-07/` is empty. |
| Working tree | clean except the untracked `.vscode/tasks.json` that every prior phase excluded |

Phase 7 decision: **APPROVE WITH CONDITIONS**, hand-filled 11/05/26. Conditions 2 (live AWS
out of scope) and 3 (row-level handoff requires a separate Phase 6 amendment) are preserved
without reinterpretation. The `DERIVED_FROM` target-model question stays open for the
live-loading phase.

## Work completed

| Order | Owner | Result |
|---|---|---|
| S0 | orchestrator | Baseline verified; work order, pending-AWS record, status record |
| S1a | `storage-engineer` | `EmbeddingFingerprint`, `EmbeddingMetadata`, `SemanticDocumentStore`, additive allow-list; 38 tests |
| S1b | `storage-engineer` | `ContentHashLedger`, `EmbeddingRunLedger`, `EmbeddingWorkQueue`; 39 tests |
| S2a | `rag-engineer` | `SemanticError`, `SemanticDocument`, `DeterministicRenderers`, `ChunkingPolicy`, `EmbeddingModel`, `SemanticContext`; 30 tests |
| S2b | `rag-engineer` | `SemanticIngestionPipeline`, `RetrievalService`, retrieval contract suite; 38 + 6 tests |
| S1c | `storage-engineer` | `textRef` added to the metadata contract and all five allow-lists; 6 tests |
| S2c | `rag-engineer` | Pipeline uses the declared `textRef` field; records proven against the real `VectorBatchPlanner`; 39 + 7 tests |
| S3 | `code-reviewer` | Round 01: **REQUEST CHANGES**, no BLOCKING, 5 MAJOR, 10 MINOR, 3 nits |
| S1d | `storage-engineer` | Terminal failed stage row, supersession ledger, ledger/queue invariants; storage/Test 201 |
| S2d | `rag-engineer` | Model-version query scope, failed-run recording, supersession filtering, negative tests, object counts; rag/Test 44, rag/Contract 11 |
| S2e | `rag-engineer` | Three-attempt terminal write; mandatory supersession ledger; rag/Test 46, rag/Contract 12 |
| S2f | `rag-engineer` | Orphan-chunk retirement via `ContentHashLedgerDirectory`; rag/Test 50, rag/Contract 12 |
| S3b | `code-reviewer` | Round 02: **REQUEST CHANGES** (M2–M5 partial, NF1–NF9) |
| S3c | `code-reviewer` | Round 03 scoped confirmation: **CONFIRMED WITH CONDITIONS**, no BLOCKING, no MAJOR, 3 documentation MINOR (applied) |

Final targeted results: storage/Test **26 suites** discovered, rag/Test **5 suites**, rag/Contract
**1 suite**, all green in gate 03. The pipeline's 27-document fixture produces **51 vectors**
(24 researcher-profile, 6 collaboration-community, 9 paper-abstract, 8 collaboration-path, 4
topic-institution) from **51 text objects**. Those are vector and object counts; no cost figure
exists.

## Gates

| Run | Marker | Result |
|---|---|---|
| 01 | `2026-11-05T19:13:50.459Z` | storage-only; exit 0; `raw/gate-run-01.md` |
| 02 | `2026-11-05T21:59:57.351Z` | storage + rag; exit 0; 0 files newer than the marker when checked by the orchestrator; `raw/gate-run-02.md` |

Gate 02 is the gate that covers the S2c tree. Its console was produced inside the executing
agent session and was not copied by the orchestrator; the marker is authoritative because
`sbt check` writes it only when every listed suite passed, and the wrapper re-stamps it only
after sbt exits 0.

## Review round 01 — open findings

Verdict: **REQUEST CHANGES**. Full report: `reviews/S3-review-round-01.md`.

| ID | Severity | Summary | Owner |
|---|---|---|---|
| M1 | MAJOR | Retrieval does not constrain `modelVersion`, so an upgraded index mixes vector spaces | `rag-engineer` |
| M2 | MAJOR | A fatal abort leaves `META status=started` with no terminal/failed stage row | `rag-engineer` + `storage-engineer` |
| M3 | MAJOR | Gate item "cost and object counts" unmet; pending record claimed a modeled cost that does not exist; work order cited non-existent reports | orchestrator (docs) + reports |
| M4 | MAJOR | Gate record and status record were stale/contradictory and did not cover the rag tree | orchestrator (docs) — **addressed in this revision and `raw/gate-run-02.md`** |
| M5 | MAJOR | Replaced content is never superseded; stale vectors and text remain retrievable and cannot be enumerated | `rag-engineer` + `storage-engineer` |

MINOR items m1–m10 and nits n1–n3 are listed in the review. Repairs are scoped to m1, m2,
m3, m4, m5, m6, m8 and m10; m7, m9, n1, n2 and n3 are recorded as disclosed limitations
below rather than silently claimed fixed.

## Disclosed limitations carried forward

- **Live AWS ingestion remains PENDING — NOT SATISFIED**; no Bedrock invocation, no S3,
  DynamoDB or S3 Vectors write, no throughput, latency or cost measurement.
- No cost figure is measured or modeled. Live cost is PENDING with the AWS ingestion.
- The ordinary-S3 text object count is one object per chunk (51 in the fixture) plus the
  ledger object(s); the repair order must state the measured figure.
- The blob content-hash ledger rewrites one TSV object per accepted chunk (O(n²) writes at
  10,000 vectors) and text objects are model-version scoped, so a model upgrade duplicates
  identical text. Recorded as a live-cost risk, not fixed in this phase.
- The local embedder's tokenisation depends on the JDK Unicode tables while its id stays
  `local-hashing-v1`; it is a test double and the golden test fails loudly on a JDK change.
- `topic-institution-summary` uses the topic's stable id as the vector entity id, so two
  institutions of one topic share an entity id and the compact context does not carry the
  institution id. Documented, not solved.
- `InMemoryVectorStore` ranks by Euclidean distance while indexes declare `cosine`; results
  are equivalent only because every vector is L2-normalised.
- The local deterministic embedder ships in `src/main` and can be reached by production
  code; it is clearly named and documented as a test double.
- Phase 6 obligations (E7, `per-work-self-join`, M3, n3) and the Phase 7 OpenSearch and
  `DERIVED_FROM` items remain open and are not claimed closed.

## Next steps

1. The human reads `human-gate.md` and fills §6 by hand. Nothing is pre-filled.
2. If approved, commit `modules/storage/**`, `modules/rag/**` and `docs/agent-runs/phase-08/**`
   together, then record the commit hash in the gate one commit later, following the
   Phase 1/3/4/6/7 precedent.
3. Live AWS ingestion stays out of scope until separately authorised, with a reviewed
   Terraform plan first.

No commit, push, deployment, AWS mutation or human-gate signature has occurred or is
authorized.
