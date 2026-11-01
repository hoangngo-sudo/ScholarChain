# Report — Phase 6 precondition P3: Phase 5 re-run on the widened export (entity-resolution-engineer)

This is a **RUN** order. The Phase 5 matcher was re-run, unchanged, on the
widened Phase 4 export `phase04-widened-002/samples-2026-10-31-widened`. The
policy is frozen at `MatchPolicy.V1` (`threshold 0.86`, `adjudicationEnabled =
false`, no weight change); the only changed input is the Phase 4 export.

The precondition is met: `identifier-agreement` moved from available on 9 and
positive on 0 author pairs to **available on 1,356 and positive on 386**. The
policy itself is untouched, and the Phase 5 gate is not re-opened.

```text
STATUS: COMPLETE
OWNER: entity-resolution-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-entity-resolution-engineer-p3.md
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-entity-resolution-engineer.md (this file)
  - docs/agent-runs/phase-06/preconditions/raw/run-manifest-input-widened.json
  - docs/agent-runs/phase-06/preconditions/raw/run-manifest-input-widened-002.json
  - docs/agent-runs/phase-06/preconditions/raw/er-widened-run-001.log
  - docs/agent-runs/phase-06/preconditions/raw/er-widened-run-002.log
  - docs/agent-runs/phase-06/preconditions/raw/er-widened-eval.log
  - docs/agent-runs/phase-06/preconditions/raw/er-widened-counts.txt
  - docs/agent-runs/phase-06/preconditions/raw/sbt-check-p3.log.gz
    (4,155,721 B; sha256 c1e23f38483333fb1974eb3e07677a5d6fc3d3f574b0da5b108b14b873d5adc1)
  - docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet.tsv
  - docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet.md
  - docs/agent-runs/phase-06/preconditions/scripts/er-widened-counts.py
  - docs/agent-runs/phase-06/preconditions/scripts/make-identifier-stratum-label-sheet.py
  - target/phase-05-er/phase05-widened-001/** and target/phase-05-er/phase05-widened-002/**
    (run trees, git-ignored, not deliverables)
FILES MODIFIED: none. No file under modules/entity-resolution/**, tests/**,
  build.sbt, project/**, docs/agent-runs/phase-05/** or datasets/** was changed.
COMMANDS RUN: see "Commands and exit codes" (8 numbered commands).
TEST RESULTS: `bash scripts/build/check.sh` PASS, sbt exit 0, 904 tests
  (6 + 52 + 88 + 8 + 350 + 68 + 332), Failed 0, Errors 0, 0 `[error]` lines,
  recorded_at=2026-11-01T03:20:09.681Z, scala3_line=3.3.9,
  scala212_line=2.12.21; gate log raw/sbt-check-p3.log.gz
VALIDATION RESULTS: both runs `ER status=OK pairs=1544 authorPairs=1469
  workPairs=75 accepted=396 rejected=0 unresolved=475 conflict=673 clusters=20
  conflictedClusters=0 rejects=0`; 0 rejects, no `rejects/` directory in either
  tree; the two output trees are identical after normalising the two run-id
  tokens (`diff -r` exit 0, 0 output lines); harness
  `ER-EVAL status=OK pairs=1544 reviewRows=315 evaluation=INSUFFICIENT_GOLD_SET
  reason="no gold label file was supplied"`; label sheet 60 rows (40 author, 20
  work), 9 columns, 0 filled labels, byte-identical on regeneration.
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks"
MANUAL ACTION REQUIRED: the human architect must fill `human_label` (SAME /
  DIFFERENT / UNDECIDABLE) and optionally `human_note` in
  gold-set/identifier-stratum-label-sheet.tsv. Until then the identifier-stratum
  precision/recall is unmeasurable. A decision is also needed on the
  determinism wording: the order asks for a second manifest with a different
  `pipelineRunId`, which necessarily changes `runId` in every record, so literal
  byte-identity between the two trees is impossible by construction.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none — the stop condition "identifier-agreement still
  positive on 0 pairs" is NOT met: 386 author pairs are positive (and 75 work
  pairs carry available, all measured 0.0 = disagreement).
NEXT GATE: human labelling of the 60-row sheet -> re-run the harness with
  `--gold-labels` to produce identifier-stratum precision/recall -> H7 human
  gate on the widened inputs -> Phase 6 Spark work orders.
```

