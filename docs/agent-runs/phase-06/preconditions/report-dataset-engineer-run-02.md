# Report — Phase 6 precondition P1, run 02 (dataset-engineer)

Run 01 is preserved unchanged in `report-dataset-engineer.md` and
`raw/dataset-validation.log`. This file is run 02 only.

```text
STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer.md
  (amended by decisions.md "Correction 1", 2026-10-31)
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-02.md (this file)
  - docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-02.log
FILES MODIFIED:
  - datasets/scripts/fetch_widened_corpus.py  (fixed-ORCID expectation corrected to
    the amended post-filter five; expectation gate and diagnostics added; one
    formatting defect fixed - see "The defect")
COMMANDS RUN: see "Commands and exit codes"
TEST RESULTS: sbt check PASS (see "Commands and exit codes"); offline fixture
  through the extraction + gate PASS; negative-gate fixture PASS
VALIDATION RESULTS: fetch_widened_corpus.py --check PASS; fetch_sample.sh
  --verify-only PASS; validate_manifest.sh SUMMARY passed=27 failed=0;
  generate_sample.py --check PASS; scripts/build/check.sh PASS
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks"
MANUAL ACTION REQUIRED: yes - one further bounded range authorisation (see
  "Manual action required")
BLOCKED-ON OWNER: human architect (routed via the orchestrator)
BLOCKED-ON EVIDENCE: see "Blocked-on evidence"
NEXT GATE: the H7 human gate approving the widened inputs cannot open, because
  the widened corpus still does not exist
```

## What happened, in order

1. The script's `FIXED_ORCIDS` was corrected from the superseded pre-filter
   fourth ORCID `0000-0001-8202-285X` to the amended post-filter fifth ORCID
   `0000-0003-2123-8221`, and a hard expectation gate was added for the counts
   (`14/13/12/10/10`), the selected record count (`59`), the selected record
   bytes (`30458`), the record type (`incollection`) and the team size range
   (`1-6`). Every measurement is still printed before any gate can raise.
2. `python3 datasets/scripts/fetch_widened_corpus.py` (dry run) exited 0 and
   printed the amended five, the expected selection and every planned URL.
3. `python3 datasets/scripts/fetch_widened_corpus.py --confirm` made the
   **one** authorised `Range: bytes=0-1048575` request, returned HTTP 206, and
   passed both ORCID gates: the observed post-filter ranking is exactly the
   amended five with exactly the amended counts.
4. The run then aborted with an **uncaught `TypeError` inside my own diagnostic
   formatter**, before any file was written and before the selection counts were
   printed. Root cause: `dblp_selection` stored `record_tags` as `bytes` while
   `dblp_expected_gate` joined them as `str`.
5. No file was written: `datasets/samples/raw/` is byte-identical to run 01,
   `datasets/.cache/` does not exist, and `validate_manifest.sh` C17 still
   reports the same total (`23016` bytes) it reported in run 01.
6. The defect was fixed and proven offline (see "The defect"), but the range
   request authorisation for this run is spent, and a second range request in
   this run is forbidden. The run therefore stops rather than contacting DBLP
   again.

**This is a defect in my script, not a dataset discrepancy.** The one measurement
the amended order gates on - the post-filter ORCID ranking - matched exactly.
Nothing was substituted, no cap was relaxed, and no constant was adjusted to fit
an observation.

## What was measured from the single authorised request

Printed by the failing run before it stopped (transcript in
`raw/dataset-validation-run-02.log`):

