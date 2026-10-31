# Phase 5 review record

Reviewer: `code-reviewer` (read-only; no write, edit, execute, terminal, MCP or delegation tool).
Implementation owner: `entity-resolution-engineer`. Adversarial suite: `test-engineer` scope
(`tests/**`).

**Same-family review.** Implementation and review both used `deepseek-flash`. This is **not**
cross-model validation, and shared blind spots remain possible. The reviewer stated this explicitly.

## Round 1 — REQUEST CHANGES

The reviewer inspected the work order, `CLAUDE.md`, `docs/agents.md`, every main source, the module
tests, the adversarial suites, the committed Phase 4 fixtures, the run evidence and the output tree.
It reported one blocker, eleven major findings and sixteen minor findings.

### Blocker

| Id | Finding |
|---|---|
| B1 | The cross-built `entityResolution` test suite was never executed under Scala 2.12.21; `sbt check` only compiles it. `CLAUDE.md` defines done as compiling **and testing** under both compilers. |

### Major findings and their disposition

| Id | Finding | Disposition |
|---|---|---|
| M1 | Review queue carried only the available features, so "not observed" was indistinguishable from "measured 0.0" | **Repaired.** `decided-pairs` and the review queue now carry the full vector with `available`; the run shows 10 author and 6 work features with both flag values |
| M2 | `affiliation-compatibility` never scored the institution-id branch, because Phase 4 stores an id in `affiliation` and the adapter passed it as text | **Repaired.** `EntityResolutionMain.affiliationEvidence` classifies `I<n>` as an institution id and everything else as text; covered by a test |
| M3 | Work candidate pairs are a stage the order does not specify | **Recorded** as decision E9 and gate limitation 3; needs ratification |
| M4 | The deterministic work rule used the alphabetically first author, because `authorNames` is sorted | **Repaired.** `WorkProfile.firstAuthorName` keeps the observed order; `firstAuthorFamilyKey` uses it, with the sorted head only as a documented fallback; covered by a test where the two differ |
| M5 | The name floor forces UNRESOLVED even below the reject threshold, so the author reject band is unreachable | **Recorded** as decision E10 and gate limitation 5. Changing it is a policy change and is left to the human |
| M6 | A name-floor pair could be accepted by adjudication | **Repaired.** `NAME_FLOOR` and `NO_EVIDENCE` pairs are ineligible, and `DecisionEngine.revise` refuses to accept a hard-rule-bound record; covered by a test |
| M7 | The work-identity weight table is invented; the class claimed the whole policy was reproduced field by field | **Repaired in documentation.** The doc comment now states the work table is an implementation decision; recorded as E8 and gate limitation 4 |
| M8 | The evaluation refusal depended on the parser, so a forged `GoldSet` or unmatched labels could still produce `OK` | **Repaired.** `Evaluation.evaluate` re-checks the label minimum and gates each entity kind on its own matched count; unmatched labels yield `INSUFFICIENT_GOLD_SET`; covered by a test |
| M9 | Provenance carried no input checksum, licence or code revision | **Repaired.** `Phase4Reader` digests every file it reads and exposes `contentDigest`; the run manifest records `exportDigest`, `datasetLicense`, `codeRevision`, `ignoredEntities` and the adjudication statistics |
| M10 | The review queue is 9/116/115, not the specified 80/80/80 | **Recorded** as decision E11 and gate limitation 6: only 9 pairs reach `0.86`, so 80/80/80 is arithmetically impossible |
| M11 | `gold-set/README.md` documented a command the CLI rejects | **Repaired.** The README now documents the real two-command sequence |

### Minor findings accepted

Fixed: the cache key covers the two candidate ids, the policy, prompt and model versions and the
fixed-order feature values (it does **not** include the response schema version — the contract is
re-verified on every read instead; corrected 2026-10-29 after a later review checked the claim);
`DecidedPair.decode` rejects an
unknown band and a `pairKey` that does not match the member ids; the CSV carries affiliation and
coauthor context; the manifest records ignored entities and adjudication statistics; the
common-name guard counts the normalised family+given name instead of the coarser
`initials|family`; `--adjudication` is parsed strictly.

Documented rather than changed: the `entity=<kind>` partition in the output tree (E13), the raw
manifest bytes as the run-id identity, the inert reject axis of the score-only threshold sweep (the
`scoringModel` field says so), and the remaining observability gaps.

## Round 2 — repairs reviewed

The reviewer re-checked only the repairs. Its verdict: **APPROVE WITH CONDITIONS**.

