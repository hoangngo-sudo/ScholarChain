# Phase 5 work order — entity resolution

Status: PREPARED by the orchestrator, 2026-10-27. Not a ratification record.
This file is evidence assembly by the orchestrator; it records no human decision.

Phase 4 is closed: HEAD `b622969`, tree clean, Phase 4 gate signed RATIFIED
(accepted commit `6506a7a66138cd327d7c9c5b1396d3d049966f0b`).

## Authority

- Assignment: `README.md` "Phase 5: implement entity resolution" (lines
  1200-1248), including the evaluation requirements and the gate.
- Ownership: `docs/agents.md` matrix. `entity-resolution-engineer` owns
  `modules/entity-resolution/**`, blocking keys, match features, thresholds,
  calibration tools, match-decision schemas and the gold-set evaluation
  harness. `test-engineer` owns `tests/**`. `code-reviewer` is read-only.
  `domain-engineer` owns `modules/core/**`; `build-engineer` owns
  `build.sbt`; `dependency-updater` owns version values only.
- Human responsibility: `README.md` line 318 makes "resolving ambiguous
  entity-link examples used in the gold set" a **human architect**
  responsibility, and line 464 requires "at least 200 manually reviewed
  entity-match examples". No agent may label, relabel or infer a gold label.
- Constitution: `CLAUDE.md` (cross-build source-compatibility law, module
  boundaries, one owner per artifact, provenance, definition of done).

## Environment facts (measured, not assumed)

- Toolchain: Temurin JDK 17.0.21+9 at
  `~/.local/share/scholarchain/toolchain/jdk17`; sbt launcher 1.13.0 at
  `~/.local/bin/sbt`.
- `sbt -V`, `--version` and `-batch` are not supported by this launcher.
- The approved full gate is `bash scripts/build/check.sh` (it re-stamps the
  Stop/SubagentStop marker after sbt exits). Never hand-write a marker.
- `entityResolution` is **cross-built** (Scala 3.3.9 and 2.12.21). Every file
  under `modules/entity-resolution/src/main/**` must satisfy the
  source-compatibility law: no `enum`, `given`/`using`, union/intersection
  types, `*` varargs, `extension` methods, and no Scala-2-only constructs.
  Avoid `Option.when`, `.toIntOption`, `LazyList`, `scala.util.Using`,
  `scala.jdk.CollectionConverters`, and `String.linesIterator` because they
  do not exist in both lines. Use `build.sbt` `crossBuiltSettings` as-is.
- `entityResolution` depends only on `core`. It must not import
  `dev.scholarchain.hadoop`, `sparkAnalytics`, `storage`, `rag`, `services`,
  `tests`, `datasets/**`, `infra/**` or `experiments/**`.
- `tests` is Scala 3.3.9 only and already depends on `entityResolution` in
  test scope.
- Phase 4 accepted run inputs (verified present):
  `target/phase-04-pipeline/phase04-local-005/samples-2026-10-24/`:
  `export/entity=match-candidate` 14,596 rows;
  `export/entity=block-member` 5,083 rows (full `BlockFeature` wire);
  `export/entity=source-author` 648; `export/entity=work` 202;
  `export/entity=team` 202; `export/entity=identifier-key` 6;
  `export/entity=identity-link` 11; `export/entity=researcher` 1;
  snapshot id `samples-2026-10-24`, run id `phase04-local-005`.
- No citation-edge entity is exported. Phase 4 ingests works, not
  OpenCitations Index citation relations, so citation-neighbourhood evidence
  is structurally unavailable for this snapshot.

## Architecture decision recorded by the orchestrator

