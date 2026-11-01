# Report — Phase 6 precondition P1 (dataset-engineer)

```text
STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer.md
FILES CREATED:
  - datasets/scripts/fetch_widened_corpus.py            (new, 1024 lines, Python 3 stdlib only)
  - docs/agent-runs/phase-06/preconditions/raw/dataset-validation.log
  - docs/agent-runs/phase-06/preconditions/report-dataset-engineer.md   (this file)
FILES MODIFIED: none
COMMANDS RUN: see "Commands and exit codes" below
TEST RESULTS: sbt check PASS (904 tests, 0 failed, 0 errors); script unit fixtures PASS
VALIDATION RESULTS: fetch_widened_corpus.py --check PASS; fetch_sample.sh --verify-only PASS;
  validate_manifest.sh SUMMARY passed=27 failed=0; generate_sample.py --check PASS
ASSUMPTIONS: see "Assumptions" below
RISKS: see "Risks" below
MANUAL ACTION REQUIRED: yes - choose one of options A/B/C in "Manual action required"
BLOCKED-ON OWNER: human architect (routed via the orchestrator)
BLOCKED-ON EVIDENCE: see "Blocked-on evidence" below
NEXT GATE: the H7 human gate (approve widened inputs before Phase 6 builds on them)
  cannot open, because no widened corpus exists
```

## What stopped the run

The order's safety contract requires the corpus to be selected against **five
fixed ORCIDs measured in `decisions.md`**, and requires the run to *fail* when
the observed ranking differs rather than substitute identifiers. It differs.

The measurement is taken over complete DBLP records, from the single permitted
1 MiB range of `https://dblp.org/xml/dblp.xml.gz`, counting `<author ... orcid="...">`
occurrences and ranking by `(count desc, orcid asc)` — exactly the rule the order
prescribes.

```text
expected: 0000-0002-9669-5067, 0000-0001-9199-2110, 0000-0002-7380-5876, 0000-0001-8202-285X, 0000-0001-9649-1358
observed: 0000-0002-9669-5067, 0000-0001-9199-2110, 0000-0002-7380-5876, 0000-0001-9649-1358, 0000-0003-2123-8221
```

Full observed ranking, with counts:

| Rank | ORCID | Count | In `decisions.md` top 5? |
|---|---|---|---|
| 1 | `0000-0002-9669-5067` | 14 | yes (14) |
| 2 | `0000-0001-9199-2110` | 13 | yes (13) |
| 3 | `0000-0002-7380-5876` | 12 | yes (12) |
| 4 | `0000-0001-9649-1358` | 10 | yes, but ranked 5th there (10) |
| 5 | `0000-0003-2123-8221` | 10 | no |
| 6 | `0000-0002-1145-1283` | 9 | no |
| 7 | `0000-0002-7165-5499` | 8 | no |
| 8 | `0000-0002-8290-813X` | 8 | no |
| 9 | `0000-0003-4275-4663` | 8 | no |
| 10 | `0000-0001-6872-8821` | 7 | no |
| 11 | `0000-0002-0165-7421` | 7 | no |
| 12 | `0000-0002-6761-8521` | 7 | no |

`0000-0001-8202-285X`, which `decisions.md` records at 11 occurrences, does
**not** appear in the observed top twelve, so it occurs at most 7 times in the
range that was actually served. The other four fixed ORCIDs are present with the
same counts `decisions.md` records (14 / 13 / 12 / 10) except that
`0000-0001-9649-1358` (10) moves from rank 5 to rank 4.

## Measured numbers

