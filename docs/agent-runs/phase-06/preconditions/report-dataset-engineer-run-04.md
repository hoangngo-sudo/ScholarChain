# Report — Phase 6 precondition P1b: OpenAlex and Crossref re-acquired in the Phase 4 parser shapes (dataset-engineer, run 04)

This is a **RUN** order. It replaced only the OpenAlex and Crossref inputs that
Phase 4 run `phase04-widened-001` rejected in full, and it left every signed
Phase 4/5 record, every run-01/02/03 record, `fetch_sample.sh`, the Scala sources
and `build.sbt` untouched.

The superseded bytes were measured **before** they were removed; then 25 OpenAlex
bare work objects and 10 Crossref work-list envelopes were acquired, recorded,
validated and committed.

```text
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer-p1b-parser-shapes.md
FILES CREATED (35 payload + 1 script + 2 evidence):
  - datasets/samples/raw/openalex-work-widened-W1527104720.json
  - datasets/samples/raw/openalex-work-widened-W1556784394.json
  - datasets/samples/raw/openalex-work-widened-W1566273181.json
  - datasets/samples/raw/openalex-work-widened-W1758159151.json
  - datasets/samples/raw/openalex-work-widened-W1970926764.json
  - datasets/samples/raw/openalex-work-widened-W1999298106.json
  - datasets/samples/raw/openalex-work-widened-W2021685712.json
  - datasets/samples/raw/openalex-work-widened-W2050141867.json
  - datasets/samples/raw/openalex-work-widened-W2058539995.json
  - datasets/samples/raw/openalex-work-widened-W2113936660.json
  - datasets/samples/raw/openalex-work-widened-W2124862004.json
  - datasets/samples/raw/openalex-work-widened-W2165301438.json
  - datasets/samples/raw/openalex-work-widened-W2178761808.json
  - datasets/samples/raw/openalex-work-widened-W2761321544.json
  - datasets/samples/raw/openalex-work-widened-W2762050160.json
  - datasets/samples/raw/openalex-work-widened-W2771498260.json
  - datasets/samples/raw/openalex-work-widened-W2945867520.json
  - datasets/samples/raw/openalex-work-widened-W2951635356.json
  - datasets/samples/raw/openalex-work-widened-W2970660110.json
  - datasets/samples/raw/openalex-work-widened-W3015015751.json
  - datasets/samples/raw/openalex-work-widened-W3024072922.json
  - datasets/samples/raw/openalex-work-widened-W3192069909.json
  - datasets/samples/raw/openalex-work-widened-W3206111957.json
  - datasets/samples/raw/openalex-work-widened-W3211093741.json
  - datasets/samples/raw/openalex-work-widened-W4304775299.json
  - datasets/samples/raw/crossref-worklist-widened-10.1002_widm.1333.json
  - datasets/samples/raw/crossref-worklist-widened-10.1007_978-3-540-77004-6_10.json
  - datasets/samples/raw/crossref-worklist-widened-10.1007_978-3-642-14577-3_10.json
  - datasets/samples/raw/crossref-worklist-widened-10.1007_bfb0034833.json
  - datasets/samples/raw/crossref-worklist-widened-10.1109_jiot.2022.3191951.json
  - datasets/samples/raw/crossref-worklist-widened-10.1371_journal.ppat.1008762.json
  - datasets/samples/raw/crossref-worklist-widened-10.1529_biophysj.108.134601.json
  - datasets/samples/raw/crossref-worklist-widened-10.3390_applmech1020007.json
  - datasets/samples/raw/crossref-worklist-widened-10.3390_s21186285.json
  - datasets/samples/raw/crossref-worklist-widened-10.3390_s21217172.json
  - datasets/scripts/fetch_parser_shape_corpus.py (sha256 a9710ac47486aca9fccbdf95589ef7cddf64ba51e558d40d8708f8f2d8e8e6bb, 33508 bytes, 913 lines)
  - docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-04.log
  - docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-04.md (this file)
FILES MODIFIED:
  - datasets/dataset-manifest.yaml (widened_snapshot: totals, parser_shape_correction,
    the openalex and crossref source entries and their file lists; DBLP range block
    and its exception unchanged)
  - datasets/samples/README.md (totals, the two reject reason codes and the shape
    statement, 35 replacement rows, Crossref selection and OpenAlex work-set notes)
  - datasets/checksums/samples.sha256 (14 superseded lines removed, 35 measured lines added)
  - datasets/checksums/integrity-policy.md (section 5 gains a run-04 correction bullet;
    no new exception, no cap change, fetch_sample.sh bytes unchanged)
FILES REMOVED (after measurement, 14 files, 303303 bytes):
  - datasets/samples/raw/openalex-widened-<orcid>.json x5 (139557 bytes)
  - datasets/samples/raw/crossref-widened-<doi-slug>.json x9 (163746 bytes)
COMMANDS RUN: see "Commands and exit codes" - 19 recorded commands, all exit 0
  except one deliberate first --check invocation that exited 1 on a defect in the
  new checker itself (documented below, fixed, re-run exit 0)
TEST RESULTS: bash scripts/build/check.sh PASS, exit 0, 904 tests
  (6 + 88 + 52 + 350 + 68 + 8 + 332), Failed 0, Errors 0,
  recorded_at=2026-11-01T02:52:53.107Z
VALIDATION RESULTS:
  - fetch_widened_corpus.py --check: checked=50 failures=0, CHECK: PASS, exit 0
  - fetch_sample.sh --verify-only: checked=50 failures=0, PASS, exit 0
  - validate_manifest.sh: SUMMARY passed=27 failed=0, ALL CHECKS PASSED, exit 0
  - generate_sample.py --check: exit 0
  - fetch_parser_shape_corpus.py --check: files_checked=35 failures=0, CHECK: PASS, exit 0
  - parser shapes: 25/25 OpenAlex files are one bare work object with id, type and
    authorships; 10/10 Crossref files are work-list envelopes with exactly one
    message.items item carrying DOI, type and a non-empty author list
ASSUMPTIONS: see "Assumptions"
RISKS: see "Risks"
MANUAL ACTION REQUIRED: none for the datasets. The orchestrator must decide whether
  to re-issue the P2 order over the corrected inputs; no AWS, EMR or cost action is
  involved. Human ratification of the run-04 evidence is required before P2 re-use
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-issued hadoop-engineer P2 order (both runs plus the determinism
  diff) over the corrected 41-file snapshot -> the H7 human gate
```

