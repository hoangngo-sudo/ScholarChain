# Phase 4 wire fixtures

These files are **copied byte-for-byte** from the accepted Phase 4 run and exist to prove that the
entity-resolution input adapter reads the real export contract rather than a hand-written
approximation of it.

- Source run directory: `target/phase-04-pipeline/phase04-local-005/samples-2026-10-24/export/`
  (run `phase04-local-005`, snapshot `samples-2026-10-24`)
- Source snapshot checksums: `datasets/checksums/samples.sha256`, recorded for that run in
  `docs/agent-runs/phase-04/raw/pipeline-inputs.sha256`
- Transformation performed: selection only. No field was edited, reordered or reformatted; each
  line below is the exact source line, copied with its trailing newline.
- Adapter under test: `dev.scholarchain.entityresolution.input.Phase4Wire` and
  `dev.scholarchain.entityresolution.input.Phase4Reader`

## `*.jsonl` — one line per record

| File | Source | Line |
|---|---|---|
| `block-member.jsonl` | `entity=block-member/source=CROSSREF/part-r-00000` | 1 |
| `block-member.jsonl` | `entity=block-member/source=DBLP/part-r-00000` | 1 |
| `block-member.jsonl` | `entity=block-member/source=OPENALEX/part-r-00000` | 1 |
| `block-member.jsonl` | `entity=block-member/source=CROSSREF/part-r-00000` | 12 |
| `block-member.jsonl` | `entity=block-member/source=DBLP/part-r-00000` | 11 |
| `match-candidate.jsonl` | `entity=match-candidate/source=CROSSREF/part-r-00001` | 1 |
| `match-candidate.jsonl` | `entity=match-candidate/source=OPENALEX/part-r-00000` | 2 |
| `match-candidate.jsonl` | `entity=match-candidate/source=CROSSREF/part-r-00000` | 1 |
| `identity-link.jsonl` | `entity=identity-link/source=CROSSREF/part-r-00000` | 1 |
| `identity-link.jsonl` | `entity=identity-link/source=OPENALEX/part-r-00000` | 1 |
| `identifier-key.jsonl` | `entity=identifier-key/source=CROSSREF/part-r-00000` | 1 |
| `identifier-key.jsonl` | `entity=identifier-key/source=OPENALEX/part-r-00000` | 1 |

The first three `block-member` lines are author members from three different catalogues; the last
two are work members. The first two `match-candidate` lines are the **same pair** seen through two
different blocks, which is what the de-duplication test asserts.

## `phase-4-export/` — a miniature export tree

The first 30 lines of each entity/source partition, in the same `entity=<type>/source=<CODE>/part-*`
layout as the real tree, so `Phase4Reader.read` is exercised against real directory structure and
real record content rather than against a synthetic layout.
