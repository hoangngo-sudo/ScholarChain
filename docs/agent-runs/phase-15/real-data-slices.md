# Phase 15 — real DBLP data slices, 10.5k and 50k works (supervisor ruling 1)

Recorded 2026-11-20. Every number below was printed by the commands shown. Nothing here is estimated.

## 1. Source snapshot

| Field | Value |
|---|---|
| Source | `https://dblp.org/xml/dblp.xml.gz`, with `dblp.xml.gz.md5` and `dblp.dtd` from the same directory |
| License | CC0 1.0 (`datasets/licenses/dblp.md`) |
| Server `last-modified` | Thu, 19 Nov 2026 22:14:08 GMT |
| Download | started `2026-11-20T05:53Z`, finished `2026-11-20T05:55Z`, `curl -sS -f --retry 3 -C -` |
| Size | 1,122,310,554 bytes |
| MD5 (published) | `3aa5d12ca2c25d93172b75d0385ce890`; `md5sum -c dblp.xml.gz.md5` → `dblp.xml.gz: OK` |
| SHA-256 | `0070082378b55f9db21293eef8a87de47181cbf60a9663b9749ba88fc5e816df` |
| Local location | `target/phase-12-data/dblp-2026-11-19/` (git-ignored; too large for the repository) |

## 2. Transformation

Code: `datasets/scripts/slice_dblp_dump.py`. Its docstring is the specification.

- **Selection:** stream the dump in file order and keep the first N records whose element is `article`
  or `inproceedings`. Every other record type is skipped and counted. This is deterministic and uses
  no randomness.
- **Entity rewrite:** each of the 65 character entities declared in `dblp.dtd`
  (`<!ENTITY name "&#NNN;">`) becomes its numeric character reference. This is required because the
  DBLP parser disables DTD processing (`hadoop/xml/SecureXml.scala`) and rejects undeclared
  entities, so without it every record holding an accented name would be rejected. The five XML
  predefined entities are left unchanged. The script fails if any undeclared entity remains.
- **Encoding:** the input is ISO-8859-1. The output is UTF-8 and declares `encoding="UTF-8"`.
- No record is otherwise edited, reordered, or filtered on content.

Defect found and fixed before these outputs: the first version read records line by line. The dump
often puts one record's end tag and the next record's start tag on the same line (27,332 times in the
first 400,000 lines), so that version produced malformed XML (`ParseError: mismatched tag`). The
current version locates records by tag position. Both slices below come from the fixed version and
parse cleanly.

## 3. Outputs

Command, run from `target/phase-12-data/dblp-2026-11-19/`:

```
python3 -I datasets/scripts/slice_dblp_dump.py --dump dblp.xml.gz --dtd dblp.dtd --count <N> --out slice-<N>/dblp-slice-<N>.xml
```

| | 10.5k | 50k |
|---|---|---|
| File | `slice-10500/dblp-slice-10500.xml` | `slice-50000/dblp-slice-50000.xml` |
| Bytes | 5,484,563 | 28,028,844 |
| SHA-256 | `fa0f26e264661aa123b2917445f14ddec8ce19832c5558591e52bf544ed0014b` | `7dd52f1650677fc34a54244170ec82a5fbd9bd50c72e78f1efed8c9d515d6e08` |
| Kept | 10,500 (`article` 3, `inproceedings` 10,497) | 50,000 (`article` 3, `inproceedings` 49,997) |
| Skipped | book 4,720 · data 31,542 · incollection 44,798 · mastersthesis 6 · phdthesis 3 · proceedings 95 | book 4,720 · data 31,542 · incollection 44,798 · mastersthesis 6 · phdthesis 3 · proceedings 216 |
| Entity references rewritten | 951 | 11,568 |
| Slicer time / peak RSS | 0.27 s / 20,800 KB | 0.59 s / 20,796 KB |

Raw `SLICE` lines are in `slice-<N>/slice.log` next to each file.

## 4. Profile (well-formedness check with Python `xml.etree`, no DTD)

| | 10.5k | 50k |
|---|---|---|
| Well-formed | yes | yes |
| Records without an author | 5 | 6 |
| Author mentions / distinct author names | 39,636 / 21,345 | 208,605 / 79,093 |
| Mentions carrying an ORCID | 9,615 | 41,344 |
| Year min / median / max | 1964 / 2008 / 2026 | 1964 / 2015 / 2026 |
| Distinct venue prefixes | 8 | 20 |
| Largest venues | `conf/dac` 9,759 · `conf/igarss` 654 | `conf/igarss` 36,006 · `conf/dac` 9,759 · `conf/wcnc` 1,472 · `conf/clrimg` 1,231 |

## 5. Declared bias — must travel with every result

A prefix follows DBLP's own file order, so each slice is **dominated by a few venues**: DAC is 93% of
the 10.5k slice, and IGARSS is 72% of the 50k slice. The slices are **not a representative sample of
DBLP or of computer science.** They were chosen because they are deterministic, reproducible from a
checksummed snapshot, and dense in real coauthorship, which is the structure the graph analytics need.
A systematic every-k-th sample would be more representative, but it would produce a much sparser
coauthorship graph. Any comparison between the two sizes also compares different venue mixes.

## 6. Not done here

- Not uploaded to S3. Uploading is an AWS write and is left to the human operator.
- No pipeline has been run on these slices yet.
- No OpenAlex, ORCID or Crossref enrichment at this scale. The external sources stay at their
  existing small samples.
