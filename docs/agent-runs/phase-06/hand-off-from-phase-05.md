# Phase 5 → Phase 6 hand-off

Prepared by the orchestrator, 2026-10-29. This is **not** the Phase 6 work order and **not** a
ratification record: it is the set of measured constraints Phase 6 must plan around, so that Spark is not
built on an unexamined input. It records no decision.

## What Phase 6 inherits

| Artefact | Location | Size |
|---|---|---|
| Decided pairs | `target/phase-05-er/phase05-local-001/decided-pairs/part-00000.jsonl` | 11,436 (11,103 author, 333 work) |
| Identity clusters | `target/phase-05-er/phase05-local-001/identity-cluster/part-00000.jsonl` | **9**, none conflicted |
| Match decisions, partitioned by kind and outcome | `target/phase-05-er/phase05-local-001/match-decision/entity=<kind>/outcome=<OUTCOME>/` | as above |
| Input snapshot | `samples-2026-10-24`, export digest `49c78804e0c72d38…` | 25 files, 0 rejected |
| Evaluation | `docs/agent-runs/phase-05/raw/metrics.json` | `status: "OK"` |
| Phase 5 report | `docs/agent-runs/phase-05/report.md` | seven report items, error analysis, sensitivity |

## The constraint Phase 6 must plan around

Identity resolution merged **9 of 11,103 author pairs** (0.135% coverage) and **0 of 333 work pairs**. The
matcher is precision-complete — 9 accepted, 9 correct, no false positive exists — and recall-unidentified:
the recall interval is `[0.003771, 1.000000]`.

That is not a Phase 5 defect; it is a property of the snapshot, measured:

| Fact | Value |
|---|---|
| Author pairs where `identifier-agreement` is available | **9 / 11,103** (0.08%) |
| Author pairs where it is *positive* | **0** |
| Published author weight tied to features that are never available | `0.39` of `0.90` (43.3%) |
| Distinct work titles / titles present in more than one source | 202 / **0** |
| Author pairs the human could not decide at all | **111** (32.6% of author rows) |

The snapshot carries no author identifiers, so nothing in the evidence can separate "one person, two
papers" from "two people who share a name". Phase 4's DBLP sample is 201 articles without author keys.

## What that means for the graph

**Every graph metric is computed per record, not per person.** Distinct-coauthor count, team size, degree,
connected components, communities, bridge scores and k-core are all evaluated over author nodes that the
resolver declined to merge. With 9 merges out of 11,103 candidate pairs, the same researcher appearing in
two sources is counted twice.

If Phase 6 reports "the ten researchers with the broadest coauthorship networks", that number is really
"the ten author records", and team sizes are inflated by every unresolved duplicate. Either say so in every
report, or fix the input.

Concretely: a statement of the form "researcher X has N distinct coauthors" is only defensible if it
carries the coverage caveat (0.135%) or the graph was built after the dataset scope widened.

## Decide this before the Spark work order is written

| Option | What it costs | What it buys |
|---|---|---|
| **(a) Widen the dataset scope** so author identifiers exist — DBLP author keys, OpenAlex author ids, ORCID — then re-run Phase 4 and Phase 5 | a Phase 4 data change plus a Phase 5 re-run and re-label | the `identifier-agreement` path (0.30 of published author weight) starts firing; identity resolution becomes effective; work identity becomes measurable because cross-source duplicate works start to exist |
| **(b) Accept the unmerged graph** | nothing now | Spark work proceeds, but every metric must be labelled record-level, with the measured 0.135% coverage as its caveat |

Option (a) is the only route that fixes both Phase 5's identifier path and Phase 6's input. Option (b) is
defensible only if the caveat is carried into the graph reports rather than dropped.

## What Phase 6 must not do

- **Must not re-derive identity by string equality.** A literal author-string join reintroduces exactly the
  error Phase 5 exists to prevent, and the recall interval shows how much of that error Phase 5 cannot
  measure.
- **Must not lower the ER accept threshold to make the graph look better.** Pairs scoring in `0.51–0.86`
  are the 111 undecidable ones; moving the threshold from `0.86` to `0.70` would add 80 accepts whose
  correctness is unlabellable, so the change is unmeasurable in both directions (report §8).
- **Must drop self-pairs created by identity resolution** (`README.md` line 1274), as the Phase 6 order
  requires.
- **Must not treat the 6 `CONFLICT` pairs as mergeable.** They are the Lowry 1951 coauthors seen from two
  sources with disagreeing OpenAlex ids; the conflict guard holds them apart deliberately.

## Evidence to cite in the Phase 6 work order

- `docs/agent-runs/phase-05/report.md` §4 (confusion matrices), §5 (coverage and unresolved rate), §8
  (threshold sensitivity), §9 (what the evidence supports).
- `docs/agent-runs/phase-05/phase-gate.md` limitations 7, 15, 17 and 18.
- `docs/agent-runs/phase-05/raw/metrics.json` and `raw/run-manifest.json` for the exact numbers and the
  input digest.
