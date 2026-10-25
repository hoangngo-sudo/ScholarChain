# Licence record — OpenAlex

- **Dataset:** `openalex`
- **Owner of this record:** `dataset-engineer`
- **Access date:** 2026-10-24
- **Evidence class:** documented (quoted from a page the orchestrator verified;
  the same page returned HTTP 403 to this session)

## Exact quoted statement

Source: <https://openalex.org/about>

> Our data is CC0, our code is open source, and our governance is transparent.

Verification status: the sentence is quoted from the Phase 3 work order's
verified provenance facts (retrieved by the orchestrator on 2026-10-24).
`dataset-engineer` attempted the same page on 2026-10-24 and received **HTTP
403** with a 2053-byte body, so the sentence was **not** re-read in this
session. It is therefore recorded as `documented`, not `observed`.

Supporting observation from a different official page: the snapshot
documentation at
<https://help.openalex.org/download-all-data/openalex-snapshot> (fetched
2026-10-24, 48607 bytes) documents that the bucket root carries `LICENSE.txt`
and `RELEASE_NOTES.txt`, and that each entity and format carries a
`manifest.json` written last. The authoritative licence for a given release is
that `LICENSE.txt`; it has not been retrieved.

## Permitted

- CC0 places the data in the public domain: copy, modify, distribute and build
  derived works, including commercially, without permission.
- Derived coauthorship edges, topic assignments and evidence bundles may be
  published.

## Prohibited or constrained

- The CC0 statement is about **data**. Code and governance have separate terms;
  do not restate them as CC0 without checking each repository.
- Author names, ORCID links and affiliations remain personal data. CC0 waives
  copyright and database rights, not data-protection obligations.
- Do not infer attributes that OpenAlex does not publish.
- Confirm `LICENSE.txt` from the specific release before ingesting it; a later
  release could differ.

## Open item

- Re-read <https://openalex.org/about> from a browser-capable client, or read
  `s3://openalex/LICENSE.txt` for the 2026-09 release, and promote this record
  from `documented` to `observed`.
