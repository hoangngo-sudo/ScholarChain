# Phase 9 stage report — runtime collaboration-analysis agents

Owner: `rag-engineer`. Scope: S1–S10 of `work-order.md`, plus the repairs from review rounds 01 and 02.

This report records what was built and what was measured. It does **not** claim the phase is accepted;
the human decision is in `human-gate.md` §6 and is blank.

## 1. What was built

32 production sources under `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/`, 6,456 lines.

```
plan/        QueryOperation (11 allow-listed ops), RankingMetric (6), PublicationYearWindow,
             QueryPlan (MaxTopK 50, DefaultTopK 10, MaxResearcherNames 4), InjectionGuard (4 rules),
             QueryPlannerAgent (PromptVersion phase-09-query-planner-1, SchemaVersion phase-09-query-plan-1)
identity/    DirectoryResearcher, ResearcherDirectory, ResolutionPolicy (exact 0.90, containment 0.80,
             autoResolve 0.80, ambiguityMargin 0.15), ResolutionSet, ResearcherResolverAgent
metrics/     MetricName (14 measures), MetricRecord, MetricQuery, MetricQueryResult (rankedTotal),
             MetricStore, InMemoryMetricStore, CollaborationMetricsAgent
graph/       GraphQueryTemplate (3 templates), BoundedGraphPort, InMemoryBoundedGraph, PathFinderAgent
community/   CommunityAnalystAgent, InMemoryCommunityStore, bridgeMetricRecords
semantic/    SemanticContextAgent (reuses Phase 8 RetrievalService), SemanticUntrustedText
evidence/    DeclaredValue (new in round 01), EvidenceBundle (SchemaVersion phase-09-evidence-bundle-2),
             EvidenceBuilderAgent
answer/      AnswerClaim, AnswerSynthesisAgent (PromptVersion phase-09-answer-prompt-1),
             DeterministicAnswerModel (ModelId local-deterministic-answer-v1), BedrockAnswerModel.disabled
verify/      ClaimVerificationAgent
audit/       AuditRecord (SchemaVersion phase-09-audit-1), InMemoryAuditStore
             CollaborationWorkflow, FinalAnswer
```

## 2. Design properties worth stating

- **Closed ADTs.** Every operation, ranking, measure and graph template is a closed type with a
  `fromWireName` allow-list. No raw Cypher, and no user-derived string, reaches a store.
- **Typed evidence.** `DeclaredValue(measure, value)` replaced "any number in the item". A claim
  verifies only against `item.declared(claim.measure)`, which is an exact match. A numeric claim
  without a measure is rejected by `AnswerValidator` before it reaches the verifier.
- **Determinism.** The planner, resolver, metrics, path search, community analysis and the answer
  double are deterministic. `local-deterministic-answer-v1` is bundle-driven; no model is invoked.
- **Abstention is a first-class outcome.** `FinalAnswer.abstain` is returned when resolution is
  ambiguous, verification fails, or an audit record cannot be persisted.
- **Bounded work.** `QueryPlan.MaxTopK` 50, `MaxResearcherNames` 4, `MaxFilterLength`; path depth and
  result count are constructor bounds on `PathFinderAgent`, not the plan's `topK`.

## 3. Measured results

| Item | Result | Evidence |
|---|---|---|
| Phase 9 test bodies | 154 across 10 spec files | counted by grep of `test(` at the time of writing |
| `rag/Test/test` | see the final gate record; 204 at run 04, 215 after the round-02 residual repairs | `raw/S-gate-run-04/05-command-output.txt` |
| Full gate | `bash scripts/build/check.sh` exit 0, 0 `[error]` lines | `raw/S-gate-run-05-command-output.txt` |
| Spark suite | 253 passed | same gate file |
| Slowest Spark test | 242.53 s, against a 900 s budget | `TEST-dev.scholarchain.spark.CommunityDetectionSpec.xml` |

Test counts are stated only where a command produced them. The 154 figure is a static count of test
bodies and is not a substitute for the runner's total.

## 4. Defects found and repaired

Eight defects were found by tests before review, and four blocking defects by review round 01. All are
listed in `human-gate.md` §4 with the finding and the repair. Two of them are worth singling out
because they were total failures of the feature rather than edge cases:

- **`exactWeight` 0.70 below `autoResolveScore` 0.80** meant **no researcher name could resolve at
  all**. The resolver was structurally incapable of its only job.
- **`topK` bound as path depth** meant "Top 1 shortest path" searched one hop and reported a
  fabricated "no path".

Both are the kind of defect that a green suite can hide if the tests are written against the
implementation rather than the requirement. That is why round 02 specifically checked whether each new
test would have failed on the pre-fix code, and found three that would not (R10).

## 5. Open defects

R11, R5, R6, R7, R8, R9, R3 and the minor set are disclosed in `human-gate.md` §5 and detailed in
`reviews/orchestrator-verification-round-02.md`. The most consequential is **R11**: a venue- or
topic-filtered collaboration question returns metrics over the whole population, because
`CollaborationMetricsAgent.perResearcher` applies only the year window.

## 6. What was not done

- No live AWS resource was created, modified or destroyed.
- No Bedrock model was invoked and no embedding was served from a live index.
- The ≥ 10,000-vector ingestion requirement remains **PENDING — NOT SATISFIED**.
- Nothing is committed or pushed.
