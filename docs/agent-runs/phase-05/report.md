# Phase 5 report — entity resolution

This is the report the Phase 5 order asks for (`README.md` line 1240: "Report the policy version, feature
definitions, thresholds, model and prompt versions, confusion matrix, unresolved rate, and representative
errors"), plus the two pieces of analysis the order requires separately (metrics by match path, threshold
sensitivity) and an explicit statement of what the evidence can and cannot support.

Everything below is derived from artefacts under `docs/agent-runs/phase-05/`:

| Input | Location |
|---|---|
| Decided pairs (11,436) | `target/phase-05-er/phase05-local-001/decided-pairs/part-00000.jsonl` |
| Human labels (469) | `gold-set/gold-labels.tsv` |
| Working label file (580 rows, 111 abstentions) | `gold-set/gold-labels.work.tsv` |
| Review queue with weights (580 rows) | `review-queue/review-queue.{jsonl,csv}` |
| Harness output | `raw/metrics.json`, `raw/er-eval-labelled.log` |
| Command/result table | `validation.txt` |

No number here was produced by a model. The one component that would involve a model is disabled
(§3), and that is stated as a limitation rather than measured.

## 1. Policy version and thresholds

`policyVersion = "er-policy-1"`, held as `MatchPolicy.V1` — thresholds are policy fields, never literals
at call sites.

| Field | Value |
|---|---|
| `acceptThreshold` | `0.86` |
| `rejectThreshold` | `0.45` |
| `nameFloor` | `0.35` (below it, with `identifier-agreement = 0`, a pair can never be accepted) |
| `commonNameFrequency` | `5` (family+given name seen at least 5 times disables the deterministic author path) |
| `maxAdjudicationsPerRun` | `1000` |
| `adjudicationEnabled` | **`false`** |

Hard rules, evaluated before the score: authoritative identifier conflict → `CONFLICT`; exact identifier
agreement → `ACCEPTED` (`exact-id`); common-name guard; name floor; deterministic author path;
deterministic work path. Score decides the remaining pairs (`probabilistic`).

**Published weight defect.** The order's author weights are, in its own order, `identifier-agreement`
`0.30`, `name-similarity` `0.20`, `coauthor-overlap` `0.15`, `affiliation-compatibility` `0.08`,
`initial-agreement` `0.05`, `year-proximity` `0.05`, `venue-compatibility` `0.03`,
`author-order-proximity` `0.02`, `citation-neighbourhood` `0.01`, `source-reliability` `0.01`. They sum
to **`0.90`**, while the same paragraph says "sum exactly 1.0". The defect is in the order; no agent
invented the missing `0.10`. Scoring renormalises by the weight actually used, so relative proportions
are preserved (decision E7). The work weights do total `1.0`.

## 2. Feature definitions

Six-decimal rounding and `[0.0, 1.0]` clamping are applied by the producer. An unavailable feature carries
`0.0` with `available = false`, which is distinct from a measured `0.0`; unavailable features are dropped
from both the numerator and the denominator of the score (decision E14, `Scoring`).

### Author features (10) — `AuthorFixedOrder`

| Feature | Definition | Weight | Available on 11,103 pairs |
|---|---|---|---|
| `name-similarity` | Token similarity of the two normalised author names | 0.20 | 11,103 |
| `initial-agreement` | Agreement of initials, full or first letter only | 0.05 | 11,103 |
| `author-order-proximity` | Proximity of the two author positions within their source record | 0.02 | 11,103 |
| `coauthor-overlap` | Jaccard similarity of the two normalised coauthor contexts | 0.15 | 11,086 |
| `affiliation-compatibility` | Compatibility of affiliations, by institution id or by text | 0.08 | **9** |
| `identifier-agreement` | Agreement of ORCID, OpenAlex author id or DBLP author key | 0.30 | **9** |
| `year-proximity` | Proximity of the two publication years | 0.05 | 11,103 |
| `venue-compatibility` | Compatibility of the two venues | 0.03 | 11,094 |
| `citation-neighbourhood` | Citation-neighbourhood evidence | 0.01 | **0** |
| `source-reliability` | Reliability of the two record sources | 0.01 | 11,103 |

