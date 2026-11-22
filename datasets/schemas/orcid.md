# Schema note — ORCID

- **Dataset:** `orcid`
- **Manifest schema version:** ORCID public API v3.0 record schema (XML); bulk
  archive records are XML from 2018 onward
- **Official documentation:**
  <https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/>,
  <https://pub.orcid.org/v3.0/>
- **Evidence class:** observed (bounded person record)

## Record anatomy

ORCID XML is namespace-heavy. Namespace URIs observed in the committed sample:

```
person            http://www.orcid.org/ns/person
personal-details  http://www.orcid.org/ns/personal-details
researcher-url    http://www.orcid.org/ns/researcher-url
email             http://www.orcid.org/ns/email
address           http://www.orcid.org/ns/address
keyword           http://www.orcid.org/ns/keyword
external-identifier http://www.orcid.org/ns/external-identifier
common            http://www.orcid.org/ns/common
```

Any parser must be namespace-aware. Tag-name matching without namespaces is
wrong for this dataset.

### Person element (observed)

```
<person:person path="/0000-0002-6814-660X/person">
  <common:last-modified-date>...</common:last-modified-date>
  <person:name visibility="public" path="0000-0002-6814-660X">
    <personal-details:given-names>...</personal-details:given-names>
    <personal-details:family-name>...</personal-details:family-name>
  </person:name>
  <researcher-url:researcher-urls path="...">
    <researcher-url:researcher-url put-code="..." visibility="public" path="..." display-index="1">
      <researcher-url:url>...</researcher-url:url>
    </researcher-url:researcher-url>
  </researcher-url:researcher-urls>
  <email:emails path="..."/>
  <address:addresses path="..."/>
  <keyword:keywords path="..."/>
  <external-identifier:external-identifiers path="..."/>
</person:person>
```

### Required / optional

- `path` on the root is the ORCID iD route and is always present on a valid
  record.
- `person:name` is optional in principle: a record may publish no name.
- Collection elements (`emails`, `addresses`, `keywords`, `external-identifiers`,
  `researcher-urls`) are present as empty containers when the owner published
  nothing, as observed in the sample.
- Every item element carries `put-code` (stable within the record) and
  `visibility` (`public`, `limited`, `private`, `registered_only`). **Only
  `public` items appear in the public data file.**

### Activities

Employment, education, works, fundings and peer reviews live under the
`activities` namespace, in a **separate archive** in the bulk distribution. A
person-only extraction is therefore incomplete by design.

## Identifier forms

| Identifier | Form | Validation |
|---|---|---|
| ORCID iD | `dddd-dddd-dddd-dddX`, `https://orcid.org/<id>` | 16 characters; final character is an ISO 7064 MOD 11-2 check digit (validate in `core`, not in the dataset layer) |
| DOI (external identifier) | `doi:10.xxxx/...` or bare in `external-id-value` | Strip prefix, lowercase |
| Source path | `/0000-0002-6814-660X/person` | Route, not an identifier |

## Encoding and nullability

- XML declaration observed: `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>`.
- Names may contain diacritics and non-Latin scripts.
- `given-names` is optional; `family-name` is optional. A single-string name can
  occur in `credit-name`, which is not modelled in this note because it was not
  observed.

## Committed sample

`datasets/samples/raw/orcid-person.xml` (3497 bytes) is an **observed** public
record retrieved from `https://pub.orcid.org/v3.0/0000-0002-6814-660X/person`.
It contains a name and one public researcher URL and empty collection
containers. It contains no email address value.

## Linkage keys

Fields used to link this dataset to the others. Normalisation rules for each identifier type are in [`identifier-normalisation.md`](identifier-normalisation.md); precedence follows its evidence hierarchy (DOI, then ORCID, then source-local keys).

| Field | Identifier type | Linkage note |
|---|---|---|
| `path` (root) | ORCID iD | Always present on a valid record; the person key |
| `external-identifiers/…/external-id-value` where the type is DOI | DOI | Strip a `doi:` prefix, then DOI-normalise |

## Open items

- Verify bulk-archive file naming from a real archive member.
- Confirm whether the bulk archive embeds the same XML as the API or a
  bulk-specific wrapper.
