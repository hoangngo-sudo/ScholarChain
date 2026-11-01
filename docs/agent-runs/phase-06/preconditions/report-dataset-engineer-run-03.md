# Report — Phase 6 precondition P1, run 03 (dataset-engineer)

Run 01 is preserved unchanged in `report-dataset-engineer.md` and
`raw/dataset-validation.log`. Run 02 is preserved unchanged in
`report-dataset-engineer-run-02.md` and `raw/dataset-validation-run-02.log`.
This file is run 03 only.

```text
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer.md
  (amended: (a) --reuse-cached-range PATH, (b) Crossref 404 recorded and
  skipped, (c) run-03 evidence filenames)
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-03.md (this file)
  - docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-03.log
  - datasets/samples/raw/dblp-widened-2026-10-31.xml
  - datasets/samples/raw/openalex-widened-0000-0002-9669-5067.json
  - datasets/samples/raw/openalex-widened-0000-0001-9199-2110.json
  - datasets/samples/raw/openalex-widened-0000-0002-7380-5876.json
  - datasets/samples/raw/openalex-widened-0000-0001-9649-1358.json
  - datasets/samples/raw/openalex-widened-0000-0003-2123-8221.json
  - datasets/samples/raw/orcid-widened-0000-0002-9669-5067.xml
  - datasets/samples/raw/orcid-widened-0000-0001-9199-2110.xml
  - datasets/samples/raw/orcid-widened-0000-0002-7380-5876.xml
  - datasets/samples/raw/orcid-widened-0000-0001-9649-1358.xml
  - datasets/samples/raw/orcid-widened-0000-0003-2123-8221.xml
  - datasets/samples/raw/crossref-widened-10.1002_widm.1333.json
  - datasets/samples/raw/crossref-widened-10.1007_978-3-540-77004-6_10.json
  - datasets/samples/raw/crossref-widened-10.1007_978-3-642-14577-3_10.json
  - datasets/samples/raw/crossref-widened-10.1090_conm_588.json
  - datasets/samples/raw/crossref-widened-10.1109_jiot.2022.3191951.json
  - datasets/samples/raw/crossref-widened-10.1371_journal.ppat.1008762.json
  - datasets/samples/raw/crossref-widened-10.3390_applmech1020007.json
  - datasets/samples/raw/crossref-widened-10.3390_s21186285.json
  - datasets/samples/raw/crossref-widened-10.3390_s21217172.json
FILES MODIFIED:
  - datasets/scripts/fetch_widened_corpus.py  (--reuse-cached-range PATH added;
    Crossref 404 recorded-and-skipped; reuse mode never builds a DBLP request)
  - datasets/dataset-manifest.yaml  (new top-level `widened_snapshot` block)
  - datasets/samples/README.md  (20 rows + mutability/durability section)
  - datasets/checksums/samples.sha256  (20 lines)
  - datasets/checksums/integrity-policy.md  (section 5: the single documented
    exception, and the statement that fetch_sample.sh is unchanged)
COMMANDS RUN: see "Commands and exit codes" (14 numbered commands, each with its
  measured exit status)
TEST RESULTS: `bash scripts/build/check.sh` PASS, exit 0, 904 tests
  (6 + 88 + 52 + 350 + 68 + 8 + 332), Failed 0, Errors 0
VALIDATION RESULTS: `--check` checked=29 failures=0 exit 0; `fetch_sample.sh
  --verify-only` checked=29 failures=0 exit 0; `validate_manifest.sh` SUMMARY
  passed=27 failed=0 exit 0; `generate_sample.py --check` PASS exit 0;
  `scripts/build/check.sh` PASS exit 0
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks" - one interpretation of the Crossref drop rule is flagged
  for the H7 gate
MANUAL ACTION REQUIRED: none to unblock this order. The H7 human gate must approve
  the widened inputs before Phase 6 builds on them; the flag in "Risks" is an
  item for that gate, not a blocker for these bytes
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: H7 human gate approving the widened inputs
```

## What run 03 did

1. **`--reuse-cached-range PATH` was implemented** exactly as the amended order
   states. The mode reads the file, requires exactly 1048576 bytes, verifies
   sha256 `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8`,
   prints `DBLP: reused range sha256=... (no request made)`, and **never builds a
   DBLP HTTP request** — the reuse branch does not call the transport at all, and
   a hard assertion fails the run if any request was made before the DBLP stage
   finished. A missing file, a wrong size or any other sha256 raises
   `OrderError` and exits 2; there is no fallback to a request.
