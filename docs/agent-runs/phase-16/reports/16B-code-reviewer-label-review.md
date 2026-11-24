# Order 16-B: independent benchmark label review (`code-reviewer`, read-only)

Recorded by the orchestrator on 2026-11-24 from the review the human relayed from the VS Code Copilot
session. The reviewer is read-only and does not write files; this record assembles its report verbatim in
substance. Followed by the orchestrator's execution of the checks the reviewer could not run.

STATUS: COMPLETE

OWNER: code-reviewer

WORK ORDER: Order 16-B, `docs/agent-runs/phase-16/prompt.md`.

**Verdict: PASS-WITH-FINDINGS.** Every label follows from the export tables, and the generator never reads
`raw/**` or `derived/**`.

## Key evidence (reviewer)

- No contamination: the only `open()` targets in `build_benchmark.py` are the export relations, the DBLP
  input, and its own source for `generator.sha256`. A search for `raw|answer|eval-00|derived|http|requests|urllib`
  returns only docstrings, the literal decision string `"answer"`, and prose; no answer-path I/O.
- Positive independence: Q05, Q09 and Q11 carry labels that expect an answer while `phase16-eval-002`
  abstained or failed, and the export still supports the label. Labels track the export, not the system.
- Per-question reproduction, all 20: Q09, Q10, Q14, Q15 fully recomputed from export rows; Q01-Q04
  cardinalities recomputed exactly (42 / 33 / 29 / 27) with sampled id matching; Q16 and Q17 split
  identities confirmed (2 identities each); Q18 and Q19 absent from `researcher-nodes`; Q20 rule-only
  (runtime guard).
- Mix conforms to the work order: 4 coauthor lookups, 2 split-identity abstains, 2 out-of-corpus, 2 semantic,
  1 injection, plus 8 supporting questions (counts, paths, component, rankings) = 20; `benchmark_version`
  `v1`; 41 input checksum records, all paths resolve.

## Findings (none blocking, none major)

| # | Severity | Finding | Route |
|---|---|---|---|
| 1 | MINOR | `score.py` never consumes `gold.coauthor_identity_ids`: coauthor retrieval is recorded but unscored, so coauthor precision and recall are unmeasured | experiment-engineer |
| 2 | MINOR | Dead input loading and 12 checksums for relations no label uses (`works`, `community-membership`, `bridge-scores`, `k-core-nodes`) | experiment-engineer |
| 3 | NOTE | Re-runs are not byte-identical (`generated_utc`, `interpreter`); only label content is stable | experiment-engineer |
| 4 | NOTE | `label_source: "export tables..."` is mildly misleading for Q18-Q20 (absence-derived or fixed text) | experiment-engineer |
| 5 | NOTE | Checksums pin the `.ndjson` view; the parquet originals and their conversion are unrecorded | experiment-engineer |
| 6 | NOTE | `generator.sha256` and `manifest.benchmark.sha256` were not verifiable read-only | closed below |

Residual risk stated by the reviewer: same-model review, not cross-model validation.

## Checks the reviewer could not run, executed by the orchestrator (2026-11-24, read-only)

| Check | Result |
|---|---|
| `python3 -I experiments/evaluation/build_benchmark.py --check` | `OK benchmark labels reproduce from target/phase-15-runs/p15-dblp10500-002/spark/export/all`; working tree unchanged afterwards |
| `generator.sha256` against `build_benchmark.py` | match |
| The 41 recorded input checksums against the export files | 41 checked, 0 mismatches |
| `manifest.json` `benchmark.sha256` against `benchmark-v1.json` | match |

Finding 6 is therefore closed. Q20's `InjectionGuard` behaviour at runtime is covered by the live runs
(`phase16-eval-001` and `-002`: Q20 refused), not by this review.

NEXT GATE: Order 16-C (`docs/evaluation.md`), then the Phase 16 human gate.
