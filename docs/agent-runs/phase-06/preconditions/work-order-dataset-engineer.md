# Work order — Phase 6 precondition: bounded widened corpus (dataset-engineer)

Phase 6 precondition order `P1`. Human source: `decisions.md` H4, H5, H7, H8.
Owner: `dataset-engineer`. Artifact authority: `datasets/**` only.
This order does not start Spark work and does not re-run Phase 4 or Phase 5.

## Goal

Produce a small **observed** corpus that carries author identifiers, so the
identifier-agreement path can fire in a real Phase 4 -> Phase 5 re-run. The
corpus is a bounded sample, not a snapshot and not a corpus.

## Safety contract (hard limits; a violation is a FAILED order)

1. **DBLP** is fetched by EXACTLY ONE range request:
   `GET https://dblp.org/xml/dblp.xml.gz` with `Range: bytes=0-1048575`.
   Require HTTP `206`, a `Content-Range` beginning `bytes 0-1048575/`, and
   exactly 1,048,576 response bytes. Never request the whole dump, never follow
   a redirect to a different object, never loop ranges.

   **Proven-range reuse.** The range observed by run `P1`-02 has sha256
   `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8` and is
   identical to the file the orchestrator holds at `/tmp/dblp-part.gz`. A run
   may set `--reuse-cached-range PATH` to use exactly those bytes and make NO
   DBLP request. That mode must: require the file, verify the sha256 above,
   print `DBLP: reused range sha256=... (no request made)`, and never contact
   `dblp.org`. It is the only permitted way to skip the request. On any failure
   after the range is obtained, keep `datasets/.cache/dblp-range-0-1048575.gz`;
   remove it before validation runs.
2. No other DBLP URL is contacted: every DBLP HTML, API and mirror path answers
   the anti-bot challenge and must not be used.
3. **OpenAlex**: at most 5 requests, one per ORCID, each
   `https://api.openalex.org/works?filter=authorships.author.orcid:<orcid>&per-page=5&select=id,doi,title,publication_year,type,authorships`.
4. **Crossref**: at most 25 requests, one per OpenAlex DOI,
   `https://api.crossref.org/works/<url-encoded doi>`.
5. **ORCID**: at most 5 requests,
   `https://pub.orcid.org/v3.0/<orcid>/person`.
6. Total bytes written under `datasets/samples/raw/` by this order must not
   exceed **400,000**; no single file may exceed **262,144**.
7. No credentials, no cookies, no authenticated endpoint, no S3, no AWS call.
8. A `User-Agent` identifying the project and a 1-second delay between requests.
9. `json`/`xml` response bodies are stored **byte-for-byte** as received; never
   re-serialize a response.

## The five ORCIDs are fixed to the **post-filter** ranking measured in
`decisions.md` (2026-10-31, after rule 4 was applied). The earlier revision of
this order carried a pre-filter ranking and run `P1` correctly refused it.

```text
0000-0002-9669-5067   (14)
0000-0001-9199-2110   (13)
0000-0002-7380-5876   (12)
0000-0001-9649-1358   (10)
0000-0003-2123-8221   (10)
```

The expected selection is 59 records / 30,458 record bytes, all `incollection`,
team sizes 1-6. Print the full ranking and both counts before applying any gate.

## Deliverable 1 — `datasets/scripts/fetch_widened_corpus.py`

Python 3 standard library only. Three modes:

- default (no arguments) = **dry run**: print every URL, byte cap and target
  path; fetch nothing, write nothing;
- `--confirm`: perform the acquisition under the safety contract;
- `--check`: offline. Re-verify every committed file named in
  `datasets/checksums/samples.sha256`, and if a cached range exists at
  `datasets/.cache/dblp-range-0-1048575.gz` (git-ignored, optional) re-derive
  the DBLP selection in memory and compare it byte-for-byte with the committed
  file. With no cache it prints `CHECK: selection N/A (no cached range)` and
  still exits 0.

### DBLP extraction rule (deterministic; document it in the script)

1. Decompress the 1 MiB gzip prefix with `zlib.decompressobj(31)`; a truncated
   stream is expected, so the final incomplete-deflate error is tolerated.
   Require at least 9,000,000 decompressed bytes.
2. Byte-scan only **complete** top-level records. Supported element names:
   `article`, `inproceedings`, `incollection`, `book`, `proceedings`,
   `phdthesis`, `mastersthesis`, `www`.
3. Keep a record only when it contains at least one `<author ... orcid="...">`.
4. Reject a record that contains a named entity reference outside
   `{amp, lt, gt, quot, apos}`. Reason: the Phase 4 parser runs with DTD support
   disabled, so a DTD-declared entity would be rejected as undeclared. This rule
   is part of the selection, not a cleanup step.