## What the order asked, and what happened

| Step | Outcome |
|---|---|
| 1. Read the work order, `docs/agents.md`, the manifest | Done |
| 2. Record the superseded bytes and sha256 before removal | Done: 14 files, 303303 bytes, Section 1 of the run log |
| 3. Remove the superseded files | Done, after measurement (Section 2) |
| 4. Acquire 25 OpenAlex single-work responses | Done: 25 requests, 25 files, all supported types |
| 5. Acquire Crossref work-list responses (5-10 kept) | Done: 25 requests, 24 usable, 10 kept |
| 6. Update manifest, README, checksums, integrity policy | Done |
| 7. Run the five validation commands | Done, all exit 0 |
| 8. Parser-shape proof with counts | Done, `--check`, 35/35 pass |
| 9. Evidence files | Done |

## Superseded files (measured, then removed)

The work order's reject evidence is
`docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md`. Both codes are
file-level rejections, so every work inside those files was lost.

| File (removed) | Bytes | sha256 | Why rejected |
|---|---|---|---|
| `openalex-widened-0000-0002-9669-5067.json` | 11179 | `696527b9c8c1e1a980495c93714898dbc33353c7ce98e12dbd6bb1fa4749bf01` | `OPENALEX_UNSUPPORTED_TYPE` — search envelope, no top-level `type` |
| `openalex-widened-0000-0001-9199-2110.json` | 23455 | `7f14fc410e78f745a1112808d7581b9097299e5cb05481674ed5209c38e550c3` | same |
| `openalex-widened-0000-0002-7380-5876.json` | 18335 | `77a648345c015afd37f815d3b8d29a9fc5ab8ff4492400cb9a1a55132ab87134` | same |
| `openalex-widened-0000-0001-9649-1358.json` | 58112 | `4fca2048f7ec5b747b5c4008179754e1043004159bf59b7b1596cd162e0a0a9c` | same |
| `openalex-widened-0000-0003-2123-8221.json` | 28476 | `6ba97b6cf96762bb236b5ad7197d4420812a90fda9cc5db8fde2510286829e5e` | same |
| `crossref-widened-10.1002_widm.1333.json` | 19523 | `c16d848a33cf426ac7f401a20eed8f3d730318ec2a0dddc697b0e07e6c52faa8` | `CROSSREF_EMPTY_DOCUMENT` — single-work message, no `message.items` |
| `crossref-widened-10.1007_978-3-540-77004-6_10.json` | 9648 | `7850e2b7d37e802ce6735e393c43076d2431069de215d6770d4d8d19f4fa5962` | same |
| `crossref-widened-10.1007_978-3-642-14577-3_10.json` | 12412 | `a09815139cad76527fba8b777eaba763736e43858ca6576937af14cb98ac8151` | same |
| `crossref-widened-10.1090_conm_588.json` | 2027 | `9ca9813daa9ace282c8dda6f65c3732698bf3b9ce309c568c7a4087764e33019` | same |
| `crossref-widened-10.1109_jiot.2022.3191951.json` | 4811 | `f799d81e9c740764bfd26cc5656e27a4849556725c53379e1b7734257472c940` | same |
| `crossref-widened-10.1371_journal.ppat.1008762.json` | 30029 | `298bc3b5ab8daa749a9cd8581806a60881089cff5d40ffff563d11b74ea545d6` | same |
| `crossref-widened-10.3390_applmech1020007.json` | 9288 | `bfced8fb98ad3e48804ed1a880e022b173811004a277d6542ea34d7f4e8ad521` | same |
| `crossref-widened-10.3390_s21186285.json` | 39142 | `6124769669586f791ab2a83cb81ee06083e9ecc7b826a16ab586d81296450b4d` | same |
| `crossref-widened-10.3390_s21217172.json` | 36866 | `eee39bf770312d46b89ccd40d61577866f68cd7f6f16e4adfff188c53adbe757` | same |
| **Total** | **303303** | | 5 OpenAlex + 9 Crossref |

