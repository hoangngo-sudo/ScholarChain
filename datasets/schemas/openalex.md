# Schema note — OpenAlex

- **Dataset:** `openalex`
- **Manifest schema version:** `openalex-snapshot-2026-09`; API record schema as
  served on 2026-10-24
- **Official documentation:**
  <https://help.openalex.org/download-all-data/openalex-snapshot>,
  <https://docs.openalex.org/>
- **Evidence class:** observed for the single API work record; documented for
  the snapshot file layout

## Two shapes, one entity model

1. **Snapshot** — `JSON Lines` per entity, one folder per entity type under
   `/data/jsonl/` (or `/data/parquet/`), plus a `manifest.json` per entity and
   per format, written last, carrying `content_length`.
2. **API** — the same entities served as JSON. The committed sample is API
   output (`datasets/samples/raw/openalex-work.json`, 3386 bytes).

Snapshot records are a superset of what a field-projected API call returns.
Never treat a field-projected API sample as a statement about snapshot fields.

## Work record anatomy (observed fields)

| Field | Type | Notes |
|---|---|---|
| `id` | string URL, `https://openalex.org/W...` | OpenAlex work identifier |
| `doi` | string URL, `https://doi.org/...` | Present for most modern works; absent otherwise |
| `title` | string | Nullable |
| `publication_year` | integer | Nullable |
| `type` | string enum, e.g. `article` | Coarse work type |
| `authorships` | array | Ordered authorship list |

### Authorship object

| Field | Notes |
|---|---|
| `author_position` | `first`, `middle`, `last` — position, not an index |
| `author.id` | `https://openalex.org/A...` |
| `author.display_name` | display string, not a canonical name |
| `author.orcid` | ORCID iD URL or `null` (nullable in the observed record) |
| `institutions[].id` | `https://openalex.org/I...` |
| `institutions[].ror` | `https://ror.org/...` or `null` |
| `institutions[].country_code` | ISO 3166-1 alpha-2 |
| `raw_author_name` | the string as printed on the work |
| `raw_affiliation_strings` | free-text affiliations, unreliable |
| `is_corresponding` | boolean |

`author.id` is an OpenAlex reconstruction, not an authoritative identity. It is
evidence for entity resolution, never a decision.

## Nullability and encoding

- UTF-8 JSON. Keys are flat strings; arrays are ordered.
- Almost every field is nullable. `doi`, `orcid`, `ror` and `publication_year`
  are frequently `null` and must be modelled as optional.
- Snapshot records carry an `abstract_inverted_index` object, not plain abstract
  text. Reconstructing text is a lossy transform and must be labelled as derived.

## Identifier forms

| Identifier | Form | Normalisation |
|---|---|---|
| OpenAlex work | `https://openalex.org/W` + digits | Keep the bare `W...` internally |
| OpenAlex author | `https://openalex.org/A` + digits | Keep the bare `A...` |
| OpenAlex institution | `https://openalex.org/I` + digits | Keep the bare `I...` |
| DOI | `https://doi.org/10.x/...` | Strip the resolver prefix, lowercase |
| ROR | `https://ror.org/` + 9-character id | Keep the bare id |

## Linkage keys

Fields used to link this dataset to the others. Normalisation rules for each identifier type are in [`identifier-normalisation.md`](identifier-normalisation.md); precedence follows its evidence hierarchy (DOI, then ORCID, then source-local keys).

| Field | Identifier type | Linkage note |
|---|---|---|
| `doi` | DOI | Strip the `https://doi.org/` prefix, then DOI-normalise; the primary cross-source join |
| `id` | OpenAlex work ID (`W…`) | Joins OpenCitations `openalex:` tokens |
| `authorships[].author.orcid` | ORCID iD | Nullable; strip `https://orcid.org/` |
| `authorships[].author.id` | OpenAlex author ID (`A…`) | Within OpenAlex only |

## Open items

- Snapshot field superset not enumerated from a real snapshot part.
- `updated_date` reconciliation field not observed in a snapshot record.
