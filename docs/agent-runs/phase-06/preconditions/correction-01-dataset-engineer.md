# Correction 01 — dataset-engineer (Phase 6 preconditions, R2)

Status: COMPLETE
Owner: dataset-engineer
Work order: tiny repair order R2, from the read-only code review
(`review-findings-code-reviewer.md`: M3, m4, n2, n3)
Date: 2026-10-31
Evidence log: `raw/dataset-validation-run-05.log`

## What this record is, and is not

This is a new correction record. It changes **no** sample byte, **no** checksum
value, **no** manifest source entry and **no** licence, and it re-fetched
nothing. No DBLP, OpenAlex, Crossref or ORCID request was made.

Files this repair wrote:

- `datasets/checksums/integrity-policy.md` — the cap text of section 5 only.
- this record.
- `raw/dataset-validation-run-05.log` — new.

The contradicting wording in the earlier files stays in place as frozen
evidence. `raw/dataset-validation-run-04.log` is **not** edited, even though it
carries the counter discussed under m4.

## M3 — the integrity policy's caps contradicted each other

### What contradicted

Before this repair, `datasets/checksums/integrity-policy.md` section 5 stated
three mutually inconsistent things in one bullet list:

1. `:137-140` — "*Fixed caps:* … total new bytes under `samples/raw/` at most
   `400000`, no single file above `262144` …". A **total** cap of 400,000 B,
   stated alone and with no scope qualifier.
2. `:160-165` — the run-04 bullet closed with "… a `262144`-byte per-file cap
   and a `1048576`-byte **total cap over `samples/`**". A second *total* cap,
   2.6x the first, attached to run 04 and therefore readable as "run 04 raised
   the total cap".
3. `:166-168` — "a higher cap requires a new human decision". The same section
   both used and forbade a higher cap.

The review is right on all three points, and the third is what made the first
two a contradiction rather than a typo: a reader could not tell which total cap
was real, nor whether run 04 exceeded anything.

### What the single set now is

One block, `integrity-policy.md:137`, headed "**Cap accounting — one statement,
two scopes that do not compete**":

| Scope | Cap | Observed | Headroom |
|---|---:|---:|---:|
| Per-order new payload written under `samples/` by the widened acquisition | 400,000 B | 399,589 B (run 03) and 141,974 B (run 04) | 411 B / 258,026 B |
| Committed sample tree under `datasets/samples/`, README included (validator C17) | 1,048,576 B | 277,399 B across 50 files | 771,177 B |
| Any single file | 262,144 B | 24,497 B (largest) | 237,647 B |
| Requests in run 04 | 25 OpenAlex + 25 Crossref | 50 total, 0 DBLP, 0 ORCID | — |

The widened payload committed now is **238,260 B across 41 files**
(`399,589 − 303,303` superseded `+ 141,974` replacement).

Why the two totals never competed:

- 400,000 B is `TOTAL_NEW_BYTES_CAP` in `fetch_widened_corpus.py:202` and scopes
  **one run's newly written payload**.
- 1,048,576 B is `SAMPLE_SIZE_CAP` in `validate_manifest.py:49` and scopes **the
  whole committed sample tree**.
- Neither constant was ever changed. `fetch_parser_shape_corpus.py` has no
  total-new-bytes constant at all; it enforces the repository cap plus its own
  per-file cap (`FILE_BYTES_CAP = 262144`, `SAMPLE_TOTAL_CAP = 1048576`,
  lines 196-197).
- The run-04 bullet no longer restates a cap. It now points at the one
  statement, so no second total can be read out of it.

The sentence "a higher cap requires a new human decision" survives verbatim on
one line, `:161`, plus the closing bullet of section 5 for the exception itself.

### No cap was actually exceeded

The arithmetic closes with no slack hidden anywhere:

- `430,927 − 127,624 = 303,303` — the removal of run 04 (log Section 6c).
- `399,589 − 303,303 + 141,974 = 238,260` — widened payload now, 41 files
  (log Section 7).
- `277,399 − 21,687 = 255,712` — sample payload excluding the README.
- `1,048,576 − 277,399 = 771,177` — C17 headroom; validator C17 itself prints
  `277399 bytes (cap 1048576)` (log Section 1).
- `400,000 − 399,589 = 411` and `400,000 − 141,974 = 258,026` — per-order
  headroom.

The earlier appearance of a raised cap came only from presenting a per-run
new-bytes cap and a repository-total cap as two answers to one question. Both
numbers were true; neither was ever used as a raised limit, and nothing was
written under one.

## m4 — `REMOVED_OPENALEX=0` / `REMOVED_CROSSREF=0` against 14 files / 303,303 B

### What the counter actually measured

The run-04 shell necessarily read the two superseded globs **after** `rm -f` had
already run — no other reading of those globs produces `0 / 0` immediately after
Section 1 has just listed 14 existing files — and counted the files still
matching them. So the counter is a **post-removal residual count**: a removal
assertion, not a count of removed files. `0` means "no file matching
`openalex-widened-*.json` / `crossref-widened-*.json` survives", which is
exactly what a successful removal should print.

