# Phase 9 review round 02 — REQUEST CHANGES

Reviewer: `code-reviewer` (read-only). Implementation owner: `rag-engineer`.

**Independence disclosure.** Review ran in a separate session and context, but with the same
`deepseek-flash` model family as the implementation. This is **not** cross-model validation, and
shared blind spots are possible. The reviewer has no execute or write tool: nothing here was run,
and no file was created or edited by the reviewer. Every "passes/fails" statement concerns what the
code does, not what the suite reported.

**Scope.** Scoped confirmation of the Round 1 repairs only (`S3-review-round-01.md`), not a re-review
of Phase 9 as a whole.

Verdict: **REQUEST CHANGES**.

B1, B2, B3 and B4 are genuinely closed. M1 is only half closed, M2 and M4 are closed only on branches
the workflow rarely reaches, and M3 is essentially untouched at the parsing site it named. Two of the
four new repairs have no test that would fail on the pre-fix code.

## Round 1 finding status

| ID | Status | Evidence |
|---|---|---|
| **B1** | CLOSED | `verifyNumeric` compares only `item.declared(claim.measure)` (`verify/ClaimVerificationAgent.scala:274`); a missing measure short-circuits to `PartiallySupported` (`:249-267`) and `AnswerValidator` rejects it outright (`answer/AnswerSynthesisAgent.scala:143-148`). Negative tests at `verify/ClaimVerificationSpec.scala:178,209,240` would fail on the old `numbersIn` scan. Residual: measure names are free strings, so a wrong name yields UNSUPPORTED (safe), not an error — R1. |
| **B2** | CLOSED | `EvidenceBundle.render:165` emits `subject=<subjectId>`; the parser reads the field (`answer/DeterministicAnswerModel.scala:231`); no regex recovery remains. No round-trip test exists (R2). |
| **B3** | CLOSED | `WorkflowResult.auditError`/`auditPersisted` (`CollaborationWorkflow.scala:71-75`); `finish` captures `append`'s `Left` and appends to `record.errors` (`:457-467`); test `CollaborationWorkflowSpec.scala:270` injects a failing store. |
| **B4** | CLOSED, but the shared rule is duplicated | Same `SemanticContext`-only digit rule at `ClaimVerificationAgent.scala:369-381` and `AnswerSynthesisAgent.scala:153-162`. Equivalent today; will drift (R3 / N4). |
| **M1** | **PARTIAL** | Ranking fix is real and measured: `InMemoryMetricStore.scala:116` sets `rankedTotal = candidates.size` pre-cut, carried through `CollaborationMetricsAgent.scala:178`. The bridge half is not fixed — see N3. |
| **M2** | CLOSED on the workflow path; constructor half unexercised | Depth/limit bound from the constructor (`graph/PathFinderAgent.scala:103-106`). `maxResults` is still only constructor-bound, and `PathFinderSpec.scala:24-31` builds `new PathFinderAgent(graph)` with defaults, so no spec sets `maxResults`/`maxDepth` ≠ default. `CollaborationWorkflowSpec.scala:296` does exercise it end to end. |
| **M3** | **PARTIAL** | The exact site named in Round 1 still parses the rendered prompt: `parseBundle(prompt)` (`DeterministicAnswerModel.scala:214-224`), `ItemPattern` (`:226`), `AnswerPrompt.render` at `AnswerSynthesisAgent.scala:270`. Only the field format improved, which is B2. `firstNumber` (`:286`) is now dead. Cost worsened: the builder writes `bridge-score:15.0` in the declared field while the summary writes `weightedDegree=15` — the two fields agree on neither spelling nor value. |
| **M4** | **PARTIAL** | Plumbing added (`CollaborationWorkflow.scala:148`) and the bonus arithmetic is now reachable. But `CollaborationWorkflowSpec.scala:310-318` passes on the old code: `InstitutionFilterPattern` rejects the bare name, names stay `J. Smith`, abstention fires, and the assertion is satisfied by `contains("ambiguous")`. The fix is also unreachable through the contract, because `QueryPlan.question` is documented "retained **only** for audit and quoting; no stage parses it again into work" (`plan/QueryPlan.scala:38-40`), and M4 routes the question into the resolver. No unit test calls `resolveAll(names, context)`. |
| m1 | OPEN | `InjectionGuard` unchanged. |
| m2 | OPEN | No template declares `FilterValue` (`GraphQueryTemplate.scala:78-101`); `FilterValuePolicy.Forbidden` (`:207-208`) still omits `"` and `'`. |
| m3 | OPEN | `collaborationMetricSet(ranking)` still ignores `ranking` (`CollaborationMetricsAgent.scala:218`). |
| m4 | **PARTIAL** | Fixed: `CommunityAnalystSpec.scala:84` unused binding gone; spec name corrected (`CollaborationMetricsSpec.scala:157`). Not fixed: `popularityWithoutBridging(0.0, 1.0)` (`CommunityAnalystSpec.scala:113`) is still degenerate — `degreeQ = 0.0` admits every bridge; passes unchanged on pre-fix code. |
| m5 | OPEN | Abstention text still literals (`answer/AnswerSynthesisAgent.scala:309,331`); hash formatting still in `audit/AuditRecord.scala`. |
| m6 | OPEN | `ScopeCaveat` still has no consumer (`CommunityAnalystAgent.scala:217`); the spec asserts only its own text (`CommunityAnalystSpec.scala:101`). No output is emitted, so nothing proves emission. |
| m7 | CLOSED | `EvidenceBuilderAgent.scala:66-74` records dropped evidence ids. |
| nits | **PARTIAL** | `subjectOf` doc fixed; `AnswerClaim.value` doc fixed. Not fixed: `firstNumber`/`IdentifierMetricNames` are now dead code. |