2. **The orchestrator's `/tmp/dblp-part.gz` was verified before use**:
   1048576 bytes, sha256
   `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8` — the
   value fixed by the order.
3. **Crossref amendment (b) was implemented**: a `404` now prints
   `CROSSREF: doi=<doi> status=404 skipped`, records the line, stores no body
   and continues. No 404 occurred in this run (0 skipped); all 25 Crossref
   responses were HTTP 200.
4. **One acquisition was run**, `--reuse-cached-range /tmp/dblp-part.gz`. It
   passed every gate and wrote 20 files / 399589 bytes.
5. **Deliverable 2 was completed** and cross-checked against the bytes on disk.
6. **All five ordered validation commands were run** and recorded.

**Zero DBLP requests were made in run 03.** The request count printed by the run
is `REQUESTS: total=35` = 5 OpenAlex + 5 ORCID + 25 Crossref.

## Measured from the reused range (identical to run 02's observation)

| Item | Observed |
|---|---|
| DBLP requests in run 03 | **0** |
| reused range | `/tmp/dblp-part.gz`, 1048576 bytes |
| reused range sha256 (verified) | `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8` |
| HTTP status / `Content-Range` / `ETag` / `Last-Modified` | `206`, `bytes 0-1048575/1116087071`, `"4286231f-65f2af465b2a8"`, `Sat, 31 Oct 2026 23:05:53 GMT` — **inherited from run 02**, not re-observed, because no request was made |
| gzip bytes | `1048576` |
| decompressed bytes | `9423915` |
| complete records | `22219` = `book(102)`, `incollection(22115)`, `proceedings(2)` |
| kept records (>= 1 author ORCID, rule 4 applied) | `1361` |
| records rejected by rule 4 | `261` |
| author ORCID occurrences in kept records | `1652`, distinct `1190`, repeated `234`, max `14` |
| `<editor ... orcid>` occurrences (diagnostic only) | `0`, distinct `0` |
| ORCID ranking, first 12 of 1190 entries | `0000-0002-9669-5067(14)`, `0000-0001-9199-2110(13)`, `0000-0002-7380-5876(12)`, `0000-0001-9649-1358(10)`, `0000-0003-2123-8221(10)`, `0000-0002-1145-1283(9)`, `0000-0002-7165-5499(8)`, `0000-0002-8290-813X(8)`, `0000-0003-4275-4663(8)`, `0000-0001-6872-8821(7)`, `0000-0002-0165-7421(7)`, `0000-0002-6761-8521(7)` — the full 1190-entry, 28583-character ranking is in the raw log |
| fixed-ORCID ranking and count gates | **PASS** (14 / 13 / 12 / 10 / 10, same order) |
| matched records / selected records | `59` / `59` |
| selected record bytes | `30458` |
| record types / team sizes | `incollection` / 1–6 |
| DBLP sample payload | `30576` bytes, sha256 `fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41` |
| expectation gate | **`EXPECTED: MATCH`** — run 02's unmeasured expectation is now confirmed |

The DBLP sample has the exact prolog
`<?xml version="1.0" encoding="ISO-8859-1"?>`, no `DOCTYPE`, 59 `incollection`
children and 71 `author orcid` attributes; it parses with `xml.etree` with DTD
support absent.

## Files written, bytes and sha256 (measured from disk after the run)