These sha256 values also remain in `raw/dataset-validation-run-03.log` and
`report-dataset-engineer-run-03.md`. Neither was edited, and neither were any
run-01 or run-02 records.

## OpenAlex: one bare work object per file (25/25)

Endpoint: `GET https://api.openalex.org/works/<W-id>?select=id,doi,title,publication_year,type,authorships`

Request count: exactly 25, ascending work-id order. Every response was a single
JSON object (no `meta`, no `results`), its `id` equalled the requested work id,
its `type` was inside `OpenAlexNormalizer.SupportedTypes`, and its `authorships`
was a list. No substitution occurred and none was needed.

| Work id | Type | Authorships | Bytes | sha256 |
|---|---|---|---|---|
| W1527104720 | conference-paper | 4 | 3165 | `1947528e186f9b3a8fac8043ea89bf7be712cef7399ce45bc13a9cec04b97549` |
| W1556784394 | book | 4 | 3997 | `f7aaed7ee7ba215b4eeacc4e05c2dd4be3ce5e668ae397c21b17ae1b06979a29` |
| W1566273181 | conference-paper | 3 | 2522 | `13f4dc8d1d8937be7c1de0b5d2a5530d61a4dfc00ec697e96f707dfab5ff849b` |
| W1758159151 | conference-paper | 2 | 1766 | `a11872aedd92b5b8820afaa26886ca07bdca3aadca7e008c56157fa6a1b3de77` |
| W1970926764 | article | 3 | 2949 | `eae1f1672d282f95797b16b3da9dbc00e2168dbf1191e6c7c804a91538017562` |
| W1999298106 | article | 1 | 969 | `c73d80d12c34759d1313fb54a68712b6a573c94e773a18d7440de9f9e7641b36` |
| W2021685712 | conference-paper | 4 | 4456 | `4a5633527fbb06c6e39caf94f982d407a9867d1f8bdbbc20d9819fd9add7cce5` |
| W2050141867 | article | 5 | 5559 | `f0aaf26423e4efa37d88f551ffc9578901dcb323a21cfb783449e836427ca0d7` |
| W2058539995 | article | 3 | 2561 | `d11a74f02f08a54cf8a2026a52541c30550483f939411581ddf5f6fa2dcafcee` |
| W2113936660 | conference-paper | 2 | 1671 | `e2edd780814688e0dfa0eb19a218c1be78cb093154c0e5b96a7b25a65d265b17` |
| W2124862004 | article | 3 | 3108 | `ed46606c694d70445b9007a5df0db63106b8430343c2819223fbb0f297f75a64` |
| W2165301438 | conference-paper | 2 | 1794 | `9e8fe3704c1126a8877654ba8bd6d747b631aa79b3d54a4cbf0969f97f340cf8` |
| W2178761808 | article | 19 | 24497 | `8f0fd8a97198b4d4e4f97cd43c8f3789f31741c18da6d3ffaf000c75258a4f73` |
| W2761321544 | review | 6 | 18010 | `3b37e3beea8def2e6176b52304e65a78807d3bd3e0867f0ad98ac3ca18c5d413` |
| W2762050160 | article | 9 | 10504 | `db807cde832fb52dc4e1a24eba3c12aaf5aff74e09552085e9f1cdffa0a12aa8` |
| W2771498260 | conference-paper | 3 | 2824 | `cd1f62d708679c16d1428170c7824c7517c160cb7bce0730b13fbd63a3ca6aff` |
| W2945867520 | article | 4 | 4076 | `ba55151a62f45f4e275c6f3362d5c104e202ed97937f893d71797fa38e739fec` |
| W2951635356 | article | 4 | 5064 | `a224016557aa93422104f094933dbca16e3e495644a539f260ccf104bf8c3e52` |
| W2970660110 | article | 5 | 5025 | `df38c4313ee9b7820011c48c9477cf76ee05db6ee65ada8f9114dc2970e2e4fb` |
| W3015015751 | article | 2 | 2308 | `d2d714ce695e8c9546acaa7fa46efa81943e4519e065823f82fe464802630daa` |
| W3024072922 | review | 6 | 4619 | `5482749aa5a983da3cc8486e46a8d52dc9a1ddacef1ce2f5af7583bf8c83de87` |
| W3192069909 | review | 4 | 3786 | `17c2ed467dec63f87ce2e3684a7352a060047ce6571e7fe754f70bc7591a7693` |
| W3206111957 | article | 3 | 2731 | `e479c9f40836347259912f3d5445ce7ce8049b08b4108089b55bdd9d9d17674d` |
| W3211093741 | review | 4 | 4219 | `e4f81cdde1a267783a633f7044ea2f424704d18a93ddb0e780cdef57789d3a86` |
| W4304775299 | article | 6 | 7064 | `5b6714f6c64451f418ac6ddc3c7ec367de3bbe815a41211d8cc9bd5f440b4837` |

