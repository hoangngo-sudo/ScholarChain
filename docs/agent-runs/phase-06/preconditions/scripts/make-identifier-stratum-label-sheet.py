#!/usr/bin/env python3
"""Build the Phase 6 identifier-stratum label sheet from one decided-pairs file.

The sheet is a *question*, not an answer: it lists the pairs the policy could
actually decide from identifiers, states the identifier evidence the matcher
saw, and leaves `human_label` and `human_note` empty for the human architect.

Selection (fixed by the P3 work order, not by a sampling weight):

  * every author pair whose `identifier-agreement` feature is `available = true`,
    up to 40 rows, taken in ascending pair-key order;
  * every work pair whose `work-identifier-agreement` feature is
    `available = true`, up to 20 rows, taken in ascending pair-key order;
  * rows ordered by `(entityKind asc, pairKey asc)`.

Author identifier values come from the decided-pair `MemberView` (the wire form
already carries them). Work identifier values come from the Phase 4 block-member
records, because the decided-pair wire form carries no work DOI/arXiv field; the
join repeats the reader's own deterministic choice - sort by
`(blockKey, memberId)` and keep the first record per member id.

Normalisation repeats the documented `IdentifierRules` forms so the sheet shows
the canonical key the comparison used, not the raw spelling.

Usage:
  python3 make-identifier-stratum-label-sheet.py \
    --decided-pairs <path>/decided-pairs/part-00000.jsonl \
    --export-base <phase 4 run dir> \
    --out <sheet.tsv>
"""

import argparse
import glob
import json
import os
import re
import sys

AUTHOR_LIMIT = 40
WORK_LIMIT = 20

AUTHOR_FEATURE = "identifier-agreement"
WORK_FEATURE = "work-identifier-agreement"

HEADER = [
    "pair_id",
    "entity_kind",
    "record_a_id",
    "record_b_id",
    "identifier_evidence",
    "policy_outcome",
    "policy_score",
    "human_label",
    "human_note",
]

DOI_PREFIXES = (
    "https://doi.org/",
    "http://doi.org/",
    "https://dx.doi.org/",
    "http://dx.doi.org/",
    "doi:",
)
ARXIV_PREFIXES = (
    "https://arxiv.org/abs/",
    "http://arxiv.org/abs/",
    "https://arxiv.org/pdf/",
    "http://arxiv.org/pdf/",
    "arxiv:",
)
ORCID_PREFIXES = ("https://orcid.org/", "http://orcid.org/", "orcid:")
OPENALEX_PREFIXES = (
    "https://api.openalex.org/works/",
    "https://api.openalex.org/authors/",
    "https://api.openalex.org/institutions/",
    "https://openalex.org/",
    "http://openalex.org/",
    "openalex:",
)

DOI_SHAPE = re.compile(r"^10\.[0-9]+/\S+$")
ARXIV_NEW = re.compile(r"^[0-9]{4,5}\.[0-9]{4,5}$")
ARXIV_OLD = re.compile(r"^[a-z]+(-[a-z]+)*(\.[a-z]+)?/[0-9]{7}$")
ORCID_HYPHEN = re.compile(r"^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$")
ORCID_COMPACT = re.compile(r"^[0-9]{15}[0-9X]$")
OPENALEX_SHAPE = re.compile(r"^[A-Z][0-9]+$")


def strip_prefixes(value, prefixes):
    text = value.strip()
    for prefix in prefixes:
        if text.lower().startswith(prefix.lower()):
            return text[len(prefix):]
    return text


def normalise(scheme, raw):
    """Return (canonical, None) or (None, failure) using the documented rules."""
    if raw is None or raw.strip() == "":
        return None, "blank"
    if scheme == "doi":
        text = strip_prefixes(raw, DOI_PREFIXES).strip().lower()
        return (text, None) if DOI_SHAPE.match(text) else (None, "malformed")
    if scheme == "arxiv":
        text = strip_prefixes(raw, ARXIV_PREFIXES).strip().lower()
        if text.endswith(".pdf"):
            text = text[: -len(".pdf")]
        text = re.sub(r"v[0-9]+$", "", text)
        if ARXIV_NEW.match(text) or ARXIV_OLD.match(text):
            return text, None
        return None, "malformed"
    if scheme == "orcid":
        text = strip_prefixes(raw, ORCID_PREFIXES).strip()
        while text.endswith("/"):
            text = text[:-1]
        if ORCID_COMPACT.match(text):
            text = "%s-%s-%s-%s" % (text[0:4], text[4:8], text[8:12], text[12:16])
        if ORCID_HYPHEN.match(text):
            return text[:-1] + text[-1].upper(), None
        return None, "malformed"
    if scheme == "openalex":
        text = strip_prefixes(raw, OPENALEX_PREFIXES).strip()
        if text:
            text = text[0].upper() + text[1:]
        return (text, None) if OPENALEX_SHAPE.match(text) else (None, "malformed")
    if scheme == "dblp":
        return raw.strip(), None
    return None, "unsupported-scheme"


