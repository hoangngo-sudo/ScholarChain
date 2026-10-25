# Phase 3 independent review record

Reviewer: `code-reviewer` — read-only, no write/edit/execute/terminal/MCP or
delegation tool. Two rounds, each in a separate context. Both rounds used
`deepseek-flash` (DeepSeek V4.1 Flash), the same family as every implementation
role. **This is not cross-model validation**; shared blind spots are possible and
are disclosed below.

## Round 1 — VERDICT: APPROVE WITH CONDITIONS

Reviewed the Phase 3 artifacts and the archived logs (read-only; the reviewer did
not execute anything). Gate table: 6 PASS, 2 PARTIAL (dataset claim provenance;
configuration literals), 2 PASS with caveats; ownership PASS; cross-build source
compatibility PASS.

| ID | Severity | Finding | Owner |
|---|---|---|---|
| F-01 | MAJOR | `datasets/README.md` missing although Order C requires it | `dataset-engineer` |
| F-02 | MINOR | Policy threshold literals duplicated in `ConfigKeys.scala` (`documentedFileDefault`) while the resource is authoritative; no test bound them | `domain-engineer` |
| F-03 | MINOR | Two observed claims (OpenAlex works-only ~615 GB; four earlier ORCID file DOIs) absent from the verified-facts appendix | `dataset-engineer` / orchestrator appendix |
| F-04 | MINOR | `samples/README.md` described Crossref as "CC0 or equivalent" | `dataset-engineer` |
| F-05 | MINOR | "six raw files" vs five generator sources | `dataset-engineer` |
| F-06 | MINOR | DBLP licence obligation said "DOI of the licence page" | `dataset-engineer` |
| F-07 | MINOR | OpenCitations `raw_prefix` joined two prefixes in one scalar | `dataset-engineer` |
| F-08 | MINOR | Public throwing `decode`; `MalformedJson` embedded the uPickle message | `domain-engineer` |
| F-09 | MINOR | `featureMap` error selection non-deterministic across several invalid features | `domain-engineer` |
| F-10 | MINOR | Identifier note claimed ORCID check-digit verification in `core` that does not exist | `dataset-engineer` (note) |
| F-11 | MINOR | Evidence bundle (validation.txt, reports, gates) not yet assembled | orchestrator/human |

Round 1 also recorded 7 open questions for the human (gate status of
`datasets/README.md`; acceptability of self-reported network observations;
whether `ConfigKeys` defaults should exist at all; ORCID check-digit scope;
construction-time canonicalisation strength; missing evidence files; whether
citation-edge counts are intended to reach the graph-edge target). All were
resolved by repair or by explicit clarification except the ones listed below as
conditions.

## Round 2 — VERDICT: APPROVE

10/10 re-verified items PASS, no new findings.

| # | Item | Result | Evidence |
|---|---|---|---|
| 1 | `datasets/README.md` exists and covers validation, bounded fetch, regeneration seed, labelling, no-snapshot rule, escalation | PASS | `datasets/README.md:22-27,40-53,74,80-95,97,108-121` |
| 2 | No policy literals or `documentedFileDefault` in config code; defaults bound to the resource | PASS | `ConfigKeys.scala` grep clean; `ConfigLoaderSpec.scala:392-454` |
| 3 | No public throwing decode; malformed detail cannot echo payload | PASS | `JsonCodecs.scala:36-57,79-81`; sentinel test `JsonWireContractSpec.scala:506-527` |
| 4 | Deterministic feature-error ordering with stability test | PASS | `Validators.scala:852-876`; `ValidationSpec.scala:212-240` |
| 5 | Crossref not called CC0; five generator sources named | PASS | `samples/README.md:53-58,75` |
| 6 | DBLP licence identified by URL | PASS | `licenses/dblp.md:58-60` |
| 7 | OpenCitations prefix is a two-item `${RAW_BUCKET}` list | PASS | `dataset-manifest.yaml:431-433` |
| 8 | ORCID check digit explicitly not implemented in Phase 3 | PASS | `identifier-normalisation.md:49` |
| 9 | Quantitative claims attributed to the work-order appendix with access date | PASS | `dataset-manifest.yaml:167-168,211,242,295` |
| 10 | Logs: check 0; 88 unit + 52 contract, 0 failed on both lines; dataset 27/27; dry run 0 bytes | PASS | `raw/exit-codes.txt`, `raw/core-tests-*.log`, `raw/dataset-validate.log`, `raw/dataset-fetch-dryrun.log` |

### Conditions the reviewer attached to the human gate

1. The archived logs predate no edit: the newest source mtime is
   `2026-10-24 19:06:03`, the markers and `raw/sbt-check.log` are
   `19:08:09`. The orchestrator additionally applied the gate's own freshness
   criterion (`git ls-files --cached --others --exclude-standard` over
   `build.sbt project modules tests datasets infra experiments src`, filtered by
   `-newer .github/.last-test-run`) and found no path. This condition is
   therefore **closed by evidence**, not by assertion.
2. `sbt check` proves `core`, not Spark. `sparkAnalytics` reports
   `unit=0,contract=0` because the module has no sources in Phase 3. The human
   must read `check` as covering the build policy and `core` only. **Accepted
   limitation**, not a defect.
3. Items 2-4 and 9 rest on read-only comparison, not re-executed commands. A
   future re-run must be routed to `test-engineer`. **Accepted limitation.**

## Same-family disclosure

Implementation and review both used `deepseek-flash`. The review ran in a
separate session with a separate role and context, but it is the same model
family. Shared assumptions, shared blind spots and correlated omissions remain
possible. No claim of cross-model validation is made anywhere in this record.

## Reviewer statements recorded verbatim

```text
VERDICT: APPROVE
NEW FINDINGS
None. No repair in the nine files reviewed introduced a defect, risk, or open
question within the stated scope.
SAME-FAMILY DISCLOSURE: This re-review ran in a separate session with a separate
context and tools but on the same `deepseek-flash` model family as the
implementation, so it is not cross-model validation and shared blind spots remain
possible.
```