The removed quantities live in Section 1 of the same log, measured before the
`rm`:

```text
SUPERSEDED_COUNT_OPENALEX=5
SUPERSEDED_COUNT_CROSSREF=9
SUPERSEDED_BYTES_TOTAL=303303
SAMPLES_TOTAL_BEFORE=430927
SAMPLES_TOTAL_AFTER_REMOVAL=127624
```

and they close: `430927 − 127624 = 303303`, with 14 `SUPERSEDED bytes=` lines
(log Section 6b/6c). So the log is internally consistent; only the counter's
name suggested something it did not measure.

Reproduction of the semantics in `/tmp` (log Section 6e, no repository file
touched): five `openalex-widened-N.json` and three `crossref-widened-N.json`
fixtures; before `rm -f` the globs count 5 and 3; after `rm -f` the **same
globs** print `REMOVED_OPENALEX=0 REMOVED_CROSSREF=0` although eight files were
removed. That is the run-04 behaviour, reproduced.

### Is the script's counter wrong?

There is no script counter. `fetch_parser_shape_corpus.py` removes nothing and
counts no removal: `grep -nE 'REMOVED|os\.remove|os\.unlink|rm -f'` over the
script returns no match (log Section 6d), and its dry run prints no removal line
at all (log Section 5). The counters were shell-side text in run 04, so no
script edit applies and the script's sha256 is unchanged
(`a9710ac47486aca9fccbdf95589ef7cddf64ba51e558d40d8708f8f2d8e8e6bb`, log
Section 8).

Because no script edit was needed, the conditional "fix the counter and prove it
with `--check` plus one dry run" does not fire. Both runs were still executed as
required evidence and both exit 0: `--check` in log Section 3
(`files_checked=35 failures=0`, `CHECK: PASS`) and the dry run in log Section 5
(nothing fetched, nothing written).

Consequence for readers: treat Section 2's two counter lines of run 04 as a
redundant removal assertion, and cite Section 1 plus
`SAMPLES_TOTAL_BEFORE − SAMPLES_TOTAL_AFTER_REMOVAL` as the removal record.

## n2 — the authorised "one further bounded range request" was not used

`decisions.md` Correction 1 authorises one further bounded range request
(`Range: bytes=0-1048575`) under H8 so that the corrected ORCID selection can be
executed. **Run 03 did not use it.** It ran with
`--reuse-cached-range /tmp/dblp-part.gz`, verified the proven range's sha256
`7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8`, printed the
`no request made` line, and reported `REQUESTS: total=35` = 5 OpenAlex + 5 ORCID
+ 25 Crossref, i.e. **0 DBLP requests**. Run 04 also made 0 DBLP requests, and
this repair made none.

So the authorisation is **unspent**. The committed DBLP artefact
(`samples/raw/dblp-widened-2026-10-31.xml`, sha256
`fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41`) descends
from the range proven in run `P1`-02, not from a new request. This record makes
no claim that the authorisation was consumed, and does not decide whether it
lapses: that is an orchestrator/human question, not a dataset-engineer one.

## n3 — what H5 bounds, and what bounds the DBLP and Crossref counts

H5 ("**5 ORCIDs x up to 5 works**") bounds the **ORCID-centroid OpenAlex
sampling** only: five ORCID persons, at most five works each, therefore at most
25 OpenAlex works. Run 03 fetched exactly that set as 25 works inside five
search-envelope requests (five works per ORCID); the run-04 correction re-fetched
**the same 25 works** by work id, so it neither widened nor re-sampled the
H5-bounded set.

The other counts are bounded by byte caps, not by H5:

- **Crossref:** 25 requests, one per unique DOI of those same 25 works
  ("the matching Crossref records"), of which 10 are kept. Bounded by the
  `262144`-byte per-file cap and the `400000`-byte per-order cap.
- **DBLP:** 59 records across the five ORCID centroids. Bounded by the DBLP
  selection cap (at most 200 records / `262144` bytes) and by the `400000`-byte
  per-order cap.

Read together: the committed corpus is 59 DBLP + 25 OpenAlex + 10 Crossref works,
5 ORCID persons and 1 OpenCitations record, and only the 25 OpenAlex works are an
H5 quantity. H5 is not a cap on the corpus as a whole.

## Commands and exit codes

Environment: run from `/home/mngo/projects/ScholarChain`, offline. Every output
below is transcribed from `raw/dataset-validation-run-05.log`.

