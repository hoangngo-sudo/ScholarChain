#!/usr/bin/env python3
"""datasets/scripts/generate_sample.py

Deterministic, idempotent derivation of the committed linkage sample.

Input  : committed raw samples under datasets/samples/raw/ (see SOURCES below).
Output : datasets/samples/generated/linkage-sample.jsonl

Determinism contract
--------------------
* SEED is a fixed integer constant (20261024). It is recorded in the first
  output line and used as the ordering key:
      order = sha256(str(SEED) + "\\x1f" + row_id)   (ascending hex)
  so the row order is stable across machines and Python versions.
* SELECTION_RULE is recorded in the first output line. LIMIT bounds the rows.
* No timestamp, hostname, path or locale enters the output.
* JSON keys are sorted and separators are fixed, so a rerun is byte-identical.
* No network access. No randomness. No environment lookups beyond the script
  location.

Modes
-----
  (no flags)   write the generated sample atomically, print its sha256
  --check      recompute in memory, compare byte-for-byte with the committed
               file, print PASS/FAIL, exit non-zero on mismatch (used by
               validate_manifest.py). Never writes.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import xml.etree.ElementTree as ET

SEED = 20261024
SCHEMA_VERSION = "linkage-sample-1.0.0"
LIMIT = 100
SELECTION_RULE = (
    "all parsed rows from the fixed committed raw sample set, ordered by "
    "sha256(str(seed) + U+001F + row_id) ascending, truncated to LIMIT"
)

HERE = os.path.dirname(os.path.abspath(__file__))
DATASETS_ROOT = os.path.dirname(HERE)
RAW_DIR = os.path.join(DATASETS_ROOT, "samples", "raw")
OUT_PATH = os.path.join(DATASETS_ROOT, "samples", "generated", "linkage-sample.jsonl")

# Fixed input set. Order here does not affect output; the seed ordering does.
SOURCES = [
    "dblp-record.synthetic.xml",
    "crossref-work.json",
    "openalex-work.json",
    "orcid-person.xml",
    "opencitations-meta.json",
]


def _row_id(dataset: str, key: str) -> str:
    return "{}#{}".format(dataset, key)


def _emit(dataset, evidence_kind, source_file, key, fields):
    row = {
        "dataset": dataset,
        "evidence_kind": evidence_kind,
        "fields": fields,
        "row_id": _row_id(dataset, key),
        "schema_version": SCHEMA_VERSION,
        "source_file": "samples/raw/" + source_file,
    }
    return row


def _dblp_rows():
    path = os.path.join(RAW_DIR, "dblp-record.synthetic.xml")
    root = ET.parse(path).getroot()
    rows = []
    for entry in list(root):
        if entry.tag == "comment":
            continue
        authors = [a.text for a in entry.findall("author") if a.text]
        def text(tag):
            el = entry.find(tag)
            return el.text if el is not None else None
        key = entry.get("key") or "unknown"
        rows.append(
            _emit(
                "dblp",
                "synthetic",
                "dblp-record.synthetic.xml",
                key,
                {
                    "dblp_key": key,
                    "record_type": entry.tag,
                    "title": text("title"),
                    "author_names": authors,
                    "year": text("year"),
                    "venue": text("journal"),
                    "ee": text("ee"),
                    "doi": None,
                },
            )
        )
    return rows


def _crossref_rows():
    path = os.path.join(RAW_DIR, "crossref-work.json")
    with open(path, "r", encoding="utf-8") as fh:
        payload = json.load(fh)
    rows = []
    for item in payload.get("message", {}).get("items", []):
        doi = item.get("DOI")
        titles = item.get("title") or []
        parts = (item.get("issued") or {}).get("date-parts") or [[]]
        year = parts[0][0] if parts and parts[0] else None
        authors = []
        for a in item.get("author") or []:
            authors.append(
                {
                    "given": a.get("given"),
                    "family": a.get("family"),
                    "sequence": a.get("sequence"),
                    "orcid": a.get("ORCID"),
                }
            )
        rows.append(
            _emit(
                "crossref",
                "observed",
                "crossref-work.json",
                doi or "unknown",
                {
                    "doi": doi,
                    "title": titles[0] if titles else None,
                    "type": item.get("type"),
                    "year": year,
                    "authors": authors,
                    "record_count_reported_by_api": payload.get("message", {}).get(
                        "total-results"
                    ),
                },
            )
        )
    return rows


def _openalex_rows():
    path = os.path.join(RAW_DIR, "openalex-work.json")
    with open(path, "r", encoding="utf-8") as fh:
        item = json.load(fh)
    authors = []
    for a in item.get("authorships") or []:
        author = a.get("author") or {}
        inst_ids = []
        for inst in a.get("institutions") or []:
            inst_ids.append(
                {
                    "openalex_institution_id": inst.get("id"),
                    "ror": inst.get("ror"),
                    "country_code": inst.get("country_code"),
                }
            )
        authors.append(
            {
                "openalex_author_id": author.get("id"),
                "display_name": author.get("display_name"),
                "orcid": author.get("orcid"),
                "author_position": a.get("author_position"),
                "institutions": inst_ids,
            }
        )
    return [
        _emit(
            "openalex",
            "observed",
            "openalex-work.json",
            item.get("id") or "unknown",
            {
                "openalex_work_id": item.get("id"),
                "doi": item.get("doi"),
                "title": item.get("title"),
                "publication_year": item.get("publication_year"),
                "type": item.get("type"),
                "authors": authors,
            },
        )
    ]


def _orcid_rows():
    path = os.path.join(RAW_DIR, "orcid-person.xml")
    root = ET.parse(path).getroot()
    ns = {
        "person": "http://www.orcid.org/ns/person",
        "personal-details": "http://www.orcid.org/ns/personal-details",
        "researcher-url": "http://www.orcid.org/ns/researcher-url",
    }
    path_attr = root.get("path") or ""
    orcid_id = path_attr.strip("/").split("/")[0] if path_attr else "unknown"
    given = root.findtext(".//personal-details:given-names", namespaces=ns)
    family = root.findtext(".//personal-details:family-name", namespaces=ns)
    urls = [
        el.text
        for el in root.findall(".//researcher-url:url", namespaces=ns)
        if el.text
    ]
    return [
        _emit(
            "orcid",
            "observed",
            "orcid-person.xml",
            orcid_id,
            {
                "orcid": orcid_id,
                "given_names": given,
                "family_name": family,
                "researcher_url_count": len(urls),
                "record_type": "person",
                "works_included": False,
            },
        )
    ]


def _opencitations_rows():
    path = os.path.join(RAW_DIR, "opencitations-meta.json")
    with open(path, "r", encoding="utf-8") as fh:
        items = json.load(fh)
    rows = []
    for item in items:
        raw_id = item.get("id") or ""
        ids = raw_id.split()
        doi = next((t[4:] for t in ids if t.startswith("doi:")), None)
        omid = next((t[5:] for t in ids if t.startswith("omid:")), None)
        rows.append(
            _emit(
                "opencitations",
                "observed",
                "opencitations-meta.json",
                omid or doi or "unknown",
                {
                    "omid": omid,
                    "doi": doi,
                    "title": item.get("title"),
                    "pub_date": item.get("pub_date"),
                    "venue": item.get("venue"),
                    "type": item.get("type"),
                    "author_string": item.get("author"),
                },
            )
        )
    return rows


BUILDERS = {
    "dblp-record.synthetic.xml": _dblp_rows,
    "crossref-work.json": _crossref_rows,
    "openalex-work.json": _openalex_rows,
    "orcid-person.xml": _orcid_rows,
    "opencitations-meta.json": _opencitations_rows,
}


def render() -> bytes:
    rows = []
    for name in SOURCES:
        src = os.path.join(RAW_DIR, name)
        if not os.path.exists(src):
            raise SystemExit("missing committed raw sample: " + name)
        rows.extend(BUILDERS[name]())

    def order_key(row):
        material = "{}\x1f{}".format(SEED, row["row_id"])
        return hashlib.sha256(material.encode("utf-8")).hexdigest()

    rows.sort(key=order_key)
    selected = rows[:LIMIT]

    lines = []
    header = {
        "record_type": "sample_manifest",
        "schema_version": SCHEMA_VERSION,
        "seed": SEED,
        "selection_rule": SELECTION_RULE,
        "limit": LIMIT,
        "rows_available": len(rows),
        "rows_selected": len(selected),
        "inputs": ["samples/raw/" + name for name in SOURCES],
    }
    lines.append(json.dumps(header, sort_keys=True, separators=(",", ":")))
    for row in selected:
        lines.append(json.dumps(row, sort_keys=True, separators=(",", ":")))
    return ("\n".join(lines) + "\n").encode("utf-8")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def main(argv):
    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args(argv)

    data = render()

    if args.check:
        try:
            with open(OUT_PATH, "rb") as fh:
                committed = fh.read()
        except FileNotFoundError:
            print("FAIL generated sample missing: samples/generated/linkage-sample.jsonl")
            return 1
        if committed == data:
            print("PASS generated sample reproducible (byte-identical)")
            print("sha256 {}".format(sha256_bytes(data)))
            return 0
        print("FAIL generated sample differs from a fresh deterministic rebuild")
        print("sha256 committed {}".format(sha256_bytes(committed)))
        print("sha256 rebuild   {}".format(sha256_bytes(data)))
        return 1

    os.makedirs(os.path.dirname(OUT_PATH), exist_ok=True)
    tmp = OUT_PATH + ".tmp.{}".format(os.getpid())
    with open(tmp, "wb") as fh:
        fh.write(data)
    os.replace(tmp, OUT_PATH)
    print("wrote samples/generated/linkage-sample.jsonl")
    print("bytes  {}".format(len(data)))
    print("sha256 {}".format(sha256_bytes(data)))
    print("seed   {}".format(SEED))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
