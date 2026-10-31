#!/usr/bin/env python3
"""Build a pre-filled gold-label working file from the Phase 5 review queue.

Writes `gold-labels.work.tsv`: header plus one row per queued pair with the three
join fields filled in and `label`, `reviewer`, `reviewedAt`, `notes` left EMPTY.

It deliberately writes a *working* file, not `gold-labels.tsv`, and it never
writes a label: choosing SAME or DIFFERENT is the human architect's job
(README.md line 318, line 464).

Usage:
    python3 prepare-gold-labels.py [--queue ../review-queue/review-queue.jsonl]
                                   [--out  gold-labels.work.tsv]
"""

import argparse
import json
import os
import sys

HEADER = ["pairKey", "candidateAId", "candidateBId", "label", "reviewer", "reviewedAt", "notes"]


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--queue", default=os.path.join(here, "..", "review-queue",
                                                        "review-queue.jsonl"))
    parser.add_argument("--out", default=os.path.join(here, "gold-labels.work.tsv"))
    parser.add_argument("--force", action="store_true",
                        help="overwrite a working file that already holds labels")
    args = parser.parse_args()

    if not os.path.isfile(args.queue):
        print("queue not found: " + args.queue, file=sys.stderr)
        return 2

    # The working file is human-authored evidence. Regenerating it would delete
    # every label in it, so refuse unless the file is absent, empty of labels, or
    # the caller explicitly asks for the overwrite.
    if os.path.isfile(args.out) and not args.force:
        with open(args.out, encoding="utf-8") as handle:
            existing = [line for line in handle.read().split("\n")[1:] if line.strip()]
        filled = [line for line in existing if line.split("\t")[3].strip()]
        if filled:
            print("refusing to overwrite %s: it already holds %d labels"
                  % (args.out, len(filled)), file=sys.stderr)
            print("re-run with --force only if you mean to delete them",
                  file=sys.stderr)
            return 2

    rows = []
    with open(args.queue, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                rows.append(json.loads(line))

    rows.sort(key=lambda row: (row["entityKind"], row["stratum"], row["pairKey"]))

    with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(HEADER) + "\n")
        for row in rows:
            handle.write("\t".join([row["pairKey"], row["candidateAId"],
                                    row["candidateBId"], "", "", "", ""]) + "\n")

    kinds = {}
    for row in rows:
        kinds[row["entityKind"]] = kinds.get(row["entityKind"], 0) + 1
    print("wrote %d rows to %s" % (len(rows), args.out))
    print("rows per kind: " + ", ".join("%s=%d" % item for item in sorted(kinds.items())))
    print("fill label (SAME|DIFFERENT), reviewer and reviewedAt; leave unsure pairs out")
    return 0


if __name__ == "__main__":
    sys.exit(main())