| Item | Observed |
|---|---|
| DBLP requests made in this run | **1** (the authorised range; OpenAlex, ORCID and Crossref requests were never reached: 0) |
| HTTP status | `206` |
| `Content-Range` | `bytes 0-1048575/1116087071` |
| `ETag` | `"4286231f-65f2af465b2a8"` (recorded for the first time; run 01 printed none) |
| `Last-Modified` | `Sat, 31 Oct 2026 23:05:53 GMT` |
| `Content-Length` | `1048576` |
| gzip bytes | `1048576` |
| gzip sha256 | `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8` |
| decompressed bytes | `9423915` (matches `decisions.md` `9,423,915`) |
| complete records | `22219` (matches `decisions.md` `22,219`) |
| complete record types | `book(102), incollection(22115), proceedings(2)` |
| kept records (>=1 author ORCID, rule 4 applied) | `1361` |
| records rejected by rule 4 | `261` (matches `decisions.md` `261`) |
| author ORCID occurrences (kept records) | `1652`, distinct `1190`, repeated `234`, max `14` |
| `<editor ... orcid>` occurrences (diagnostic, kept records only) | `0`, distinct `0` — run 01's hypothesis H-b ("the earlier probe counted editor ORCIDs") is not supported by the kept records; this count is not part of the selection rule and says nothing about rejected records |
| ORCID ranking, post-filter | `0000-0002-9669-5067(14)`, `0000-0001-9199-2110(13)`, `0000-0002-7380-5876(12)`, `0000-0001-9649-1358(10)`, `0000-0003-2123-8221(10)`, `0000-0002-1145-1283(9)`, `0000-0002-7165-5499(8)`, `0000-0002-8290-813X(8)`, `0000-0003-4275-4663(8)`, `0000-0001-6872-8821(7)`, `0000-0002-0165-7421(7)`, `0000-0002-6761-8521(7)` |
| fixed-ORCID ranking gate | **PASS** (order and counts exactly as amended) |
| fixed-ORCID count gate | **PASS** (14 / 13 / 12 / 10 / 10) |
| selection record count / record bytes | **not printed — unmeasured**; the formatter raised while producing this line |
| per-file bytes and sha256 of new samples | **none — no file was written** |
| total new bytes under `datasets/samples/raw/` | **0** (cap 400000) |
| process exit | `1` (uncaught `TypeError`; not an `OrderError`, which exits `2`) |

Deliberate limitation of this table: the expected selection of 59 records /
30,458 record bytes is **not** confirmed by run 02. The live selection was
computed in memory but its size was never emitted, so no number is claimed for
it. That is exactly why the run must be repeated rather than inferred.

## The defect

The revision that ran was not hashed before it was fixed; its transcript is in
"Blocked-on evidence" below, and run 01's revision was
`sha256 e8331066f98676dd7e50ce55a34b82147c9fffb4aeb43c11076b4c1a7367f494`.
The **fixed** revision is
`sha256 89f6e8bc39620f7505169e507bdd7f0bda8b2885e6a884e51c70640e4202639a`
(1157 lines, 44070 bytes). Two changes:

1. `dblp_selection` now returns `record_tags` as decoded `str` names.
2. `dblp_expected_gate` prints the expected and the observed selection, then
   raises `OrderError` on any difference in record count, record bytes, record
   type or team-size range.

Offline proof, no network, run from `/tmp` so nothing enters the repository:

- **Positive fixture**: a synthetic truncated gzip prefix built to the amended
  shape (`9055267` decompressed bytes, 59 identifier-bearing `incollection`
  records, counts 14/13/12/10/10, 30458 record bytes, team sizes 1-6) drives
  `gunzip_prefix` -> `dblp_measure` -> `dblp_selection` ->
  `dblp_expected_gate` and prints `EXPECTED: MATCH`, payload
  `30576` bytes, `sha256 c4ad15354fadc49b56bb7491f945363868d4f2a32a08a8409148ddcbcbd22668`.
  This proves the formatter that crashed now runs and that the gate passes on
  the amended shape.
- **Negative fixture**: the same gate is handed `records=58` and raises
  `selected_records 58 != 59`. The gate is not decorative.

The fixture proves the code path; it says nothing about the real range, and it
is not counted as evidence about DBLP.

## A note on `decisions.md` totals (arithmetic, not a new measurement)

Run 02 counted `1652` ORCID occurrences over the `1361` kept records.
`decisions.md` records `2,021` occurrences across `1,433` distinct ORCIDs and
`261` records containing a DTD-declared entity. Two equalities are consistent
with `2,021` being the **raw** (pre-rule-4) occurrence count:

- `2021 - 1652 = 369` occurrences sit inside the 261 rejected records;
- `1433 - 1190 = 243` distinct ORCIDs appear only inside those records.

That is a consistency check on prose, not a measurement, and it does not change
any gate: the gate is the post-filter top five, and it passed. It also explains
why `decisions.md`'s phrasing "261 of the 2,021 identifier-bearing records" is
loose - `2021` is an occurrence count, not a record count, in the unit this
script counts.

