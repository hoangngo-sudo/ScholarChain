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

## Order 16-D — `experiment-engineer` (rerun `phase16-eval-003`; writes `experiments/evaluation/**` only)

Added 2026-11-24 by the orchestrator after repairs 02, 02b and 02c
(`reports/16-repair-02-vector-filter.md`). The deployed service is task definition `:14`, image
`373c522`. Semantic retrieval now reaches synthesis: Q11 returned `verified` with a
`semantic-context` item at 2026-11-24 21:01 UTC. Base URL: the human gives the current task IP (it
changes on every task restart); token from `SCHOLARCHAIN_API_TOKEN`, never printed.

1. Run the same `benchmark-v1.json` (unchanged, do not relabel) as a new run `phase16-eval-003`.
   `phase16-eval-001` and `-002` stay untouched.
2. **Voyage limit:** the runtime embeds through Voyage directly at **3 requests per minute**, and a
   semantic explanation uses two embedding calls. Space the `/v1/query` calls so that no two queries
   that can embed are less than **45 s** apart (the simplest correct choice: 45 s between every
   query; evidence and explain fetches may stay at the normal pace). Add the option to `run_live.py`
   rather than editing the service. A 429 in a response's uncertainties is a recorded failure, not a
   reason to retry silently; record retries in the manifest if you add any.
3. Score with the unchanged `score.py`. Report vector-only and fused retrieval where the raw
   responses now let you measure them (the `semantic` stage and `semantic-context` items); report any
   mode still not separable through the API as **not measured**, with the reason.
4. Freeze the raw outputs, regenerate the derived tables, update `manifest.json`, append an
   eval-003 section to `RUN-REPORT.md` with the eval-002 → eval-003 comparison, and keep negative
   results.
5. Run `bash scripts/build/check.sh` before reporting.

Must not: change production code; relabel the benchmark; write `docs/**`. After this order,
`documentation-engineer` updates `docs/evaluation.md` (a short Order 16-E with the same rules as 16-C).

## Order 16-E — `documentation-engineer` (update `docs/evaluation.md` with eval-003)

Same rules as 16-C: cite raw and derived paths, keep measured facts (section 3) separate from
interpretation (section 9), invent nothing, keep negative results. Inputs: commit `351cd8e`,
`experiments/evaluation/RUN-REPORT.md` section 7, `derived/phase16-eval-003/**`,
`reports/16-repair-02-vector-filter.md`.

1. Add eval-003 beside eval-001 and eval-002 everywhere the report tabulates runs; eval-001/002 text
   stays, with eval-003 as the latest measurement.
2. Retrieval modes: fused is now measured (Q11, Q12); vector-only stays **not measured** with the
   reason from `retrieval-modes.json`. State the basis of the mode counts explicitly:
   `retrieval-modes.json` lists 9 no-retrieval questions, while the scored `no-retrieval` aggregate in
   `summary.json` covers 4 (the abstention questions are scored separately); say which is which.
3. Move "S3 Vectors Invalid filter" from open defects to repaired, citing repairs 02, 02b and 02c, and
   record the new facts: the Voyage 3-requests-per-minute limit and the 45 s query spacing; the
   community index refused by design (only `researcher-profile-v1` is queryable); the profiles of the
   10.5k DBLP slice carry no topics or institutions, so a semantic answer can describe only what the
   profile records.
4. Keep as open: Q13 component abstention, the malformed model output (now Q12), the 43 unscored
   numeric claims, coauthor gold lists not scored (16-B finding 1), one run per question.
5. Section 11 discrepancies: add any you find between `RUN-REPORT.md` section 7 and the derived tables;
   do not edit `RUN-REPORT.md`.

Must not: write outside `docs/**` (and not `docs/agent-runs/**`, `docs/incidents/**`); run the service.
