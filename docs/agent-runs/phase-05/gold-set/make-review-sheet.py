#!/usr/bin/env python3
"""Build a compact, read-only review sheet from the Phase 5 review queue.

The queue CSV has 30 columns; judging a pair does not need all of them at once,
and the JSONL is one long line per pair. This script writes
`review-sheet.tsv`, one row per queued pair, in **exactly the same row order as
`gold-labels.work.tsv`**, so sheet row N corresponds to label-file line N + 1.

It reports evidence only. It does NOT suggest, rank or pre-fill a label: the
SAME / DIFFERENT decision is the human architect's (README.md line 318, line
464), and an agent may not infer it.

Usage:
    python3 make-review-sheet.py [--queue ../review-queue/review-queue.jsonl]
                                 [--out   review-sheet.tsv]
"""

import argparse
import json
import os
import sys

COLUMNS = [
    "line",              # 1-based row number, matches the label file's line - 1
    "kind",
    "stratum",
    "score",
    "proposed",          # the engine's outcome and path, not a label
    "nameA",
    "nameB",
    "identifiers",       # mechanical fact: what each side states, per scheme
    "workA",             # title / year / venue
    "workB",
    "affiliationA",
    "affiliationB",
    "blockKeys",
    "pairKey",
]


def fmt(value):
    return "" if value is None else str(value)


def identifier_summary(row):
    parts = []
    for label, key in (("orcid", "orcid"), ("openalex", "openalexAuthorId"), ("dblp", "dblpAuthorId")):
        left = row.get(key + "A")
        right = row.get(key + "B")
        if left or right:
            parts.append("%s A=%s B=%s" % (label, left or "-", right or "-"))
    return "; ".join(parts)


def work_summary(row, side):
    title = fmt(row.get("workTitle" + side))
    year = fmt(row.get("year" + side))
    venue = fmt(row.get("venue" + side))
    if not (title or year or venue):
        return ""
    return "%s (%s) @ %s" % (title, year or "?", venue or "?")


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--queue", default=os.path.join(here, "..", "review-queue",
                                                        "review-queue.jsonl"))
    parser.add_argument("--out", default=os.path.join(here, "review-sheet.tsv"))
    args = parser.parse_args()

    if not os.path.isfile(args.queue):
        print("queue not found: " + args.queue, file=sys.stderr)
        return 2

    rows = []
    with open(args.queue, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    # The same ordering prepare-gold-labels.py uses, so line numbers line up.
    rows.sort(key=lambda row: (row["entityKind"], row["stratum"], row["pairKey"]))

    with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(COLUMNS) + "\n")
        for index, row in enumerate(rows, start=1):
            proposed = "%s/%s" % (row["proposedOutcome"], row["proposedPath"] or "-")
            cells = [
                str(index),
                row["entityKind"],
                row["stratum"],
                "%.6f" % row["score"],
                proposed,
                "%s [%s]" % (row["displayNameA"], row["normalizedNameA"]),
                "%s [%s]" % (row["displayNameB"], row["normalizedNameB"]),
                identifier_summary(row),
                work_summary(row, "A"),
                work_summary(row, "B"),
                fmt(row.get("affiliationA")),
                fmt(row.get("affiliationB")),
                " | ".join(row.get("blockKeys") or []),
                row["pairKey"],
            ]
            handle.write("\t".join(cell.replace("\t", " ") for cell in cells) + "\n")

    kinds = {}
    for row in rows:
        kinds[row["entityKind"]] = kinds.get(row["entityKind"], 0) + 1
    print("wrote %d rows to %s" % (len(rows), args.out))
    print("rows per kind: " + ", ".join("%s=%d" % item for item in sorted(kinds.items())))
    print("sheet row N == gold-labels.work.tsv line N+1; no label is suggested here")
    return 0


if __name__ == "__main__":
    sys.exit(main())
