# Report — Phase 6 precondition P2, Phase 4 re-run on the widened corpus (hadoop-engineer)

This is a **RUN** order, and the run did not pass its input contract. One run was
executed (`phase04-widened-001`); the second run and the determinism check were
**not** executed, because the order's hard boundary requires a stop as soon as the
driver rejects an input, and the driver rejected 14 of the 21 staged inputs with
two exact reason codes.

No Scala source, test, dataset or Phase 4/5 record was modified to change this
outcome.

```text
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-hadoop-engineer-phase4-rerun.md
  (input set approved by decisions.md H4, H5, H8)
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md (this file)
  - docs/agent-runs/phase-06/preconditions/raw/phase4-widened-run-001.log
    (6,812,064 B; provenance header + 45,287 lines of verbatim sbt/Hadoop output)
  - docs/agent-runs/phase-06/preconditions/raw/phase4-widened-counts.txt
  - target/phase-06-input/{dblp,openalex,orcid,crossref,opencitations}/ (21 staged
    files, git-ignored staging area, not deliverables)
  - target/phase-04-pipeline/phase04-widened-001/samples-2026-10-31-widened/
    (run tree, git-ignored, preserved unmodified for the deferred determinism check)
FILES MODIFIED: none. `git status` shows no change under modules/, tests/,
  build.sbt, project/, datasets/**, docs/agent-runs/phase-04/** or
  docs/agent-runs/phase-05/**. The only additions are the three files above.
COMMANDS RUN: see "Commands and exit codes" (7 numbered commands with measured
  exit status, including one rejected sbt invocation and the successful re-run).
TEST RESULTS: `bash scripts/build/check.sh` PASS, exit 0, 904 tests
  (6 + 88 + 52 + 350 + 68 + 8 + 332), Failed 0, Errors 0,
  recorded_at=2026-11-01T02:37:53.094Z
  (spark evidence recorded_at=2026-11-01T02:34:26.688034460Z)
VALIDATION RESULTS: run phase04-widened-001 exit 0 and `PIPELINE status=OK`;
  DBLP 59/59 accepted, ORCID 5/5 accepted, OPENCITATIONS 1/1 accepted,
  **OPENALEX 5 rejected / 0 accepted (OPENALEX_UNSUPPORTED_TYPE)**,
  **CROSSREF 9 rejected / 0 accepted (CROSSREF_EMPTY_DOCUMENT)**;
  identifier-key 75 vs the 6-record baseline, identity-link 141 vs 11;
  both runs not completed: run 002 and determinism deferred, see "What was not run"
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks" - the headline risk is that the 75/141 coverage numbers are
  real but are NOT the widened-corpus coverage, because 34 real work records were
  rejected before the join
MANUAL ACTION REQUIRED: a routing decision by the orchestrator, and then a
  re-issue of this order - either (a) dataset-engineer re-emits the OpenAlex and
  Crossref payloads in the documented shapes, or (b) the orchestrator authorises
  a separate hadoop-engineer order to accept the two envelope shapes with
  failing-first tests. No AWS action, no EMR action, no cost gate involved
BLOCKED-ON OWNER: dataset-engineer (producer of the rejected payload shapes);
  alternative resolution path: hadoop-engineer under a new order
BLOCKED-ON EVIDENCE: OPENALEX_UNSUPPORTED_TYPE x5 and CROSSREF_EMPTY_DOCUMENT x9,
  preserved under
  target/phase-04-pipeline/phase04-widened-001/samples-2026-10-31-widened/external/{OPENALEX,CROSSREF}/phase04-widened-001/samples-2026-10-31-widened/rejects/ExternalNormalizeJob/schema-version=1.0.0/reason=<CODE>/part-*
  and summarised in raw/phase4-widened-counts.txt section 6
NEXT GATE: fixed inputs (or an authorised parser order) -> re-run P2 with both
  runs and the determinism diff -> then the H7 human gate approves the widened
  inputs for Phase 6
```

## What the order asked, and where it stopped

| Step | Outcome |
|---|---|
| 1. Stage the 21 approved files outside `datasets/` | **Done.** 21 files, sha256 recorded in the run log and in `raw/phase4-widened-counts.txt` |
| 2. Run the pipeline twice | **Half done.** `phase04-widened-001` ran (exit 0). `phase04-widened-002` not run: hard boundary |
| 3. Counters, output counts, identifier coverage, rejects, determinism | **Counters, output counts and coverage measured; determinism deferred** |
| 4. `bash scripts/build/check.sh` | **Done:** PASS, exit 0, `recorded_at=2026-11-01T02:37:53.094Z` |

## The reject that stopped the order