## 1. What was run and what changed

Neither source, test, policy, parser nor Phase 4 artefact was modified. The two
matching runs read the verified Phase 4 export
`target/phase-04-pipeline/phase04-widened-002/samples-2026-10-31-widened`
(`exportDigest b6eb4a428fbe61a41f80a7cbc28fa6719bf601382396d5d43612509e1cc34796`,
32 files read, `exportRejects=0`, `blockMembers=2025`, `candidateRows=2817`).

`run-manifest.json` of run 001 records `policyVersion=er-policy-1`,
`acceptThreshold=0.860000`, `rejectThreshold=0.450000`,
`adjudicationEnabled=false`, `modelVersion=no-model`, `workPairsPerBlock=10`,
`codeRevision=7c399bb7d520b0816d03c7a2cb27120176092ce8+uncommitted-phase-06-preconditions`.

## 2. Pairs and outcomes (Step 3.1)

| Measure | This run | Phase 5 baseline | Delta |
|---|---:|---:|---:|
| pairs | **1,544** | 11,436 | **-9,892** |
| author pairs | **1,469** | 11,103 | -9,634 |
| work pairs | **75** | 333 | -258 |
| `ACCEPTED` | **396** | 9 | **+387** |
| `REJECTED` | **0** | 74 | -74 |
| `UNRESOLVED` | **475** | 11,347 | -10,872 |
| `CONFLICT` | **673** | 6 | **+667** |

Per kind:

| Kind | pairs | ACCEPTED | REJECTED | UNRESOLVED | CONFLICT |
|---|---:|---:|---:|---:|---:|
| author | 1,469 | 396 | 0 | 475 | 598 |
| work | 75 | 0 | 0 | 0 | 75 |

The pair population shrank because the widened export is smaller in raw
volume but far richer in identifiers (2,025 block members and 2,817 candidate
rows here against 5,083 and 14,596 in Phase 5). Counts are not comparable as a
population; the comparable quantity is the identifier stratum.

## 3. Identifier-agreement availability and positivity (Step 3.2)

Feature values are `1.0` (agreement), `0.0` measured (disagreement) and absent
(unavailable). "Positive" means available **and** value > 0.

| Kind | Feature | Available (this run) | Available (baseline) | Positive (this run) | Positive (baseline) |
|---|---|---:|---:|---:|---:|
| author | `identifier-agreement` | **1,356 / 1,469** | 9 / 11,103 | **386** | **0** |
| work | `work-identifier-agreement` | **75 / 75** | 0 / 333 | **0** | **0** |

Deltas: author available **+1,347**, author positive **+386**; work available
**+75**, work positive **+0**.

Breakdown of the author stratum:

| Measure | Count |
|---|---:|
| `identifier-agreement` available | 1,356 |
| of which value `1.0` (agreement) | 386 |
| of which measured `0.0` (disagreement) | 970 |
| unavailable | 113 |
| identifier on side A only | 116 |
| identifier on side B only | 235 |
| identifier on both sides | 1,005 |

All 75 work pairs are identifier-available and all 75 measure `0.0`: each pair
was proposed by a `venue` (64), `coauthor` (8) or `title` (3) block while the two
records carry different DOIs, so `MatchPolicy.V1` fires
`authoritative-id-conflict` on every one. The work identifier stratum is
therefore **available but not positive**. This is what the policy is supposed
to do with contradicting work identifiers; it is not a matcher failure, and
nothing was relaxed to change it.

