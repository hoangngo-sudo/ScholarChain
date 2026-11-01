# Committed samples

Every file here is deliberately tiny. Nothing in this directory is a corpus, a
snapshot, or a substitute for one.

Total committed sample payload under `samples/` excluding this README: **255712
bytes** (limit 1048576 bytes). Byte sizes and checksums below were measured on
2026-10-24 with `wc -c` and `sha256sum` (Phase 3 samples), on 2026-10-31 with
`wc -c` and `sha256sum` (the widened snapshot in section 2, first acquisition),
and on 2026-10-31 with `wc -c` and `sha256sum` (the run-04 parser-shape
replacement of the OpenAlex and Crossref inputs). They are reproduced in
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

## Widened snapshot (retrieved by `dataset-engineer` on 2026-10-31)

`snapshot_id: samples-2026-10-31-widened`. Forty-one files, **238260 bytes** in
total, every one `observed`. The DBLP range, the five ORCID person records and
the original acquisition are produced by
`python3 datasets/scripts/fetch_widened_corpus.py` (run 03,
`docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-03.md`). The
OpenAlex and Crossref inputs were re-acquired in the Phase 4 parser shapes by
`python3 datasets/scripts/fetch_parser_shape_corpus.py --confirm` (run 04,
`docs/agent-runs/phase-06/preconditions/report-dataset-engineer-run-04.md`).

**The external inputs follow the Phase 4 documented shapes.** The superseded
files were five OpenAlex search envelopes and nine Crossref single-work
responses, and Phase 4 rejected all fourteen with
`OPENALEX_UNSUPPORTED_TYPE` (file-level, because an envelope has no top-level
`type`) and `CROSSREF_EMPTY_DOCUMENT` (file-level, because a single-work
response has no `message.items`). The replacement files are one bare OpenAlex
work object per file and one Crossref `work-list` envelope with exactly one
`message.items` item per file. The measured payloads are in
`docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md`.

