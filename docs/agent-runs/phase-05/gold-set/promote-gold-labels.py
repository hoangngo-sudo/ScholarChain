#!/usr/bin/env python3
"""Promote the human's working label file to the file the harness reads.

`gold-labels.work.tsv` is the file the human edits: it has one row per queued
pair and the label, reviewer and date cells start empty. A pair the reviewer
cannot decide stays empty on purpose - an uncertain judgement is not a label.

`gold-labels.tsv` is the file `GoldSet` parses, and it accepts no blank label at
all: one blank row makes the whole set `INVALID_GOLD_SET`. So promotion is a
filter, not a copy, and it counts what it dropped:

  * a row with label, reviewer, reviewedAt and notes all blank is *excluded* and
    counted per entity kind, so the exclusion rate can be reported;
  * a row with something filled in but not everything is an *error*, because it
    is a half-finished judgement rather than a deliberate abstention;
  * labels outside {SAME, DIFFERENT}, blank pair keys and duplicate pair keys are
    errors, matching `GoldSet.fromLines`.

This script never writes, invents or repairs a label. It only moves rows the
human already completed.

Usage:
    python3 promote-gold-labels.py [--from gold-labels.work.tsv]
                                   [--to   gold-labels.tsv]
                                   [--queue ../review-queue/review-queue.jsonl]
"""

import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
HEADER = ["pairKey", "candidateAId", "candidateBId", "label", "reviewer",
          "reviewedAt", "notes"]
LABELS = {"SAME", "DIFFERENT"}
MINIMUM = 200


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from", dest="source",
                        default=os.path.join(HERE, "gold-labels.work.tsv"))
    parser.add_argument("--to", dest="target",
                        default=os.path.join(HERE, "gold-labels.tsv"))
    parser.add_argument("--queue",
                        default=os.path.join(HERE, "..", "review-queue",
                                             "review-queue.jsonl"))
    args = parser.parse_args()

    if not os.path.isfile(args.source):
        print("working file not found: " + args.source, file=sys.stderr)
        return 2

    kind_of = {}
    if os.path.isfile(args.queue):
        with open(args.queue, encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    row = json.loads(line)
                    kind_of[row["pairKey"]] = row["entityKind"]

    with open(args.source, encoding="utf-8") as handle:
        lines = handle.read().split("\n")
    if not lines or lines[0].strip() != "\t".join(HEADER):
        print("FAIL header must be: " + "\\t".join(HEADER), file=sys.stderr)
        return 1

    kept = []
    excluded = {}
    errors = []
    seen = set()
    for index, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(HEADER):
            errors.append("line %d: expected %d columns, found %d"
                          % (index, len(HEADER), len(cells)))
            continue
        pair_key, _, _, label, reviewer, reviewed_at, notes = (
            cell.strip() for cell in cells)
        kind = kind_of.get(pair_key, "unknown")
        if not (label or reviewer or reviewed_at or notes):
            excluded[kind] = excluded.get(kind, 0) + 1
            continue
        if not pair_key:
            errors.append("line %d: blank pairKey" % index)
            continue
        if label not in LABELS:
            errors.append("line %d: label must be SAME or DIFFERENT, found %r"
                          % (index, label))
            continue
        if not reviewer:
            errors.append("line %d: label given but reviewer is blank" % index)
            continue
        if not reviewed_at:
            errors.append("line %d: label given but reviewedAt is blank" % index)
            continue
        if pair_key in seen:
            errors.append("line %d: duplicate pairKey %s" % (index, pair_key))
            continue
        if kind_of and pair_key not in kind_of:
            errors.append("line %d: pairKey not in the review queue" % index)
            continue
        seen.add(pair_key)
        kept.append(line.rstrip("\n"))

    for problem in errors:
        print("FAIL " + problem)
    if errors:
        print("RESULT: INVALID - nothing was written; fix the lines above")
        return 1

    with open(args.target, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(HEADER) + "\n")
        for line in kept:
            handle.write(line + "\n")

    counts = {}
    for line in kept:
        kind = kind_of.get(line.split("\t")[0], "unknown")
        counts[kind] = counts.get(kind, 0) + 1

    print("promoted %d labelled rows to %s" % (len(kept), args.target))
    kinds = sorted(set(list(counts.keys()) + list(excluded.keys())))
    short = []
    for kind in kinds:
        labelled = counts.get(kind, 0)
        dropped = excluded.get(kind, 0)
        total = labelled + dropped
        rate = 0.0 if total == 0 else 100.0 * dropped / total
        state = "OK" if labelled >= MINIMUM else "INSUFFICIENT"
        if labelled < MINIMUM:
            short.append(kind)
        print("  %-6s labelled %3d  excluded %3d  excluded-rate %5.1f%%  "
              "(minimum %d) %s" % (kind, labelled, dropped, rate, MINIMUM, state))
    if short:
        print("RESULT: INSUFFICIENT_GOLD_SET - %s below the minimum; add labels "
              "to the working file and promote again" % ", ".join(short))
        return 1
    print("RESULT: OK - run check-gold-labels.py --labels %s, then the harness"
          % os.path.basename(args.target))
    return 0


if __name__ == "__main__":
    sys.exit(main())
