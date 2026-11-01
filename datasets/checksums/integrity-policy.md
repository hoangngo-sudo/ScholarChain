# Integrity policy

- **Owner:** `dataset-engineer`
- **Access date:** 2026-10-24
- **Rule:** a checksum value is recorded only if it was observed. No value in
  this directory is computed from an assumption, a memory, or a hope.

## 1. Committed samples

`samples.sha256` uses the standard `sha256sum` format (`<sha256>  <path>`), with
paths relative to `datasets/`. Every committed file under `samples/` and every
committed schema artefact under `schemas/` has exactly one line.

Verify offline:

```sh
sh datasets/scripts/fetch_sample.sh --verify-only
```

or directly:

```sh
cd datasets && sha256sum -c checksums/samples.sha256
```

Recompute after `sh datasets/scripts/fetch_sample.sh --confirm --max-bytes N`.
If a fetch produces a different sha256 than the recorded one, the committed
sample and the recorded checksum disagree and the fetch script exits non-zero
without writing. That is intentional: it means either the source changed or the
recorded value is wrong.

`fetch_sample.sh` is **unchanged** and still denies every full-corpus URL. One
route exists outside it, and only one; it is documented in section 5.

## 2. Full snapshots — how a checksum is obtained

A full snapshot is never downloaded by this repository. When a downstream owner
(`hadoop-engineer`, `spark-engineer`) ingests one, the checksum is obtained as
follows and recorded in that run's immutable run manifest.

### DBLP

1. Retrieve `https://dblp.org/xml/dblp.xml.gz.md5` (46 bytes; a point-in-time
   copy is committed at `samples/raw/dblp.xml.gz.md5`).
2. Verify the downloaded dump against that md5.
3. Compute `sha256` of the downloaded object and record it.

The md5 is **not** restated in this repository as a durable value, because DBLP
rebuilds the dump daily and the sidecar changes with it. The committed sidecar
is evidence of the format and of the 2026-10-24 build, not a permanent checksum.

### OpenAlex

1. Read `manifest.json` for the format first; it carries `content_length` per
   entity and overall, and is written last, so its presence marks a complete
   release.
2. Compare each downloaded part's byte size to `content_length`.
3. Compute `sha256` per part and record it.

ETag is **not** an integrity signal here: multipart uploads make ETags
non-content-derived. No OpenAlex checksum value is committed.

### ORCID

1. Cite the file DOI (`10.23640/07243.30375589.v1` for the 2025 file) as the
   version anchor.
2. Whether ORCID publishes a checksum beside the archive is **unverified**.
3. Compute `sha256` per archive part and record it. No value is committed.

### Crossref

1. Cite the file DOI (`10.13003/nggf-vt1j`) and release-notes DOI
   (`10.64000/7s70g-drz77`) as version anchors. Both are documented, not
   re-read on the page in this session.
2. No published checksum was observed.
3. Compute `sha256` per tar part and record it. No value is committed.

### OpenCitations

1. The dump date in the filename is the version anchor
   (Index `2026-07-28`, Meta `2026-06-27`; documented, not re-read in this
   session).
2. No published checksum was observed.
3. Compute `sha256` per archive and record it. No value is committed.

## 3. HTTP ETag policy

- `ETag` may be recorded as an **observation aid** for a single-part HTTP
  response, never as the integrity record.
- `ETag` is never used as a content hash, because its derivation depends on the
  server and on multipart transfer.
- The integrity record for any artefact is a `sha256` computed locally from the
  bytes that were actually stored.

## 4. What must appear in a run manifest

For every artefact a run consumes:

```text
source_url
snapshot_date
retrieval_command
byte_size
sha256
license_record_reference
transformation_code_revision
output_location
timestamp
run_id
```

A run manifest missing any of those is not evidence and must not be cited in a
report.

## 5. The single documented exception to the `fetch_sample.sh` denylist

`fetch_sample.sh` denies every full-corpus object, including
`https://dblp.org/xml/dblp.xml.gz`. Human decision H8 authorised **one** narrow
route around that denylist. It is the only exception in this repository, and it
is implemented in a separate script:

- **Script:** `scripts/fetch_widened_corpus.py`. `fetch_sample.sh` itself was
  **not modified** — no URL was added to its allowlist, no denylist pattern was
  removed, and its `--verify-only`, `--confirm` and `--max-bytes` behaviour is
  unchanged (sha256
  `020f941688b7448b710d8b9f44d2fd9b0e7eb62126a501fea9c15f0c0f63cd1f`).
