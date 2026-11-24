# Phase 16 evaluation (experiment-engineer)

Evaluation of data quality, retrieval, answers, performance and the agentic
factory over the 10.5k slice that Phase 15 loaded into Neptune and S3 Vectors.

## Independence rule

The benchmark questions and their relevance labels are derived by
`build_benchmark.py` from the export tables only. The script never calls the API,
so the data that answers a question is not produced by the same prompt that is
being evaluated. `--check` recomputes every label and fails on any difference
from `benchmark-v1.json`. The independent label review is Order 16-B
(`code-reviewer`, read-only).

## Files

| File | Role |
|---|---|
| `build_benchmark.py` | derives `benchmark-v1.json` from the export tables; `--check` proves reproducibility |
| `benchmark-v1.json` | 20 versioned questions with label source, rule and input checksums |
| `run_live.py` | runs the benchmark against the deployed API and freezes raw responses |
| `score.py` | scores a frozen raw run; writes `derived/<run-id>/` |
| `regenerate.sh` | rebuilds every derived table from raw; verifies labels first |
| `write_manifest.py` | writes `manifest.json` (commands, environment, timestamps, git SHA, checksums) |
| `freeze_raw.sh` | makes a raw run read-only |
| `derive/*.py` | the non-answer derived tables (entity resolution, graph, performance, factory, reproducibility) |

## Run order

```bash
# 1. labels
python3 -I experiments/evaluation/build_benchmark.py --check

# 2. live run (needs SCHOLARCHAIN_BASE_URL and SCHOLARCHAIN_API_TOKEN in the shell;
#    the token is never printed, logged or written)
python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-001 --discover

# 3. freeze and score
bash experiments/evaluation/freeze_raw.sh --run-id phase16-eval-001
bash experiments/evaluation/regenerate.sh --run-id phase16-eval-001
```

## What is measured, and what is not

- Retrieval: Recall@1/5/10, Precision@5/10 and MRR over the ordered evidence
  items the deployed workflow returned. `graph-only` is the workflow run whose
  response stages exclude `semantic`; `fused` is a run whose stages include it.
- **Vector-only retrieval is not measured.** The service exposes no vector-only
  route, the workflow always resolves identities and requires deterministic
  evidence, and no local adapter or vector export exists. Simulating it was
  forbidden by the work order.
- **nDCG is not computed.** The labels are binary; a graded measure would be
  invented.
- Answer quality: claim support against fetched evidence, numerical accuracy
  against export metrics, contradiction rate, identifier validity, supporting-
  work and path-edge validity against the export tables, and decision quality
  (answer / abstain / refuse) against the benchmark.
- Performance: copied from `experiments/elasticity/derived/**`; no new load.
- Factory: counted lexically from `docs/agent-runs/**`, with every matched line
  written to CSV so a count can be audited.

## Immutability

`raw/<run-id>/` is written once and made read-only. Failed requests stay in it.
`derived/<run-id>/` is disposable and reproducible from raw.