| # | File | Bytes | sha256 |
|---|---|---|---|
| 1 | `samples/raw/dblp-widened-2026-10-31.xml` | 30576 | `fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41` |
| 2 | `samples/raw/openalex-widened-0000-0002-9669-5067.json` | 11179 | `696527b9c8c1e1a980495c93714898dbc33353c7ce98e12dbd6bb1fa4749bf01` |
| 3 | `samples/raw/openalex-widened-0000-0001-9199-2110.json` | 23455 | `7f14fc410e78f745a1112808d7581b9097299e5cb05481674ed5209c38e550c3` |
| 4 | `samples/raw/openalex-widened-0000-0002-7380-5876.json` | 18335 | `77a648345c015afd37f815d3b8d29a9fc5ab8ff4492400cb9a1a55132ab87134` |
| 5 | `samples/raw/openalex-widened-0000-0001-9649-1358.json` | 58112 | `4fca2048f7ec5b747b5c4008179754e1043004159bf59b7b1596cd162e0a0a9c` |
| 6 | `samples/raw/openalex-widened-0000-0003-2123-8221.json` | 28476 | `6ba97b6cf96762bb236b5ad7197d4420812a90fda9cc5db8fde2510286829e5e` |
| 7 | `samples/raw/orcid-widened-0000-0002-9669-5067.xml` | 11826 | `30c44ede6bb01bc98e026ab0bbd432b5f6b40585b7fb3a6a077b5ad2d2715cf0` |
| 8 | `samples/raw/orcid-widened-0000-0001-9199-2110.xml` | 7793 | `b71e81430a235591bba28b740a6650706ee391d3142cb4e2fd1d27539559bb06` |
| 9 | `samples/raw/orcid-widened-0000-0002-7380-5876.xml` | 23546 | `a008bab48944eb04792475b8bbcd2b343c5e826c3794da296a869d2b643f3877` |
| 10 | `samples/raw/orcid-widened-0000-0001-9649-1358.xml` | 16727 | `569a3a7f28a2e543203ec2ab6d3a8a342d5222785e7c3f632386f6cd7f151799` |
| 11 | `samples/raw/orcid-widened-0000-0003-2123-8221.xml` | 5818 | `d410f693d71e9922ae7e4052b5e4ae3b2b475b703080a48e03ca441e0a48fc7b` |
| 12 | `samples/raw/crossref-widened-10.1002_widm.1333.json` | 19523 | `c16d848a33cf426ac7f401a20eed8f3d730318ec2a0dddc697b0e07e6c52faa8` |
| 13 | `samples/raw/crossref-widened-10.1007_978-3-540-77004-6_10.json` | 9648 | `7850e2b7d37e802ce6735e393c43076d2431069de215d6770d4d8d19f4fa5962` |
| 14 | `samples/raw/crossref-widened-10.1007_978-3-642-14577-3_10.json` | 12412 | `a09815139cad76527fba8b777eaba763736e43858ca6576937af14cb98ac8151` |
| 15 | `samples/raw/crossref-widened-10.1090_conm_588.json` | 2027 | `9ca9813daa9ace282c8dda6f65c3732698bf3b9ce309c568c7a4087764e33019` |
| 16 | `samples/raw/crossref-widened-10.1109_jiot.2022.3191951.json` | 4811 | `f799d81e9c740764bfd26cc5656e27a4849556725c53379e1b7734257472c940` |
| 17 | `samples/raw/crossref-widened-10.1371_journal.ppat.1008762.json` | 30029 | `298bc3b5ab8daa749a9cd8581806a60881089cff5d40ffff563d11b74ea545d6` |
| 18 | `samples/raw/crossref-widened-10.3390_applmech1020007.json` | 9288 | `bfced8fb98ad3e48804ed1a880e022b173811004a277d6542ea34d7f4e8ad521` |
| 19 | `samples/raw/crossref-widened-10.3390_s21186285.json` | 39142 | `6124769669586f791ab2a83cb81ee06083e9ecc7b826a16ab586d81296450b4d` |
| 20 | `samples/raw/crossref-widened-10.3390_s21217172.json` | 36866 | `eee39bf770312d46b89ccd40d61577866f68cd7f6f16e4adfff188c53adbe757` |

**Total new bytes: 399589** (cap 400000, headroom 411). No file exceeds 262144
bytes; the largest is 58112. Total committed payload under `samples/` is now
430927 bytes (C17 cap 1048576), of which 417041 is not the README.

## Requests actually made

| Source | Requests | Result |
|---|---|---|
| DBLP | **0** | proven range reused |
| OpenAlex | 5 | HTTP 200 each, 5 works per ORCID, 11179 / 23455 / 18335 / 58112 / 28476 bytes |
| ORCID | 5 | HTTP 200 each, 11826 / 7793 / 23546 / 16727 / 5818 bytes |
| Crossref | 25 | HTTP 200 × 25, `404` × 0; 6 carried an author ORCID, 4 filled the 10-candidate limit, 1 candidate dropped for the byte cap |

## Deliverable status against the order