Type mix: `article` 13, `conference-paper` 7, `review` 4, `book` 1 — identical to
the 25 works carried by the superseded envelopes, so nothing was lost or
replaced. Total 129244 bytes; largest file 24497 bytes.

## Crossref: one work-list envelope per file (10/10 kept)

Endpoint: `GET https://api.crossref.org/works?filter=doi:<url-encoded doi>&rows=1&select=DOI,title,issued,author,type,container-title`

- 25 requests, one per unique DOI of those OpenAlex works, ascending work id.
- 24 responses were usable. One was recorded as `skipped`:
  `10.1090/conm/588` (W1556784394), a `book` whose Crossref item carries no
  `author` list, so it cannot satisfy the documented item shape. It was not
  rewritten and not silently counted.
- No `404` occurred, so the non-fatal `404` path went unused.
- Selection: the six candidates carrying an author `ORCID` were kept first
  (`10.1002/widm.1333`, `10.3390/applmech1020007`, `10.1371/journal.ppat.1008762`,
  `10.3390/s21186285`, `10.1109/jiot.2022.3191951`, `10.3390/s21217172`), then
  four filled the limit in work-id order
  (`10.1007/978-3-540-77004-6_10`, `10.1007/978-3-642-14577-3_10`,
  `10.1007/bfb0034833`, `10.1529/biophysj.108.134601`) — 10 kept.
