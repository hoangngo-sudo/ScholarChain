# Phase 9 review round 01 — REQUEST CHANGES

Reviewer: `code-reviewer` (read-only). Implementation owner: `rag-engineer`.

**Independence disclosure.** Review ran in a separate session and context, but with the same
`deepseek-flash` model family as the implementation. This is **not** cross-model validation, and
shared blind spots are possible.

Verdict: **REQUEST CHANGES**. Four blocking findings, four major, seven minor, several nits.

## BLOCKING

### B1 — A wrong number verifies as VERIFIED
`ClaimVerificationAgent.numbersIn` collects **every** number in the cited item's rendered `value`
string and `verifyNumeric` accepts the claim when *any* of them equals the asserted value. Because
`EvidenceBuilderAgent` packs several figures into one string (for example the community item
`members=3 internalEdges=3 crossCommunityEdges=1 window=2015-2024`), a claim asserting `2015` — a
year, not a community figure — verifies. The same applies to the bridge item (`weightedDegree`
vs `degree`), the path item (edge weight vs hop count) and the catalogue blob.

**Why it matters.** README §Phase 9 item 9 requires checking the *named* measure against the bundle.
This defeats gate line 4 for a whole class of wrong numbers, and no test detects it.

### B2 — `subjectId` is reconstructed by regex and comes back empty
`EvidenceBuilderAgent` does not render `subjectId`. `DeterministicAnswerModel` re-derives it by
grepping for the first `sch1:` id in `label + " " + value`. Community items and catalogue items
therefore produce `subjectId = ""`, and a path item loses one endpoint of its pair.

**Why it matters.** The identity binding the verifier relies on is not faithfully carried.

### B3 — `finish()` discards the audit append failure
`CollaborationWorkflow.finish` matches `Left(error) => ()`. A run whose audit record could not be
persisted returns success. README §Phase 9 item 10 requires the audit stage to **persist**.

### B4 — A descriptive claim can assert a number in `text`
Both `AnswerValidator` and `ClaimVerificationAgent.verifyDescription` check `claim.value` for digits,
never `claim.text`. A claim typed `semantic-description` with `value = None` and text
`"Grace has 31 publications"` passes validation and verifies.

## MAJOR

- **M1** `rankedTotal` is set to the size of the *cut* ranking, not the measured population, so
  "top N of M" cannot be produced; `CommunityAnalystAgent.bridgeMetricRecords` has no caller in the
  workflow, so bridge scores never reach a bindable numeric evidence item.
- **M2** `PathFinderAgent` binds the plan's `topK` (a result count) as the path **depth**, so
  "Top 1 … shortest path" searches only one hop and reports a fabricated "no path".
- **M3** `DeterministicAnswerModel` re-parses the rendered prompt instead of reading the bundle,
  which makes several synthesis tests true by construction and masks verifier defects.
- **M4** The resolver's affiliation/coauthor disambiguation is unreachable from the workflow: it is
  called with `plan.researcherNames`, not the question, so a disambiguating institution name is
  stripped before scoring.

## MINOR
- **m1** `InjectionGuard` covers only a handful of phrasings; the structural guarantee is not
  demonstrated through a declared `FilterValue` parameter.
- **m2** No template declares a `FilterValue`, so `FilterValuePolicy` is never exercised end to end;
  its `Forbidden` set omits quote characters.
- **m3** `collaborationMetricSet(ranking)` ignores its argument.
- **m4** Test-quality issues: several assertions are true by construction; one test name contradicts
  its assertion (`CollaborationMetricsSpec` "an unknown researcher yields a store error" asserts
  `isRight`); `SemanticContextAgentSpec` "a descriptive item carries no metric field" asserts
  something that cannot fail; `CommunityAnalystSpec` has an unused binding and a degenerate
  `popularityWithoutBridging(0.0, 1.0)` call.
- **m5** The abstaining answer text and hash formatting are untethered; a formatting change silently
  changes every stored `answerHash`.
- **m6** `CommunityAnalystAgent.ScopeCaveat` is never emitted into the answer or the audit record.
- **m7** `omissions` records only a count, not the dropped evidence ids.

## NITS
Year window: a single out-of-range year is silently ignored. `QueryPlan.needsTwoResearchers` is dead.
`InMemoryAuditStore` does not validate the hash length. Documentation/code mismatches in
`subjectOf` and in `AnswerClaim.value`.

## Reviewer's stated confidence
High on B1, B3, B4 and M2 (traced through the code); high on B2; high that M4's context branch is
unreachable from the workflow. The reviewer could not execute anything, so every "passes"/"fails"
statement above concerns what the code does, not what the suite reported.

## Gate interaction (recorded, not a review finding)
The reviewer role has no execute or write tool, so it cannot satisfy the stop-hook's request to run
the test wrapper. The hook fired three times against a read-only role; the reviewer refused and
routed execution to `test-engineer` / `rag-engineer`. The hook's underlying observation — the tree
is not verified by a test run — is correct and is carried in `status.md`.