## Commands and exit codes

Environment for every command: `PATH="$HOME/.local/bin:$PATH"`,
`JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"` (Temurin
17.0.21+9), run from `/home/mngo/projects/ScholarChain`.

| # | Command | Exit |
|---|---|---|
| 1 | `python3 -m py_compile datasets/scripts/fetch_widened_corpus.py` | 0 |
| 2 | `python3 datasets/scripts/fetch_widened_corpus.py` (dry run) | 0 |
| 3 | `python3 datasets/scripts/fetch_widened_corpus.py --confirm` | **1** (defect; 1 range request made, 0 files written) |
| 4 | `python3 /tmp/fixture_check_run02.py` (positive fixture) | 0 |
| 5 | negative-gate fixture (`records=58`) | 0 (raised `OrderError` as required) |
| 6 | `python3 datasets/scripts/fetch_widened_corpus.py --check` | 0 |
| 7 | `sh datasets/scripts/fetch_sample.sh --verify-only` | 0 |
| 8 | `sh datasets/scripts/validate_manifest.sh` | 0 |
| 9 | `python3 datasets/scripts/generate_sample.py --check` | 0 |
| 10 | `bash scripts/build/check.sh` (invocation A) | not captured by the tool call; the wrapper printed `PASS (sbt exit 0, recorded_at=2026-11-01T01:49:31.116Z)` |
| 11 | `bash scripts/build/check.sh` (invocation B, repeated only to measure the exit status) | **0**, `PASS (sbt exit 0, recorded_at=2026-11-01T02:10:28.897Z)` |

`bash scripts/build/check.sh` result, identical in both invocations: 7 suites,
`6 + 8 + 52 + 68 + 88 + 332 + 350 = 904` tests, `Failed 0`, `Errors 0`,
`markTestRun` recorded both control-plane markers. Invocation A's shell status
was lost because the terminal call that started it returned no output; it was
therefore repeated once (invocation B) so that the exit code is measured rather
than inferred. Both are recorded in
`raw/dataset-validation-run-02.log`. No source file changed between them.

## Deliverable status against the order

| Deliverable | Status |
|---|---|
| D1 script: amended fixed five + expectation diagnostics | **DONE** (offline-proofed) |
| D1 corpus under `datasets/samples/raw/` | **NOT PRODUCED** — the acquisition aborted on my defect |
| D2.1 manifest entry `samples-2026-10-31-widened` | **NOT DONE** — there are no observed bytes to record; recording any value would be invention |
| D2.2 `samples/README.md` rows + mutability section | **NOT DONE** — no files to document |
| D2.3 `checksums/samples.sha256` lines | **NOT DONE** — nothing to checksum |
| D2.4 `checksums/integrity-policy.md` exception note | **NOT DONE** — deliberately. The note would describe the `fetch_widened_corpus.py` range exception as exercised by a snapshot; no snapshot exists. The five-line edit belongs in the run that actually produces the artefact, so the policy document never references files that do not exist |
| D2.5 `licenses/**` | **NO CHANGE NEEDED** — same sources, same recorded licences, no quoted statement touched |
| D3 run-02 evidence | **DONE** — `raw/dataset-validation-run-02.log` + this report |
| Synthetic DBLP fixture untouched and still `SYNTHETIC` | **CONFIRMED** — `--verify-only` PASS, `C15`/`C16` PASS |
| Run-01 evidence not overwritten | **CONFIRMED** — `report-dataset-engineer.md` and `raw/dataset-validation.log` untouched |

## Assumptions

1. "One further bounded range request" is consumption-based: the request was
   made, so the authorisation is spent even though the acquisition aborted
   afterwards. Re-requesting without a new authorisation would exceed it.
2. `record_tags` are element names, so they are compared as decoded ASCII
   strings; the on-disk payload bytes are never re-encoded.
3. The optional 1 MiB range cache must not survive the process, because
   `validate_manifest.py` C25 rejects any file under `datasets/` larger than
   262144 bytes. It was removed on exit, which is why the selection cannot be
   re-derived offline now.
4. No licence record needed a change.

## Risks

1. The widened corpus still does not exist, so Phase 4 cannot be re-run with
   identifier-bearing DBLP records and Phase 5's zero positive
   identifier-agreement finding still stands.
