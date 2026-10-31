# Phase 5 execution decisions (addendum to `work-order.md`)

Recorded by the orchestrator during execution. None of these is a human decision; each is either an
implementation fact the order did not cover or a defect in the order that the implementation had to
resolve without inventing policy. Every one needs human ratification at the gate where it changes a
gate-relevant number.

## E7 — the published author weight table totals 0.90, not 1.0

The order states both "weights (sum exactly 1.0)" and a table whose entries total `0.90`. The
validator enforces the sum, so `MatchPolicy.validate(MatchPolicy.V1)` returns `Left`. `Scoring.score`
computes a *weighted mean over the measured features* and divides by the weight it actually used, so
the scale of a table changes no score and no feature proportion. The run therefore validates a copy
whose two tables are normalised to `1.0` (`EntityResolutionMain.policyCheck`), runs the published
`V1` unchanged, and records `authorWeightSum: 0.900000` plus
`weightScale: "published: author weights total 0.90; scoring renormalises"` in the run manifest.
No agent invented the missing `0.10`: a weight change is a policy change and needs human
ratification plus a gold-set evaluation.

## E8 — the work-identity weight table is not published

The order publishes weights for the author features only. `MatchPolicy.V1.workWeights`
(`title-similarity 0.45`, `work-identifier-agreement 0.25`, `author-overlap 0.12`,
`work-year-proximity 0.08`, `work-venue-compatibility 0.06`, `work-source-reliability 0.04`, total
`1.0`) is an implementation decision of Order E3, not a value from the order. Work-identity metrics
are therefore provisional until the table is ratified. The `MatchPolicy.V1` doc comment now says so
instead of claiming the whole policy was reproduced field by field.

## E9 — work candidate pairs are generated, because the export has none

Every one of the 14,596 accepted `match-candidate` rows is an **author** pair. Phase 4 does block
works (`entity=block-member` carries 1,222 work members over 202 distinct works), but it exports no
work candidate rows. Phase 5 therefore derives work pairs from the work block memberships: within
one block, members are sorted by work id and only consecutive pairs are emitted, up to
`--work-pairs-per-block` (default 10), then de-duplicated across blocks. That is the same bounded
expansion shape as Phase 4's own `largestPairExpansion` guard. The accepted run produced 333 work
pairs. This is a new candidate-generation stage that the order does not describe; it needs
ratification.

## E10 — a name-floor pair stays UNRESOLVED even below the reject threshold

Rule 4 says a pair with `name-similarity < 0.35` and no identifier agreement "can never be ACCEPTED;
at most UNRESOLVED". The engine reads that literally: the outcome is `UNRESOLVED` with reason
`NAME_FLOOR`, regardless of the score band. Because the accepted corpus rarely produces a low author
score, this is why the run reports `researcher.rejected = 0` and `researcher.unresolved = 11,088`.
The alternative reading - let the band reject below `0.45` and keep `NAME_FLOOR` only as a reason -
is a policy change, so it is left to the human. Such pairs are also excluded from adjudication:
a hard rule that forbids acceptance may not be overruled by a model.

## E11 — the review queue is stratified by entity kind as well as by score band

The order asks for 80 pairs from each score band. Two facts make that design impossible to use as
written. First, the accepted run has only **9** author pairs at or above `0.86`, so an 80/80/80
sample cannot be filled. Second, the order also requires researcher and work identity to be
evaluated **separately**, and the evaluation refuses to report a metric for a kind with fewer than
200 labelled pairs; a mixed sample of 11,103 author pairs and 333 work pairs would put roughly two
work pairs in every hundred rows, so work identity could never be evaluated at all.

The queue is therefore stratified **per entity kind** and, within each kind, **per score band**:
each kind is asked for `perStratum` pairs (default 80) from each band and reaches a target of
`perStratum * 3`, and a band that holds fewer pairs contributes all of them with the shortfall
redistributed in band order. The accepted run produces **480 rows: 240 author (9 high / 116 mid /
115 low) and 240 work (0 high / 166 mid / 74 low)**. The inverse-probability weight is
`band size / sampled in band` within a kind, and remains exact for the realised design.

This replaces the earlier single-axis design and needs ratification with the rest of E7-E11.

## E12 — the run and the evaluation are two commands