| Item | Value | Basis |
|---|---|---|
| DBLP requests made | 1 | by construction; the gate is inside the DBLP step |
| DBLP HTTP status | 206 | code path: the `!= 206` check precedes the gate |
| `Content-Range` | begins `bytes 0-1048575/` | code path: the prefix check precedes the gate |
| gzip bytes | 1048576 | code path: the `len(body) != 1048576` check precedes the gate |
| gzip sha256 | **not printed** by the revision that ran | see "Evidence gap" |
| `ETag` | **not printed** by the revision that ran | see "Evidence gap" |
| `Last-Modified` | **not printed** by the revision that ran | see "Evidence gap" |
| decompressed bytes | >= 9000000 (exact value not printed) | code path: the shortfall gate did not fire |
| complete records | **not printed** by the revision that ran | see "Evidence gap" |
| kept records (>= 1 author ORCID, no foreign entity) | **not printed** by the revision that ran | see "Evidence gap" |
| ORCID occurrences / distinct / repeated / max | **not printed** by the revision that ran | see "Evidence gap" |
| ORCID ranking | 12 entries, table above | printed |
| fixed-ORCID ranking check | **FAILED** | printed |
| per-file bytes and sha256 of new samples | **none — no file was written** | `ls datasets/samples/raw/` unchanged |
| total new bytes under `datasets/samples/raw/` | **0** (cap 400000) | no write occurred |
| total committed sample payload | **23016 bytes** (cap 1048576) | validate_manifest check C17 |
| OpenAlex / Crossref / ORCID requests | **0** | the gate precedes those steps |

### Evidence gap, and the fix already applied

The revision that performed the acquisition
(`sha256 8351bb02f739ea2211bce7b1a7cf75d34ce1d4dc9153771b576db9e7ee7ada05`)
printed its measurement block only after every gate had passed, so the stop
discarded the numbers above. The script has since been changed in a
**diagnostics-only** way:

- the response's `status`, `Content-Range`, `ETag`, `Last-Modified`,
  `Content-Length`, gzip byte count and gzip sha256 are now printed immediately
  after they are validated;
- the decompressed byte count, per-record-type counts, complete-record count,
  kept-record count, rejected-named-entity count, ORCID occurrences / distinct /
  repeated / max and the ranking are now printed *before* the fixed-ORCID gate;
- a diagnostic count of `<editor ... orcid="...">` occurrences was added. It is
  **not** part of the selection rule; it exists to distinguish "the upstream
  window moved" from "the earlier measurement counted a wider element set".