Phase 4 records live in `modules/hadoop/.../contract/` and Phase 5 may not
depend on that module. The Phase 4 **export tree** is the integration
boundary: JSON Lines under `export/entity=<type>/source=<CODE>/part-*`.
Phase 5 therefore owns a small, strict **input adapter** in
`modules/entity-resolution` that decodes that wire format into
entity-resolution-local case classes built from `core` types (`Provenance`,
`SourceType`, `SchemaVersion`). The adapter is pinned to wire schema `1.0.0`
and is proven against committed fixture lines copied byte-for-byte from the
accepted Phase 4 run. No Phase 4 contract type is promoted to `core` in this
phase; promotion would be a separate `domain-engineer` order and is not
needed to consume a versioned JSON Lines export.

## Design the implementation must follow

### Package and module layout

Base package `dev.scholarchain.entityresolution`. Owned tree
`modules/entity-resolution/src/{main,test,contract}/scala/**` and
`modules/entity-resolution/src/test/resources/**`.

```
identifiers/   IdentifierRules, IdentifierSchemeCodes
normalize/     TextNormalizer, PersonNameNormalizer
features/      AuthorFeatures, WorkFeatures
policy/        MatchPolicy, Scoring, ConflictDetection, DecisionEngine
cluster/       IdentityClusterer
adjudication/  AdjudicationSchema, Adjudicator, AdjudicationCache,
               BoundedAdjudication
input/         Phase4Wire, Phase4Reader
eval/          ReviewQueue, GoldSet, Evaluation
cli/           EntityResolutionMain
```

### Feature contract (author identity vs work identity are separate)

Author-identity features (names are the wire names; every value is rounded to
6 decimals with `BigDecimal` `HALF_UP`, total function of its inputs, no clock,
locale, random source, static state or I/O):

| Feature | Rule |
|---|---|
| `name-similarity` | token Jaccard of normalised family+given tokens plus a 0.05 prefix bonus, clamped `[0,1]`; `0.0` if either side empty |
| `initial-agreement` | `1.0` equal initials, `0.5` equal first initial, `0.0` otherwise or blank |
| `author-order-proximity` | `1/(1+abs(posA-posB))`; `0.0` when a position is absent |
| `coauthor-overlap` | Jaccard of the two normalised coauthor-context sets; `0.0` when both empty |
| `affiliation-compatibility` | `1.0` shared non-empty institution id, `0.5` equal non-empty normalised affiliation string, else `0.0` (unknown is `0.0`, never a penalty) |
| `identifier-agreement` | `1.0` when a non-empty ORCID, OpenAlex author id or DBLP author id is equal on both sides, else `0.0` |
| `year-proximity` | `1/(1+abs(yearA-yearB))`; `0.0` when a year is absent |
| `venue-compatibility` | `1.0` equal non-empty normalised venue, else `0.0` |
| `citation-neighbourhood` | `0.0` for this snapshot because no citation edge is ingested; the feature and its availability flag exist and are documented |
| `source-reliability` | mean of the fixed table ORCID 1.0, OpenAlex 0.9, Crossref 0.85, DBLP 0.8, OpenCitations 0.6, ScholarChain 0.5 |

Work-identity features:

| Feature | Rule |
|---|---|
| `title-similarity` | token Jaccard of normalised titles plus a 0.05 prefix bonus, clamped `[0,1]` |
| `work-year-proximity` | `1/(1+abs(yearA-yearB))`; `0.0` when absent |
| `author-overlap` | Jaccard of the two works' normalised author-name sets |
| `work-identifier-agreement` | `1.0` when a non-empty DOI, arXiv id or OpenAlex work id is equal, else `0.0` |
| `work-venue-compatibility` | `1.0` equal non-empty normalised venue, else `0.0` |
| `work-source-reliability` | as `source-reliability` |

**Forbidden evidence.** A work title, work DOI or work arXiv id observed on an
author member is NOT author-identity evidence: Phase 4 copies a work's
identifiers onto every author of that work, so coauthors share them by
construction. Author matching must not read `title`, `doi` or `arxivId` as
identity evidence. Work matching must not read author names as identity
evidence except through `author-overlap`.