The order requires "0 rejects for DBLP, OpenAlex, ORCID, Crossref" and the run
boundary requires a stop with `BLOCKED-ON` if the driver rejects an input. Two
sources were rejected in full:

| Source | input | accepted | rejected | reason code | schema failure |
|---|---|---|---|---|---|
| DBLP | 59 | 59 | 0 | - | 0 |
| ORCID | 5 | 5 | 0 | - | 0 |
| OpenCitations | 1 | 1 | 0 | - | 0 |
| **OpenAlex** | **5** | **0** | **5** | **`OPENALEX_UNSUPPORTED_TYPE`** | 5 |
| **Crossref** | **9** | **0** | **9** | **`CROSSREF_EMPTY_DOCUMENT`** | 9 |

Both codes are in the `SchemaFailures` set of
`modules/hadoop/src/main/scala/dev/scholarchain/hadoop/job/RejectPolicy.scala`,
which is why `schemaFailure` equals `rejected` for those two jobs. Nothing was
silently dropped: the reject records are typed, counted and preserved on disk.

### Measured root cause — payload shape, not corrupt data

**OpenAlex.** The five `openalex-widened-<orcid>.json` files are paged search
envelopes:

```
{"meta": {...}, "results": [ <work> x5 ], "group_by": [...]}
```

Each file holds 5 real work records (25 in total) under `results`, and has no
top-level `type`. `ExternalNormalizeJob` hands one file to
`OpenAlexNormalizer.normalize` as one record, and `normalizeObject` calls
`JsonSupport.requireSupportedType(obj, SupportedTypes, ReasonCodes.OpenAlexUnsupportedType)`.
An envelope has no top-level `type`, so every file is rejected as
`OPENALEX_UNSUPPORTED_TYPE` and all 25 works are lost.

**Crossref.** The nine `crossref-widened-<doi-slug>.json` files are single-work
API responses:

```
{"status":"ok","message-type":"work","message":{ <work with DOI> }}
```

`CrossrefNormalizer.items` treats a `"message"` object as a list envelope and
reads `message["items"]`. A `"message-type": "work"` response has no `items`, so
`items()` returns an empty vector and `normalize` returns
`CROSSREF_EMPTY_DOCUMENT`. All 9 works are lost.
`datasets/schemas/crossref.md` documents exactly two shapes - an API *list*
envelope (`message.items[]`) and a public-data-file *bare* work object - and this
single-work envelope is neither. `datasets/schemas/openalex.md` documents the API
shape as one work record (the committed `openalex-work.json`), not a search
envelope.

Total real work records dropped before the identifier join: **25 + 9 = 34**.

## Identifier coverage (the number this precondition exists to move)

| Export | Widened run 001 | Phase 4 baseline | Delta |
|---|---|---|---|
| `export/entity=identifier-key/**` | **75** (DBLP 74 + OPENCITATIONS 1) | **6** | +69 (12.50x) |
| `export/entity=identity-link/**` | **141** (DBLP 130 + ORCID 10 + OPENCITATIONS 1) | **11** | +130 (12.82x) |

By scheme, `identifier-key` is `doi 60 + orcid 15`. The Phase 4 baseline was
`doi 1 + openalex 4 + orcid 1`, so the baseline's `openalex` stratum is **0** in
this run — precisely the stratum the widening was meant to grow, lost to the
`OPENALEX_UNSUPPORTED_TYPE` rejects.

These figures are real measurements of this run, but they are **not** valid P2
evidence and must not be quoted as the widened-corpus coverage: they were
produced after 34 real work records were dropped.

## Conflicts

`IdentifierJoinPrepJob` reported `conflict=6`. That counter counts **keys**, not
rows; 67 claim rows are flagged across those 6 keys. All six are ORCID keys that
one real person's ORCID claims from many DBLP records plus the ORCID researcher
record, e.g. `0000-0002-9669-5067` with 15 claims from 14 DBLP records. Phase 4
does not merge author mentions, so one ORCID legitimately maps to several
`entityId`s. These are shared identifiers, not contradicting values, and merging
them is Phase 5 work. Detail in `raw/phase4-widened-counts.txt` section 7.

## What was not run, and why

- **`phase04-widened-002` and the determinism check** (`diff -r` excluding
  `run-manifest.json`, per-`part-*` sha256) were not executed. A byte-identity
  proof over a tree that has lost 34 of its intended work records would not be
  evidence for the widened corpus. Run 001 is preserved unmodified so the check
  can be executed over the corrected inputs in one pass.
- **No code change was attempted.** `--synthetic-dblp`, `--max-records`, and any
  reshaping of the staged bytes were left unused, per the boundary.