| # | Command | Exit | Key output |
|---|---|---:|---|
| 1 | `sh datasets/scripts/validate_manifest.sh` | **0** | `SUMMARY passed=27 failed=0`, `ALL CHECKS PASSED`; C17 `277399 bytes (cap 1048576)` |
| 2 | `sh datasets/scripts/fetch_sample.sh --verify-only` | **0** | `checked=50 failures=0`, `PASS verify-only` |
| 3 | `python3 datasets/scripts/fetch_parser_shape_corpus.py --check` | **0** | `files_checked=35 failures=0`, `CHECK: PASS`, `samples_payload_bytes=277399 cap=1048576 headroom=771177` |
| 4 | `python3 datasets/scripts/fetch_widened_corpus.py --check` | **0** | `checked=50 failures=0`, `CHECK: PASS` |
| 5 | `python3 datasets/scripts/fetch_parser_shape_corpus.py` (dry run) | **0** | `PARSER-SHAPE CORPUS DRY RUN - nothing is fetched, nothing is written`, `DBLP requests: 0` |
| 6 | scope checks (`git status --short`, `sha256sum` of the three scripts) | **0** | see log Sections 8-9 |

The R2 sentence "A higher cap requires a new human decision." was moved onto its
own bullet after Sections 1-9 were captured, so all four ordered checks were
re-run on the final tree (log Section 11), all exit 0:

```text
SUMMARY passed=27 failed=0
ALL CHECKS PASSED
checked=50 failures=0
PASS verify-only
CHECK: files_checked=35 failures=0
CHECK: PASS
CHECK: checked=50 failures=0
CHECK: PASS
```

Final sha256 of the edited policy file:
`e35d3774f96988895d07ea50a6d706434a56041aa56a10659d9235026dc2ec83`.

`bash scripts/build/check.sh` was **not** required by the order, because no
script and no source file was edited. It was nonetheless executed afterwards,
because the repository definition of done is `sbt check` and a recorded test run
is a precondition for closing this work:

| Command | Exit | Evidence |
|---|---:|---|
| `bash scripts/build/check.sh` | **0** | `.github/.last-test-run`: `status=PASS`, `recorded_at=2026-11-01T04:19:42.481Z`, `gate=sbt check EXIT 0 via scripts/build/check.sh`, `wrapper=scripts/build/check.sh` (log Section 12) |

The marker is written only by the wrapper; it was not hand-edited, and its
`recorded_at` is later than the last edit to
`datasets/checksums/integrity-policy.md`. An earlier invocation of the same
wrapper was terminated while the `hadoop` suites were still executing, before it
could write a marker; that attempt produced no marker and no result, and it is
not cited as evidence.

## What was not changed

- **No sample byte.** `--verify-only` verifies 50/50 committed samples and
  schema artefacts against `checksums/samples.sha256`; a flipped byte fails.
- **No checksum value.** No line of `samples.sha256` was written by this repair.
- **No manifest source entry, no licence, no re-fetch, no network request.**
- `fetch_sample.sh` is byte-identical: sha256
  `020f941688b7448b710d8b9f44d2fd9b0e7eb62126a501fea9c15f0c0f63cd1f`.
- `fetch_widened_corpus.py` is byte-identical: sha256
  `dfc214cd24e3fef0e410fff98a97b56f802671bebaaece36f59e077effe06234`.
- `fetch_parser_shape_corpus.py` is byte-identical: sha256
  `a9710ac47486aca9fccbdf95589ef7cddf64ba51e558d40d8708f8f2d8e8e6bb`.

Note on scope evidence: the widened artefacts are still **untracked**, so
`git status` cannot show "no sample changed" by diff. The proof used instead is
the 50/50 checksum verification plus the unchanged script hashes; `git diff`
over `datasets/` is cumulative over runs 03-05 and cannot isolate this repair
(log Section 10).

## Report contract

```text
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: tiny repair order R2 (review findings M3, m4, n2, n3)
FILES CREATED: docs/agent-runs/phase-06/preconditions/correction-01-dataset-engineer.md
               docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-05.log
FILES MODIFIED: datasets/checksums/integrity-policy.md (section 5 cap text only)
COMMANDS RUN: sh datasets/scripts/validate_manifest.sh (0)
              sh datasets/scripts/fetch_sample.sh --verify-only (0)
              python3 datasets/scripts/fetch_parser_shape_corpus.py --check (0)
              python3 datasets/scripts/fetch_widened_corpus.py --check (0)
              python3 datasets/scripts/fetch_parser_shape_corpus.py (dry run, 0)
TEST RESULTS: validator C01-C27 pass; 50/50 sha256 verify; 35/35 parser shapes
VALIDATION RESULTS: 238260 B widened / 277399 B with README; caps 400000 per
                    order and 1048576 repository; no cap exceeded
ASSUMPTIONS: the run-04 Section 2 counters were glob reads taken after `rm -f`;
             the reproduction in /tmp shows that reading yields 0/0
RISKS: the widened artefacts remain untracked (review M5) and `git diff` cannot
       isolate this repair; the run-04 log still carries the misleading counter
       lines, now explained here and unedited
MANUAL ACTION REQUIRED: none for R2; a human decides whether the unused H8
                        "one further bounded range request" authorisation lapses
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-check of M3/m4/n2/n3, then the H7 human gate on the
           widened inputs
```