### Versioned policy

- `policyVersion = "er-policy-1"`.
- Weights (sum exactly 1.0): identifier-agreement 0.30, name-similarity 0.20,
  coauthor-overlap 0.15, affiliation-compatibility 0.08, initial-agreement
  0.05, year-proximity 0.05, venue-compatibility 0.03, author-order-proximity
  0.02, citation-neighbourhood 0.01, source-reliability 0.01.
- Bands: score `>= 0.86` ACCEPTED; score `< 0.45` REJECTED; otherwise
  UNRESOLVED. Thresholds are fields on `MatchPolicy`, not literals at call
  sites.
- Hard rules, evaluated before the score:
  1. **Authoritative conflict** — the same scheme carries different non-empty
     values on the two sides (ORCID > OpenAlex > DBLP for authors; DOI >
     arXiv > OpenAlex for works) → `CONFLICT`, reason
     `AUTHORITATIVE_ID_CONFLICT`. A conflict is never accepted, regardless of
     score, and is never sent to the LLM.
  2. **Exact identifier agreement** → `ACCEPTED`, path `exact-id`, confidence
     `1.0`, reason `EXACT_IDENTIFIER_AGREEMENT`.
  3. **Common-name guard** — when `identifier-agreement = 0` and the
     normalised family+given name occurs in the run's member index at or above
     `commonNameFrequency = 5`, the deterministic path is disabled and the
     pair can only be decided by score or the LLM band.
  4. **Name floor** — a pair with `name-similarity < 0.35` and
     `identifier-agreement = 0` can never be ACCEPTED; at most UNRESOLVED.
  5. **Deterministic author path** — `name-similarity >= 0.95`, initials
     equal, `year-proximity >= 0.5`, and at least one of
     `coauthor-overlap >= 0.5` or `affiliation-compatibility >= 0.5`, with the
     common-name guard inactive → `ACCEPTED`, path
     `deterministic-bibliographic`, reason `DETERMINISTIC_BIBLIOGRAPHIC`.
  6. **Deterministic work path** — normalised titles equal and non-empty, same
     year, first-author family name equal (or identifier agreement already
     applied) → `ACCEPTED`, path `deterministic-bibliographic`.
- Score path label: `probabilistic` when the score decides.
- `MatchDecision` records are built with `Validators.matchDecision`,
  `schemaVersion = SchemaVersion.Current`, `runId` from
  `StableIdentifiers.runId(manifestCanonicalText)`, and `decidedAtUtc` taken
  from the run manifest. **No wall-clock value may enter a record.**
- `MatchDecision.features` keys are the feature names above, sorted with the
  same comparator the core validator uses.

### LLM adjudication (bounded, cached, non-mutating)

- Only UNRESOLVED pairs inside `[rejectThreshold, acceptThreshold)` are
  eligible, only when `adjudicationEnabled = true`, and at most
  `maxAdjudicationsPerRun = 1000` per run, applied in a deterministic order
  (sorted by `(candidateAId, candidateBId)`), so the cap itself is reproducible.
- Response schema, strict and closed (unknown keys are an error, not
  ignored): `schemaVersion`, `outcome` in `{accept, reject, abstain}`,
  `confidence` in `[0,1]`, `reasonCodes` (array of strings),
  `policyVersion`, `promptVersion`, `modelVersion`. The response type carries
  no field that could add an identifier, rewrite a source record or change a
  feature; the adapter must reject a payload carrying one.
- An `abstain` never changes the outcome; it leaves the decision UNRESOLVED
  with reason `LLM_ABSTAIN`.
- Cache key = lowercase SHA-256 over canonical JSON of
  `{candidateAId, candidateBId, policyVersion, promptVersion, modelVersion,
  features:[{name,value}]}` with features in fixed order and values rendered
  with 6 fixed decimal places. Changing any of the four versions misses the
  cache.