- 14 candidates were not kept, solely because the order caps the set at 10:
  `10.1109/msp.2004.80`, `10.1109/sc.2010.46`, `10.1016/j.jhydrol.2007.02.028`,
  `10.1007/s004190050117`, `10.1145/1572532.1572543`,
  `10.1089/106652701753216503`, `10.1109/icpp.2006.34`,
  `10.1016/j.molcel.2015.10.016`, `10.1016/j.biomaterials.2017.10.005`,
  `10.1016/j.cmpb.2017.10.014`, `10.1109/bibm.2017.8217966`,
  `10.3389/fbuil.2019.00064`, `10.1186/s40537-019-0217-0`,
  `10.1016/j.apacoust.2022.109031`. No byte cap forced a drop in this run.
- Types kept: `journal-article` 7, `book-chapter` 3. Total 12730 bytes.

| File | DOI | Type | Authors | Bytes | sha256 |
|---|---|---|---|---|---|
| `crossref-worklist-widened-10.1002_widm.1333.json` | 10.1002/widm.1333 | journal-article | 5 | 2189 | `05f8c22b84f35bffa1dba99bfe6ad5ba5d0282c82d5b271638559141dbf5d26a` |
| `crossref-worklist-widened-10.1007_978-3-540-77004-6_10.json` | 10.1007/978-3-540-77004-6_10 | book-chapter | 4 | 951 | `3917e8adac5ac4ae69fba96f25f1c8cc8476eaaa1e299ea483f92e224712fe5c` |
| `crossref-worklist-widened-10.1007_978-3-642-14577-3_10.json` | 10.1007/978-3-642-14577-3_10 | book-chapter | 3 | 804 | `6ee20dbdade9eea858c612c6df3386f1027b3ff1bce49e39f3af8a9ca15d9c08` |
| `crossref-worklist-widened-10.1007_bfb0034833.json` | 10.1007/bfb0034833 | book-chapter | 2 | 685 | `d3cdbfb3b7256d8a34295e7f3243bb66d2584e81eb36d8e44256282436eb056c` |
| `crossref-worklist-widened-10.1109_jiot.2022.3191951.json` | 10.1109/jiot.2022.3191951 | journal-article | 3 | 1296 | `e731d67fbaf330a0ab25419070c83db05c5e104130d777c632c56096c66b78bc` |
| `crossref-worklist-widened-10.1371_journal.ppat.1008762.json` | 10.1371/journal.ppat.1008762 | journal-article | 6 | 1466 | `a15ee31a70ea2f8d0cdb84857c6b0ea59323350598acbe0c8dda59f1edaad7b6` |
| `crossref-worklist-widened-10.1529_biophysj.108.134601.json` | 10.1529/biophysj.108.134601 | journal-article | 3 | 848 | `573202d036c4ee506ccb7c8fc29263fb47881908de09567e951fb3a080465a8a` |
| `crossref-worklist-widened-10.3390_applmech1020007.json` | 10.3390/applmech1020007 | journal-article | 2 | 1210 | `8d8403a3c7af17d416bc2fa6e1df5a634f86dcdeb3db13e4392bec6d578a2ecb` |
| `crossref-worklist-widened-10.3390_s21186285.json` | 10.3390/s21186285 | journal-article | 4 | 1552 | `d27598fac83164590ddd42ba3b01609efe1f193e5d4c77114d4389aa9dd0a89a` |
| `crossref-worklist-widened-10.3390_s21217172.json` | 10.3390/s21217172 | journal-article | 4 | 1729 | `a11d92ee172fe411038aaf5a8edafb5507f541ea5da6a765b2bebb497b397a60` |

## Caps and safety, measured

- **No DBLP request.** `fetch_parser_shape_corpus.py` has no DBLP URL constant;
  the proven range at `/tmp/dblp-part.gz` was not read, not re-fetched and not
  needed. DBLP requests: 0.
- Requests: 50 total (25 OpenAlex + 25 Crossref + 0 DBLP + 0 ORCID), one-second
  delay, project `User-Agent`, redirects refused, `Accept-Encoding: identity`
  enforced so the stored bytes are the bytes received.
- Every response was parsed and shape-checked **in memory before any write**, so
  a failed run would have left `datasets/` untouched.
