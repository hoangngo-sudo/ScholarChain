# Schema note — OpenCitations

- **Dataset:** `opencitations` (Index and Meta)
- **Manifest schema version:** OpenCitations Index v2 citation API and
  OpenCitations Meta v1 metadata API, as served on 2026-10-24
- **Official documentation:**
  <https://opencitations.net/>, <https://download.opencitations.net/>
- **Evidence class:** observed for the Meta JSON record and the Index error
  contract; documented for the CSV dumps

## Two products

| Product | Content | Committed observation |
|---|---|---|
| OpenCitations Index | citation edges (`oci`) between bibliographic entities | API error contract only |
| OpenCitations Meta | bibliographic entities with DOI, OpenAlex IDs and OMIDs | one 716-byte JSON record |

The bulk dumps are **CSV in a zip**; the APIs are JSON. Field names below are
the API names that were observed. CSV column names are **not asserted** here.

## Meta record anatomy (observed)

```json
[
  {
    "id": "doi:10.1016/s0021-9258(19)52451-6 openalex:W1775749144 omid:br/062082992",
    "title": "...",
    "author": "Lowry, OliverH. [omid:ra/0620184169]; Rosebrough, NiraJ. [omid:ra/0620184170]; ...",
    "pub_date": "1951-11",
    "issue": "1",
    "volume": "193",
    "venue": "Journal Of Biological Chemistry [doi:10.1074/jbc issn:0021-9258 issn:1083-351X openalex:S140251998 omid:br/06903738]",
    "page": "265-275",
    "type": "journal article",
    "publisher": "Elsevier Bv [crossref:78 omid:ra/0610116009]",
    "editor": ""
  }
]
```

### Critical shapes

- `id` is a **space-separated set of prefixed identifiers on one string**, not a
  single identifier. Split on whitespace; keep the `scheme:value` prefix on each
  token. `openalex:` here carries the bare `W...` identifier.
- `author` is a **semicolon-separated string of "Name [omid:...]" entries**. It
  is a display string, not structured authorship. Positional parsing is lossy
  and must be labelled derived.
- `venue` and `publisher` embed bracketed identifier blocks with their own
  `scheme:value` tokens, including `issn:`, `openalex:` and `omid:`.
- `editor` is an empty string when absent — an empty string, not `null`.
- `pub_date` is partially specified (`1951-11`).

## Index citation anatomy (observed contract only)

- The single-citation route is `/index/v2/citation/{oci}` and requires an
  **OCI**, not a DOI. On 2026-10-24, passing a DOI returned HTTP 400 with:
  a message stating the value is not valid for parameter `oci` and an example
  of the accepted form (`<oci>-<oci>`).
- The plural route operates on a DOI and returns the citing edges. Its response
  body was not retrieved, so the edge field names are **unverified**.
- No citation-count or edge sample is committed, because a real DOI with a very
  large citation set would exceed the 256 KiB bound and a DOI with a small set
  could not be identified without inventing one.

## Encoding and nullability

- UTF-8. JSON field names lowercase and stable within a version.
- Empty strings and missing keys both occur; `""` is not equivalent to absent.
- CSV dumps require a real CSV parser because list fields are quoted and contain
  commas and semicolons.

## Identifier forms

| Identifier | Form | Notes |
|---|---|---|
| OMID | `omid:br/<digits>` (bibliographic), `omid:ra/<digits>` (agent), `omid:` venue/publisher | Prefix is part of the identifier |
| DOI | `doi:10.xxxx/...` | Prefix is part of the identifier in OpenCitations |
| OpenAlex | `openalex:W...` | Bare `W` id, not a URL |
| ISSN | `issn:<8 chars>` | Hyphenated form observed |
| OCI | `<oci>-<oci>` per the API error example | Opaque citation identifier |

## Committed sample

`datasets/samples/raw/opencitations-meta.json` (716 bytes) is an **observed**
Meta API response for one DOI.

## Linkage keys

Fields used to link this dataset to the others. Normalisation rules for each identifier type are in [`identifier-normalisation.md`](identifier-normalisation.md); precedence follows its evidence hierarchy (DOI, then ORCID, then source-local keys).

| Field | Identifier type | Linkage note |
|---|---|---|
| `id` (each whitespace-separated `scheme:value` token) | DOI (`doi:`), OpenAlex work ID (`openalex:`), Meta ID (`omid:`) | Split the string first; treating it as one key breaks every join |
| `author` (`Name [omid:…]` entries) | OpenCitations Meta ID (OMID) | Split on `;` before reading the bracketed identifier; only `omid:` was observed in the committed sample |

## Open items

- Index edge JSON and CSV column names.
- Whether OMIDs remain stable across dump releases.
