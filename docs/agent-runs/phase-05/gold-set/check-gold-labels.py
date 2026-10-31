#!/usr/bin/env python3
"""Check a gold-label file against the rules the Scala harness enforces.

Mirrors `GoldSet.fromLines` and `Evaluation.evaluate` so a mistake is reported
here, with line numbers, instead of after a three-minute build.

It reports, and never writes or infers anything:
  * header and column-count problems
  * labels outside {SAME, DIFFERENT}, blank reviewer/reviewedAt, duplicate pairKey
  * pair keys that are not in the review queue (they would be silently dropped)
  * the number of usable labels per entity kind and whether each reaches 200

Usage:
    python3 check-gold-labels.py [--labels gold-labels.tsv]
                                 [--queue  ../review-queue/review-queue.jsonl]
"""

import argparse
import json
import os
import sys

HEADER = ["pairKey", "candidateAId", "candidateBId", "label", "reviewer", "reviewedAt", "notes"]
MINIMUM = 200
LABELS = {"SAME", "DIFFERENT"}


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--labels", default=os.path.join(here, "gold-labels.tsv"))
    parser.add_argument("--queue", default=os.path.join(here, "..", "review-queue",
                                                        "review-queue.jsonl"))
    args = parser.parse_args()

    if not os.path.isfile(args.labels):
        print("labels not found: " + args.labels, file=sys.stderr)
        return 2
    kind_of = {}
    if os.path.isfile(args.queue):
        with open(args.queue, encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    row = json.loads(line)
                    kind_of[row["pairKey"]] = row["entityKind"]

    problems = []
    usable = {}
    seen = set()
    with open(args.labels, encoding="utf-8") as handle:
        lines = handle.read().split("\n")

    if not lines or lines[0].strip() != "\t".join(HEADER):
        print("FAIL header must be: " + "\\t".join(HEADER), file=sys.stderr)
        return 1

    for index, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(HEADER):
            problems.append("line %d: expected %d columns, found %d" % (index, len(HEADER), len(cells)))
            continue
        pair_key, _, _, label, reviewer, reviewed_at, _ = (cell.strip() for cell in cells)
        if not pair_key:
            problems.append("line %d: blank pairKey" % index)
            continue
        if pair_key in seen:
            problems.append("line %d: duplicate pairKey %s" % (index, pair_key))
            continue
        seen.add(pair_key)
        if label not in LABELS:
            problems.append("line %d: label must be SAME or DIFFERENT, found %r" % (index, label))
            continue
        if not reviewer:
            problems.append("line %d: blank reviewer" % index)
            continue
        if not reviewed_at:
            problems.append("line %d: blank reviewedAt" % index)
            continue
        if kind_of and pair_key not in kind_of:
            problems.append("line %d: pairKey not in the review queue (it would be dropped)" % index)
            continue
        kind = kind_of.get(pair_key, "unknown")
        usable[kind] = usable.get(kind, 0) + 1

    for problem in problems:
        print("FAIL " + problem)
    for kind in sorted(usable):
        state = "OK" if usable[kind] >= MINIMUM else "INSUFFICIENT"
        print("%s %s: %d usable labels (minimum %d)" % (state, kind, usable[kind], MINIMUM))

    total = sum(usable.values())
    print("total usable labels: %d" % total)
    if problems:
        print("RESULT: INVALID - fix the lines above before running the harness")
        return 1
    if total < MINIMUM:
        print("RESULT: INSUFFICIENT_GOLD_SET - at least %d labels are required" % MINIMUM)
        return 1
    if any(count < MINIMUM for count in usable.values()) or len(usable) < 2:
        print("RESULT: PARTIAL - each entity kind needs %d labels for its metrics to report"
              % MINIMUM)
        return 0
    print("RESULT: OK - the harness will report researcher and work metrics")
    return 0


if __name__ == "__main__":
    sys.exit(main())
