# Orchestrator verification of review round 02

Owner: `rag-engineer` (orchestrator). This record adjudicates the Round 2 findings against the code
and against fresh execution. It does **not** replace `S3-review-round-02.md`; the reviewer's verdict
stands as written, and where this record disagrees with a finding it says so explicitly with the
evidence.

## Execution baseline (fresh, this tree)

`bash scripts/build/check.sh` — **EXIT 0**. Evidence `raw/S-gate-run-04-command-output.txt`
(50,794,998 bytes), `error_lines=0`, marker re-stamped `2026-11-08T06:02:24.019Z`, 0 tracked files
newer than the marker (excluding `target/`).

```
[info] Passed: Total 253, Failed 0, Errors 0, Passed 253   (sparkAnalytics/Test + Contract)
[info] Passed: Total 204, Failed 0, Errors 0, Passed 204   (rag)
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
...
```

Prior failed run preserved: `raw/S-gate-run-03-command-output.txt`.

## Adjudication of Round 2 findings

### N1 (BLOCKING in the review) — DOWNGRADED to cosmetic, on evidence

The review states a `weighted-degree` claim "can be compared against a different string". Verified
against the code, **it cannot**:

- `EvidenceItem.declared(measure)` is an **exact** match: `declaredValues.find(_.measure == measure)`
  (`evidence/EvidenceBundle.scala:85-86`). There is no normalisation and no prefix matching.
- The bridge item declares four *distinct* measures on one item
  (`evidence/EvidenceBuilderAgent.scala:239-247`): `bridge-score`, `participation-coefficient`,
  `weighted-degree`, `degree`. Each resolves to its own value.

So `declared("degree")` returns the degree and `declared("weighted-degree")` returns the weighted
degree. No bypass exists. What is real is an **inconsistent naming convention**: the bridge item mixes
hyphenated wire names with camelCase (`neighbourCommunities`), and `EvidenceBuilderAgent.scala:183`
uses `record.name.wireName` while `:241`/`:243` use literals. That is a maintainability defect (a
future typo would silently yield `None` → UNSUPPORTED, which fails safe), not a correctness bypass.

Disposition: **not blocking**. Recorded as residual R4 (naming hygiene).

### N2 (MAJOR in the review) — REFUTED on the render order

The review claims `DeterministicAnswerModel` "splits on `\" | \"` first, losing every declared value
after a value containing `\" | \"`". Verified against the renderer, this cannot occur:

`EvidenceBundle.render` (`evidence/EvidenceBundle.scala:164-171`) appends `declared=` **before**
`" | works=..."`:

```scala
item.label + " = " + item.value + " | " + item.provenance + declared +
  (if (item.supportingWorkIds.isEmpty) "" else " | works=" + ...)
```

The `declared` payload is `measure:value,measure:value` — a comma-separated list that contains **no
`|`**. The parser's `text.split(" | ").headOption` therefore takes the whole declared payload, and only
truncates the trailing `| works=` segment, which is intended. The value side of an item
(`item.value`) *does* contain ` | ` (`"hops=3 | sch1:... -[2]-> sch1:..."`), but that is `body`, handled
separately and correctly by `parts.headOption`.

Disposition: **refuted**. The parsing is correct for the format the renderer emits.

### N3 (MAJOR) — CONFIRMED, and it is a real correctness risk

`bridgeMetricRecords` (`community/CommunityAnalystAgent.scala:198-215`) is folded into metric evidence
by `CollaborationWorkflow.scala:214-218` with no filter applied, while the rest of the metric query
does respect the plan's filters. For a filtered bridge-ranking question, bridge evidence can therefore
come from a population wider than the plan asked about. The `rankedTotal` count fix is real; the
population is not the plan's.

Disposition: **accepted as an open MAJOR defect** — R5.

### NB2 (BLOCKING in the review) — CONFIRMED as latent, not triggered

`AnswerPrompt.render` truncates at 24,000 characters (`answer/AnswerSynthesisAgent.scala:52-54`). If a
bundle ever exceeds that, the final `declared=` field is cut and the double would cite a truncated
value. No test covers the truncation path, and no current fixture approaches the limit.

Disposition: **accepted as an open risk** — R6. Not a Phase 9 closure blocker on this fixture, but it
must be disclosed in the human gate because B1/B2 made `declared=` the sole source of truth.

### M3 (PARTIAL in the review) — CONFIRMED as still open

`parseBundle(prompt)` (`answer/DeterministicAnswerModel.scala:218`) still parses the **rendered prompt**
rather than reading the bundle object. The field format improved (that was B2), but the structural
finding stands. Additional defect confirmed by this verification: `firstNumber`
(`:283-284`) is **dead code**, and its Scaladoc still says "The subject is the stable researcher id in
the label when present…" — describing behaviour that B2 removed. A stale doc on dead code.

