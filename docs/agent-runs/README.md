# Phase evidence records

This directory is the human-owned evidence record for ScholarChain assignment
phases. It is not an implementation area. Agents may assemble their final
reports here only when a work order directs it; no implementation agent may
rewrite a human decision, a signed gate, a failed probe, or a commit hash.

## What is stored

Each phase record is evidence, not narrative. Store:

1. the human-provided work order,
2. the responsible agent's final report,
3. deterministic command output,
4. review findings,
5. repair records,
6. the human decision and gate signature,
7. the accepted commit hash,
8. probe results and before/after fixture hashes where applicable.

Do **not** store hidden model reasoning, private chain-of-thought, provider
logs, transcripts, credential values, or populated environment files. Store
commands, exit status, observable output, and decisions.

## Phase directory naming

- Use `phase-NN` with a zero-padded, two-digit phase number: `phase-00`,
  `phase-01`, …, `phase-17`.
- A phase with multiple separate work orders uses subdirectories named by the
  work-order owner and short slug, for example
  `phase-03/dataset-engineer-manifest/`.
- A repair round uses a new `repair-01-<owner>/` directory or a new
  `repair-01-<owner>.md` file. Never overwrite the original failed record.
- A repeated probe or rerun uses `run-02-<date>.md`. Never overwrite `run-01`.

## Required files per work order

| File | Author | Content |
|---|---|---|
| `work-order.md` | Human or orchestrator from human intent | Exact instructions, inputs, outputs, constraints, acceptance tests |
| `final-report.md` | Responsible agent | The 14-field report contract, including `STATUS`, evidence, risks, and `NEXT GATE` |
| `command-output.txt` | Responsible agent or orchestrator | Raw deterministic command output with exit codes; no edited success claims |
| `review-findings.md` | `code-reviewer` or named reviewer | Severity-ranked findings with file and line references; read-only verdict |
| `repair-record.md` | Repairing owner | Finding addressed, change, validation, and remaining risk |
| `human-gate.md` | Human architect | Human-authored decision, signature, date, accepted commit hash, and conditions |
| `commit.txt` | Human or orchestrator | Accepted commit hash and subject |
| `probes/` | Human-authorized operator | Probe stimulus, observed decision, exit status, and before/after fixture hashes |

A file that is not applicable is recorded as `N/A` with a reason. An absent file
is not evidence.

## Overwrite rules

The following are append-only or immutable after signature:

- `human-gate.md` and any human decision record,
- failed probe records and failed command output,
- recorded commit hashes,
- review findings that led to a repair.

Corrections are new records with a new run or repair identifier. They never
replace the original. The orchestrator may assemble a phase summary, but it may
not edit the underlying evidence.

## Human decisions

Human decisions are human-authored. An agent may prepare a draft gate template or
paste a decision the human has already stated, but it may not approve its own
work, invent a signature, set a ratification date, or record a commit hash the
human did not accept. Ratification requires the human's explicit statement and a
fresh session before the change is effective.

## Current phase index

| Phase | Directory | Status |
|---|---|---|
| 0 | `phase-00/` | RATIFIED by Minh Ngo, 2026-10-19; commit `246d6642e6cbfc5418abcfb3812436819f4ea26a` |
| 1 | `phase-01/` | RATIFIED by Minh Ngo, 2026-10-22; commit `0d0c115effaa252b194c2559a969197e69b1d34a`; six post-ratification probes PASS 2026-10-23 (`probes/`); live hook enforcement UNVERIFIED |