- **Fixed range:** exactly one `GET https://dblp.org/xml/dblp.xml.gz` with
  `Range: bytes=0-1048575`, requiring HTTP `206`, a `Content-Range` beginning
  `bytes 0-1048575/`, and exactly `1048576` response bytes. There is no loop, no
  second range, no redirect and no other DBLP URL.
- **Proven-range reuse:** `--reuse-cached-range PATH` uses only the range proven
  by run `P1`-02, verifying sha256
  `7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8`, printing
  `DBLP: reused range sha256=... (no request made)` and making **no** DBLP
  request. A file with any other hash is rejected; there is no fallback to a
  request.
- **Cap accounting — one statement, two scopes that do not compete.**
  - **Per-order new-payload cap for the widened acquisition: `400000` bytes**
    of new payload written under `samples/`. Run 03 wrote **399,589** bytes
    (headroom 411); the run-04 parser-shape correction wrote **141,974** bytes
    under its own order's `400000`-byte cap (headroom 258,026). The widened
    payload committed today is **238,260 bytes across 41 files**
    (`399589 - 303303` superseded `+ 141974` replacement `= 238260`).
  - **Repository committed-sample cap: `1048576` bytes** (`SAMPLE_SIZE_CAP`,
    validator C17), unchanged, measured over every file under
    `datasets/samples/` including `samples/README.md`. Observed:
    **277,399 bytes across 50 files**, headroom `771177`.
  - **Per-file cap: `262144` bytes** in both scripts; the observed maximum is
    `24497` bytes. The DBLP selection stays at most 200 records / `262144`
    bytes.
  - **Per-run request caps (unchanged):** `fetch_widened_corpus.py` at most 5
    OpenAlex + 5 ORCID + 25 Crossref; `fetch_parser_shape_corpus.py` exactly 25
    OpenAlex + at most 25 Crossref and no DBLP URL constant. Run 04 spent its
    budget of **50 requests = 25 OpenAlex + 25 Crossref, 0 DBLP, 0 ORCID**,
    which is inside human decision H5 ("5 ORCIDs x up to 5 works") plus the
    matching Crossref records. H5 bounds the ORCID-centroid OpenAlex sampling
    only; the DBLP and Crossref counts are bounded by the `262144`-byte
    per-file and `400000`-byte per-order caps, not by H5.
  - **No cap was exceeded** in run 03 or run 04. Every cap is a constant in the
    script that owns it, and no runtime option can raise one.
- **A higher cap requires a new human decision.** Widening any cap is a human
  decision, not a script option.
- **Byte fidelity:** `json`/`xml` bodies are stored byte-for-byte as received,
  never re-serialised, and the selected DBLP records are copied unchanged into a
  DTD-free wrapper.
- **No credentials, no S3, no AWS, no authenticated endpoint, no cookies.**
- **Provenance:** the run that used this exception is recorded in
  `docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-03.md`
  with each file's source, retrieval date, licence, byte size and sha256, and
  the manifest entry is `widened_snapshot` in `dataset-manifest.yaml`.
- **Run-04 parser-shape correction (no new exception).** Five
  `samples/raw/openalex-widened-<orcid>.json` search envelopes and nine
  `samples/raw/crossref-widened-<doi-slug>.json` single-work responses were
  replaced, after their byte sizes and sha256 were measured and recorded, with
  25 `openalex-work-widened-<W-id>.json` bare work objects and 10
  `crossref-worklist-widened-<doi-slug>.json` work-list envelopes. The reason is
  the two Phase 4 reject codes `OPENALEX_UNSUPPORTED_TYPE` and
  `CROSSREF_EMPTY_DOCUMENT`, measured in
  `docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md`; the
  removal inventory is in
  `docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-04.log` and
  the result is in `report-dataset-engineer-run-04.md`. The route, the fixed
  range, the denylist and the `fetch_sample.sh` bytes are unchanged. The new
  work lives in `scripts/fetch_parser_shape_corpus.py` (sha256
  `a9710ac47486aca9fccbdf95589ef7cddf64ba51e558d40d8708f8f2d8e8e6bb`): 25
  OpenAlex requests, at most 25 Crossref requests, no DBLP URL constant. The
  byte and request caps it obeys are the two stated under *Cap accounting*
  above, unchanged by this correction; it introduced no new cap and no new
  exception.
- **Widening the exception** (a different range, a second source object, or a
  higher cap) requires a new human decision. It is not an option of this
  script.