| File | Origin | Retrieved | Licence | Bytes | sha256 | Evidence |
|---|---|---|---|---|---|---|
| `raw/dblp-widened-2026-10-31.xml` | `https://dblp.org/xml/dblp.xml.gz` — gzip prefix from `Range: bytes=0-1048575` of the 2026-10-31 dump (proven range reused; no request made in this run) | 2026-10-31 | CC0 1.0 (DBLP metadata licence) | 30576 | `fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41` | observed |
| `raw/openalex-work-widened-W1527104720.json` | `https://api.openalex.org/works/W1527104720?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 3165 | `1947528e186f9b3a8fac8043ea89bf7be712cef7399ce45bc13a9cec04b97549` | observed |
| `raw/openalex-work-widened-W1556784394.json` | `https://api.openalex.org/works/W1556784394?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 3997 | `f7aaed7ee7ba215b4eeacc4e05c2dd4be3ce5e668ae397c21b17ae1b06979a29` | observed |
| `raw/openalex-work-widened-W1566273181.json` | `https://api.openalex.org/works/W1566273181?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2522 | `13f4dc8d1d8937be7c1de0b5d2a5530d61a4dfc00ec697e96f707dfab5ff849b` | observed |
| `raw/openalex-work-widened-W1758159151.json` | `https://api.openalex.org/works/W1758159151?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 1766 | `a11872aedd92b5b8820afaa26886ca07bdca3aadca7e008c56157fa6a1b3de77` | observed |
| `raw/openalex-work-widened-W1970926764.json` | `https://api.openalex.org/works/W1970926764?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2949 | `eae1f1672d282f95797b16b3da9dbc00e2168dbf1191e6c7c804a91538017562` | observed |
| `raw/openalex-work-widened-W1999298106.json` | `https://api.openalex.org/works/W1999298106?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 969 | `c73d80d12c34759d1313fb54a68712b6a573c94e773a18d7440de9f9e7641b36` | observed |
| `raw/openalex-work-widened-W2021685712.json` | `https://api.openalex.org/works/W2021685712?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 4456 | `4a5633527fbb06c6e39caf94f982d407a9867d1f8bdbbc20d9819fd9add7cce5` | observed |
| `raw/openalex-work-widened-W2050141867.json` | `https://api.openalex.org/works/W2050141867?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 5559 | `f0aaf26423e4efa37d88f551ffc9578901dcb323a21cfb783449e836427ca0d7` | observed |
| `raw/openalex-work-widened-W2058539995.json` | `https://api.openalex.org/works/W2058539995?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2561 | `d11a74f02f08a54cf8a2026a52541c30550483f939411581ddf5f6fa2dcafcee` | observed |
| `raw/openalex-work-widened-W2113936660.json` | `https://api.openalex.org/works/W2113936660?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 1671 | `e2edd780814688e0dfa0eb19a218c1be78cb093154c0e5b96a7b25a65d265b17` | observed |
| `raw/openalex-work-widened-W2124862004.json` | `https://api.openalex.org/works/W2124862004?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 3108 | `ed46606c694d70445b9007a5df0db63106b8430343c2819223fbb0f297f75a64` | observed |
| `raw/openalex-work-widened-W2165301438.json` | `https://api.openalex.org/works/W2165301438?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 1794 | `9e8fe3704c1126a8877654ba8bd6d747b631aa79b3d54a4cbf0969f97f340cf8` | observed |
| `raw/openalex-work-widened-W2178761808.json` | `https://api.openalex.org/works/W2178761808?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 24497 | `8f0fd8a97198b4d4e4f97cd43c8f3789f31741c18da6d3ffaf000c75258a4f73` | observed |
| `raw/openalex-work-widened-W2761321544.json` | `https://api.openalex.org/works/W2761321544?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 18010 | `3b37e3beea8def2e6176b52304e65a78807d3bd3e0867f0ad98ac3ca18c5d413` | observed |
| `raw/openalex-work-widened-W2762050160.json` | `https://api.openalex.org/works/W2762050160?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 10504 | `db807cde832fb52dc4e1a24eba3c12aaf5aff74e09552085e9f1cdffa0a12aa8` | observed |
| `raw/openalex-work-widened-W2771498260.json` | `https://api.openalex.org/works/W2771498260?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2824 | `cd1f62d708679c16d1428170c7824c7517c160cb7bce0730b13fbd63a3ca6aff` | observed |
| `raw/openalex-work-widened-W2945867520.json` | `https://api.openalex.org/works/W2945867520?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 4076 | `ba55151a62f45f4e275c6f3362d5c104e202ed97937f893d71797fa38e739fec` | observed |
| `raw/openalex-work-widened-W2951635356.json` | `https://api.openalex.org/works/W2951635356?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 5064 | `a224016557aa93422104f094933dbca16e3e495644a539f260ccf104bf8c3e52` | observed |
| `raw/openalex-work-widened-W2970660110.json` | `https://api.openalex.org/works/W2970660110?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 5025 | `df38c4313ee9b7820011c48c9477cf76ee05db6ee65ada8f9114dc2970e2e4fb` | observed |
| `raw/openalex-work-widened-W3015015751.json` | `https://api.openalex.org/works/W3015015751?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2308 | `d2d714ce695e8c9546acaa7fa46efa81943e4519e065823f82fe464802630daa` | observed |
| `raw/openalex-work-widened-W3024072922.json` | `https://api.openalex.org/works/W3024072922?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 4619 | `5482749aa5a983da3cc8486e46a8d52dc9a1ddacef1ce2f5af7583bf8c83de87` | observed |
| `raw/openalex-work-widened-W3192069909.json` | `https://api.openalex.org/works/W3192069909?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 3786 | `17c2ed467dec63f87ce2e3684a7352a060047ce6571e7fe754f70bc7591a7693` | observed |
| `raw/openalex-work-widened-W3206111957.json` | `https://api.openalex.org/works/W3206111957?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 2731 | `e479c9f40836347259912f3d5445ce7ce8049b08b4108089b55bdd9d9d17674d` | observed |
| `raw/openalex-work-widened-W3211093741.json` | `https://api.openalex.org/works/W3211093741?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 4219 | `e4f81cdde1a267783a633f7044ea2f424704d18a93ddb0e780cdef57789d3a86` | observed |
| `raw/openalex-work-widened-W4304775299.json` | `https://api.openalex.org/works/W4304775299?select=id,doi,title,publication_year,type,authorships` | 2026-10-31 | CC0 (OpenAlex data licence) | 7064 | `5b6714f6c64451f418ac6ddc3c7ec367de3bbe815a41211d8cc9bd5f440b4837` | observed |
| `raw/orcid-widened-0000-0002-9669-5067.xml` | `https://pub.orcid.org/v3.0/0000-0002-9669-5067/person` | 2026-10-31 | CC0 1.0 Universal (ORCID name and marks excluded) | 11826 | `30c44ede6bb01bc98e026ab0bbd432b5f6b40585b7fb3a6a077b5ad2d2715cf0` | observed |
| `raw/orcid-widened-0000-0001-9199-2110.xml` | `https://pub.orcid.org/v3.0/0000-0001-9199-2110/person` | 2026-10-31 | CC0 1.0 Universal (ORCID name and marks excluded) | 7793 | `b71e81430a235591bba28b740a6650706ee391d3142cb4e2fd1d27539559bb06` | observed |
| `raw/orcid-widened-0000-0002-7380-5876.xml` | `https://pub.orcid.org/v3.0/0000-0002-7380-5876/person` | 2026-10-31 | CC0 1.0 Universal (ORCID name and marks excluded) | 23546 | `a008bab48944eb04792475b8bbcd2b343c5e826c3794da296a869d2b643f3877` | observed |
| `raw/orcid-widened-0000-0001-9649-1358.xml` | `https://pub.orcid.org/v3.0/0000-0001-9649-1358/person` | 2026-10-31 | CC0 1.0 Universal (ORCID name and marks excluded) | 16727 | `569a3a7f28a2e543203ec2ab6d3a8a342d5222785e7c3f632386f6cd7f151799` | observed |
| `raw/orcid-widened-0000-0003-2123-8221.xml` | `https://pub.orcid.org/v3.0/0000-0003-2123-8221/person` | 2026-10-31 | CC0 1.0 Universal (ORCID name and marks excluded) | 5818 | `d410f693d71e9922ae7e4052b5e4ae3b2b475b703080a48e03ca441e0a48fc7b` | observed |
| `raw/crossref-worklist-widened-10.1002_widm.1333.json` | `https://api.crossref.org/works?filter=doi:10.1002%2Fwidm.1333&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 2189 | `05f8c22b84f35bffa1dba99bfe6ad5ba5d0282c82d5b271638559141dbf5d26a` | observed |
| `raw/crossref-worklist-widened-10.1007_978-3-540-77004-6_10.json` | `https://api.crossref.org/works?filter=doi:10.1007%2F978-3-540-77004-6_10&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 951 | `3917e8adac5ac4ae69fba96f25f1c8cc8476eaaa1e299ea483f92e224712fe5c` | observed |
| `raw/crossref-worklist-widened-10.1007_978-3-642-14577-3_10.json` | `https://api.crossref.org/works?filter=doi:10.1007%2F978-3-642-14577-3_10&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 804 | `6ee20dbdade9eea858c612c6df3386f1027b3ff1bce49e39f3af8a9ca15d9c08` | observed |
| `raw/crossref-worklist-widened-10.1007_bfb0034833.json` | `https://api.crossref.org/works?filter=doi:10.1007%2Fbfb0034833&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 685 | `d3cdbfb3b7256d8a34295e7f3243bb66d2584e81eb36d8e44256282436eb056c` | observed |
| `raw/crossref-worklist-widened-10.1109_jiot.2022.3191951.json` | `https://api.crossref.org/works?filter=doi:10.1109%2Fjiot.2022.3191951&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 1296 | `e731d67fbaf330a0ab25419070c83db05c5e104130d777c632c56096c66b78bc` | observed |
| `raw/crossref-worklist-widened-10.1371_journal.ppat.1008762.json` | `https://api.crossref.org/works?filter=doi:10.1371%2Fjournal.ppat.1008762&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 1466 | `a15ee31a70ea2f8d0cdb84857c6b0ea59323350598acbe0c8dda59f1edaad7b6` | observed |
| `raw/crossref-worklist-widened-10.1529_biophysj.108.134601.json` | `https://api.crossref.org/works?filter=doi:10.1529%2Fbiophysj.108.134601&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 848 | `573202d036c4ee506ccb7c8fc29263fb47881908de09567e951fb3a080465a8a` | observed |
| `raw/crossref-worklist-widened-10.3390_applmech1020007.json` | `https://api.crossref.org/works?filter=doi:10.3390%2Fapplmech1020007&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 1210 | `8d8403a3c7af17d416bc2fa6e1df5a634f86dcdeb3db13e4392bec6d578a2ecb` | observed |
| `raw/crossref-worklist-widened-10.3390_s21186285.json` | `https://api.crossref.org/works?filter=doi:10.3390%2Fs21186285&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 1552 | `d27598fac83164590ddd42ba3b01609efe1f193e5d4c77114d4389aa9dd0a89a` | observed |
| `raw/crossref-worklist-widened-10.3390_s21217172.json` | `https://api.crossref.org/works?filter=doi:10.3390%2Fs21217172&rows=1&select=DOI,title,issued,author,type,container-title` | 2026-10-31 | Crossref metadata terms; see `../licenses/crossref.md` | 1729 | `a11d92ee172fe411038aaf5a8edafb5507f541ea5da6a765b2bebb497b397a60` | observed |