**Stop condition.** The order says to stop if `identifier-agreement` is still
positive on 0 pairs. It is positive on **386 author pairs**, so the run
proceeds. The work kind's 0 positives are reported above with the exact
availability counts rather than hidden.

## 4. Clusters, conflicts and rejects (Steps 3.3 and 3.4)

| Measure | This run | Phase 5 baseline | Delta |
|---|---:|---:|---:|
| clusters | **20** | 9 | +11 |
| conflicted clusters | **0** | 0 | 0 |
| cluster members | 109 | — | — |
| export rejects (`run-manifest.json`) | **0** | 0 | 0 |
| reject records / `rejects/` directories | **0** | 0 | 0 |

`find target/phase-05-er/phase05-widened-00{1,2} -type d -name rejects` returns
nothing and no `*.reject*` file exists anywhere under `target/phase-05-er`.

## 5. Review queue and evaluation (Step 4, part 1)

`ER-EVAL status=OK pairs=1544 reviewRows=315 evaluation=INSUFFICIENT_GOLD_SET
reason="no gold label file was supplied"` — the expected result, not a failure.
`metrics.json` records `goldLabels=0`, `researcherStatus=INSUFFICIENT_GOLD_SET`,
`workStatus=INSUFFICIENT_GOLD_SET`, `researcherMetrics=null`,
`workMetrics=null`.

Queue composition at `--review-per-stratum 80`:

| Kind / stratum | Rows | Weight |
|---|---:|---:|
| author / high | 80 | 2.7 |
| author / mid | 80 | 2.3375 |
| author / low | 80 | 13.325 |
| work / high | 0 (band empty) | — |
| work / mid | 13 | 1.0 |
| work / low | 62 | 1.0 |

`work/high` is empty because no work pair's score reaches the `0.86` accept
threshold; all 75 work pairs are `CONFLICT`.

## 6. Identifier-stratum label sheet (Step 4, part 2)

`gold-set/identifier-stratum-label-sheet.tsv` has a header and **60 data rows**:

| Entity kind | Available pairs | Rows taken | Cap |
|---|---:|---:|---:|
| author | 1,356 | **40** | 40 |
| work | 75 | **20** | 20 |
| **total** | 1,431 | **60** | 60 |

Selection is `feature available = true`, sorted by `(entityKind asc, pairId asc)`,
first N — no sampling weight, no random source, so the sheet is reproducible.
The run had 1,356 eligible author pairs, so the 40-row cap bites; the 20-row work
cap bites too.

Sheet properties, all verified:

- 9 columns exactly on every row, header matching the order verbatim;
- `human_label` and `human_note` **empty on all 60 rows** (no label written);
- rows ordered by `(entity_kind asc, pair_id asc)`, pair ids unique;
- regenerating the sheet yields the same file (`sha256
  2ba7537ac2a1102fde1bb9af092a013629e0496bc58a45d652798ddcd64ab483` both times);
- every row's `policy_outcome`, `policy_score` and `entity_kind` equal the
  decoded `DecidedPair`, and every row's feature is `available = true`;
- outcome mix in the sheet: 25 `ACCEPTED`, 35 `CONFLICT`;
- evidence mix: 25 author rows show an agreeing scheme, 15 show a disagreement,
  and all 20 work rows show a DOI disagreement.

Because selection is the first N in pair-key order, the 40 author rows are
**clustered on a few prolific records**: they cover 30 distinct member ids and
three members appear 11 times each. The 20 work rows cover 25 distinct member
ids (one appears 7 times). This is the ordering the order mandates; it is
disclosed because a spread selection would label more independent identities
for the same human effort.

`identifier_evidence` states the scheme and the normalised key(s) in the
policy's authority order (author: `orcid`, `openalex`, `dblp`; work: `doi`,
`arxiv`, `openalex`), with `(agree)`, `(disagree)`, `(A absent)` or `(B absent)`.
Normalisation repeats the documented `IdentifierRules` canonical forms; 0 rows
report a malformed identifier. Author values come from the decided-pair member
view. Work values come from the Phase 4 `entity=block-member` work records,
joined on member id with the reader's own deterministic rule
(`(blockKey, memberId)` sort, first record per id), because the decided-pair wire
form carries no DOI/arXiv field.

