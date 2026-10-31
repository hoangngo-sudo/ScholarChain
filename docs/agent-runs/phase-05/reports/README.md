# Phase 5 order reports

One specialist (`entity-resolution-engineer`) executed orders E1-E6 and F; `test-engineer` executed
order C; `code-reviewer` executed order D read-only. This file records what each order produced and
where its evidence lives. It is a summary, not a substitute for the evidence.

| Order | Scope | Result |
|---|---|---|
| E1 | `identifiers/`, `normalize/` | Scheme codes, ORCID ISO 7064 MOD 11-2 check digit, DBLP key rule, text and person-name normalisation. 155 unit tests across the two suites. |
| E2 | `features/` | Nine author features and six work features with fixed names, order, six-decimal rounding, clamping and explicit availability. 31 unit tests. |
| E3 | `policy/` | `MatchPolicy` (bands `0.86`/`0.45`, name floor `0.35`, common-name frequency `5`), availability-weighted `Scoring`, `ConflictDetection`, `DecisionEngine` with the published rule order. 43 unit tests. |
| E4 | `json/`, `adjudication/` | Dependency-free strict JSON reader; closed seven-field response schema (extended to ten required fields and version `2.0.0` by E18); adjudication port with an abstaining implementation only; content-addressed cache; bounded, deterministically ordered band. 60 unit tests (`json/` 14, `adjudication/` 46 after E18). |
| E5 | `input/`, `cluster/` | Strict Phase 4 wire decoders pinned to schema `1.0.0`; export reader with sorted traversal, per-file digests and rejects; union-find clustering with a conflict guard. 20 unit tests on fixtures copied byte-for-byte from the accepted run. |
| E6 | `evidence/`, `eval/`, `cli/` | Decided-pair evidence wire; review queue (stratified deterministic stride with shortfall redistribution); gold-set reader that refuses to score fewer than 200 labels; evaluation with raw and weighted figures, per-path metrics, threshold sweep and error lists; two entry points (run, harness). 47 unit tests. |
| F | the run | 11,436 decided pairs (11,103 author, 333 work), 9 clusters, a per-kind review queue (580 rows after the second-phase author sample, E15). Two runs byte-identical. Logs in `../raw/`. |
| C | `tests/**` | Two adversarial suites, 15 tests: exact-id conflict, forbidden author evidence, common-name guard, adjudication injection and abstention, cluster contradiction, argument-order invariance, gold-label source scan, harness refusal. |
| D | review | Round 1 REQUEST CHANGES (1 blocker, 11 major, 16 minor); repairs applied; round 2 APPROVE WITH CONDITIONS, 3 conditions closed; see `../review-report.md`. |
| — | human labelling | 469 pairs labelled by the human architect (author 229, work 240); 111 author pairs excluded as undecidable. Harness: `status: "OK"`, researcher precision 1.0 as a census of the 9 accepted pairs with recall in `[0.003771, 1.000000]`, work precision and recall undefined (E16). |

## Test totals

- `entityResolution` module: 350 tests, passing on Scala 3.3.9 and on Scala 2.12.21.
- `tests` module: 68 tests total, of which 15 are the Phase 5 adversarial suites.
- Repository: `bash scripts/build/check.sh`.

## What is deliberately absent

- A **point estimate** for researcher recall. 111 author pairs cannot be decided on this snapshot, so
  recall is reported as the interval `[0.003771, 1.000000]` instead of a single number.
- Work precision and recall **as numbers**. Both are `0/0` on this corpus (0 predicted positives,
  0 actual positives) and are reported as undefined rather than as `0.0`.
- A Bedrock adapter. The adjudication port has no network implementation in this phase.
