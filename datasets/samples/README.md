# Committed samples

Every file here is deliberately tiny. Nothing in this directory is a corpus, a
snapshot, or a substitute for one.

Total committed sample payload under `samples/` excluding this README: **17452
bytes** (limit 1048576 bytes). Byte sizes and checksums below were measured on
2026-10-24 with `wc -c` and `sha256sum`. They are reproduced in
`../checksums/samples.sha256`.

## Observed samples (retrieved by `dataset-engineer` on 2026-10-24)

| File | Origin | Retrieved | Licence | Bytes | sha256 | Evidence |
|---|---|---|---|---|---|---|
| `raw/dblp-xml-readme.txt` | `https://dblp.org/xml/README.txt` | 2026-10-24 | CC0 1.0 (DBLP metadata licence; this file is the licence text itself) | 3601 | `a7ad1781b2e47b34ea393fcd93d02070583330357240d9797a6a66a56f2cb52f` | observed |
| `raw/dblp.xml.gz.md5` | `https://dblp.org/xml/dblp.xml.gz.md5` | 2026-10-24 | CC0 1.0 (DBLP metadata licence) | 46 | `5a4f9938161514db91bea73620d549cfd622245fbc3c67e596f57cc99d3ccec2` | observed |
| `raw/crossref-work.json` | `https://api.crossref.org/works?rows=1&sort=is-referenced-by-count&order=desc&select=DOI,title,type,issued,author` | 2026-10-24 | Crossref metadata terms; see `../licenses/crossref.md` | 885 | `e751c8c70c0d7b91d10785919c0b51feb4f24c8b7e7c89083d91bf224e77997c` | observed |
| `raw/openalex-work.json` | `https://api.openalex.org/works/doi:10.1016/s0021-9258(19)52451-6?select=id,doi,title,publication_year,type,authorships` | 2026-10-24 | CC0 (OpenAlex data licence) | 3386 | `8ed341d9ac8d3f5752bcab124bf94bbb5fd18588eb2f5f4795f2810023d68997` | observed |
| `raw/orcid-person.xml` | `https://pub.orcid.org/v3.0/0000-0002-6814-660X/person` | 2026-10-24 | CC0 1.0 Universal | 3497 | `3a0b530af04fd5021995e64f1a036719c8e5139d5b8709a473d207c7abc75a2e` | observed |
| `raw/opencitations-meta.json` | `https://opencitations.net/meta/api/v1/metadata/doi:10.1016/s0021-9258(19)52451-6` | 2026-10-24 | CC0 (OpenCitations data licence) | 716 | `8782c6b1d246bd65fb9885853286d72c526b8ba522f04c0298804785d03b849e` | observed |

Notes on the observed set:

- These are **API and documentation responses**, not snapshot records. An API
  record is not evidence about the snapshot's field set.
- The Crossref and OpenAlex samples describe the same DOI, so the pair also
  demonstrates cross-source DOI linkage. The DOI
  `10.1016/s0021-9258(19)52451-6` was read from the Crossref response; it was not
  invented.
- The ORCID iD `0000-0002-6814-660X` was read from an ORCID `expanded-search`
  response for `family-name:Smith` on 2026-10-24 and then used to request the
  person record. It is a public ORCID record, and no email value is present in
  the committed file.
- No DBLP record could be observed: the search API answered **HTTP 202** with an
  anti-bot HTML page on 2026-10-24, and the dump is 1.0G.

## Synthetic fixture (NOT observed data)

| File | Nature | Bytes | sha256 | Evidence |
|---|---|---|---|---|
| `raw/dblp-record.synthetic.xml` | SYNTHETIC. Hand-written to exercise the DBLP DTD shape. Contains no real bibliographic data: the key is `synthetic/ScholarChain/2026/schema-conformance`, the venue is invented, and the URL uses the reserved `example.invalid` domain. | 1174 | `354299a4be6066c9340e2061e7f1d1102210baf7ec707ffa96745df6c1bd8096` | synthetic |

The file carries an XML comment stating that it is synthetic. It must never be
loaded into a pipeline as if it were a DBLP record, never be counted as a DBLP
record, and never appear in a coverage or size claim.

## Generated sample

| File | Produced by | Bytes | sha256 |
|---|---|---|---|
| `generated/linkage-sample.jsonl` | `python3 datasets/scripts/generate_sample.py` (seed `20261024`) | 4147 | `f0b7948d15f1e89ef67ade3eed97b444551a00eae5162d675348f576bb66bd92` |

`linkage-sample.jsonl` is derived from five raw files by a deterministic rule
recorded in the file's own first line. The five inputs are the fixed `SOURCES`
list in `../scripts/generate_sample.py`: `raw/dblp-record.synthetic.xml`,
`raw/crossref-work.json`, `raw/openalex-work.json`, `raw/orcid-person.xml` and
`raw/opencitations-meta.json`.

- seed `20261024`;
- row order by `sha256(str(seed) + U+001F + row_id)` ascending;
- limit 100 rows (5 are available);
- JSON keys sorted, fixed separators, no timestamps.

Each row carries `evidence_kind` — `observed` or `synthetic` — so a derived row
always advertises whether its source was observed. Rerunning the generator is
byte-identical; `python3 datasets/scripts/generate_sample.py --check` proves it.

## Licence summary

See `../licenses/` for the exact quoted statements.

- DBLP, OpenAlex, ORCID and OpenCitations release their metadata under CC0 1.0
  Public Domain Dedication. The ORCID CC0 waiver does not cover the ORCID name
  or marks.
- Crossref is **not** CC0. Its own statement allows that "almost none of the
  metadata is subject to copyright, and you may use it for any purpose. Some
  abstracts contained in the metadata may be subject to copyright by
  publishers or authors." Abstracts therefore need a separate rights review
  before storage or display.

## Reproducing

```sh
# offline: verify every committed sample
sh datasets/scripts/fetch_sample.sh --verify-only

# offline: rebuild the generated sample and compare
python3 datasets/scripts/generate_sample.py --check

# online, bounded: what each fetch would do (no bytes fetched)
sh datasets/scripts/fetch_sample.sh

# online, bounded: re-fetch one sample (hard cap 65536 bytes here)
sh datasets/scripts/fetch_sample.sh --confirm --max-bytes 65536 --only crossref_work
```
