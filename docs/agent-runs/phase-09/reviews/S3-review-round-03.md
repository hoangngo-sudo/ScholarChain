# Phase 9 — Round 3 review (R6 / R7 only)

Reviewer: `code-reviewer` (read-only). Implementation owner: `rag-engineer`.

**Independence disclosure.** Same `deepseek-flash` model family as the implementation. This is **not**
cross-model validation; shared blind spots are possible.

**Scope.** Only the R6 and R7 repairs. This role has no execute or write tool, so no test or gate was
run and none could be. Every "passes"/"fails" statement below is a static reading of the code, not an
execution.

Verdict: **APPROVE WITH CONDITIONS.** The R6 and R7 code changes are correct as written. The conditions
are evidentiary: the tree has no gate run covering these repairs, and the only post-edit build artifact
was a *failed* compile from mid-edit.

## R6 — CLOSED

**Binary-search monotonicity holds; the search is sound.** The orchestrator's concern — that a shrinking
notice could make the total shrink as the cut grows, making `fits` non-monotone — does **not**
materialise. Per cut step (`cut → cut+1`):

- `prefixChars` grows by `lines(cut).length + (0 if cut == 0 else 1)`, always **≥ 1**
  (`AnswerSynthesisAgent.scala:77-82`).
- `droppedEvidenceAfter(cut) − droppedEvidenceAfter(cut+1) = isEvidenceLine(lines(cut)) ? 1 : 0`, so the
  omitted count drops by **at most 1** per step (`:71-72`).
- Only `notice(k)` varies in `suffix`, and its length changes only when `k` crosses a power of ten, then
  by exactly **1** character (100→99, 10→9, 1000→999) (`:84-85`, `:106-108`).

Therefore `total(cut+1) − total(cut) ≥ 1 − 1 = 0`. Verified at the `100→99` and `10→9` boundaries. **No
failing example exists.** The inline comment at `:90-91` states an inference that is not valid in
general and holds only by the per-step bounds above — a nit, not a defect.

**Output bound.** The returned length is exactly `prefixChars(lo) + suffix(lo).length`, and `lo` is only
set where `fits` returned true (`:95`), or stays `0` where `fits(0)` is trivially true. So the output is
**≤ `MaxPromptChars` by construction**; the historical 24,043-char overshoot cannot recur.

**`isEvidenceLine` vs `EvidenceBundle.render`.** Consistent: `render` emits `"- " + evidenceId` with
`evidenceId` shaped `EV-…` (`EvidenceBundle.scala:154-172`), and `isEvidenceLine` matches
`trim.startsWith("- EV-")` (`:103-104`). Nit: a researcher literally named `EV-…` would be miscounted in
the omitted *count* — it can never sever a line.

## R7 — CLOSED (behavioural), with residuals

Signature change is complete: `draft(request: AnswerRequest)` (`AnswerClaim.scala:146,170`), the agent
passes `AnswerRequest(prompt, bundle)` (`AnswerSynthesisAgent.scala:298`), and the double reads
`request.bundle.items` with `request.prompt` intentionally unused
(`DeterministicAnswerModel.scala:42,52-53`). `parseBundle`, `parseLine`, `ItemPattern`,
`evidenceKindOf`, `firstNumber` are absent from `modules/rag/src/**` (grep: 0 hits).
`BedrockAnswerModel.disabled` adapted and still refuses (`:270-272`).

**The three documented properties hold for the honest policy:**

- *Never invents a value* — `value` and `measure` come from the same
  `item.declaredValues.find(_.isNumeric)` (`:121-123`), copied verbatim.
- *Never cites an absent id* — `evidenceIds = Vector(item.evidenceId)` of real bundle items
  (`:125-192`).
- *No unhandled kind* — `claimFor` matches all six `EvidenceKind` cases; no `MatchError` path.
- *No numeric claim with a measure absent from the item* — impossible, since `measure` is the measure of
  the very `DeclaredValue` the value came from.

**Verifier not weakened to match the double.** `ClaimVerificationAgent` verifies against
`item.declared(measure)` directly (`ClaimVerificationAgent.scala:250-290,311-345`), independent of the
double, and `AnswerValidator` requires a numeric claim to name its `measure`. The reviewer notes it
could not produce a line-level pre-refactor diff, so "no assertion was relaxed" is a reading of the
final state rather than a diff-verified claim.

## Test quality

| Test | Discriminates? | Note |
|---|---|---|
| `R6: an over-budget prompt is truncated on a line boundary…` (`AnswerSynthesisSpec.scala:257`) | **yes** | pre-fix emitted no notice at all, so the notice assertion fails. The declared-payload loop (`:275-290`) additionally guards a severed field. |
| `R7: the double matches every bundle declared value even when the prompt is truncated` (`:293`) | **yes** | `oversizedBundle()` (`:238`) forces truncation, so a prompt-parsing double sees < 400 items and the count assertion fails pre-fix. |
| `R7: the double never cites an absent id or invents a number` (`:321`) | **behaviourally yes, but** | calls `draft(AnswerRequest(...))`, which does not compile against the pre-fix `draft(String)`, so it is strictly a *signature-level* discriminator. Adapted to the old signature it would trip the assertions. Disclosed rather than claimed as a pure runtime discriminator. |

None is tautological, and no pre-existing assertion appears relaxed.

## New findings

### G1 — blocking (process): no gate covers these repairs
`human-gate.md:136-137` still lists R6 and R7 as open; `status.md:237` lists them among open defects;
`raw/` contains runs 03–06 only, with **no run 07**. `modules/rag/target/streams/compile/compile/_global/streams/out:1-6`
holds a **failed compile** of the post-edit tree (`Not found: type EvidenceBundle`), whose cause is fixed
in source but for which no successful compile or test is recorded.

Condition: a fresh `sbt check` on the frozen tree, then update `human-gate.md` and `status.md`. Routed to
`rag-engineer` / `test-engineer`; the reviewer cannot execute.

### U1 — minor (latent)
`DeterministicAnswerModel.scala:156-185`: for `Path`/`Community`/`Catalogue` items declaring no numeric
value, `figure = None` with an `assertsNumber` claim type, so `AnswerValidator` rejects the draft and the
**whole answer abstains** instead of skipping that one item. Fails closed, so safe, and unreachable with
current producers.

### U2 — minor
`EvidenceBundle.render` (`:153-176`) is now unparsed by production code; only the test-local splitter at
`AnswerSynthesisSpec.scala:267-291` exercises its machine structure. Coverage narrowing — it matters only
if a live model must consume the rendered evidence, but the `Contract` text still instructs a model to
"quote numbers exactly as the evidence renders them".

### Nit
`AnswerSynthesisAgent.scala:90-91` — reword the monotonicity comment to cite the per-step bounds.

## Residual register

| ID | Sev | Item | Status |
|---|---|---|---|
| R6 | — | whole-line truncation, output-bounded | **CLOSED** |
| R7 | — | double reads `request.bundle`; prompt-parse removed | **CLOSED** |
| U1 | minor | non-numeric Path/Community/Catalogue item aborts the whole draft | open (latent) |
| U2 | minor | rendered prompt format unparsed by production | open |
| G1 | blocking (process) | no `sbt check` for these repairs; docs still list R6/R7 open | to be satisfied by the orchestrator's final gate |

**Not verified by the reviewer:** test execution, `sbt check`, `scalafmt`, and a line-level diff.