5. Count ORCIDs over the **kept** records (rule 4 applied); rank by
   `(count desc, orcid asc)`; the observed ranking must start with the five
   fixed ORCIDs above in that order (positions 4 and 5 tie at 10 and both are
   selected). Report the full ranking. A different ranking is a signal that the
   upstream range moved: fail the run and request an order amendment instead of
   substituting identifiers.
6. Select every kept record whose authors include one of the five ORCIDs,
   ordered by record `key` ascending, capped at 200 records and 262,144 bytes
   (drop the last records until both caps hold; require at least 20).
7. Write raw record bytes, unchanged, into
   `datasets/samples/raw/dblp-widened-2026-10-31.xml` with the exact prolog
   `<?xml version="1.0" encoding="ISO-8859-1"?>` and a `<dblp>` ... `</dblp>`
   wrapper. Do **not** emit a `DOCTYPE`: the sample is DTD-free by construction.
8. Record in the run log: HTTP status, `Content-Range`, `ETag`,
   `Last-Modified`, gzip byte count, sha256 of the 1 MiB range, decompressed
   byte count, complete-record count, kept-record count, the ORCID ranking, and
   the final record and byte counts.

### OpenAlex, Crossref, ORCID rule

- One OpenAlex file per ORCID: `samples/raw/openalex-widened-<orcid>.json`.
- One ORCID file per ORCID: `samples/raw/orcid-widened-<orcid>.xml`.
- Crossref: iterate the OpenAlex works in ascending OpenAlex work id; fetch every
  DOI; keep the first 10 records that carry at least one author `ORCID`, then
  fill any remainder from the first not-yet-kept records in the same order, to
  a maximum of 10 files named `samples/raw/crossref-widened-<doi-slug>.json`
  where `doi-slug` is the lowercase DOI with `/` and `:` replaced by `_` and
  every other character outside `[a-z0-9._-]` removed.
- If the 400,000-byte cap would be exceeded, drop Crossref files in reverse
  DOI order until it holds; never drop below 5.
- Fail the run (nonzero exit) if any required response is not HTTP 200, with
  one exception: a Crossref `404` means the DOI is not deposited in Crossref, so
  record `CROSSREF: doi=<doi> status=404 skipped` and continue. Any other
  non-200 from any source fails the run. At least 5 Crossref records must be
  kept.

## Deliverable 2 — provenance records

Update, without inventing values:

1. `datasets/dataset-manifest.yaml`: add entries for the widened snapshot
   (`snapshot_id: samples-2026-10-31-widened`) recording source, retrieval
   command, licence, observed byte size, sha256, format, selected subset rule,
   snapshot date, evidence class `observed`, and the DBLP range exception with
   its observed `ETag`, `Last-Modified` and `Content-Range`.
2. `datasets/samples/README.md`: one row per new file (origin, retrieved date,
   licence, bytes, sha256, evidence `observed`), plus a short section stating:
   the upstream dump is mutable (it was last modified on the retrieval day), the
   extracted file is the durable artefact, and the sample is a bounded prefix,
   not a snapshot.
3. `datasets/checksums/samples.sha256`: one line per new file, actual measured
   sha256.
4. `datasets/checksums/integrity-policy.md`: document the single documented
   exception to the `fetch_sample.sh` denylist (fixed range, fixed caps, new
   script) and state that `fetch_sample.sh` itself is unchanged.
5. `datasets/licenses/`: only if an existing licence record needs the widened
   snapshot date or URL; never rewrite a quoted statement.

Keep the synthetic DBLP fixture untouched and keep it labelled synthetic.

## Deliverable 3 — validation evidence

Run from the repository root and paste exact output with exit codes into
`docs/agent-runs/phase-06/preconditions/raw/dataset-validation.log`:

```sh
python3 datasets/scripts/fetch_widened_corpus.py --check
sh datasets/scripts/fetch_sample.sh --verify-only
sh datasets/scripts/validate_manifest.sh
python3 datasets/scripts/generate_sample.py --check
bash scripts/build/check.sh
```

The last command is the repository definition of done and refreshes the test
markers; a nonzero exit is a FAILED order.

## Acceptance

- The corpus is all `observed`; nothing synthetic is counted.
- Every new file has a manifest entry, a README row and a checksum.
- `validate_manifest.sh` reports `SUMMARY passed=N failed=0`, exit 0.
- `fetch_sample.sh --verify-only` exits 0.
- `generate_sample.py --check` exits 0.
- `bash scripts/build/check.sh` exits 0.
- The five ORCIDs are the five measured ones, and no URL outside the list above
  was contacted.

## Report

Return the 14-field report contract, plus the exact measured counts: gzip
bytes, decompressed bytes, complete records, kept records, ORCID ranking,
per-file bytes and sha256, total new bytes, and every command with its exit
code. Save it as
`docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-03.md`,
and save raw output as
`docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-03.log`.
Do not modify the run-01 or run-02 records.
