# Phase 6 precondition gate (H7) — widened inputs

> **DRAFT — decisions recorded, signature and commit hash left blank for the
> human architect.** This file was prepared by the orchestrator. The decision
> statements below are recorded from the human architect's in-session answers on
> 2026-11-01; the signature and accepted commit hash are deliberately empty and
> must be filled by hand. No agent may sign this gate.

## Decision

- Human of record: Minh Ngo
- Date of decision: 2026-11-01
- Human decision: **APPROVED** for the widened inputs as the Phase 6 basis
- Signature / initials: MN
- Accepted commit hash: (fill after commit)

## Decisions required by the review

| ID | Question | Human decision (verbatim selection) |
|---|---|---|
| M1 | Definitional metric | **"Ratify: it is definitional, never matcher quality."** |
| M2 | Gold-file provenance | **"Do not waive — treat the gold file as non-compliant."** |
| M3 | Request budget and caps | **"Ratify the budget and keep the unspent range authorisation."** |
| M4 | Determinism criterion | **"Approve 'identical after run-id normalisation' as the criterion."** |
| H7 | Widened inputs | **"Approve the widened inputs as the Phase 6 basis."** |

## What is being accepted

The Phase 6 precondition chain, recorded under
`docs/agent-runs/phase-06/preconditions/`. It is **not** a re-opening of the
signed Phase 4 (`6506a7a`) or Phase 5 (`5ad3e73`) gate; those records are
unmodified and their approvals are **not** claimed to cover this data.

| Order | Owner | Result |
|---|---|---|
| P1 / P1b | `dataset-engineer` | 41 observed files / 238,260 B: 59 real DBLP records, 25 OpenAlex works, 10 Crossref work-lists, 5 ORCID persons, 1 OpenCitations record |
| P2 | `hadoop-engineer` | Phase 4 re-run `phase04-widened-002/003`: 0 rejects, `identifier-key` 245 (baseline 6), `identity-link` 584 (baseline 11) |
| P3 | `entity-resolution-engineer` | Phase 5 re-run `phase05-widened-001/002`: 1,544 pairs, 396 accepted, 0 rejected, 673 conflict, 20 clusters |
| P4 | `entity-resolution-engineer` | 250-row identifier-stratum evaluation, **non-compliant as a gold set under M2** |
| Review | `code-reviewer` | round 1 REQUEST CHANGES (B1, B2, M1-M5, m1-m7, n1-n5); corrections 01/02 applied; final **APPROVE WITH CONDITIONS** |

## Consequences of M2 (no waiver)

The human declined to waive the `GoldSet` "manually reviewed" assumption.
Therefore:

1. `target/phase-05-er/phase05-widened-001/evaluation/metrics.json` and
   `raw/metrics-widened.json` are **not** a valid gold-set evaluation.
2. The `1.0/1.0` figure may be cited only as a definitional consistency
   identity (M1) and must be labelled **non-compliant**, never as precision,
   recall or matcher quality.
3. The Phase 5 population recall interval `[0.003771, 1.000000]` stands and is
   not replaced or narrowed.
4. Work precision and recall remain **undefined**.
5. The evidence actually carried forward is the coverage result: 245 identifier
   keys, `identifier-agreement` available on 1,356/1,469 author pairs (1,005
   both-sided, 68.4%), positive on 386, plus 75 conflicting work pairs.

## M3 consequence

The 50-request budget (25 OpenAlex + 25 Crossref, 0 DBLP, 0 ORCID) and the cap
accounting in `datasets/checksums/integrity-policy.md` are ratified. The unspent
bounded DBLP range authorisation recorded in `decisions.md` Correction 1
**remains available** for a future re-run; it is not spent and does not expire.

## Conditions carried into the Phase 6 work order

The nine residual risks in `review-findings-code-reviewer.md` must appear in the
Phase 6 work order (numbered **RR1-RR9** to avoid collision with the repair-order
labels):

- RR1 scale: 41 files / 238,260 B, not a snapshot; EMR deferred (H2);
- RR2 DBLP is the first 1,048,576 gzip bytes of a daily-rebuilt object; the
  durable artefact is `dblp-widened-2026-10-31.xml` (sha256 `fd93e58a...`);
- RR3 identity coverage and one-sided identifiers scored 0.0 by design;
- RR4 work identity: 75 conflict, 0 accepted, work metrics undefined;
- RR5 the 1.0/1.0 is definitional and non-compliant; the Phase 5 recall interval
  stands;
- RR6 labels are rule-applied and non-compliant under M2;
- RR7 Phase 4 `CONFLICT_RECORDS=26` (key multiplicity) is not Phase 5
  `CONFLICT=673` (same-scheme disagreement);
- RR8 OpenAlex contributes volume, not quality;
- RR9 the synthetic DBLP fixture remains and is never counted.

## Evidence index

`docs/agent-runs/phase-06/preconditions/`: `decisions.md`, all work orders, all
reports, `correction-01/02-*`, `review-findings-code-reviewer.md`,
`raw/change-inventory.txt`, `raw/LOG-INDEX.md`, `gold-set/*`, and the raw run logs.
