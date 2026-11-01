# Correction 02 — hadoop-engineer (Phase 6 preconditions, R4)

Status: COMPLETE
Owner: hadoop-engineer
Work order: tiny repair order R4, from the Phase 6 re-review
(`review-findings-code-reviewer.md`, wrong number in correction 01)
Date: 2026-10-31

## What this record is, and is not

This is a new, append-only correction record. It changes **no** existing file:
correction 01, every `raw/*` evidence file, every `report-*.md`, and all Phase 4
run records are cited unmodified. No pipeline job was re-run, no file under
`target/phase-04-pipeline/**` was written, `datasets/**` was not touched, and no
production code was changed.

Files this repair wrote:

- this record only.

## Error in correction 01 — the m5 cross-corpus sentence

`docs/agent-runs/phase-06/preconditions/correction-01-hadoop-engineer.md`
(lines 213-215) states:

> It says the widened inputs carry source identifiers that the synthetic fixture
> did not (the OpenAlex stratum moved 0 -> 80, `doi` 1 -> 85), and it must not be
> read as a matcher-quality, resolution-quality or coverage improvement on a fixed
> population.

**This sentence is an error.** The OpenAlex baseline is `4`, not `0`. The `0`
figure belongs to **run 001**, in which every OpenAlex input was rejected; it is
not the Phase 4 baseline. The sentence conflated the run-001 value with the
Phase 4 baseline and understated the baseline.

## Correct figures, verified against `raw/phase4-widened-counts-02.txt`

Source: `raw/phase4-widened-counts-02.txt` §5 "IDENTIFIER COVERAGE",
`identifier-key by scheme` (lines 257-262), unmodified.

| scheme | Phase 4 baseline | run 002 (widened) | note |
|---|---:|---:|---|
| `doi` | 1 | 85 | 1 -> 85 |
| `openalex` | **4** | 80 | **baseline is 4; 0 is the run-001 value**, not the baseline |
| `orcid` | 1 | 80 | 1 -> 80 |
| **total** | **6** | **245** | 6 -> 245 |

The Phase 4 baseline is `doi 1, openalex 4, orcid 1 = 6`. In run 001 the OpenAlex
stratum was `0` because every OpenAlex input was rejected, which is why run 002
shows `80`; that `0` is a run-001 observation and must not be used as the
baseline. The baseline's `openalex` stratum is `4`, verified in the same §5
table.

## The comparison is cross-corpus, not a like-for-like gain

This correction changes only the numbers, not the conclusion. The comparison in
§5 is **cross-corpus**: the baseline `6` identifier-key records (and `11`
identity-link rows) come from the accepted Phase 4 run over the **synthetic**
sample corpus (`docs/agent-runs/phase-04/phase-gate.md` item 18;
`target/phase-04-pipeline/phase04-local-005`), while `245` comes from the Phase 6
**widened** corpus (41 files; 59 DBLP + 25 OpenAlex + 10 Crossref works, 5 ORCID
persons, 1 OpenCitations record).

Therefore 6 -> 245 (+239) is a **cross-corpus delta** against the synthetic
Phase 4 corpus, **not** a like-for-like gain on a fixed population. It must not
be read as a matcher-quality, resolution-quality or coverage improvement, and
Phase 6 must not cite `40.83x` as a gain over the same data.
