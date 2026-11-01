# Identifier-stratum label sheet — instructions for the human architect

This sheet is the **only** human input the Phase 6 precondition `P3` evaluation
needs. Nothing else has to be reviewed, and no label in it has been written by
an agent.

`identifier-stratum-label-sheet.tsv` holds 60 candidate pairs taken from the
`phase05-widened-001` run on the widened Phase 4 export. Every row is a pair the
policy could actually decide from identifiers, which is the stratum that was
empty under the Phase 5 export:

| Entity kind | Available (`identifier` feature `available = true`) | Rows in this sheet |
|---|---|---|
| `author` (`identifier-agreement`) | 1,356 of 1,469 | **40** (the cap) |
| `work` (`work-identifier-agreement`) | 75 of 75 | **20** (the cap) |

Rows are ordered by `(entity_kind asc, pair_id asc)` and were taken as the first
rows of that ordering after filtering on availability. There is no sampling
weight and no random source, so the sheet is reproducible from the command in
the run report.

## The three allowed labels

Fill `human_label` with exactly one of these three values:

| Value | Meaning |
|---|---|
| `SAME` | The two records describe one and the same real author (author row) or one and the same real work (work row), whatever the identifiers say. |
| `DIFFERENT` | The two records describe two different real authors or works, even if an identifier agrees. |
| `UNDECIDABLE` | The evidence in the row is not enough to decide, and you do not want to guess. |

`UNDECIDABLE` is a real answer, not a failure. It is counted separately and is
never treated as `DIFFERENT`. An ambiguous row you genuinely cannot resolve may
also be left blank; blank rows are excluded from the evaluation and reported as
unlabelled.

Write anything you want in `human_note` — a reason, a source you checked, a
caveat. It is free text and is never parsed. Leave it empty if there is nothing
to add.

## Column meanings

| Column | Meaning |
|---|---|
| `pair_id` | The stable pair key `lowerMemberId|higherMemberId`, identical to the key in `decided-pairs`. |
| `entity_kind` | `author` or `work`. |
| `record_a_id` / `record_b_id` | The two record ids, in the same order as the pair key. |
| `identifier_evidence` | The identifier evidence the matcher saw, per scheme, in the policy's authority order (author: `orcid`, `openalex`, `dblp`; work: `doi`, `arxiv`, `openalex`). Keys are shown in the normalised form the comparison used. `(agree)`, `(disagree)`, `(A absent)` and `(B absent)` say what the comparison found. |
| `policy_outcome` | The outcome `MatchPolicy.V1` produced: `ACCEPTED`, `REJECTED`, `UNRESOLVED` or `CONFLICT`. Recorded so a disagreement with your label is visible; it is **not** a hint and must not be copied into the label. |
| `policy_score` | The published score, six decimals. Same caveat: evidence, not a hint. |
| `human_label` | **Empty. Fill with `SAME`, `DIFFERENT` or `UNDECIDABLE`.** |
| `human_note` | **Empty. Optional free text.** |

## What the labels will be used for

Once the sheet is filled, the evaluation harness is re-run with the sheet as
its gold-label file. It reports precision, recall and the confusion matrix for
each entity kind on the identifier-bearing stratum, which is the one stratum the
Phase 5 gold set could not contain. This precondition exists to make that
measurement possible; it does not change the policy, the threshold, the weights
or adjudication.

## What this sheet is not

- It is not a relabelling of the Phase 5 gold set. `docs/agent-runs/phase-05/**`
  is untouched.
- No resolved outcome has been assumed. Where the policy says `CONFLICT`, that
  is `MatchPolicy.V1`'s claim, and a `SAME` label on such a row is a legitimate
  and useful finding.
- No agent wrote any `human_label` or `human_note` value in this file.
