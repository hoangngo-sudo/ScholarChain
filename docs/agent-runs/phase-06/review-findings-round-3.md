# Phase 6 review findings — round 3 (S3 metrics, S4 components)

Reviewer: `code-reviewer` (read-only). Recorded by the orchestrator from the
reviewer's returned report; no finding added, removed or re-worded.

Scope: **S3** (researcher metrics), **S4** (connected components), and the S4
build-gate evidence defect. Rounds 1-2 are preserved unchanged in
`review-findings.md` and `review-findings-round-2.md`.

Model disclosure (reviewer's own): separate session and context, same
`deepseek-flash` family — **not** cross-model validation.

## Verdict

**APPROVE WITH CONDITIONS.** No blocking and no major **implementation** defect.
The two MAJOR findings were evidence claims: S3's raw gate section was a literal
placeholder, and S4's report printed a gate PASS line for a gate the owning agent
never ran.

## Findings and disposition

| ID | Severity | Finding | Owner | Status |
|---|---|---|---|---|
| MAJOR-1 | MAJOR | `raw/S3-command-output.txt` contained `GATE_PLACEHOLDER`; `reports/S3-spark-engineer.md` printed `recorded_at=...` while claiming the PASS line was recorded in the raw file | `spark-engineer` | **Closed (E1)** — placeholder replaced with the verbatim block from `target/phase-06-spark/s3-local-001/S3-check-output.log` (390,895 lines, PASS `2026-11-01T23:53:07.725Z`, `Passed: Total 53`, `unit=6`, 0 `[error]`); erratum prepended |
| MAJOR-2 | MAJOR | `reports/S4-spark-engineer.md` printed `PASS (… recorded_at=...)` for a gate the agent never ran; `raw/S4-command-output.txt` had no gate section | `spark-engineer` | **Closed (E2)** — erratum states the agent did not run the gate and cites orchestrator run-02 (`exit 0`, 392,405 lines, 0 `[error]`, sha256 `7e1d0a13…7f9c`, markers `01:17:26.944Z` → `01:27:22.251Z`, `Passed: Total 72`); raw now points at `S4-gate-run-02-command-output.txt` |
| MINOR-1 | MINOR | "Different measurement over a different frame" is false for several counter identities; some checks re-run the same derivation | `spark-engineer` | **Closed (E4)** — every identity in `ResearcherMetricsCounters` (7) and `ComponentCounters` (9) now labelled (a) complementary partition / (b) theorem-derived / (c) independent; **no identity is class (c)**; the checks that re-run the derivation are named with what they can and cannot catch |
| MINOR-2 | MINOR | S3 collects every max-attaining `workId` per node before slicing — the M3 hazard, narrower | `spark-engineer` | **Closed (E5)** — disclosed in S3 §12 and S4 §8; fix owned by S11, verified S12 |
| MINOR-3 | MINOR | Checkpoints are written per round and never deleted | `spark-engineer` / orchestrator | **Deferred (E7)** — S12 must record checkpoint volume and state that nothing is deleted |
| MINOR-4 | MINOR | S4 claims files were edited after S3 with no order recording it | `spark-engineer` + orchestrator | **Closed (E6)** — only nine `modules/spark/src/**` files changed after S3 closed out, all S4's (seven `components/` sources, `ConnectedComponentsBuilderSpec`, `CoauthorshipFixture`); no file has unknown provenance |
| MINOR-5 | MINOR | S4 described the coverage block as carrying recorded Phase 5 figures; the built block carries fixture figures | `spark-engineer` | **Closed** — correction section distinguishes recorded figures (`IdentityCoverage.PhaseFiveWidened`) from synthetic fixture figures |
| NIT-1 | NIT | Caveat sentence omitted "26.9%" verbatim | `spark-engineer` | **Closed** — mandated phrase now in the string, interpolated from `IdentityCoverage` |
| NIT-2 | NIT | Non-convergence throw, `diameter + 1` boundary, window-mismatch guard, most of the 29 component checks never shown firing | `spark-engineer` | Open, non-blocking; record as a test gap |
| NIT-3 | NIT | S4 report had no report-contract block | `spark-engineer` | **Closed** — contract block appended |
| E3 | — | Orchestrator capture attribution wrong: the `01:08:22.800Z` PASS is in `s4-local-001/S4-check-output.log:392034`, and `01:17:26.944Z` in `s4-gate-run-01/full-console.log:389469` | orchestrator | **Closed** — correction appended to `raw/S4-orchestrator-verification.txt` §7; three runs exist, all PASS, run-02 is the judged evidence |

## What the review confirmed

- **C1** is implemented in both orders: metrics and components read
  `tables.researcherNodes`; `tables.researchers` appears only in scaladoc; the S3
  two-scope mechanism cannot produce a mixed number (two columns per metric,
  `MetricColumns.column` throws for an unnamed scope, provisional rows are `null`
  and `resolvedOnlyApplicable` says so); the coverage block travels with the output.
- **Metric sources are right**: $P_r$, $T_r$, $A_r$, $M_r$ and the $M_r$ work ids
  from the node-work fact frame; $C_r$, $W_r$ from S2's edge table; hand values
  recompute.
- **Scope independence in S4 is genuine**: two `computeScope` calls, own node
  population and own edge filter; the provisional-bridge fixture diverges as
  designed. Caveat recorded: the divergence needs an export shape a valid pipeline
  should not produce, so it demonstrates the logic rather than a realisable outcome.
- **Component ids are deterministic**: least-fixpoint minimum over a monotone
  propagation, independent of partition count and iteration order, no ties, with a
  measured zero-change termination test that throws at `maxIterations`.
- **No driver collection** in either order; every read is a reducing action; the
  checkpoint is configured per scope.
- **Constraints held**: Scala 2.12.21 only, no new dependency, no module-graph
  change (run-02 `validateModuleGraph` unchanged), no Phase 4/5 record touched, no
  matcher-quality figure, and no claim that provisional nodes are verified distinct
  researchers.
- **C2 and n3 remain visibly due at S11/S12.**

## Test coverage at approval time

- S3: 13 new tests (window-specific hand values, `M_r` cap, determinism,
  provisional-null vs resolved-zero, corrupted-row and corrupted-counter firing).
- S4: 19 new tests (component ids/sizes/composition in both scopes, isolated nodes,
  provisional bridge, duplicate edges, empty graph, partition-count independence,
  ordering and tie-break, config refusal).
- Suite total **72** on Scala 2.12.21, gate `PASS` at `2026-11-02T01:56:38.133Z`
  after the E4/E5 comment corrections.

## Conditions still open for later orders

- **C1 at S12**: the run report must carry both scopes and the coverage caveat.
- **C2 at S11/S12**: bounded evidence top-k, per-work giant-team cap with a counter
  applied after provisional mapping, and verification of the cap's effect on
  provisional edges.
- **E5 follow-through**: S3's per-node max-work-id collection is part of the S11
  bounded top-k work.
- **E7 at S12**: checkpoint volume and retention.
- **n3 at S12**: `P_r`/`T_r`/`W_r`/`jointPublicationCount` count work records, so one
  publication supplied by two sources counts twice.
- **NIT-2**: component/`metrics` negative-path tests remain a gap.
