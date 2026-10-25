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