The order forbids the `cli` package from referencing the evaluation package or any gold-label word,
and requires a source-scan test for it. A single entry point could not both build the queue and stay
clean, so the phase has two commands:

1. `cli.EntityResolutionMain` decides, clusters, and writes `decided-pairs/part-00000.jsonl` -
   a versioned record of both member views, the block keys, the full feature vector with
   availability, and the validated decision.
2. `eval.Phase5EvaluationMain` reads that file, builds the queue, reads the human labels and writes
   `review-queue/` and `evaluation/metrics.json`.

## E13 — the output tree adds `entity=<kind>` and `decided-pairs/`

The order lists `match-decision/outcome=<OUTCOME>/part-00000.jsonl`. `MatchDecision` has no
entity-kind field, so author and work decisions would be indistinguishable in that layout. The run
writes `match-decision/entity=<author|work>/outcome=<OUTCOME>/part-00000.jsonl`, preserving the
outcome partition and adding the kind, plus `decided-pairs/` for E12.

## E14 — wire version and unavailable features

`decided-pairs` carries the **full** feature vector in the published fixed order, including
unavailable features with `available = false`, so a reader can tell "not observed" from "measured
0.0". The review queue carries the same vector.

## E15 — a second-phase author sample, and promotion as a filter

Labelling the 480-row queue exposed a property of the corpus rather than a defect in the design:
**111 of the 240 author rows (46%) are undecidable in principle.** Each of the 111 pairs holds two
records with the same normalised name, no identifier, no affiliation, a different publication and
no shared coauthor; `name-similarity` is 1.0 on all 111 and coauthor overlap is positive on only 2.
No evidence in the record can separate "one person, two papers" from "two people who share a name",
so the human left them blank and the author side reached 129 usable labels against the 200 the
harness requires per kind.

Only the sample size was short, so a second sampling phase was drawn rather than a label inferred:

- Population: the 8,494 author pairs in the `low` band that the primary queue did not select. The
  `mid` band is the undecidable one, so adding `mid` rows would only add blanks.
- Selection: the same rule as the Scala builder — sort the remainder by pair key, take a fixed
  stride (84) — so it is deterministic and needs no random source. 100 rows.
- Weight: `84.940000 = 8494 / 100`. Because the primary sample already estimates the whole band,
  the two phases are pooled for reporting and the pooled low-band weight is
  `8609 / 215 = 40.041860`; the harness rebuilds only the primary queue, so it records `100`
  unweighted labels. That affects the true-negative column only, because precision and recall are
  ratios over true positive, false positive and false negative counts.
- Rows are appended to `review-queue.jsonl`, `review-queue.csv`, `gold-labels.work.tsv` and
  `review-sheet.tsv` in one order, so the queue now holds **580 rows** (340 author, 240 work) and
  the label file still covers every queued pair. The 480 primary rows are byte-identical to their
  pre-supplement state (`gold-set/.backup-pre-supplement/`, `md5sum` verified).

The harness also refuses a blank label outright — one blank row makes the whole file
`INVALID_GOLD_SET` — so promotion from the working file is a **filter, not a copy**:
`gold-set/promote-gold-labels.py` moves only completed rows into `gold-labels.tsv` and reports the
excluded count per kind (author 111 of 340 = 32.6%; work 0 of 240), so the exclusion rate is stated
instead of disappearing. `prepare-gold-labels.py` now refuses to overwrite a working file that
already holds labels, because regenerating it would delete human evidence.

## E16 — two metrics the label set cannot identify are reported as undefined

The measured figures are `researcher precision 1.0, recall 1.0, F1 1.0` and
`work precision 0.0, recall 0.0, F1 0.0`. Neither pair may be presented at face value.

- **Work.** The policy accepts **0** work pairs and the 240 work labels contain **0** `SAME`, so
  there are no predicted positives and no actual positives: precision and recall are `0/0` and the
  figure function prints `0.0`. They are reported as **undefined**, with the confusion matrix
  (`TP 0, FP 0, TN 240, FN 0`) as the evidence. The underlying reason is measured: the export holds
  202 distinct work titles and **no title appears in more than one source**, so a `SAME` work pair
  does not exist in the snapshot to be labelled at all.