`identifier-stratum-label-sheet.md` explains the three allowed labels
(`SAME`, `DIFFERENT`, `UNDECIDABLE`), every column, and that this sheet is the
only human input needed before evaluation.

## 7. Determinism (Step 2)

Both logs report identical summaries:

```text
ER status=OK pairs=1544 authorPairs=1469 workPairs=75 accepted=396 rejected=0
unresolved=475 conflict=673 clusters=20 conflictedClusters=0 rejects=0
```

Raw `diff -r` between the two trees (taken before the evaluation harness wrote
its outputs into run 001) returns exit 1, and 7 of the 11 files differ. The other
four are zero-byte and identical by definition: `entity=author/outcome=REJECTED`,
`entity=work/outcome=ACCEPTED`, `entity=work/outcome=REJECTED` and
`entity=work/outcome=UNRESOLVED`. Every
difference in the other 7 is the two run-id tokens: `runId` (derived from the
manifest's raw bytes, so it must differ when `pipelineRunId` differs) and
`pipelineRunId`. Both trees had identical file inventories and identical file
sizes. Copying both trees, replacing each run's own `runId` and `pipelineRunId`
with `RUNID`, and running `diff -r` returns **exit 0 with zero output lines**.

The Phase 5 comparator was byte-identical because it reused one manifest. This
order mandates two manifests that differ in `pipelineRunId`, so the strongest
true claim is identity after run-id normalisation. `exportDigest` is identical
in both manifests, so both runs read the same export bytes.

## Commands and exit codes

```text
1. write raw/run-manifest-input-widened.json and
     raw/run-manifest-input-widened-002.json (editor; exact content below)
     -> both files are 5-key JSON objects, sha256
        352b385d2492b51bd22e827f17a6655a0d2b7417be15a8a2c4168ff8de0a1b5f and
        c15b9596b86049147ff25943570afe609eaa3e1ba09f13498b80979d5839978a
2. sbt -Dsbt.log.noformat=true "entityResolution/runMain ...EntityResolutionMain
     --export-base .../phase04-widened-002/samples-2026-10-31-widened
     --output-base .../target/phase-05-er/phase05-widened-001
     --run-manifest .../raw/run-manifest-input-widened.json
     --dataset-license datasets/licenses/dblp.md,...,opencitations.md
     --code-revision 7c399bb7d520b0816d03c7a2cb27120176092ce8+uncommitted-phase-06-preconditions"
     log: raw/er-widened-run-001.log                                   exit 0
3. same command, --output-base .../phase05-widened-002 and
     --run-manifest .../raw/run-manifest-input-widened-002.json
     log: raw/er-widened-run-002.log                                   exit 0
4. diff -r target/phase-05-er/phase05-widened-001 target/phase-05-er/phase05-widened-002
                                                                       exit 1
   -> only runId and pipelineRunId differ; identical file list and sizes
5. run-id-normalised diff -r over copies                              exit 0
   -> zero output lines
6. sbt "entityResolution/runMain ...Phase5EvaluationMain
     --decided-pairs .../phase05-widened-001/decided-pairs/part-00000.jsonl
     --output-base /home/.../phase05-widened-001 --review-per-stratum 80"
     log: raw/er-widened-eval.log                                      exit 0
   -> ER-EVAL status=OK pairs=1544 reviewRows=315
      evaluation=INSUFFICIENT_GOLD_SET reason="no gold label file was supplied"
   (the order's literal command uses a relative --output-base; the CLI refuses
    that with "must be an absolute path", so the absolute path was passed)
7. python3 .../scripts/er-widened-counts.py                            exit 0
   python3 .../scripts/make-identifier-stratum-label-sheet.py          exit 0
8. bash scripts/build/check.sh                                         exit 0
   -> PASS (sbt exit 0, recorded_at=2026-11-01T03:20:09.681Z); log preserved
      as raw/sbt-check-p3.log.gz
```

## Assumptions

1. The export at `phase04-widened-002/samples-2026-10-31-widened` is the
   verified P2 output described in `report-hadoop-engineer-run-02.md`; this run
   re-measured its shape from `run-manifest.json` (32 files, 2,025 block members,
   2,817 candidate rows, 0 export rejects) rather than trusting the report.
2. The Phase 5 baseline numbers are those stated in the order (11,436 pairs /
   9 / 74 / 11,347 / 6 / 9 clusters) and, for the work identifier feature, the
   Phase 5 report's 0 of 333 available.
3. "Positive" means `available = true` and value `> 0.0`, matching the Phase 5
   baseline statement "available on 9 / 11,103 author pairs; positive on 0".
4. Work-pair identifier evidence is read from the Phase 4 block-member export
   because the decided-pair wire form has no work DOI/arXiv field. The join uses
   the reader's own deterministic member selection; DOI is unique per member id
   in this export (0 members carry two distinct DOIs).
5. The label sheet is a stratum sheet, not a re-labelling of the Phase 5 gold
   set. It is a new file under phase-06; `docs/agent-runs/phase-05/**` was not
   read for labels and not modified.

## Risks

1. **Determinism wording.** As in P2: literal byte-identity is impossible when
   the order mandates two different `pipelineRunId` values, because `runId` is
   derived from the manifest bytes and every record carries it. The evidence
   supports "identical after run-id normalisation". If literal identity is
   required, use one manifest for both runs or stop stamping the run id into
   records — a contract change, not a run change.
2. **Population shift.** 1,544 pairs against 11,436 is not a quality
   improvement or regression; the widened export simply contains fewer block
   members while carrying 245 identifier keys and 584 identity links. Rates
   should be compared, not raw counts.
3. **The work stratum is entirely `CONFLICT`.** Every work pair disagrees on
   DOI. That is a strong, checkable signal, but it also means no work pair can be
   `ACCEPTED` under `MatchPolicy.V1` on this export, and the 20 work rows in the
   label sheet are all disagreement cases. Precision on *agreeing* work
   identifiers is not measurable from this export.
4. **ORCID normalisation in the sheet is a re-implementation.** The generator
   repeats the documented canonical forms rather than calling the Scala
   `IdentifierRules`. The first draft uppercased the wrong character
   (`0000-0002-7380-5` instead of `0000-0002-7380-5876`); that defect was found
   and fixed before the sheet was finalised, and the final file has 0 malformed
   or non-comparable evidence strings. A follow-up could expose normalisation
   from the module instead of duplicating it.
5. **`identifier-agreement` still conflates agreement with availability.** 970
   of 1,356 available author pairs measure `0.0` because the schemes disagree;
   the sheet keeps them, since the order says to take every available pair, and
   they are the most informative negative cases for precision.
6. **Sheet clustering reduces label independence.** Taking the first N in
   pair-key order yields 40 author rows over 30 distinct members (three members
   appear 11 times) and 20 work rows over 25 distinct members (one appears 7
   times). Precision estimated from these labels is still valid for the rows
   shown, but it explores fewer real identities than 60 spread rows would. If
   the human wants a wider identifier sample, a second sheet with a different
   ordering must be issued by a new work order; this order's ordering was
   followed exactly.

## Notes for the orchestrator

- The precondition this run exists for is met: the identifier stratum is no
  longer empty, and the two runs are deterministic modulo the mandated run-id
  difference.
- No threshold, weight or adjudication change was made; no parser, Phase 4,
  Spark or AWS work was touched.
- The only blocker to identifier-stratum precision/recall is human labelling of
  the 60-row sheet.