Author matching reads no work-derived evidence: Phase 4 copies a work's identifiers onto every author of
that work, so a shared DOI or title is not author-identity evidence and is excluded from the author
feature set (adversarial test *"a shared work DOI and title are not author-identity evidence"*).

### Work features (6) — `WorkFixedOrder`

| Feature | Definition | Weight | Available on 333 pairs |
|---|---|---|---|
| `title-similarity` | Token similarity of the two normalised work titles | 0.45 | 333 |
| `work-year-proximity` | Proximity of the two work publication years | 0.08 | 333 |
| `author-overlap` | Jaccard similarity of the two works' normalised author-name sets | 0.12 | 333 |
| `work-identifier-agreement` | Agreement of a DOI, arXiv id or OpenAlex work id | 0.25 | **0** |
| `work-venue-compatibility` | Compatibility of the two work venues | 0.06 | 333 |
| `work-source-reliability` | Reliability of the two record sources | 0.04 | 333 |

### Consequence: the scoring denominator ceilings at 0.51 of 0.90

The author weight tied to `identifier-agreement` (0.30), `affiliation-compatibility` (0.08) and
`citation-neighbourhood` (0.01) is `0.39` of the published `0.90` and is essentially never available, so
the available weight can never exceed `0.51`. Because scoring normalises by available weight, a pair
matching only on name, initials, coauthors, year, venue, order and source reliability reaches `1.0`, and
`0.86` does **not** mean "86% of the evidence the published policy describes". This is the single most
important caveat on the score scale (gate limitation 18).

*Documentation defect, not fixed here:* the scaladoc on `FeatureNames.AuthorFixedOrder` calls the order
"the order published in the Phase 5 work order, highest-weight first". It is neither — it starts with
`name-similarity` and `identifier-agreement` sits sixth. The order itself is a wire contract (cache keys
and review rows depend on it), so it must not be changed to match the comment; the comment is wrong.

## 3. Model and prompt versions

**No model and no prompt version exist for this run, by policy.**

- `adjudicationEnabled = false` in `MatchPolicy.V1`, so the unresolved band is never sent anywhere.
- The only production adjudicator is `AbstainingAdjudicator`; there is no network implementation in this
  phase.
- Every `MatchDecision` carries `modelVersion = null`.
- `promptVersion` appears only as a **required field of the response schema** and as a component of the
  cache key; no prompt is authored, versioned or sent in Phase 5.