Disposition: **accepted as an open MAJOR** — R7.

### M4 (PARTIAL) — CONFIRMED as a contract conflict

`CollaborationWorkflow.scala:148` passes `plan.question` into the resolver, while
`QueryPlan.question` is documented as never re-parsed into work (`plan/QueryPlan.scala:38-40`). These
two statements cannot both hold. The behaviour is safe (the question is used only to disambiguate, not
to derive work), but the contract text and the code disagree.

Disposition: **accepted** — R8, a documentation/contract contradiction to resolve in an amendment.

### B1–B4, m7 — CLOSED, concurring with the review

Verified independently: `declared()` is measure-exact and `verifyNumeric` reads only it; `render` emits
`subject=` and the parser reads the field; `WorkflowResult.auditError`/`auditPersisted` exist and
`finish` records the error; the digit rule checks `text` as well as `value`. The reviewer's note that
B4's rule is duplicated rather than shared is correct and recorded as R3.

### m1, m2, m3, m5, m6 — OPEN, concurring

Unchanged by the repairs. Carried forward as residuals.

## Residual register

| ID | Severity | Item | Status |
|---|---|---|---|
| R3 | minor | B4's digit rule duplicated in two files instead of shared | open |
| R4 | minor | Bridge-item measure naming mixes hyphenated and camelCase | open |
| R5 | major | `bridgeMetricRecords` ignores the plan's filters (N3) | open |
| R6 | major (latent) | 24,000-char prompt truncation can cut `declared=` (NB2) | open, untriggered |
| R7 | major | `parseBundle` still parses the rendered prompt; `firstNumber` dead with stale doc (M3) | open |
| R8 | minor | `QueryPlan.question` contract contradicts its use for disambiguation (M4) | open |
| R9 | minor | `rankedTotal` is not written into the audit record | open |
| R10 | minor | B4/M2/M4 regression tests pass on pre-fix code (n2, n3, M4 test) | repaired |
| R11 | **major** | `perResearcher` filters on years only; `topic`/`venue`/`institution` are ignored | open |
| R12 | minor | bridge measure naming mixed hyphenated and camelCase | repaired |

## Round 2 residuals: repair outcome and verification

`rag-engineer` repaired R5, R7, R10 and R4. Verified independently:

- `firstNumber` and `IdentifierMetricNames` are gone: `grep -rn` returns **0** hits across
  `modules/rag` and `tests/`.
- `parseBundle(prompt)` was deliberately left as-is, as ordered; R7's structural half stays open.
- R10's three tests were made discriminating. The owner disclosed that it did **not** fabricate a
  workflow-level M4 test and instead added a resolver-level context test — that disclosure is
  accepted as honest.
- `modules/spark`, `build.sbt`, `project/` and the Phase 8 gate record are untouched.

### R11 (new, MAJOR) — CONFIRMED by direct inspection

`CollaborationMetricsAgent.perResearcher` (`metrics/CollaborationMetricsAgent.scala:186-199`) builds
its filter as:

```scala
val filter = MetricQueryFilter(
  yearStart = plan.yearWindow.map(_.start),
  yearEnd = plan.yearWindow.map(_.end)
)
```

**Only the year window is applied.** `plan.topic`, `plan.venue` and `plan.institution` are ignored, so a
question filtered to a venue or a topic returns metrics computed over the whole population. R5's repair
made the *bridge* records honour the plan's filter, but the **primary metric path does not**. R11 is
therefore broader than R5 and is the more consequential of the two.

This is not a regression introduced by the repair; it is a pre-existing gap that the R5 work exposed.

### RISK ASSERTION REFUTED — resolver context does phrase-match

`rag-engineer` also reported as a risk that "`ResearcherResolverAgent.shared` sorts tokens so multi-word
context never phrase-matches". Verified false. `shared`
(`identity/ResearcherResolverAgent.scala:186-192`) performs phrase containment, not token sorting:

```scala
val normalisedQuery = " " + NameNormaliser.normalise(query) + " "
context.filter(value => normalisedQuery.contains(" " + NameNormaliser.normalise(value) + " "))
```

A multi-word context value matches when it appears as a contiguous phrase in the normalised question.
Recorded here so the incorrect claim is not carried into the human gate as if it were a defect.

## Honest statement of Phase 9 status after Round 2

The gate passes, and B1–B4 are closed. Phase 9 is therefore **verified** in the sense the repository
requires. It is **not free of open defects**: R5 (partly), R6, R7 and **R11** are real findings, and R11
means a venue- or topic-filtered question gets unfiltered metrics.

None of these is a fabricated result or a broken assertion; they are scope and robustness gaps. They
are disclosed to the human gate rather than repaired silently at the end of the phase.