| Deliverable | Status |
|---|---|
| D1 script: `--reuse-cached-range`, Crossref 404, one acquisition | **DONE** |
| D1 corpus: 20 observed files under `datasets/samples/raw/` | **DONE**, 399589 bytes |
| D2.1 manifest `widened_snapshot` entry (source, command, licence, bytes, sha256, format, subset rule, snapshot date, evidence class, range exception with ETag / Last-Modified / Content-Range) | **DONE** |
| D2.2 `samples/README.md` 20 rows + mutability/durability/bounded-prefix section | **DONE** |
| D2.3 `checksums/samples.sha256` 20 measured lines | **DONE** |
| D2.4 `checksums/integrity-policy.md` single exception + "fetch_sample.sh unchanged" | **DONE** (section 5, plus a pointer in section 1) |
| D2.5 `licenses/**` only if truly needed | **NO CHANGE** — see below |
| D3 run-03 evidence | **DONE** — `raw/dataset-validation-run-03.log` + this report |
| Synthetic DBLP fixture untouched and still labelled synthetic | **CONFIRMED** — its sha256 is unchanged (`354299a4…bd8096`), `C15`/`C16`/`C18` PASS |
| Run-01 and run-02 evidence not modified | **CONFIRMED** — neither file was opened for writing |

### Deliverable 2.5 — why no licence record changed

No quoted licence statement and no licence URL changed in this run: the same
four sources were used with the same terms. What changed is the date a sample
was retrieved, and the order says to record the snapshot date with the artefact,
which the manifest `widened_snapshot` block and the README rows do. Rewriting a
licence record to mention the widened date would add a claim the licence text
does not make, and `C07`/`C23` pin every licence record to `2026-10-24`. So the
licence records were left untouched and the widened snapshot dates were recorded
where the order said to record them.

## Commands and exit codes

Environment for every command: `PATH="$HOME/.local/bin:$PATH"`,
`JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"` (Temurin
17.0.21+9), run from `/home/mngo/projects/ScholarChain`.

| # | Command | Exit |
|---|---|---|
| 1 | `ls -l /tmp/dblp-part.gz; sha256sum /tmp/dblp-part.gz; wc -c < /tmp/dblp-part.gz` | 0 — 1048576 bytes, sha256 matches the order |
| 2 | `python3 -m py_compile datasets/scripts/fetch_widened_corpus.py` | 0 |
| 3 | `python3 datasets/scripts/fetch_widened_corpus.py` (dry run) | 0 |
| 4 | `python3 datasets/scripts/fetch_widened_corpus.py --reuse-cached-range /tmp/absent-range.gz` | **2** (required refusal) |
| 5 | `python3 datasets/scripts/fetch_widened_corpus.py --reuse-cached-range /tmp/dblp-part-corrupt.gz` | **2** (sha256 refusal) |
| 6 | `python3 datasets/scripts/fetch_widened_corpus.py --check --reuse-cached-range /tmp/dblp-part.gz` | **2** (flags are mutually exclusive) |
| 7 | `python3 datasets/scripts/fetch_widened_corpus.py --reuse-cached-range /tmp/dblp-part.gz` | **0** — 20 files, 399589 bytes, `ACQUISITION: PASS`, `REQUESTS: total=35` |
| 8 | `python3 /tmp/verify_widened_manifest_run03.py` (supplementary cross-check) | 0 — `VERIFY: PASS`, 20 files, 399589 bytes, every byte size and sha256 match README and checksums |
| 9 | `python3 datasets/scripts/fetch_widened_corpus.py --check` | 0 — `checked=29 failures=0`, `CHECK: PASS` |
| 10 | `sh datasets/scripts/fetch_sample.sh --verify-only` | 0 — `checked=29 failures=0` |
| 11 | `sh datasets/scripts/validate_manifest.sh` | 0 — `SUMMARY passed=27 failed=0` |
| 12 | `python3 datasets/scripts/generate_sample.py --check` | 0 — `PASS generated sample reproducible (byte-identical)` |
| 13 | `bash scripts/build/check.sh` (invocation A) | **0** — `PASS (sbt exit 0, recorded_at=2026-11-01T02:21:16.506Z)` |
| 14 | `bash scripts/build/check.sh` (invocation B, final tree) | **0** — `PASS (sbt exit 0, recorded_at=2026-11-01T02:25:31.685Z)` |

Invocation A: 7 suites, `6 + 88 + 52 + 350 + 68 + 8 + 332 = 904` tests, `Failed 0`,
`Errors 0`, total time `206 s`, both control-plane test markers refreshed. The
full sbt transcript is 391905 lines, dominated by Hadoop `MiniYARNCluster`
`DEBUG` output; the raw log reproduces every `Passed: Total` line, every
`[success]` line and every wrapper line, and states how many lines were omitted.

