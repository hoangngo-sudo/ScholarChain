# Licence record — OpenCitations

- **Dataset:** `opencitations` (OpenCitations Index and OpenCitations Meta)
- **Owner of this record:** `dataset-engineer`
- **Access date:** 2026-10-24
- **Evidence class:** observed (bounded fetch, HTML stripped locally and not
  committed)

## Exact quoted statement

Source: <https://opencitations.net/about> (fetched 2026-10-24, 119364 bytes).

> The data held in any of the OpenCitations datasets are available under a
> Creative Commons public domain dedication (CC0)

Same page, for the surrounding material:

> The text of the web pages that comprise the OpenCitations website is available
> under a Creative Commons Attribution 4.0 licence

> the software is released under the ISC licence

## Permitted

- Copy, modify and redistribute the citation and bibliographic data, including
  commercially, without permission.
- Publish derived citation edges, citation-neighbourhood features and evidence
  paths.

## Prohibited or constrained

- The CC0 statement covers **data**. The website text is CC BY 4.0 and requires
  attribution; the software is ISC and requires its notice to be retained. Do
  not describe code or documentation as CC0.
- Author names and OMID person identifiers are personal data. OMID person
  references must not be joined to any private source.
- Absence of a citation edge is not evidence that no citation exists; do not
  state negative citation claims.

## Open items

- Dump dates and sizes are recorded from the orchestrator-verified download
  listing: Meta 2026-06-27 (147M+ entities, 8.4 GB zipped / 56 GB uncompressed),
  Index 2026-07-28 (2.5 billion+ citations, 36 GB zipped / 250 GB uncompressed).
  They were not re-read on <https://download.opencitations.net/> in this
  session and are therefore `documented`, not `observed`.
- No per-dump checksum was observed.