## New findings

### BLOCKING

**N1 — B1 measure bypass: bridge `degree` vs `weighted-degree` naming collision.**
`metrics/MetricName.scala:56-59` declares `WeightedDegree.wireName = "weighted-degree"`;
`evidence/EvidenceBuilderAgent.scala:241` declares the bridge fact's weighted degree under the
hyphenated name, while `:243` declares the bridge fact's degree under `"degree"`, and `:183` reuses
`MetricName.wireName` unhyphenated. With both spellings live in one bundle the parser gets
`weighted-degree=15.0` back and the verifier flattens the hyphen, so a `weighted-degree` claim can be
compared against a different string. The bypass path was **not executed** by this review — the
collision is observed, the concrete exploit is not proven. B1's fix is only a naming convention, and
that convention is now shared by three files that disagree on spelling.

**NB2 — The `declared=` format is not consumed through a real render → parse round trip.**
`EvidenceBundle.render:166-169` writes `measure:value`; `DeterministicAnswerModel.parseLine`
(`:235-248`) splits on `" declared="` and `" | "`, but `AnswerPrompt.render` truncates the prompt at
24,000 characters (`AnswerSynthesisAgent.scala:52-54`). On a large bundle the last evidence line is cut
mid-`declared=`, so the model emits a draft citing a cut id or a cut value. No spec exercises the
truncation path. This was latent before, but B1/B2 made `declared=` the sole source of truth, so it
now affects every metric claim.

### MAJOR

**N2 — Parser disagrees with verifier on measure names.** `EvidenceBundle.scala:164-169` joins declared
entries with `,` and values with ` | `, and `DeterministicAnswerModel.scala:239-247` splits on
`" | "` **first**, losing every declared value after a value containing `" | "`. It also stores
`subject` as the raw group-3 string, including the literal `""` for an unresolved identity.

**N3 — M1's `rankedTotal` is measured but never emitted into a claim.** The count fix is real, but the
workflow folds bridge records with `metrics.copy(records = metrics.records ++ bridgeRecords)`
(`CollaborationWorkflow.scala:214-218`), and `bridgeMetricRecords`
(`CommunityAnalystAgent.scala:198-215`) reads every bridge fact for the researcher ids regardless of
the plan's `topic`/`venue`/year filter. For a *filtered* bridge-ranking question the metric evidence
may come from a wider population than the plan asked about.

**N4 — The `AnswerValidator`/`verifyDescription` rule is duplicated, not shared.** The two checks agree
today (`AnswerSynthesisAgent.scala:153-162`, `ClaimVerificationAgent.scala:369-381`) but are two
independent boolean expressions in two files. No test fails if one side changes; the only B4 test
asserts the verifier, not that validation rejects the same claim.

**N5 — M4 contract conflict.** The fix routes the raw question into
`resolver.resolveAll(plan.researcherNames, plan.question)` (`CollaborationWorkflow.scala:148`) while
`QueryPlan.question` is documented as never re-parsed into work (`QueryPlan.scala:38-40`). One rule
must change. Also `InstitutionFilterPattern` (`QueryPlannerAgent.scala:477`) never parses
`"J. Smith at Analytical Engine Institute"` into `plan.institution`.

**N6 — One claim per item makes most declared values unreachable.** `DeterministicAnswerModel.scala:114`
picks a single numeric `declaredValue` by first-match, but catalogue items declare 7 values and bridge
items 5, so the rest can never be compared.

### MINOR

- **n1** `rankedTotal` is not in the audit record; `finish` (`CollaborationWorkflow.scala:400-455`)
  writes no field for it.
- **n2** The "Top 1 shortest path" end-to-end test is still true by construction
  (`CollaborationWorkflowSpec.scala:296-303`). The discriminating test would cross `topK=1` with a path
  of depth > 1; it is absent.
- **n3** The B4 test at `ClaimVerificationSpec.scala:406` passes unchanged on pre-fix code — it puts
  the digit in `text` only, while the pre-fix `verifyDescription` read `value`. It is a valid new test
  but not the B4 regression test.
- **N7** `DeclaredValue` does not invalidate stored hashes: `AuditRecord.hash` input is
  `answered.text`, and `estimateTokens` input is unchanged. Confirmed not affected.

## Residuals

1. `firstNumber` and `IdentifierMetricNames` are dead (`DeterministicAnswerModel.scala:286`, `:314`);
   not verified as intentional.
2. No test drives `declared=` through `AnswerPrompt.render` → `parseBundle` end to end. The only
   round-trip proof is `EvidenceBuilderSpec.scala:255` (deterministic render, no parse assertion).
3. `DeclaredValue.NumericPattern` and the verifier's `Numbers` (`ClaimVerificationAgent.scala:437`) are
   different regexes; consistent with fixture values, not proven for edge cases such as scientific
   notation.
4. `verifyNumeric` reads only `declared()`, so provenance is ignored by construction — but that is
   enforced by the absence of a second reader, not by a test.

## Reviewer's stated confidence

High on B2, B3, M3, M4-reaches-resolver-but-not-planner, m6, m7 and N2. High that the M4 test and the
`m4` degenerate call pass pre-fix. Medium on N1 (collision observed, bypass not executed). Not
verified: whether `rankedTotal` has any consumer outside the audit.

## Gate interaction (recorded, not a review finding)

The reviewer has no execute or write tool, so it cannot run the test wrapper the stop-hook asks for.
Execution routes to `test-engineer` / `rag-engineer`. The hook's underlying observation — that the
tree is not verified by a test run — is carried in `status.md`.