### The upstream dump is mutable; the extracted file is the durable artefact

- **The upstream dump is mutable.** `https://dblp.org/xml/dblp.xml.gz` is rebuilt
  daily. The 1 MiB prefix these DBLP records came from carried
  `Last-Modified: Sat, 31 Oct 2026 23:05:53 GMT` and
  `ETag: "4286231f-65f2af465b2a8"` — that is, the dump was last modified on the
  retrieval day. Re-fetching the same range on a later day may return different
  bytes.
- **The extracted file is the durable artefact.**
  `raw/dblp-widened-2026-10-31.xml` stores the 59 selected records byte-for-byte
  and is pinned by sha256
  `fd93e58a1478d2f3fe143d2bfeacd0eb23773f3dc5c52190a6e5acbcb4e2ad41`. Downstream
  work cites that file and that hash, never "the DBLP dump".
- **This is a bounded prefix, not a snapshot.** It is the first 1048576 gzip
  bytes of a 1116087071-byte object: 9423915 decompressed bytes, 22219 complete
  records. It says nothing about the dump as a whole, and no coverage, recall or
  scale claim may be made from it.
- **Selection is deterministic and documented.** Records with at least one
  `<author orcid="...">`, minus records carrying a named entity outside
  `{amp, lt, gt, quot, apos}`, then every record whose authors include one of the
  five fixed ORCIDs, ordered by record key ascending. The rule, its constants and
  the expected 59 records / 30458 record bytes are in
  `../scripts/fetch_widened_corpus.py`.
- **Crossref selection rule (run 04).** Of the 25 DOIs carried by the OpenAlex
  works, 25 work-list requests were made and 24 responses were usable. One,
  `10.1090/conm/588`, was recorded as `skipped` because its Crossref item has no
  `author` list, so it cannot satisfy the documented item shape. The six
  candidates carrying an author ORCID were kept first and four filled the
  limit, giving ten files. No file was dropped for a byte cap in run 04; the
  measured detail is in `report-dataset-engineer-run-04.md`.
- **OpenAlex work set (run 04).** The 25 work ids are exactly the works carried
  by the five superseded envelopes, in ascending work-id order, and no work was
  substituted: the observed type mix is `article` 13, `conference-paper` 7,
  `review` 4, `book` 1, the same as the superseded envelopes.
- The same five ORCIDs are the only ORCIDs requested. No other identifier was
  substituted anywhere in the selection.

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
