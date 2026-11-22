# Schema note — Crossref

- **Dataset:** `crossref`
- **Manifest schema version:** Crossref REST message schema, `message-version`
  `1.0.0` as observed on 2026-10-24; the public data file contains the same work
  objects as JSON lines
- **Official documentation:**
  <https://www.crossref.org/documentation/retrieve-metadata/rest-api/>,
  <https://api.crossref.org/>
- **Evidence class:** observed

## Envelope

An API list response is an envelope; a public-data-file line is a bare work
object. A parser must handle both.

```
{
  "status": "ok",
  "message-type": "work-list",
  "message-version": "1.0.0",
  "message": {
    "total-results": <integer>,
    "items-per-page": <integer>,
    "items": [ <work>, ... ]
  }
}
```

`total-results` is a live API counter. It is **not** a snapshot record count and
must never be recorded as one.

## Work object (observed fields)

| Field | Type | Notes |
|---|---|---|
| `DOI` | string | Lowercase in the observed record; the primary key |
| `title` | array of string | An array even when there is one title |
| `type` | string, e.g. `journal-article` | Coarse type |
| `issued.date-parts` | `[[year, month?, day?]]` | Partial dates are normal |
| `author` | array | Ordered; see below |
| `container-title` | array of string | Journal or proceedings title |
| `license` | array of objects | Per-record licence statements, when supplied |
| `reference` | array of objects | Reference list, when supplied; uneven coverage |
| `funder` | array of objects | Funder identifiers and award numbers |
| `abstract` | string | May be copyrighted; excluded from this project's storage |

### Author object (observed)

```json
{"given": "...", "family": "...", "sequence": "first",
 "affiliation": [], "role": [{"vocabulary": "crossref", "role": "author"}]}
```

- `sequence` is `first` or `additional`. Position is expressed by the array
  order plus this flag, not by an index field.
- `ORCID` appears on authors where the member supplied it; it is **not** present
  in the observed record, so it must be modelled as optional.
- `affiliation` is a list of name strings, not ROR identifiers. ROR may appear in
  `affiliation[].id` on some records; unverified here.

## Encoding and nullability

- UTF-8 JSON. Field names are case-sensitive and irregular (`DOI` is uppercase,
  `container-title` is hyphenated).
- Almost every field is optional. Missing `title` does not mean untitled.
- Dates are partial arrays; never assume month or day.

## Identifier forms

| Identifier | Form | Normalisation |
|---|---|---|
| DOI | `10.<registrant>/<suffix>` | Lowercase; strip any `https://doi.org/` prefix; strip a minted `doi:` prefix |
| ORCID | `https://orcid.org/<id>` or bare | Keep the bare 16-character form |
| Funder | `10.13039/<id>` | DOI form of a funder identifier |
| ROR | `https://ror.org/<id>` | Bare id |

## Committed sample

`datasets/samples/raw/crossref-work.json` (885 bytes) is an **observed** API
response for the single work with the highest Crossref
`is-referenced-by-count` at retrieval time, projected to five fields. It is a
list envelope with one item.

## Linkage keys

Fields used to link this dataset to the others. Normalisation rules for each identifier type are in [`identifier-normalisation.md`](identifier-normalisation.md); precedence follows its evidence hierarchy (DOI, then ORCID, then source-local keys).

| Field | Identifier type | Linkage note |
|---|---|---|
| `DOI` | DOI | The record's primary key; DOI-normalise before joining |
| `author[].ORCID` | ORCID iD | Optional (absent in the observed record) |

## Open items

- Public-data-file line shape not observed; assumed to be the bare work object
  as documented by the page.
- `reference` and `license` arrays not observed in the committed sample, because
  the projected call did not request them.