- **Researcher precision is a census, not an estimate.** The 9 accepted author pairs are the entire
  high band (queue weight 1.0, all 9 sampled) and all 9 are labelled `SAME`, so `TP 9, FP 0` and
  precision is exactly 1.0. Recall is not identified, because the 111 undecidable pairs are
  excluded from scoring and could in principle all be true positives. The reported recall is
  therefore bracketed: lower bound `9 / (9 + 111 x 21.422414) = 0.003771` if every undecidable pair
  is the same person the policy missed, upper bound `1.0` if every one is two different people. The
  point figure of 1.0 describes the 229 evaluated rows only.

Both bounds are arithmetic over recorded inputs (9 accepted pairs; 111 undecidable rows; mid-band
weight 21.422414) and are stated in `validation.txt` with the formula, so they can be recomputed
without the harness.

## E17 — no model endpoint is invoked; abstention is structural, not empirical

Phase 5 requires "LLM adjudication only for a bounded unresolved band" and a cache keyed by prompt
and model version. Both are implemented and unit-tested and **neither is exercised**, because
`MatchPolicy.V1` sets `adjudicationEnabled = false`, the only production adjudicator abstains, and
no prompt is authored in this phase. Every record carries `modelVersion = null`.

A replay or fixture adjudicator was considered and **refused**. Feeding recorded responses through
the band and reporting accept/reject/abstain counts would measure responses this project authored
itself, which `CLAUDE.md` rules out ("Self-reported model behavior is not evidence") and which
would sit precisely on the rubric line "LLM abstention". A real call would need a Bedrock endpoint
and credentials, which is out of scope for a local phase.

The gap is therefore declared rather than papered over:

* what holds is stated affirmatively: closed schema (seven required fields at the time, ten after E18),
  three-outcome vocabulary, cache
  keyed by SHA-256 over `{candidateAId, candidateBId, policyVersion, promptVersion, modelVersion,
  features[]}`, bounded eligibility (`UNRESOLVED`, score in `[reject, accept)`, no hard rule),
  deterministic cap in sorted `(sourceId, targetId)` order, adversarial tests that an adjudication
  cannot inject an identifier and may abstain;
* what does not hold is stated plainly: no model is called, so abstention by a model is
  unobserved;
* the requirement is listed as an open gap in `report.md` §10 and as gate limitation 19, and is
  put forward as a candidate for the submission's "instructor-approved deviations" slot rather
  than left to be discovered during grading.

## E18 — the adjudication response contract carries the candidate ids and the cited fields

The assignment's entity linkage policy (`README.md` line 526) says the LLM's adjudication output
"must contain the candidate IDs, cited input fields, confidence, reason codes, and an abstention
option". The Phase 5 contract published in E4 carried three of the five: confidence, reason codes and
the abstention option. The candidate ids lived only in the request, and `citedFields` did not exist —
an eighth field was rejected as an injection attempt. A model that obeyed the assignment would have
had its answer refused as malformed, so E17's gap could not have been closed even with a live model.

The contract is therefore extended, before ratification rather than after:

* `AdjudicationResponse` gains `candidateAId`, `candidateBId` and `citedFields`, and the closed field
  set grows from seven to ten. `AdjudicationSchema.SchemaVersion` moves `1.0.0` → `2.0.0`, because
  the change is incompatible in both directions: the old reader refuses the new payload and the new
  reader refuses the old one. No `1.0.0` response was ever produced or persisted — adjudication has
  never been enabled — so the bump invalidates no evidence.
* `BoundedAdjudication.checkVersions` becomes `checkBinding`, which is **total**: it refuses a `null`
  response, an unsupported `schemaVersion`, a missing `outcome` and an out-of-range `confidence` before
  anything else, because a cache entry is a typed object that is re-used without being re-decoded.
  It then checks the version triple, then binds the answer: the echoed ids must equal the request's
  ids; every cited field must be a feature **the pair actually carries**; an accept or reject must cite
  at least one **observed** field, while an abstention may cite any field the pair carries, observed
  or not ("I decline because this was never observed" is an honest answer, and so is naming what was
  observed and finding it insufficient); and no answer may use a
  reason code the engine reserves for itself, so a model cannot assert `NAME_FLOOR` or
  `AUTHORITATIVE_ID_CONFLICT` inside the persisted record. A failure is a new
  `AdjudicationError.BindingMismatch` (`BINDING_MISMATCH`), counted in `invalidResponses`, annotated on
  the pair as `LLM_INVALID_RESPONSE`, and leaving the decision UNRESOLVED.