No selection rule, cap, URL, request budget, ORCID or delay was changed. Current
revision: `sha256 e8331066f98676dd7e50ce55a34b82147c9fffb4aeb43c11076b4c1a7367f494`.
The `--confirm` path has **not** been re-run, because a second contact with
`https://dblp.org/xml/dblp.xml.gz` is forbidden by the order ("EXACTLY ONE range
request") and by the task boundary.

## Why this is not a code defect

Two offline checks were run before, and after, the acquisition:

1. A synthetic gzip prefix, truncated mid-stream exactly like a 1 MiB prefix,
   was extracted with the committed rule: complete records only (the truncated
   tail record is dropped), one record carrying `&nbsp;` rejected, one carrying
   `&#160;` kept, `DOCTYPE`-free output, record cap 30 applied, byte cap raising
   `only 4 records survive the sample caps; at least 20 are required`.
2. The same fixture rebuilt with exactly the counts `decisions.md` records
   (14 / 13 / 12 / 11 / 10) produced `complete=60 kept=60 occ=60 distinct=5
   repeated=5 max=14`, `SELECTED=60 bytes=9779`, and **passed** the gate.

So the implementation reproduces the intended decision whenever the range holds
those counts. The stop is a property of the bytes the server returned.

## Two candidate explanations (hypotheses, not evidence)

- **H-a: the upstream window moved.** DBLP regenerates the dump daily and
  `decisions.md` itself records that the object was last modified on the
  retrieval day. A rebuild that inserts or edits records shifts the first 9.4 MB
  of decompressed XML, which changes per-ORCID counts. The three identical top
  counts (14 / 13 / 12) are compatible with a shifted — not wholly different —
  window.
- **H-b: the earlier probe counted a wider element set.** The committed
  `datasets/schemas/dblp.dtd` declares `orcid CDATA #IMPLIED` on **both**
  `<author>` (line 122) and `<editor>` (line 114), and `<person>`/`<data>` are
  also top-level element types in `<!ELEMENT dblp (...)">`. A probe that counted
  `orcid` attributes on editors, or author-orcid attributes inside `<person>`
  records, would rank a mostly-editor ORCID higher than the order's rule does.
  The new `diagnostic_editor_orcid_occurrences` line tests exactly this.

Neither hypothesis can be settled without one further bounded measurement. No
identifier was substituted and no cap was relaxed.

## Commands and exit codes

All run from `/home/mngo/projects/ScholarChain` with
`PATH="$HOME/.local/bin:$PATH"` and
`JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"`.

| # | Command | Exit |
|---|---|---|
| 1 | `python3 -m py_compile datasets/scripts/fetch_widened_corpus.py` | 0 |
| 2 | `python3 datasets/scripts/fetch_widened_corpus.py` (dry run) | 0 |
| 3 | `python3 datasets/scripts/fetch_widened_corpus.py --confirm` | **2** |
| 4 | `git status --porcelain=v1` | 0 |
| 5 | `python3 datasets/scripts/fetch_widened_corpus.py --check` | 0 |
| 6 | `sh datasets/scripts/fetch_sample.sh --verify-only` | 0 |
| 7 | `sh datasets/scripts/validate_manifest.sh` | 0 |
| 8 | `python3 datasets/scripts/generate_sample.py --check` | 0 |
| 9 | `bash scripts/build/check.sh` | 0 |

Exact output for commands 3 and 5-9 is in
`docs/agent-runs/phase-06/preconditions/raw/dataset-validation.log`.

Key results:

- 5: `CHECK: checked=9 failures=0`, `CHECK: selection N/A (no cached range)`,
  `CHECK: PASS`
- 6: `checked=9 failures=0`, `PASS verify-only`
- 7: `SUMMARY passed=27 failed=0`, `ALL CHECKS PASSED`
- 8: `PASS generated sample reproducible (byte-identical)`,
  `sha256 f0b7948d15f1e89ef67ade3eed97b444551a00eae5162d675348f576bb66bd92`
- 9: `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T01:39:37.167Z)`,
  suite totals 6 + 8 + 88 + 52 + 350 + 68 + 332 = 904 tests, 0 failed, 0 errors

## Assumptions

1. "Count ORCIDs over the kept records" means occurrences of the `orcid`
   attribute on `<author>` inside records whose element name is one of the eight
   the order lists. `<person>` and `<data>` records are not scanned, and
   `<editor orcid>` is not counted, because the order names only
   `<author ... orcid="...">`.
2. A response body must be stored byte-for-byte, so all responses are held in
   memory and validated before anything is written; a stopped run therefore
   leaves the tree untouched.
3. The optional 1 MiB range cache must not survive the run under `datasets/`,
   because check C25 of `validate_manifest.py` rejects any file under
   `datasets/` larger than 262144 bytes. The cache is created for the duration
   of the run and removed on exit.
4. `datasets/licenses/**` needed no change: the widened snapshot is the same
   source, under the same already-recorded licences, so no quoted statement was
   touched.

## Risks

1. The widened corpus does not exist, so Phase 4 cannot be re-run with
   identifier-bearing DBLP records and Phase 5's zero positive
   identifier-agreement finding still stands. Phase 6 has no widened input.
2. The single permitted range request for this order has been consumed. Any
   further DBLP contact needs new human authorisation; without it the anomaly
   cannot be diagnosed.
3. `decisions.md` records measurements whose exact counting rule is not
   committed anywhere in the repository (no script produced them), so the
   discrepancy is not reproducible from repository contents alone. That is a
   provenance weakness in the precondition record, not only in this run.
4. `sbt check` passes, so nothing in the repository regressed; but it does not
   exercise `datasets/**`, so it is not evidence about the corpus.

## Manual action required

The human architect must choose one, and only then may the order resume:

- **A. Authorise one additional bounded diagnostic measurement** — one more
  `Range: bytes=0-1048575` request (or a small fixed set of adjacent 1 MiB
  ranges) with the current script, which now prints the full measurement block
  including `ETag`, `Last-Modified`, decompressed bytes, complete/kept record
  counts, total/distinct/repeated ORCID counts and editor-ORCID counts. This
  settles H-a versus H-b with evidence.
- **B. Re-fix the five ORCIDs** to the observed top five
  (`0000-0002-9669-5067`, `0000-0001-9199-2110`, `0000-0002-7380-5876`,
  `0000-0001-9649-1358`, `0000-0003-2123-8221`) by amending the work order.
  This is a human decision because it changes the order's fixed constants.
- **C. Amend the counting rule** if the earlier probe used a wider element set
  (editors and/or `<person>` records), and re-issue the order with the rule and
  the five ORCIDs restated together.

An agent must not do any of these itself: the order forbids substituting
identifiers, and the fixed ORCID list is part of a human-authored precondition.

## Blocked-on evidence

```text
$ python3 datasets/scripts/fetch_widened_corpus.py --confirm
ORDER VIOLATION: observed ORCID ranking does not match the five ORCIDs fixed by the work order; refusing to substitute identifiers.
  expected: 0000-0002-9669-5067, 0000-0001-9199-2110, 0000-0002-7380-5876, 0000-0001-8202-285X, 0000-0001-9649-1358
  observed: 0000-0002-9669-5067, 0000-0001-9199-2110, 0000-0002-7380-5876, 0000-0001-9649-1358, 0000-0003-2123-8221
  full ranking: 0000-0002-9669-5067(14), 0000-0001-9199-2110(13), 0000-0002-7380-5876(12), 0000-0001-9649-1358(10), 0000-0003-2123-8221(10), 0000-0002-1145-1283(9), 0000-0002-7165-5499(8), 0000-0002-8290-813X(8), 0000-0003-4275-4663(8), 0000-0001-6872-8821(7), 0000-0002-0165-7421(7), 0000-0002-6761-8521(7)
STATUS: STOPPED - nothing was substituted and no cap was relaxed
EXIT=2
```

Corroborating repository evidence for hypothesis H-b:

```text
datasets/schemas/dblp.dtd:114:                    orcid CDATA #IMPLIED     (<editor>)
datasets/schemas/dblp.dtd:122:                    orcid CDATA #IMPLIED     (<author>)
datasets/schemas/dblp.dtd:32:<!ELEMENT dblp (article|inproceedings|proceedings|book|incollection|
                               phdthesis|mastersthesis|www|person|data)*>
```

## Deliverable status against the order

| Order deliverable | Status |
|---|---|
| D1 `datasets/scripts/fetch_widened_corpus.py` with dry-run / `--confirm` / `--check` | **DONE** (dry run verified, `--check` verified, `--confirm` attempted and stopped by design) |
| D1 corpus under `datasets/samples/raw/` | **NOT PRODUCED** — blocked |
| D2.1 manifest entry `samples-2026-10-31-widened` | **NOT DONE** — no observed values exist to record |
| D2.2 `samples/README.md` rows + mutable-upstream section | **NOT DONE** — no files to document |
| D2.3 `checksums/samples.sha256` lines | **NOT DONE** — nothing to checksum |
| D2.4 `checksums/integrity-policy.md` exception note | **NOT DONE** — the exception is not exercised by a completed run; recording it now would describe an acquisition that did not happen |
| D2.5 `licenses/**` | **NO CHANGE NEEDED** — same sources, same recorded licences |
| D3 `docs/agent-runs/phase-06/preconditions/raw/dataset-validation.log` | **DONE** — includes the acquisition attempt |
| D3 five validation commands | **ALL RUN, ALL EXIT 0** except the acquisition (`--confirm`, exit 2, by design) |
| Synthetic DBLP fixture untouched and still labelled SYNTHETIC | **CONFIRMED** — `samples.sha256` entry unchanged, `--verify-only` PASS |