2. Two range requests have now been consumed (run 01 and run 02) without
   producing an artefact. Each authorisation is single-use, so a third failure
   costs another human gate.
3. The success path beyond DBLP (`OpenAlex`, `ORCID`, `Crossref`, caps, writes)
   has still never executed against the network. Two untested risks remain:
   (a) the 400,000-byte total cap may force Crossref drops down to the 5-file
   floor, and (b) if the five retained Crossref records (the first five in
   ascending DOI order, not the five smallest) still exceed the cap, the run
   raises `OrderError` before writing - correctly, but it would burn the range
   authorisation again. Both are order-scoped caps I must not change.
4. DBLP rebuilds the dump daily and the object was last modified
   `2026-10-31 23:05:53 GMT`; a later range may serve a different prefix. The
   gzip `sha256` recorded above is the only way to tell whether the bytes moved.

## Manual action required

One decision, for the human architect via the orchestrator:

- **Authorise exactly one more bounded range request** (`Range: bytes=0-1048575`
  of `https://dblp.org/xml/dblp.xml.gz`) so the corrected, now offline-proven
  selection can be executed end to end.

No other action is needed: the identification of the five ORCIDs is settled and
the ranking has now been measured twice (run 01 and run 02) with identical
results. If the next request returns a different gzip `sha256`, the run should
still be allowed to proceed **only** if the post-filter ranking and counts still
equal `14/13/12/10/10`; otherwise it stops again and an amendment is required.

## Blocked-on evidence

```text
$ python3 datasets/scripts/fetch_widened_corpus.py --confirm
DBLP RESPONSE:
  status=206
  content-range=bytes 0-1048575/1116087071
  etag="4286231f-65f2af465b2a8"
  last-modified=Sat, 31 Oct 2026 23:05:53 GMT
  content-length=1048576
  gzip_bytes=1048576
  gzip_sha256=7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8
MEASURED (from the single 1 MiB range):
  decompressed_bytes=9423915
  complete_records=22219
  record_type_counts=book(102), incollection(22115), proceedings(2)
  kept_records=1361
  rejected_named_entity_records=261
  author_orcid_occurrences=1652 distinct=1190 repeated=234 max=14
  author_orcid_ranking=0000-0002-9669-5067(14), 0000-0001-9199-2110(13), 0000-0002-7380-5876(12), 0000-0001-9649-1358(10), 0000-0003-2123-8221(10), 0000-0002-1145-1283(9), 0000-0002-7165-5499(8), 0000-0002-8290-813X(8), 0000-0003-4275-4663(8), 0000-0001-6872-8821(7), 0000-0002-0165-7421(7), 0000-0002-6761-8521(7)
  diagnostic_editor_orcid_occurrences=0 distinct=0
Traceback (most recent call last):
  File ".../fetch_widened_corpus.py", line 1156, in <module>
    sys.exit(main())
  File ".../fetch_widened_corpus.py", line 1147, in main
    return run_confirm()
  File ".../fetch_widened_corpus.py", line 824, in run_confirm
    dblp_expected_gate(selection)
  File ".../fetch_widened_corpus.py", line 501, in dblp_expected_gate
    ",".join(selection["record_tags"]),
TypeError: sequence item 0: expected str instance, bytes found
EXIT=1
```

Proof that nothing was written:

```text
$ git status --porcelain=v1
?? datasets/scripts/fetch_widened_corpus.py
?? docs/agent-runs/phase-06/preconditions/

$ ls datasets/samples/raw
crossref-work.json         dblp.xml.gz.md5          orcid-person.xml
dblp-record.synthetic.xml  openalex-work.json
dblp-xml-readme.txt        opencitations-meta.json

$ ls -la datasets/.cache
ls: cannot access 'datasets/.cache': No such file or directory

$ sh datasets/scripts/validate_manifest.sh | grep C17
PASS  C17  total committed sample payload is 23016 bytes (cap 1048576)
```

`23016` bytes is the same total run 01 recorded, so not one byte was added,
changed or removed under `samples/`. No `openalex-widened-*`, `orcid-widened-*`,
`crossref-widened-*` or `dblp-widened-*` file exists.

## Next gate

The H7 human gate ("approve the widened inputs before Phase 6 builds on them")
stays closed, because the widened inputs still do not exist. Phase 6 Spark work
must not start.
