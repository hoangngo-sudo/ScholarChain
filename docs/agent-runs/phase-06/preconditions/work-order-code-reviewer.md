# Work order — Phase 6 precondition review (code-reviewer, read-only)

Owner: `code-reviewer`. Read-only: no write, edit, execute, terminal, MCP or
delegation. Report findings and a verdict; repairs route to the owning agent.

## What is under review

The Phase 6 precondition that widened the corpus before any Spark work:

| Order | Owner | Artifact |
|---|---|---|
| P1 / P1b | `dataset-engineer` | bounded observed corpus under `datasets/**` and its provenance |
| P2 | `hadoop-engineer` | Phase 4 re-run on the widened corpus |
| P3 / P4 | `entity-resolution-engineer` | Phase 5 re-run, H9 labels, evaluation |

Start with `docs/agent-runs/phase-06/preconditions/decisions.md`, then
`raw/change-inventory.txt`, then the work orders and reports in the same
directory.

## Read these files

Evidence:

- `decisions.md`, every `work-order-*.md`, every `report-*.md`;
- `raw/phase4-widened-counts-02.txt`, `raw/er-widened-counts.txt`,
  `raw/gold-set-summary.txt`, `raw/metrics-widened.json`;
- `raw/change-inventory.txt` (orchestrator inventory, including `git status`).

Dataset artifacts:

- `datasets/scripts/fetch_widened_corpus.py`,
  `datasets/scripts/fetch_parser_shape_corpus.py`;
- `datasets/dataset-manifest.yaml`, `datasets/samples/README.md`,
  `datasets/checksums/samples.sha256`,
  `datasets/checksums/integrity-policy.md`;
- the 41 widened sample files under `datasets/samples/raw/`;
- `datasets/scripts/fetch_sample.sh` (must be unchanged in behaviour).

Contracts the inputs must satisfy:

- `modules/hadoop/src/main/scala/dev/scholarchain/hadoop/job/ExternalNormalizeJob.scala`
  (OpenAlex and Crossref are JSON Lines; ORCID and OpenCitations are whole-file);
- `modules/hadoop/src/main/scala/dev/scholarchain/hadoop/normalize/CrossrefNormalizer.scala`
  (`message.items` or a bare work);
- `modules/hadoop/src/main/scala/dev/scholarchain/hadoop/normalize/OpenAlexNormalizer.scala`
  (bare work, supported `type`);
- `modules/entity-resolution/src/main/scala/dev/scholarchain/entityresolution/eval/GoldSet.scala`
  (seven columns, 200-label floor, no synthetic labels).

## Questions the review must answer

1. Does every new sample carry source, retrieval date, licence, byte size,
   sha256 and evidence class, and do the manifest, README and checksum file
   agree with each other and with the bytes on disk?
2. Is the DBLP route exactly the authorised one: one fixed `Range` request,
   documented exception, `fetch_sample.sh` untouched, no corpus download, and a
   clear statement that the upstream dump is mutable?
3. Do the external inputs match the documented Phase 4 shapes, and is the
   correction from the rejected envelopes (`OPENALEX_UNSUPPORTED_TYPE`,
   `CROSSREF_EMPTY_DOCUMENT`) fully explained?
4. Did the Phase 4 re-run ingest only observed data (no synthetic record, no old
   samples), with 0 rejects, and is the determinism claim accurate given the
   run-id normalisation?
5. Was `MatchPolicy.V1` frozen (threshold, weights, adjudication) and are the
   identifier-agreement availability/positive counts consistent with the raw
   counts file?
6. Were the H9 labels applied exactly as the rule states, with no invented
   `UNDECIDABLE` rows and no row absent without explanation?
7. Is the metric caveat accurate: identifier-boundary consistency, not
   population precision/recall; work metrics undefined; Phase 5 recall interval
   not replaced?
8. What must the Phase 6 Spark work order carry as caveats, and is anything in
   this precondition unsafe to build on?

## Output

Append your findings to the report contract. Do not write files. Return, in your
final message:

```text
STATUS: APPROVE | APPROVE WITH CONDITIONS | REQUEST CHANGES
OWNER: code-reviewer
SCOPE REVIEWED:
FINDINGS: (severity-ranked: blocking | major | minor | nit, each with file:line
           and defect | risk | question)
CONDITIONS:
RESIDUAL RISKS:
REVIEW INDEPENDENCE: same-family (deepseek-flash) review, not cross-model
                     validation; shared blind spots possible
NEXT GATE: H7 human gate on the widened inputs
```