Invocation B: 7 suites, `8 + 52 + 88 + 6 + 350 + 68 + 332 = 904` tests,
`Failed 0`, `Errors 0`, total time `199 s`, both control-plane test markers
refreshed again, exit 0. It was run after invocation A so that the definition of
done is also stated against the final tree (it runs after the four offline gates
were re-run on the final `datasets/` content, and after the stray
`datasets/scripts/__pycache__/` created by `py_compile` and by the supplementary
cross-check had been removed). No source file changed between the two
invocations.

## Risks

1. **Crossref drop-rule interpretation (flagged for the H7 gate).** The order
   says: "If the 400,000-byte cap would be exceeded, drop Crossref files in
   reverse DOI order until it holds". The candidate list the order itself
   defines is ordered by *ascending OpenAlex work id*, and the script drops from
   the end of that list, which is the only order the order defines. The single
   file dropped was `10.1016/j.apacoust.2022.109031` (27033 bytes, no author
   ORCID), giving 399589 bytes. Under the other reading — sort by DOI descending
   and drop the largest DOI first — the dropped file would instead have been
   `10.3390/s21217172` (36866 bytes), and the total would have been 389756 bytes
   (235843 for the 1 DBLP + 5 OpenAlex + 5 ORCID files, plus 153913 for the nine
   remaining Crossref files), also under the cap. Both readings satisfy every
   hard limit; they
   differ only in *which* single non-ORCID-bearing record is absent. No re-run
   was made, because the order permits one acquisition. **The human gate should
   either confirm the "end of the ordered candidate list" reading or request an
   amendment plus a new acquisition.** The README and the manifest state the
   measured fact (which DOI was dropped) rather than asserting the disputed
   ordering word.
2. **411 bytes of headroom.** Any re-fetch, any added file, or any source that
   returns more bytes would exceed the 400000-byte cap and force the drop rule
   to run again. Raising the cap is an amendment, not an option.
3. **DBLP response metadata is inherited, not re-observed.** `ETag`,
   `Last-Modified`, `Content-Range` and status `206` are run 02's observations of
   the same bytes, cited by file. They are not measurements of run 03, and the
   manifest says so in `observation_source`.
4. **The upstream dump is mutable.** If the same range is fetched later it may
   differ; the durable artefact is the committed 30576-byte file and its sha256.
5. **`--check` cannot re-derive the DBLP selection offline in this state.** It
   prints `CHECK: selection N/A (no cached range)`, because the optional cache
   would exceed the 262144-byte per-file cap that `validate_manifest.py` C25
   enforces and is therefore removed on exit. The selection's reproducibility
   was still proven in the acquisition itself: the run re-derived the selection
   from the same bytes a second time in memory and compared payloads before
   writing. A reviewer who wants the offline re-derivation can copy
   `/tmp/dblp-part.gz` to `datasets/.cache/dblp-range-0-1048575.gz` and re-run
   `--check`, then delete it; that path is git-ignored and optional.
6. **OpenAlex returns at most `per-page=5` works per ORCID**, which is the
   order's cap. The sample is not the full publication list of any of the five
   researchers.
7. **Crossref abstracts.** Crossref metadata terms allow most metadata but some
   abstracts remain publisher-copyright. The nine committed Crossref records are
   stored verbatim and are not licensed here beyond Crossref's own terms
   (`licenses/crossref.md`); downstream use of abstract text still needs the
   rights review that record requires.

## Assumptions

1. "Proven-range reuse" authorises the acquisition to skip the DBLP request
   entirely; it does not authorise a request plus a comparison. Run 03 therefore
   made no DBLP request at all.
2. Inheriting run 02's response metadata is honest because the sha256 proves the
   bytes are the same bytes that response carried. Each inheritance is labelled
   as such in the manifest and the raw log.
3. `record_tags` are element names and are compared as decoded ASCII; the
   on-disk record bytes are never re-encoded.
4. The DBLP sample body is written as raw bytes with the order's exact prolog and
   no `DOCTYPE`, so the file is DTD-free by construction and parses with a
   DTD-disabled parser.
5. No licence record needed a change (see "Deliverable 2.5").

## What this run does not claim

- It does not claim the DBLP dump is unchanged, or that the range will return
  the same bytes later.
- It does not claim any coverage, recall or scale target. The sample is a
  bounded prefix plus bounded API responses.
- It does not claim the widened corpus is sufficient for Phase 6; that is the H7
  human gate's decision.
- It does not re-run Phase 4 or Phase 5.

---

**Status: COMPLETE.** 20 observed files, 399589 bytes, zero DBLP requests, all
five ordered validation commands exit 0, `sbt check` 904 tests with 0 failures.
