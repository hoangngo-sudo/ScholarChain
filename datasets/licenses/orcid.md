# Licence record — ORCID public data file

- **Dataset:** `orcid`
- **Owner of this record:** `dataset-engineer`
- **Access date:** 2026-10-24
- **Evidence class:** observed (bounded fetch, HTML stripped locally and not
  committed)

## Exact quoted statements

Source: <https://info.orcid.org/public-data-file-use-policy/> (fetched
2026-10-24, 129105 bytes).

> The Public Data File is available under a Creative Commons CC0 1.0 Universal
> public domain dedication.

> Please note that the CC0 waiver does not apply to use of the ORCID, Inc. name,
> the ORCID service mark, and other ORCID marks and logos.

Source for the file identity: <https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/>
(fetched 2026-10-24, 171993 bytes) lists the annual public data files; the
current one is the 2025 file with DOI `10.23640/07243.30375589.v1`.

## Permitted

- Use, copy, modify and redistribute the public data file and derived
  bibliographic records under CC0 1.0.
- Publish derived identity-resolution evidence that names ORCID iDs as public
  identifiers.

## Prohibited or constrained

- The CC0 waiver does **not** cover the ORCID name, the ORCID service mark or
  ORCID logos. Do not use ORCID branding to imply endorsement.
- Read only fields the record owner marked public. Private field values are not
  in the public data file and must never be introduced from another source.
- Names, public researcher URLs, public email addresses and affiliations remain
  personal data. Apply purpose limitation and do not republish contact details
  in graph output, logs or prompts.
- Do not assert that an ORCID iD proves identity of a DBLP author name; it is
  evidence, not a decision.

## Notes on scope

- The archive is XML-only from 2018 onward and shipped as `.tar.gz`, split by
  the last three digits of the ORCID iD, with a separate activities archive.
- Redistribution of the archive itself inside this repository is not planned;
  only the bounded 3497-byte person record at
  `datasets/samples/raw/orcid-person.xml` is committed.