- `promptVersion = "er-adjudication-prompt-1"`.
- **No network call is implemented in this phase.** The port is
  `Adjudicator`; the only implementations are `AbstainingAdjudicator` and a
  deterministic fixture adjudicator used by tests. A Bedrock adapter is
  later-phase work and must not be written here.

### Outputs (deterministic JSON Lines, absolute output base)

```
<out>/match-decision/outcome=ACCEPTED/part-00000.jsonl
<out>/match-decision/outcome=REJECTED/part-00000.jsonl
<out>/match-decision/outcome=UNRESOLVED/part-00000.jsonl
<out>/match-decision/outcome=CONFLICT/part-00000.jsonl
<out>/identity-cluster/part-00000.jsonl
<out>/review-queue/review-queue.jsonl
<out>/review-queue/review-queue.csv
<out>/evaluation/metrics.json
<out>/run-manifest.json
```

Rows are sorted by `(sourceId, targetId)` and written with no wall-clock
content; re-running the same inputs and manifest produces byte-identical
files. `identity-cluster` records carry `identityId`, sorted `memberIds`,
`policyVersion`, `schemaVersion` and `provenance`. Clustering is union-find
over ACCEPTED decisions with a **conflict guard**: if any two members of a
resulting cluster have a REJECTED or CONFLICT decision between them, the
cluster is emitted with `conflicted = true` and no identity claim is made
for it.

### Review queue and gold set

- The review queue is a **stratified deterministic sample of at least 240**
  real candidate pairs from the accepted Phase 4 run: 80 from score
  `>= 0.86`, 80 from `[0.45, 0.86)`, 80 from `< 0.45`, each stratum ordered
  by the stable pair key and sampled by a documented deterministic stride
  (no RNG). Each row carries the pair key, both member ids, display and
  normalised names, author identifiers, work title/year/venue, coauthor
  contexts, affiliation, block key, the full feature vector, the score, the
  proposed outcome, the sampling stratum and its inverse-probability weight,
  and both source-record ids plus snapshot id, run id and transform version.
- The human labels a separate file (`gold-labels.tsv`) with columns
  `pairKey, candidateAId, candidateBId, label (SAME|DIFFERENT), reviewer,
  reviewedAt, notes`. The harness **refuses to compute metrics** when fewer
  than 200 labelled rows exist, when any label is outside the closed set, or
  when `reviewer`/`reviewedAt` is blank; it reports
  `status = INSUFFICIENT_GOLD_SET` instead of a number. It never writes,
  fills or infers a label.
- Gold labels live under `docs/agent-runs/phase-05/gold-set/` (human-owned
  evidence), never under `modules/entity-resolution/src/main/**` or
  `src/test/**`. The eval package reads a path supplied on the command line.
- Only `eval/**` may mention gold labels. A source-scan test enforces that
  `identifiers`, `normalize`, `features`, `policy`, `cluster`, `adjudication`,
  `input` and `cli` never reference the eval package or a gold-label word.

### Evaluation output

`metrics.json` reports, separately for researcher identity and work identity:
precision, recall, F1, confusion matrix, coverage, unresolved rate, metrics by
match path (`exact-id`, `deterministic-bibliographic`, `probabilistic`,
`llm-adjudicated`), a threshold-sensitivity grid over accept/reject
thresholds, and error analysis lists with at least ten false positives and ten
false negatives when available. Both raw and inverse-probability-weighted
values are reported, with the sampling design stated. `status` is
`INSUFFICIENT_GOLD_SET` until the human labels exist.

## Decisions recorded during execution

- **E1 ORCID check digit.** The published ISO 7064 MOD 11-2 recursion is
  `total = (total + digit) * 2` per digit, `check = (12 - total mod 11) mod 11`,
  `10 = X`. It accepts the real ORCID `0000-0002-1825-0097` and rejects
  `...0098`. A position-weighted sum (the first draft of the order) rejects the
  real example, so it is wrong; the implementation uses the recursion.
