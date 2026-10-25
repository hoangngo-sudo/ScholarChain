# Schema notes

One note per selected dataset, plus the shared identifier policy.

| Dataset | Note | Schema version recorded in the manifest |
|---|---|---|
| `dblp` | `dblp.md` | `dblp.dtd` dated May 10, 2023 |
| `openalex` | `openalex.md` | `openalex-snapshot-2026-09` |
| `orcid` | `orcid.md` | ORCID public API v3.0 (XML) |
| `crossref` | `crossref.md` | Crossref REST message schema `1.0.0` |
| `opencitations` | `opencitations.md` | OpenCitations Index v2 / Meta v1 |
| linkage | `identifier-normalisation.md` | policy, versioned with the manifest |

`dblp.dtd` is the official DBLP schema, committed verbatim (13134 bytes,
retrieved 2026-10-24 from <https://dblp.org/xml/dblp.dtd>). It is the only
machine-readable schema in this directory; the other notes are hand-written and
name each field they describe as observed, documented or unverified.

Rules for these notes:

- Describe only what was observed in a committed sample or read on an official
  page. Anything else is written as an open item.
- Never present a field-projected API sample as the snapshot schema.
- Never invent a column name for a CSV dump.