What *is* implemented and unit-tested: the closed **ten-field** response schema — `schemaVersion`
(`2.0.0`), `candidateAId`, `candidateBId`, `outcome`, `confidence`, `reasonCodes`, `citedFields`,
`policyVersion`, `promptVersion`, `modelVersion`, unknown key = error — which is what the linkage policy
requires the adjudication output to carry (`README.md` line 526: "the candidate IDs, cited input fields,
confidence, reason codes, and an abstention option", decision E18); the three-outcome vocabulary
`accept` / `reject` / `abstain`; the content-addressed cache keyed by SHA-256 over
`{candidateAId, candidateBId, policyVersion, promptVersion, modelVersion, features[]}` with features
in the published fixed order; and the eligibility rule that bounds the band to `UNRESOLVED` pairs whose
score lies in `[reject, accept)` and that are **not** bound by a hard rule, capped deterministically at
`maxAdjudicationsPerRun` in sorted `(sourceId, targetId)` order.

An answer is used only if it binds to the question: the echoed candidate ids must equal the request's,
every cited field must be a feature the pair carries, an accept or reject must cite **at least one
observed** field (it may cite unobserved ones as well), an abstention may cite any carried field,
and no answer may use a reason code the engine reserves. A failure is recorded as `BINDING_MISMATCH`,
counted, and leaves the pair `UNRESOLVED`.

So the honest claim is: **LLM abstention is demonstrated structurally, not empirically.** See §10, gap 4,
and decision E17 — this is the one Phase 5 requirement that is not satisfied in kind.

## 4. Confusion matrix and metrics

229 researcher pairs and 240 work pairs were evaluated (469 labels total, all reviewed by the human
architect on 2026-10-29).

### Researcher identity

| | TP | FP | TN | FN | precision | recall | F1 |
|---|---|---|---|---|---|---|---|
| raw (labelled sample) | 9 | 0 | 220 | 0 | 1.000000 | 1.000000 | 1.000000 |
| inverse-probability weighted | 9.0 | 0.0 | 8816.112120 | 0.0 | 1.000000 | 1.000000 | 1.000000 |

### Work identity

| | TP | FP | TN | FN | precision | recall | F1 |
|---|---|---|---|---|---|---|---|
| raw | 0 | 0 | 240 | 0 | **undefined** | **undefined** | — |
| weighted | 0.0 | 0.0 | 333.000006 | 0.0 | **undefined** | **undefined** | — |

`metrics.json` prints `0.0` because the figure function divides `0/0`. There are **no predicted
positives** (the policy accepts 0 of 333 work pairs) and **no actual positives** (0 of 240 work labels are
`SAME`). Precision and recall are undefined, not zero.

### What precision and recall actually support

- **Precision is a census, not an estimate.** The 9 accepted author pairs are the entire high band
  (queue weight 1.0, all 9 sampled) and all 9 are labelled `SAME`. Precision is exactly `1.0`; the
  one-sided 95% lower bound for 9/9 is `0.05^(1/9) = 0.7169`, which is the number to quote if a single
  number is wanted.
- **Recall is not identified.** 111 author pairs are excluded from scoring as undecidable (§7), and they
  could in principle all be true positives the policy missed. The supportable statement is an interval:

  ```
  upper = 1.000000                      (every excluded pair is two different people)
  lower = 9 / (9 + 111 * 21.422414)     (every excluded pair is the same person, missed)
        = 9 / 2386.887954 = 0.003771
  ```

  The interval spans a factor of **265**, which is a statement of ignorance rather than a quality claim.

## 5. Coverage and unresolved rate

| | pairs | accepted | rejected | unresolved | conflict | coverage | unresolved rate |
|---|---|---|---|---|---|---|---|
| author | 11,103 | 9 | **0** | 11,088 | 6 | **0.1351%** | **99.8649%** |
| work | 333 | 0 | 74 | 259 | 0 | 22.2222% | 77.7778% |

The author reject band is empty because the name-floor rule returns `UNRESOLVED` with reason `NAME_FLOOR`
regardless of band (decision E10); 8,710 of the 11,088 unresolved author pairs carry that reason. The
operational statement is that the matcher abstains on 99.86% of author pairs: it is a high-precision,
near-zero-recall linker on this snapshot, and 9 identity clusters result.

## 6. Metrics by match path

| Path | Author predicted positive | Author TP | Work predicted positive | Work TP |
|---|---|---|---|---|
| `exact-id` | **0** | 0 | 0 | 0 |
| `deterministic-bibliographic` | 3 | 3 | 0 | 0 |
| `probabilistic` | 6 | 6 | **0** | 0 |
| `llm-adjudicated` | **0** | 0 | 0 | 0 |

Two of the four author rows are structurally empty and are reported that way rather than as `0.0`
precision:

- `exact-id` is empty because the only 9 pairs carrying identifiers in the whole run are the Lowry 1951
  *protein measurement* coauthors seen from two sources, and their identifiers never agree: 6 of the 9
  carry disagreeing identifiers on both sides and are recorded `CONFLICT`, the other 3 carry an
  identifier on one side only. `identifier-agreement` is positive on **zero** pairs in the entire run,
  so it contributes nothing positive anywhere.
- `llm-adjudicated` is empty because adjudication is disabled (§3).

All four work rows are empty for the same reason as §4: nothing is accepted.

## 7. Error analysis

**False positives: none exist to analyse, and none can exist.** The policy produces exactly 9 predicted
positives, the high band is a census, and all 9 are labelled `SAME`, so `FP = 0` by enumeration rather
than by sampling. `metrics.json` therefore carries an empty `errorAnalysis.falsePositive` list. Absence of
a list is not absence of analysis: it is the result.

**False negatives: `FN = 0` among the 229 evaluated pairs, but 111 candidate false negatives are
identifiable and are the whole reason recall is not identified.** These are the author pairs of the
mid band (`0.579178 … 0.714216`) whose two records carry the same normalised name, no identifier, no
affiliation, a different publication and (in 109 of 111 cases) no shared coauthor. The human architect
could not decide them and they are excluded from scoring. The ten highest scoring, which is where a
threshold change would first bite:

| Score | A | B | Publications | coauthor-overlap |
|---|---|---|---|---|
| 0.714216 | Alice Alpha | Alice Alpha | 180 / 8 | 0.333 |
| 0.701961 | J. Smith | J. Smith | 12 / 76 | 0.000 |
| 0.701961 | Alice Bravo | Alice Bravo | 72 / 97 | 0.000 |
| 0.675817 | Carol Egan | Carol Egan | 182 / 90 | 0.000 |
| 0.672549 | Bob Ito | Bob Ito | 161 / 49 | 0.000 |
| 0.668873 | J. Smith | J. Smith | 52 / 16 | 0.200 |
| 0.652941 | J. Smith | J. Smith | 24 / 36 | 0.000 |
| 0.652941 | Eve Alpha | Eve Alpha | 16 / 167 | 0.000 |
| 0.652941 | J. Smith | J. Smith | 156 / 160 | 0.000 |
| 0.652941 | J. Smith | J. Smith | 108 / 68 | 0.000 |

Every one is blocked by `NAME_FLOOR`-free deterministic rules only because the coauthor and affiliation
evidence is absent; none reached the accept threshold, and none was rejected either. The honest reading is
that the corpus cannot tell us whether these are 0 or 111 missed identities.

**Work false negatives cannot exist on this snapshot.** The export holds 202 distinct work titles and no
title appears in more than one source, so a single-entity work pair does not exist to be missed. That is
also why no `SAME` work label was obtainable.

**Recorded reviewer caveat.** Of the 220 `DIFFERENT` author labels, **194** are pairs on different
publications with no identifier (0 of 220) and no affiliation (0 of 220) to confirm them, so an alias or a
name change cannot be excluded; 26 share one publication and 39 share at least one coauthor. A residual
false-negative risk therefore remains *inside* the labelled negatives (gate limitation 17).

## 8. Threshold sensitivity analysis

The harness sweep in `metrics.json` is **formally present and substantively degenerate**: all 20
`(accept, reject)` combinations yield the same outcome, because it re-bands only the 229 labelled pairs on
score alone (`scoringModel` field: "hard rules and adjudication are not re-applied"). The highest scoring
labelled pair that is not accepted is `0.512418`, against an accept threshold of `0.86`, so nothing in the
label set can cross the threshold.

The sensitivity that actually matters is over the **population**, where moving the accept threshold does
change the operating point:

| Accept threshold | Author pairs predicted positive (of 11,103) |
|---|---|
| 0.90 | 9 |
| **0.86 (policy)** | **9** |
| 0.80 | 9 |
| 0.75 | 15 |
| 0.70 | 89 |
| 0.60 | 1,838 |
| 0.50 | 2,437 |

Two conclusions follow, and they cut in opposite directions:

1. The policy sits inside a **plateau** (`0.80 … 0.90`), so small threshold moves are free.
2. Immediately below the plateau the surface is steep: `0.75` adds 6 accepts, `0.70` adds 80, `0.60` adds
   1,829. Precision in that region is **unknown**, because the label set contains no pair scoring between
   `0.512418` and `0.86`. Re-calibration without labels in that band would be unfounded.

The reject axis is inert for the same structural reason: a rejected prediction is still not a predicted
positive, so it cannot change any figure in §4.

## 9. What this evidence supports

Supported:

- A deterministic, versioned, provenance-carrying matcher with explicit blocking, normalisation, feature
  vectors, hard rules, reason codes and four outcome classes.
- Exact identifier handling for seven schemes, correct ORCID check digit, conflict detection that never
  merges (`CONFLICT`, 6 cases).
- An evaluation that refuses to score a small or malformed label set and refuses to report `0/0` as `0.0`.
- Researcher precision `1.0` over the complete accepted set (9/9; lower bound `0.717`).
- Byte-identical reproducibility of both stages.

**Not** supported, and not claimed:

- Generalisation of precision or recall beyond this snapshot.
- Any establishable recall figure (interval factor 265).
- Any work-identity quality figure (undefined; no cross-source duplicate works exist here).
- Identification of the identifier-based path, which carries 0.30 of the published author weight and never
  fires positively.
- Any empirical claim about LLM adjudication or abstention by a model.

## 10. Phase 5 order requirements — status

| Requirement | Status |
|---|---|
| Identifier rules (DOI, arXiv, ORCID, OpenAlex, Semantic Scholar, repository URL) | met |
| Normalisation (Unicode, punctuation, whitespace, title markup, initials, name order, DOI prefixes) | met |
| Feature functions (all named) | met; availability per §2 |
| Versioned scoring policy, separate thresholds | met (published weight-sum defect recorded) |
| Conflict detection | met (6 `CONFLICT`) |
| LLM adjudication for a bounded band | **not satisfied in kind** — band, schema, cache and abstain path implemented and tested; `adjudicationEnabled = false` and no model is called (gap 4, E17) |
| Strict JSON schema with accept/reject/abstain, candidate IDs and cited fields | met (`2.0.0`, ten required fields, request-bound — E18) |
| No LLM call may alter records or invent an identifier | met (adversarial test) |
| Cache keyed by input hash, prompt, model and policy version | implemented, unexercised (nothing adjudicates) |
| Four outcome outputs | met |
| Review queue for human labels | met (580 rows) |
| ≥200 manually reviewed pairs | met (469) |
| Precision, recall, F1, confusion matrix, coverage, per kind | met; work undefined, researcher recall interval-only |
| Metrics by match path | met; two of four author rows structurally empty (§6) |
| Error analysis with ≥10 FP and ≥10 FN "when available" | none available: `FP = 0` by enumeration, `FN = 0` in the evaluated set, 111 undecidable candidates tabulated (§7) |
| Threshold sensitivity analysis | met in §8, where the population table replaces the degenerate labelled sweep |
| `sbt check` and gold-set evaluation | met |
| Report: policy version, feature definitions, thresholds, model/prompt versions, confusion matrix, unresolved rate, representative errors | met by this report; model/prompt = none by policy (§3) |

## 11. Reproduction

```
# matching (reads no labels)
sbt "entityResolution/runMain dev.scholarchain.entityresolution.cli.EntityResolutionMain \
  --export-base  target/phase-04-pipeline/phase04-local-005/samples-2026-10-24 \
  --output-base  target/phase-05-er/phase05-local-001 \
  --run-manifest docs/agent-runs/phase-05/raw/run-manifest-input.json"

# labels: promote the human working file (blanks are excluded, never guessed)
python3 docs/agent-runs/phase-05/gold-set/promote-gold-labels.py
python3 docs/agent-runs/phase-05/gold-set/check-gold-labels.py \
  --labels docs/agent-runs/phase-05/gold-set/gold-labels.tsv

# evaluation (reads the decided pairs and the promoted labels)
sbt "entityResolution/runMain dev.scholarchain.entityresolution.eval.Phase5EvaluationMain \
  --decided-pairs  target/phase-05-er/phase05-local-001/decided-pairs/part-00000.jsonl \
  --output-base    target/phase-05-er/phase05-local-001 \
  --gold-labels    docs/agent-runs/phase-05/gold-set/gold-labels.tsv \
  --review-per-stratum 80"
```
