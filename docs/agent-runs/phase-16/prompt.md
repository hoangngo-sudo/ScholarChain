# Phase 16 prompt

The work order for this phase is the assignment's Phase 16 work order ("evaluate data quality,
retrieval, answers, and the agentic factory"), `docs/assignment/README.md`, section "Phase 16", as
reduced in `docs/agent-runs/phase-16/HANDOFF.md` ("Phase 16 plan"). Human instruction in session
(2026-11-23): "Continue on phrase 16 and 17".

Two separate orders, two separate reports; the specialists do not invoke each other.

## Order 16-A — `experiment-engineer` (writes `experiments/evaluation/**` only)

1. **Benchmark v1** `experiments/evaluation/benchmark-v1.json`: about 20 questions over the 10.5k slice
   (`target/phase-15-runs/p15-dblp10500-002/`, the slice loaded into Neptune and S3 Vectors). Mix:
   coauthor lookups for single-identity researchers, at least two split-identity names that must
   abstain (e.g. "Tsung-Yi Ho"), at least two out-of-corpus names that must abstain, at least two
   topical/semantic questions, and at least one injection-shaped question that must be refused.
   **Relevance labels are derived deterministically from the export tables by a script you write
   (`build_benchmark.py`), never from the system's answers.** Record the input files and their
   SHA-256 checksums in the benchmark file. Version field `"benchmark_version": "v1"`.
2. **Scorer** `score.py`: Recall@K (K = 1, 5, 10), Precision@K where labels support it, MRR; nDCG only
   if graded labels exist (say so if not). Modes: graph-only, vector-only, fused. Use whatever the
   code actually supports; if a mode cannot be exercised separately through the live API or a local
   bounded harness, report it as **not measured** with the reason, do not simulate it.
3. **Live answer run** through the deployed API (base URL and token come from the human's shell:
   `SCHOLARCHAIN_BASE_URL`, `SCHOLARCHAIN_API_TOKEN`; never print the token). Stay under the 60/min rate
   limit. Save every raw response under `experiments/evaluation/raw/<run-id>/` before scoring. Score
   claim support rate, coauthor-edge and supporting-publication validity against the export tables,
   identifier and numerical accuracy, contradiction rate, abstention quality. If the API is
   unreachable, stop and return `BLOCKED-ON` (owner: human) with the exact error; do not fabricate.
4. **Derived tables, not conclusions**: `experiments/evaluation/derived/<run-id>/` with entity
   resolution (copy figures from `docs/agent-runs/phase-05/report.md` with citations, plus identity
   split counts from the 10.5k export), graph correctness (Spark invariants and a sampled provenance
   audit of ~20 edges), performance (from `experiments/elasticity/derived/**`, no new load runs),
   factory metrics counted by script from `docs/agent-runs/**` (BLOCKED-ON events, repairs per phase,
   reviewer findings by severity, hook denials recorded), reproducibility facts with pointers.
   A `regenerate.sh` that rebuilds every derived table from raw.
5. Manifest `experiments/evaluation/manifest.json` with commands, environment, timestamps, git SHA.
   Raw outputs are frozen (read-only) at the end. Failed runs are kept.
6. Run `bash scripts/build/check.sh` before reporting.

Must not: change production code to improve results; run load tests; write `docs/**`.

## Order 16-B — `code-reviewer` (read-only label review)

Independent check that benchmark labels follow from the export tables and not from answers.

## Order 16-C — `documentation-engineer` (after raw outputs are frozen)

`docs/evaluation.md`: methods, raw-result pointers, tables, uncertainty, threats to validity, missing
data, negative results. Measured facts and interpretation in separate sections.
