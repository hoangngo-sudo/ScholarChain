# Work order — Phase 6 precondition P1b: re-acquire OpenAlex and Crossref in the Phase 4 input shapes (dataset-engineer)

Follow-on to order `P1` run 03. Owner: `dataset-engineer`. Artifact authority:
`datasets/**`. The signed Phase 4/5 records are untouched.

## Why

P2 run `phase04-widened-001` rejected all external inputs, correctly:

| Source | Records | Reason code | Cause |
|---|---|---|---|
| OpenAlex | 5/5 rejected | `OPENALEX_UNSUPPORTED_TYPE` | the files are search **envelopes** (`{"meta","results"}`); `OpenAlexNormalizer` reads one bare work object per line |
| Crossref | 9/9 rejected | `CROSSREF_EMPTY_DOCUMENT` | the files are single-work responses (`message-type: "work"`); `CrossrefNormalizer.items` reads `message.items` or a bare work object |

The Phase 4 input contract is documented in
`modules/hadoop/src/main/scala/dev/scholarchain/hadoop/job/ExternalNormalizeJob.scala`
and `CrossrefNormalizer.scala`. The corpus, not the parser, must be corrected.

## Scope

Replace ONLY the OpenAlex and Crossref files. The DBLP sample, the ORCID files
and the OpenCitations sample are unchanged and must not be re-fetched. **No DBLP
request is authorised for this order**; reuse the range via the existing
`--reuse-cached-range` mode when the script needs the DBLP bytes (it does not,
unless you re-run the whole acquisition).

### Superseded files (remove after recording their bytes and sha256)

- `datasets/samples/raw/openalex-widened-<orcid>.json` (5 search envelopes)
- `datasets/samples/raw/crossref-widened-<doi-slug>.json` (9 single-work responses)

Their sha256 values stay in the run-03 report and log; the run-04 report records
that they were replaced and why. Never edit a run-01/02/03 record.

### New OpenAlex files (25 requests, one per work)

For each work id in the superseded envelopes, in ascending work-id order:

```text
GET https://api.openalex.org/works/<W-id>?select=id,doi,title,publication_year,type,authorships
```

Store the response body byte-for-byte as
`datasets/samples/raw/openalex-work-widened-<W-id>.json`.

All 25 works in the superseded envelopes have a supported Phase 4 type
(`article` 13, `review` 4, `conference-paper` 7, `book` 1), so no substitution is
expected. If a re-fetched record has an unsupported type or a missing `type`,
STOP with `BLOCKED-ON`; do not silently drop it.

### New Crossref files (one request per unique DOI, at most 25, at most 10 kept)

```text
GET https://api.crossref.org/works?filter=doi:<url-encoded DOI>&rows=1&select=DOI,title,issued,author,type,container-title
```

The response is a `work-list` envelope with `message.items`, which is the shape
the parser reads. Store it byte-for-byte as
`datasets/samples/raw/crossref-worklist-widened-<doi-slug>.json`.

Keep the same selection rule as P1: prefer records carrying at least one author
`ORCID`, then fill from the remainder, at most 10, at least 5. A Crossref `404`
is recorded as `skipped` and is not fatal; any other non-200 fails the order.

## Caps and safety

- No credentials, no AWS, no DBLP request, no other host.
- No single file above 262,144 bytes.
- Total committed payload under `datasets/samples/` after the replacement must
  remain under 1,048,576 bytes (validator C17). Report the exact total.
- `User-Agent` identifies the project; 1-second delay between requests.

## Provenance updates

1. `datasets/dataset-manifest.yaml`: replace the superseded source entries with
   the new ones; record the exact endpoint shape, retrieval command, byte size
   and sha256 per file; keep the DBLP range block and its exception unchanged.
2. `datasets/samples/README.md`: remove the superseded rows, add the new rows
   (origin, date, licence, bytes, sha256, `observed`), and add one line stating
   that the external inputs follow the Phase 4 documented shapes, with the two
   reject reason codes that motivated the correction.
3. `datasets/checksums/samples.sha256`: remove superseded lines, add measured
   lines for every new file.
4. `datasets/checksums/integrity-policy.md`: no new exception is needed; state
   only what changed if the existing text names the superseded files.

## Validation (paste exact output + exit codes)

```sh
python3 datasets/scripts/fetch_widened_corpus.py --check
sh datasets/scripts/fetch_sample.sh --verify-only
sh datasets/scripts/validate_manifest.sh
python3 datasets/scripts/generate_sample.py --check
bash scripts/build/check.sh
```

Plus one parser-shape proof that needs no Scala run: for every new OpenAlex file
the top-level object is a work object with `id`, `type`, `authorships`; for
every new Crossref file `message.items` has exactly one item with `DOI`,
`type`, `author`. Print the counts.

## Evidence

- `docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-04.md`
- `docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-04.log`

Do not modify run-01/02/03 files, `fetch_sample.sh`, Scala, or `build.sbt`.