| Item | Round-2 result |
|---|---|
| B1 — 2.12 test evidence | VERIFIED (`raw/entity-resolution-212-tests.log`: `Setting Scala version to 2.12.21`, `Passed: Total 331, Failed 0`) |
| M1 — full feature vector with availability | VERIFIED (wire, queue row and evidence: 10 author / 6 work features, both `available` values present) |
| M2 — institution id | VERIFIED (`^I[0-9]{4,}$` → `affiliationIds`, else text; covered by a test) |
| M4 — first author | VERIFIED (`firstAuthorName` preserved; test uses authors whose alphabetical first differs) |
| M6 — name floor not adjudicable | VERIFIED in code and by the eligibility test |
| M8 — evaluation guard | VERIFIED (per-kind gate plus `researcherStatus`/`workStatus`; unmatched-label test) |
| M9 — provenance inputs | VERIFIED (`exportDigest`, `datasetLicense`, `codeRevision`, `ignoredEntities`, adjudication stats) |
| M11 — gold-set README | VERIFIED (two real commands) |
| M3/M5/M7/M10 — disclosed, not silently changed | VERIFIED (`decisions.md` E9/E10/E8/E11; gate limitations 3, 5, 4, 6) |
| Eval boundary | VERIFIED (source scan; `cli` does not import `eval`) |

Conditions raised and how each was closed:

1. **Cross-references in this report were wrong** (M7 pointed at limitation 6, M10 at 7). Corrected to
   limitation 4 and 6.
2. **The `revise` refusal had no direct test.** Added
   `DecisionEngineSpec."a hard-rule-bound decision can never be revised into an acceptance"`, which
   asserts that an `ACCEPTED` revision of a `NAME_FLOOR` record is refused and a `REJECTED` one is
   allowed. Module suite is now 332 tests.
3. **The CLI error string named `eval.Phase5EvaluationMain`.** Reworded to "the evaluation harness",
   so no file outside `eval/` names that package at all.

No new blocker was raised. The reviewer remains a same-family reviewer: this is not cross-model
validation.

## Residual limitations carried into the gate

1. Same-family review; not cross-model validation.
2. The author weight table totals 0.90 (E7).
3. Work pairs are generated, not exported (E9).
4. Work-identity weights are unratified (E8).
5. The name-floor reading keeps the author reject band empty (E10).
6. The review queue is 9/116/115 (E11).
7. Gold labels do not exist yet, so the evaluation reports `INSUFFICIENT_GOLD_SET` and no
   precision or recall claim is made anywhere in this phase.

## Post-review state (2026-10-29, after this verdict)

This section is appended after the review and is not part of the reviewed diff.

- Residual limitation 7 is closed: the human architect labelled 469 pairs (author 229, work 240) and
  the harness reports `status: "OK"` with `raw/metrics.json` archived.
- Residual limitation 6 is superseded: a second-phase author sample (E15) raises the queue to 580
  rows (author 9/116/215, work 0/166/74).
- Two figures are reported as undefined or interval-valued rather than as points, and that choice is
  recorded as decision E16: researcher precision is a census of the 9 accepted pairs, researcher
  recall is bounded in `[0.003771, 1.000000]`, and work precision/recall are `0/0`.

## Decision E18 — adjudication response contract `2.0.0` (separate review)

E18 was raised after this report was written, when the assignment's entity linkage policy
(`README.md` line 526) was compared with the shipped response contract: the policy requires the
adjudication output to carry "the candidate IDs" and "cited input fields", and the seven-field schema
carried neither. **Five** review rounds were run on the change, each in a separate read-only session.

| Round | Verdict | Substance |
|---|---|---|
| 1 | **REQUEST CHANGES** | No blocker in the changed source. Conditions: preserve post-change `sbt check` and 2.12 output (the archived 2.12 log still proved 332 tests, i.e. pre-change); record the two orders that produced the `tests/**` half of the diff; decide the latent `MatchError` on a cache-supplied response with a null outcome, and the unvalidated model-supplied `reasonCodes`; correct four prose statements |
| 2 | **REQUEST CHANGES**, no blocker | Conditions 1 and 2 closed; 3 partially closed (the reason-code fence was a blocklist with an over-block of honest abstentions and a missing production code); 4 partially closed (two documents still said 332, the cited-field rule was misdescribed in three places, `m6` had no disposition). New findings: a duplicate test name, a false cache-key claim in this report, answers cached before `revise` validated them, and an unguarded adapter call that could throw and abort the pass |
| 3 | **REQUEST CHANGES**, no blocker | Six items: no test for the reserved fence on accept/reject; a `null` `Either` from the port; the abstention counter incremented before its mutation; the abstention citation rule misdescribed in three places; stale counts; a stale gate timestamp |
| 4 | **REQUEST CHANGES**, no blocker | The decision record cited a test that did not exist; a `Left(null)` still escaped the port guard; the gate text was out of step with the evidence |
| 5 | **APPROVE WITH CONDITIONS** | The source tree may be ratified. One documentation condition: reconcile the review-history narration (this table and `decisions.md` E18) with all five rounds |

All five are same-family reviews: separate sessions and contexts, same `deepseek-flash` model family.
This is **not** cross-model validation, and shared blind spots are disclosed rather than denied.

Every finding is closed in the code, the tests or the records, and the evidence is recorded in
`decisions.md` E18 and `validation.txt` ("Post-change re-verification"), which carries the post-change
`check.sh` run, both 350-test suites and the preserved metrics diff with its code revision. The remaining
acts are human: reconcile nothing further, and re-sign the gate's Decision block.