- Per-file cap 262144 bytes: maximum observed 24497 bytes.
- Committed payload: the whole sample is **41 files / 238260 bytes**; validator
  C17 reports **277399 bytes** under `datasets/samples/` including the README
  (cap 1048576, headroom 771177). Payload excluding the README is **255712
  bytes**. The replacement added **141974 bytes** and removed 303303.
- No credentials, no AWS, no S3, no cookies, no other host.

## Parser-shape proof (no Scala run needed)

From `python3 datasets/scripts/fetch_parser_shape_corpus.py --check`, exit 0:

```text
SHAPE PROOF
  openalex_files_expected=25 single_work_objects=25 with_id=25 with_type=25 with_authorships=25 unsupported_types=0
  crossref_worklist_files=10 items_total=10 items_with_exactly_one=10 with_DOI=10 with_type=10 with_author=10
  openalex_type_counts=article(13), book(1), conference-paper(7), review(4)
  crossref_type_counts=book-chapter(3), journal-article(7)
  samples_payload_bytes=277399 cap=1048576 headroom=771177
CHECK: files_checked=35 failures=0
CHECK: PASS
```

Each OpenAlex file is one JSON document on one line (the API's own trailing
newline is part of the received bytes). Each Crossref file is a `work-list`
envelope, so the top level is not `message-type: work` and `CrossrefNormalizer.items`
finds `message.items`.

## Provenance updates

- `dataset-manifest.yaml`: `widened_snapshot.totals` now reports 41 files /
  238260 bytes / cap 1048576 / headroom 810316, and the run-03 and run-04
  request counts separately. A new `parser_shape_correction` block records the
  two reject codes, the superseded counts, the request counts, the skip, the
  type mix, the replacement payload and the shape proof. The `openalex` and
  `crossref` source entries carry the exact endpoint shape, the retrieval
  command, the subset rule, and byte size + sha256 for every file. The DBLP
  source entry and the `dblp_range_exception` block are untouched.
- `samples/README.md`: the 14 superseded rows are gone and 35 measured rows are
  present; the section states that the external inputs follow the Phase 4
  documented shapes and names `OPENALEX_UNSUPPORTED_TYPE` and
  `CROSSREF_EMPTY_DOCUMENT` as the reason for the correction.
- `checksums/samples.sha256`: 50 lines, exactly one per committed sample/schema
  artefact; `fetch_widened_corpus.py --check` and
  `fetch_sample.sh --verify-only` both verify 50/50.
- `checksums/integrity-policy.md`: section 5 gains the run-04 bullet. No new
  exception, no new route, no cap change; `fetch_sample.sh` is byte-identical
  (sha256 `020f941688b7448b710d8b9f44d2fd9b0e7eb62126a501fea9c15f0c0f63cd1f`) and
  `fetch_widened_corpus.py` is unchanged (sha256
  `dfc214cd24e3fef0e410fff98a97b56f802671bebaaece36f59e077effe06234`).

## Commands and exit codes

Environment for every command: `PATH="$HOME/.local/bin:$PATH"`,
`JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"` (Temurin
17.0.21+9), run from `/home/mngo/projects/ScholarChain`.