* The abstaining adjudicator echoes the ids it was asked about and cites nothing.

This strengthens the injection defence rather than weakening it. The old rule was "no field outside
this list", which a model could satisfy while answering about a different pair; the new rule binds the
answer to the candidates, to the evidence actually supplied and to a code vocabulary it cannot forge.
Eighteen new tests cover it (module suite 332 → 350): a missing or blank candidate id, a malformed
cited-field array, an abstention with no citation, an answer about a different pair, an answer about
the wrong second candidate, a field the pair does not carry, a decision citing only unobserved fields,
the same citation accepted inside an abstention, a reserved reason code on accept and on reject, the
production abstention code on an accept, an abstention carrying a reserved code, an abstention citing
an observed field, an adapter that throws, an adapter that returns nothing, an adapter that returns a
failure holding null, and a refused answer never reaching the cache.

The independent read-only review (`code-reviewer`, separate session) has run **five rounds** on this
change, each in a fresh context, none of them cross-model validation. Round 1 returned REQUEST CHANGES:
the binding path was not total (m1), the cited-field rule penalised an honest abstention (m2, m3),
engine-reserved reason codes were not fenced (M2), and the post-change run evidence was missing (B1).
Round 2 returned REQUEST CHANGES with **no blocker** and five majors: the fence over-blocked abstentions
while missing the production abstention code, the prose was stale in seven places, the gate pre-stated
the verdict, the two-owner record was absent from the order tables, and the harness re-run was not
attributable. Round 3 returned REQUEST CHANGES with no blocker and six items (F1-F6): a missing test for
the fence, a `null` return from the port, the abstention counter incremented before mutation, the
abstention citation rule misdescribed in three places, stale counts, and a stale gate timestamp. Round 4
returned REQUEST CHANGES with no blocker: the decision record cited a test that did not exist (N1), a
`Left(null)` still escaped the port guard (N2), and the gate text was out of step with the evidence (N3).
Round 5 returned **APPROVE WITH CONDITIONS** — the source tree may be ratified, with one documentation
reconciliation (this paragraph and `review-report.md`) as the only condition.

Every finding across those rounds is closed in the code, the tests or the records: the binding path is
total for every value a cache entry or a port can produce (`null`, `Left(null)`, `Right(null)`, a throwing
adapter, a null outcome, a wrong schema version, an out-of-range confidence); the reserved-code fence
applies exactly where model codes are persisted and covers `ABSTAIN_BY_CONFIGURATION`; an abstention may
cite any carried field while a decision must cite an observed one; an answer is cached only after it has
been applied; the duplicated error branch and the duplicated test name are gone; the counts, the
cited-field rule, the cache-key claim and the gate text now match the code and the evidence.

**Open by design: `citedFields` is not persisted in `MatchDecision`.** It lives in the adjudication
response and in the in-process cache only. Persisting it would change the `DecidedPair` wire, which is
versioned and reviewed; that change belongs with the Bedrock adapter work order (E17), where there are
real adjudications to record. Until then the claim is exact: the answer carries its citations, the
record carries the outcome and the model version.

No run output changes: adjudication is disabled in `MatchPolicy.V1`, so `decided-pairs/` and
`metrics.json` are byte-identical after the change (verified by re-running the harness and diffing).

**Two artifact trees, two owners.** The change spans `modules/entity-resolution/src/**`, owned by
`entity-resolution-engineer`, and `tests/src/test/scala/dev/scholarchain/tests/entityresolution/**`,
owned by `test-engineer`. It is executed as two orders under one decision: **E18-a** (module owner) is
the contract change, the binding validation and the module specs; **E18-b** (`test-engineer` scope) is
a mechanical fixture update to the existing `AdversarialEntityResolutionSpec`, whose `payload` helper
constructed a response without the new required fields and would otherwise fail to compile. E18-b
adds no new adversarial case and changes no assertion. The `tests/**` half is recorded here because a
single diff spanning two owners' trees without a two-owner record is exactly what the one-writer rule
forbids.