- **E1 DBLP keys.** DBLP author keys have no published checksum, so their rule
  is trim plus blank rejection and otherwise verbatim preservation.
- **E1 scheme codes are case-sensitive.** `DOI` is not `doi`.

## Orchestrator routing (implementation orders)

| Order | Owner | Scope |
|---|---|---|
| E1 | `entity-resolution-engineer` | `identifiers/` + `normalize/` and their unit tests |
| E2 | `entity-resolution-engineer` | `features/` and their unit tests |
| E3 | `entity-resolution-engineer` | `policy/` (policy, scoring, conflict, decision engine) and unit tests |
| E4 | `entity-resolution-engineer` | `adjudication/` (strict schema, port, cache, bounded band) and unit tests |
| E5 | `entity-resolution-engineer` | `cluster/` + `input/` adapter, committed Phase 4 fixture, tests |
| E6 | `entity-resolution-engineer` | `eval/` + `cli/` + review queue and evaluation harness, tests |
| E18-a | `entity-resolution-engineer` | adjudication response contract `2.0.0` (candidate ids, cited fields, request-bound validation), added after the assignment linkage policy at `README.md` line 526 was re-read against the shipped contract |
| E18-b | `test-engineer` | fixture-only update to `tests/src/test/scala/dev/scholarchain/tests/entityresolution/AdversarialEntityResolutionSpec.scala`; the payload builder had to satisfy the extended contract. No new adversarial case and no assertion changed |
| F | `entity-resolution-engineer` | run the pipeline on the accepted Phase 4 export, produce the review queue and a gate report |
| C | `test-engineer` | adversarial, cross-module suite in `tests/**` |
| D | `code-reviewer` | read-only review of the phase |

Orders E1-E6 are sequential parts of one specialist's deliverable, split only
so no single work order exceeds a reliable context budget. They are not
separate owners and must not overlap `tests/**` with Order C.

## Non-negotiable constraints for every order

- Bind exactly `deepseek-flash`. No substitution, fallback, alias or second
  model family. If the model is unavailable, stop and report.
- Never invoke another subagent. Return `BLOCKED-ON` with the required owner.
- Never read secrets, credentials, `.env` files, private keys or AWS
  credentials. Never call AWS, Bedrock, Terraform or Docker.
- Never download a corpus. Use only `datasets/samples/**`, the committed
  Phase 4 export fixture, and deterministic synthetic fixtures generated in
  the test process.
- `modules/entity-resolution/**` only, except Order C (`tests/**`) and Order D
  (read-only). Decline anything else and name the owner.
- Source must compile and test on both Scala lines:
  `sbt "entityResolution/Test/test"` and
  `sbt "++2.12.21" "entityResolution/Test/test"`.
- Formatting is part of done:
  `sbt "entityResolution/scalafmtAll" "entityResolution/Test/scalafmt" "entityResolution/Contract/scalafmt"`.
- No wall-clock value may enter a record. Timestamps come from the run
  manifest.
- Never claim a run that did not happen. Failed and incomplete runs are kept
  and reported.

## Gate

- Exact ID conflicts never silently merge.
- The LLM can abstain.
- Evaluation examples are traceable to source records.
- Gold labels are human-reviewed (human architect action; no agent may do it).
- Precision and recall are reported separately, not hidden behind one
  aggregate.
- No data leakage from evaluation labels into matching logic.
- `bash scripts/build/check.sh` exits 0.
- Reviewer returns APPROVE or APPROVE WITH CONDITIONS.

## Human action required before the phase can be accepted

The 240-pair review queue must be labelled by the human architect. Until then
the evaluation reports `INSUFFICIENT_GOLD_SET`, and the "at least 200 manually
reviewed candidate pairs" and "gold labels are human-reviewed" gate criteria
are **not met**. The orchestrator must not sign or pre-fill any gate field.
