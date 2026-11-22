# Schema note — DBLP XML

- **Dataset:** `dblp`
- **Manifest schema version:** `dblp.dtd dated May 10, 2023`
- **Official schema:** <https://dblp.org/xml/dblp.dtd>, committed verbatim at
  `datasets/schemas/dblp.dtd` (13134 bytes, retrieved 2026-10-24)
- **Evidence class:** observed for the DTD; the record sample is **synthetic**

## Record anatomy

The DTD declares a single root element and a flat sequence of record elements:

```
<!ELEMENT dblp (article|inproceedings|proceedings|book|incollection|
                phdthesis|mastersthesis|www|person|data)*>
```

Every record element is a flat element with attributes and a sequence of field
children. There is no nesting below the record element except inside `person`.

```
<dblp>
  <article key="..." mdate="YYYY-MM-DD" publtype="..." reviewid="..." rating="..." cdate="...">
    <author>...</author>
    <title>...</title>
    <year>...</year>
    ...
  </article>
</dblp>
```

### Required

- `key` (`CDATA #REQUIRED`) on every record element. This is the **DBLP key** and
  the primary key of the dataset.

### Optional attributes

- `mdate` — modification date, the only usable incremental-reconciliation hook.
- `cdate` — creation date.
- `publtype` (`NMTOKENS`), `reviewid`, `rating` — record-classification hints.

### Field children (`%field;` entity)

`author`, `editor`, `title`, `booktitle`, `pages`, `year`, `address`, `journal`,
`volume`, `number`, `month`, `url`, `ee`, `cdrom`, `cite`, `publisher`, `note`,
`crossref`, `isbn`, `series`, `school`, `chapter`, `publnr`, `stream`, `rel`.

All are repeatable and all may be absent. `author` is `(#PCDATA)`, one single
person per element, in the order printed on the publication. `title` is built
from a `%titlecontents;` entity, so it may contain mixed markup rather than a
plain string.

### `person` records

```
<!ELEMENT person ((author*, (note|url|cite)*)|crossref) >
```

A `person` element carries the persistent DBLP person identifier in `key` and
the display name in `author`. It is the DBLP-side identity anchor and is the only
record type that describes a researcher rather than a publication.

## Identifier forms

| Field | Form | Notes |
|---|---|---|
| `key` | `journals/<venue>/<vol>/<id>`, `conf/<venue>/<year>/<id>`, `reference/...`, `people/<pid>` | Path-like, case-sensitive, stable. Person keys are the DBLP person ID. |
| `ee` | an HTTP(S) URL | Carries `https://doi.org/<doi>` for many records but is not a DOI field. DOI extraction is a parser policy, not a schema guarantee. |
| `crossref` | another DBLP key | Intra-corpus reference to the parent record. |

## Encoding and nullability

- The DTD declares **no** character encoding. The dump's XML declaration carries
  one; it was **not verified** because the dump was not retrieved. Parse using
  the declaration in the file, never an assumed encoding.
- Every field child is optional. Absence means "not recorded by DBLP", which is
  not the same as "no such value exists".
- Records may contain non-ASCII characters in names and titles; XML entity
  references and numeric character references both occur.

## Committed sample

`datasets/samples/raw/dblp-record.synthetic.xml` is **SYNTHETIC**. It is not a
DBLP record. It exists only to exercise the DTD shape offline.

Why no observed record sample was committed: the full dump is 1.0G
(documented, 2026-10-24 listing) and `https://dblp.org/search/publ/api` returned
the string `Making sure you're not a bot!` behind **HTTP 202** on 2026-10-24, so
no single real record could be retrieved within the 256 KiB bound.

## Linkage keys

Fields used to link this dataset to the others. Normalisation rules for each identifier type are in [`identifier-normalisation.md`](identifier-normalisation.md); precedence follows its evidence hierarchy (DOI, then ORCID, then source-local keys).

| Field | Identifier type | Linkage note |
|---|---|---|
| `key` (record attribute) | DBLP key | Authoritative within DBLP only; kept verbatim, never lowercased |
| `ee` (when it is a `https://doi.org/…` URL) | DOI | Extracted by parser policy, then DOI-normalised; not a guaranteed DOI field |
| `author/@orcid` (DTD `orcid CDATA #IMPLIED`) | ORCID iD | Optional; outranks any name match when present on both sides |

## Open items

- Verify the dump's XML declaration encoding and record it in the manifest.
- Measure the real record count when the ingestion work order runs.