| # | Command | Exit |
|---|---|---|
| 1 | superseded inventory: `wc -c` + `sha256sum` over the 14 files | 0 — 303303 bytes recorded before removal |
| 2 | `rm -f datasets/samples/raw/openalex-widened-*.json datasets/samples/raw/crossref-widened-*.json` | 0 |
| 3 | `python3 -m py_compile datasets/scripts/fetch_parser_shape_corpus.py` | 0 |
| 4 | `python3 datasets/scripts/fetch_parser_shape_corpus.py` (dry run) | 0 |
| 5 | `python3 datasets/scripts/fetch_parser_shape_corpus.py --confirm` | 0 — 35 files, 141974 bytes, `REQUESTS: total=50`, `ACQUISITION: PASS` |
| 6 | `python3 datasets/scripts/fetch_widened_corpus.py --check` | 0 — `checked=50 failures=0`, `CHECK: PASS` |
| 7 | `sh datasets/scripts/fetch_sample.sh --verify-only` | 0 — `checked=50 failures=0`, `PASS verify-only` |
| 8 | `sh datasets/scripts/validate_manifest.sh` | 0 — `SUMMARY passed=27 failed=0` |
| 9 | `python3 datasets/scripts/generate_sample.py --check` | 0 |
| 10 | `python3 datasets/scripts/fetch_parser_shape_corpus.py --check` (first attempt) | **1** — defect in the new checker: `len()` applied to an int counter. The per-file shape loop had already passed 35/35; the count guard then raised `TypeError` |
| 11 | `python3 -m py_compile` + `sha256sum` after the fix | 0 — new sha256 `a9710ac4…e6bb`, 33508 bytes |
| 12 | `python3 datasets/scripts/fetch_parser_shape_corpus.py --check` (re-run) | 0 — `files_checked=35 failures=0`, `CHECK: PASS` |
| 13 | `bash scripts/build/check.sh` | 0 — `PASS`, 904 tests, `recorded_at=2026-11-01T02:52:53.107Z` |
| 14 | `python3 datasets/scripts/validate_manifest.py` (post-provenance) | 0 — `SUMMARY passed=27 failed=0` |
| 15 | `python3 datasets/scripts/fetch_widened_corpus.py --check` (post-provenance) | 0 |
| 16 | `sh datasets/scripts/fetch_sample.sh --verify-only` (post-provenance) | 0 |
| 17 | `python3 datasets/scripts/fetch_parser_shape_corpus.py --check` (post-provenance) | 0 |
| 18 | payload accounting (`os.walk` sum) | 0 — 41 files / 238260 bytes; samples 277399 incl. README, 255712 excl. |
| 19 | `git status --porcelain` | 0 — changes only under `datasets/**` and `docs/agent-runs/phase-06/preconditions/**` |

Every command's exact output is in
`docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-04.log`. The
`bash scripts/build/check.sh` transcript is 50,640,695 bytes of third-party sbt
and Hadoop DEBUG output; the log records its summary lines, the 904-test count
and the exit code rather than pasting that transcript, matching run-03 practice.

## Assumptions

1. The 25 work ids are exactly the works carried by the five superseded
   envelopes; the file-level reject in P2 lost all of them, so re-fetching them
   one by one restores the same work set. The observed type mix matches, which
   is consistent evidence that the set did not move.
2. `OpenAlexNormalizer.SupportedTypes` and `CrossrefNormalizer.SupportedTypes`
   were read from the Scala sources as the contract; both lists are copied into
   the script as constants and used as hard gates.
3. Phase 4 reads these sources as JSON Lines, one document per line; the API
   returns one line for each of these requests, so byte-for-byte storage keeps
   the documented shape. A pretty-printed body would be refused by the script.
4. The Crossref item for `10.1090/conm/588` has no `author` because the DOI is a
   proceedings volume; skipping it is a shape decision, not a data loss claim.
5. The `widened_snapshot` totals now describe the committed snapshot (41 files),
   with the run-03 and run-04 request counts reported separately rather than
   summed into one misleading number.

## Risks

1. **The 10-file Crossref cap hides 14 usable records.** They were fetched,
   validated and counted, but only the 10 kept files are committed. A downstream
   order that needs a specific one of the 14 must request it; it cannot be
   recovered from the committed payload.
2. **API responses are live data.** The committed bytes are pinned by sha256 and
   are the durable artefact; re-requesting the same URL later may return
   different bytes. No coverage or scale claim may be made from 25 + 10 files.
3. **Crossref `author` is optional in the DOI's metadata.** A shape-valid file
   can still have a thin author list; the selection prefers ORCID-bearing
   records but does not require every record to carry one.
4. **This run did not prove the Phase 4 acceptance.** It proves the input shapes
   and checksums. Only the re-issued P2 run can show `accepted=25+10, rejected=0`.
5. **The first `--check` invocation exited 1 on a checker defect.** The defect
   was in the checker, not the data, and is preserved in the log rather than
   deleted; the fixed checker re-ran to a pass over the same unchanged bytes.

## Manual action and next gate

No dataset action is pending. The orchestrator must re-issue the P2 order over the
corrected 41-file snapshot (both runs plus the determinism diff), after which the
H7 human gate decides whether the widened inputs are approved for Phase 6. No AWS,
EMR, Terraform or cost gate is involved in this run.