## Commands and exit codes

```text
1. mkdir -p target/phase-06-input/... ; cp -p <21 approved files>            exit 0
2. sha256sum $(find target/phase-06-input -type f | sort)                    exit 0
3. sbt -batch 'hadoop/Test/runMain ...'                                     exit 1
   -> the installed sbt launcher rejects -batch ("Not a valid command: -");
      no run tree was created and no job started. Re-run as command 4.
4. sbt 'hadoop/Test/runMain dev.scholarchain.hadoop.cli.LocalPipelineMain
     --output-base /home/mngo/projects/ScholarChain/target/phase-04-pipeline
     --run-id phase04-widened-001 --snapshot-id samples-2026-10-31-widened
     --snapshot-date 2026-10-31 --retrieved-at 2026-11-01T02:14:48Z
     --transform-version phase-4/1
     --dblp /home/mngo/projects/ScholarChain/target/phase-06-input/dblp
     --openalex /home/mngo/projects/ScholarChain/target/phase-06-input/openalex
     --orcid /home/mngo/projects/ScholarChain/target/phase-06-input/orcid
     --crossref /home/mngo/projects/ScholarChain/target/phase-06-input/crossref
     --opencitations /home/mngo/projects/ScholarChain/target/phase-06-input/opencitations
     --reducers 2 --max-block-size 64 --max-author-team-size 100
     --max-pairs-per-work 50000'                                           exit 0
   -> PIPELINE status=OK maxTeamSize=6 largestPairExpansion=15
      largestBlockingGroup=33 reducers=2
5. reject inventory + export line counts + scheme breakdown (read-only)       exit 0
6. bash scripts/build/check.sh                                                exit 0
   -> PASS (sbt exit 0, recorded_at=2026-11-01T02:37:53.094Z)
```

## Assumptions

1. The 21 staged files are the approved input set of decisions.md H4/H5/H8 and
   are byte-identical to their `datasets/samples/raw/` sources; the sha256 of
   every staged file is recorded.
2. The `identifier-key` baseline is the **6** recorded in
   `docs/agent-runs/phase-04/phase-gate.md`; the `identity-link` baseline **11**
   is measured from the accepted run tree `phase04-local-005` because Phase 4 did
   not state it in the gate.
3. The reject reason codes are the literal codes in `contract/ReasonCodes`,
   read from the versioned reject directories the job wrote.
4. `--reducers 2` and the two blocking/team caps are the order's values and were
   used unchanged.
5. A run that the driver completes with rejects still exits 0 by design, so
   "exit 0 / `PIPELINE status=OK`" is not by itself an acceptance signal; the
   per-source reject counts are.

## Risks

1. **Coverage overstatement.** Reading 75/141 as "the widened corpus coverage"
   would be wrong: 34 real work records never entered the join. The correct
   statement is "75 identifier keys on the DBLP prefix alone".
2. **Silent re-scoping.** Re-running with reshaped files, a `--max-records` cap,
   or the synthetic fixture would produce a passing run that no longer measures
   the P1 bytes; the staged sha256 list exists to prevent that substitution.
3. **Log size.** `raw/phase4-widened-run-001.log` is 6.8 MB of plain text
   because the order names the `.log` path. Phase 4 stored its final gate log
   gzipped; the orchestrator may gzip this one at commit time without changing
   its content.
4. **Conflict reading.** `conflict=6` can be misread as 6 bad identifiers; it is
   6 ORCID keys with 67 claims, all explainable, all Phase 5 scope.
5. **Two-source blind spot.** Every conclusion in this report is about DBLP,
   ORCID and OpenCitations only. No OpenAlex or Crossref record reached the join,
   so nothing here says anything about cross-source identifier agreement — the
   quantity the widening exists to produce.

## What the orchestrator must decide

1. **Re-emit (preferred if the schema docs are the contract):**
   `dataset-engineer` re-issues P1 so that each OpenAlex file is one work object
   (or JSON Lines of work objects) and each Crossref file is a `work-list`
   envelope with `message.items[]` or a bare work object, in the same 21-file
   set. The bytes must still be observed data, not reshaped by hand.
2. **Accept the shapes (needs a code order):** a new `hadoop-engineer` order adds
   `results[]` expansion for OpenAlex and single-work-envelope support for
   Crossref, with a failing test first in
   `modules/hadoop/src/test/scala/**/normalize/**`, plus the schema notes in
   `datasets/schemas/**` updated by their owner.

Either path invalidates this run as P2 evidence and requires the order to be
re-issued for both runs and the determinism check. This report does not choose
between them; routing belongs to the orchestrator.