def normalised_or_raw(scheme, raw):
    canonical, failure = normalise(scheme, raw)
    if canonical is not None:
        return canonical
    return "%s [%s]" % (raw.strip(), failure)


def describe(scheme, left, right):
    """One evidence clause for one scheme, in the authority order the policy uses."""
    left_present = left is not None and left.strip() != ""
    right_present = right is not None and right.strip() != ""
    if not left_present and not right_present:
        return None
    if left_present and right_present:
        left_canonical, left_failure = normalise(scheme, left)
        right_canonical, right_failure = normalise(scheme, right)
        if left_canonical is not None and right_canonical is not None:
            if left_canonical == right_canonical:
                return "%s=%s (agree)" % (scheme, left_canonical)
            return "%s A=%s B=%s (disagree)" % (scheme, left_canonical, right_canonical)
        left_key = normalised_or_raw(scheme, left)
        right_key = normalised_or_raw(scheme, right)
        return "%s A=%s B=%s (no comparison: %s)" % (
            scheme, left_key, right_key, left_failure or right_failure)
    if left_present:
        return "%s A=%s (B absent)" % (scheme, normalised_or_raw(scheme, left))
    return "%s B=%s (A absent)" % (scheme, normalised_or_raw(scheme, right))


def read_jsonl(path):
    rows = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    return rows


def work_identifier_index(export_base):
    """memberId -> (doi, arxivId), first record per member in (blockKey, memberId) order."""
    pattern = os.path.join(export_base, "export", "entity=block-member", "source=*", "part-*")
    records = []
    for path in sorted(glob.glob(pattern)):
        for record in read_jsonl(path):
            if record.get("memberKind") == "work":
                records.append(record)
    records.sort(key=lambda record: (record["blockKey"], record["memberId"]))
    index = {}
    for record in records:
        if record["memberId"] not in index:
            index[record["memberId"]] = (record.get("doi"), record.get("arxivId"))
    return index


def feature_of(row, name):
    for feature in row["features"]:
        if feature["name"] == name:
            return feature
    raise SystemExit("pair %s has no feature %s" % (row["pairKey"], name))


def clean(value):
    return str(value).replace("\t", " ").replace("\r", " ").replace("\n", " ")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--decided-pairs", required=True)
    parser.add_argument("--export-base", required=True)
    parser.add_argument("--out", required=True)
    options = parser.parse_args()

    rows = read_jsonl(options.decided_pairs)
    works = work_identifier_index(options.export_base)

    selected = []
    for kind, feature_name, limit in (
        ("author", AUTHOR_FEATURE, AUTHOR_LIMIT),
        ("work", WORK_FEATURE, WORK_LIMIT),
    ):
        eligible = [
            row for row in rows
            if row["entityKind"] == kind and feature_of(row, feature_name)["available"]
        ]
        eligible.sort(key=lambda row: row["pairKey"])
        selected.extend(eligible[:limit])

    selected.sort(key=lambda row: (row["entityKind"], row["pairKey"]))

    lines = ["\t".join(HEADER)]
    for row in selected:
        kind = row["entityKind"]
        if kind == "author":
            left = row["memberA"]
            right = row["memberB"]
            clauses = [
                describe("orcid", left.get("orcid"), right.get("orcid")),
                describe("openalex", left.get("openalexAuthorId"), right.get("openalexAuthorId")),
                describe("dblp", left.get("dblpAuthorId"), right.get("dblpAuthorId")),
            ]
        else:
            left_doi, left_arxiv = works.get(row["memberA"]["memberId"], (None, None))
            right_doi, right_arxiv = works.get(row["memberB"]["memberId"], (None, None))
            clauses = [
                describe("doi", left_doi, right_doi),
                describe("arxiv", left_arxiv, right_arxiv),
                describe("openalex", None, None),
            ]
        evidence = "; ".join(clause for clause in clauses if clause is not None)
        line = [
            clean(row["pairKey"]),
            kind,
            clean(row["memberA"]["memberId"]),
            clean(row["memberB"]["memberId"]),
            clean(evidence),
            row["decision"]["decision"],
            "%.6f" % float(row["score"]),
            "",
            "",
        ]
        lines.append("\t".join(line))

    with open(options.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\n".join(lines) + "\n")

    author_rows = sum(1 for row in selected if row["entityKind"] == "author")
    work_rows = sum(1 for row in selected if row["entityKind"] == "work")
    sys.stdout.write("rows=%d author=%d work=%d\n" % (len(selected), author_rows, work_rows))


if __name__ == "__main__":
    main()
