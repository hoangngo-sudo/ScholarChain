#!/usr/bin/env python3
"""Append a second-phase author sample to the Phase 5 review queue.

Why this exists
---------------
The primary queue samples 80 pairs per entity kind and per band. For researchers
that is 240 rows, and 111 of them (46%) are pairs of two records that carry the
same normalised name, no identifier, no affiliation, a different publication and
no shared coauthor. Those pairs are undecidable *in principle* on this snapshot:
no evidence in the record can separate "same person, two papers" from "two
people who share a name". The human architect correctly left them blank, so the
author side reaches only 129 usable labels against the 200 the harness requires.

The binding constraint is not the human's judgement, it is the size of the
sample. This script draws a *second-phase* sample from pairs the primary queue
did not select, so the human has more decidable pairs to label. It does not
label, rank or suggest anything.

Design of the second phase
--------------------------
* Population: author pairs in the `low` band (score < rejectThreshold) that the
  primary queue did not select. The `low` band is used because the `mid` band is
  the one whose pairs are undecidable; adding `mid` rows would add blanks.
* Selection: the same deterministic rule the Scala builder uses - sort the
  remainder by pair key, take a fixed stride - so the sample is reproducible and
  needs no random source.
* Weight: `remainder size / selected`, the exact inverse probability for this
  phase, recorded on every appended row.
* Rows: written into `review-queue.jsonl`, `review-queue.csv`,
  `gold-labels.work.tsv` and `review-sheet.tsv` in one consistent order, so the
  label file keeps covering every queued pair and sheet row N still equals
  label-file line N + 1.

It refuses to run twice: the appended keys are recorded in
`review-queue-supplement.jsonl`, and the presence of that file is the guard.

Usage:
    python3 supplement-author-queue.py --count 100 \\
        --decided-pairs ../../../../target/phase-05-er/phase05-local-001/decided-pairs/part-00000.jsonl
"""

import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
QUEUE_DIR = os.path.join(HERE, "..", "review-queue")

# Policy thresholds of er-policy-1, the policy the Phase 5 run used.
ACCEPT_THRESHOLD = 0.86
REJECT_THRESHOLD = 0.45

HEADER = ["pairKey", "candidateAId", "candidateBId", "label", "reviewer",
          "reviewedAt", "notes"]


def round6(value):
    return float(("%.6f" % value))


def decimal6(value):
    return "%.6f" % value


def quote_csv(cell):
    text = "" if cell is None else str(cell)
    if any(ch in text for ch in [",", '"', "\n", "\r"]):
        return '"' + text.replace('"', '""') + '"'
    return text


def queue_row(pair, stratum, weight):
    """Build the exact row shape `ReviewQueue.Row` serialises."""
    a = pair["memberA"]
    b = pair["memberB"]
    decision = pair["decision"]
    provenance = decision.get("provenance") or {}
    return {
        "pairKey": pair["pairKey"],
        "entityKind": pair["entityKind"],
        "candidateAId": a["memberId"],
        "candidateBId": b["memberId"],
        "displayNameA": a["displayName"],
        "displayNameB": b["displayName"],
        "normalizedNameA": a["normalizedName"],
        "normalizedNameB": b["normalizedName"],
        "initialsA": a["initials"],
        "initialsB": b["initials"],
        "orcidA": a.get("orcid"),
        "orcidB": b.get("orcid"),
        "openalexAuthorIdA": a.get("openalexAuthorId"),
        "openalexAuthorIdB": b.get("openalexAuthorId"),
        "dblpAuthorIdA": a.get("dblpAuthorId"),
        "dblpAuthorIdB": b.get("dblpAuthorId"),
        "workTitleA": a.get("workTitle"),
        "workTitleB": b.get("workTitle"),
        "yearA": a.get("year"),
        "yearB": b.get("year"),
        "venueA": a.get("venue"),
        "venueB": b.get("venue"),
        "coauthorContextA": a.get("coauthorContext") or [],
        "coauthorContextB": b.get("coauthorContext") or [],
        "affiliationA": a.get("affiliation"),
        "affiliationB": b.get("affiliation"),
        "blockKeys": pair.get("blockKeys") or [],
        "features": pair.get("features") or [],
        "score": pair["score"],
        "proposedOutcome": decision.get("decision") or "",
        "proposedPath": pair.get("path") or "",
        "stratum": stratum,
        "weight": weight,
        "sourceRecordIdA": a.get("sourceRecordId"),
        "sourceRecordIdB": b.get("sourceRecordId"),
        "snapshotId": provenance.get("snapshotId") or "",
        "runId": decision.get("runId") or "",
        "transformVersion": provenance.get("transformVersion") or "",
    }


def csv_line(row):
    cells = [
        row["pairKey"],
        row["entityKind"],
        row["candidateAId"],
        row["candidateBId"],
        row["displayNameA"],
        row["displayNameB"],
        row["normalizedNameA"],
        row["normalizedNameB"],
        row["orcidA"] or "",
        row["orcidB"] or "",
        row["openalexAuthorIdA"] or "",
        row["openalexAuthorIdB"] or "",
        row["dblpAuthorIdA"] or "",
        row["dblpAuthorIdB"] or "",
        row["workTitleA"] or "",
        row["workTitleB"] or "",
        "" if row["yearA"] is None else str(row["yearA"]),
        "" if row["yearB"] is None else str(row["yearB"]),
        row["venueA"] or "",
        row["venueB"] or "",
        decimal6(row["score"]),
        row["proposedOutcome"],
        row["proposedPath"],
        row["stratum"],
        decimal6(row["weight"]),
        " ".join(row["blockKeys"]),
        row["affiliationA"] or "",
        row["affiliationB"] or "",
        " ".join(row["coauthorContextA"]),
        " ".join(row["coauthorContextB"]),
    ]
    return ",".join(quote_csv(cell) for cell in cells)


def sheet_line(index, row):
    def work(side):
        title = row.get("workTitle" + side) or ""
        year = row.get("year" + side)
        venue = row.get("venue" + side) or ""
        if not (title or year or venue):
            return ""
        return "%s (%s) @ %s" % (title, "?" if year is None else year, venue or "?")

    identifiers = []
    for name, key in (("orcid", "orcid"), ("openalex", "openalexAuthorId"),
                      ("dblp", "dblpAuthorId")):
        left = row.get(key + "A")
        right = row.get(key + "B")
        if left or right:
            identifiers.append("%s A=%s B=%s" % (name, left or "-", right or "-"))
    cells = [
        str(index),
        row["entityKind"],
        row["stratum"],
        decimal6(row["score"]),
        "%s/%s" % (row["proposedOutcome"], row["proposedPath"] or "-"),
        "%s [%s]" % (row["displayNameA"], row["normalizedNameA"]),
        "%s [%s]" % (row["displayNameB"], row["normalizedNameB"]),
        "; ".join(identifiers),
        work("A"),
        work("B"),
        row.get("affiliationA") or "",
        row.get("affiliationB") or "",
        " | ".join(row["blockKeys"]),
        row["pairKey"],
    ]
    return "\t".join(cell.replace("\t", " ") for cell in cells)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--decided-pairs", required=True)
    parser.add_argument("--count", type=int, default=100)
    parser.add_argument("--stratum", default="low")
    parser.add_argument("--record",
                        default=os.path.join(QUEUE_DIR,
                                             "review-queue-supplement.jsonl"))
    args = parser.parse_args()

    if os.path.exists(args.record):
        print("refusing to run twice: " + args.record + " already exists",
              file=sys.stderr)
        return 2
    if not os.path.isfile(args.decided_pairs):
        print("decided pairs not found: " + args.decided_pairs, file=sys.stderr)
        return 2

    queue_jsonl = os.path.join(QUEUE_DIR, "review-queue.jsonl")
    queue_csv = os.path.join(QUEUE_DIR, "review-queue.csv")
    labels_tsv = os.path.join(HERE, "gold-labels.work.tsv")
    sheet_tsv = os.path.join(HERE, "review-sheet.tsv")
    for path in [queue_jsonl, queue_csv, labels_tsv, sheet_tsv]:
        if not os.path.isfile(path):
            print("missing artefact: " + path, file=sys.stderr)
            return 2

    existing = {}
    with open(queue_jsonl, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                row = json.loads(line)
                existing[row["pairKey"]] = row
    base_rows = len(existing)

    band = []
    with open(args.decided_pairs, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            pair = json.loads(line)
            if pair["entityKind"] != "author":
                continue
            score = pair["score"]
            band_name = ("high" if score >= ACCEPT_THRESHOLD
                         else ("low" if score < REJECT_THRESHOLD else "mid"))
            if band_name != args.stratum:
                continue
            if pair["pairKey"] in existing:
                continue
            band.append(pair)

    if len(band) < args.count:
        print("remainder holds %d pairs, cannot draw %d"
              % (len(band), args.count), file=sys.stderr)
        return 2

    band.sort(key=lambda pair: pair["pairKey"])
    stride = max(1, len(band) // args.count)
    chosen = []
    index = 0
    while index < len(band) and len(chosen) < args.count:
        chosen.append(band[index])
        index += stride

    weight = round6(float(len(band)) / float(len(chosen)))
    rows = [queue_row(pair, args.stratum, weight) for pair in chosen]
    rows.sort(key=lambda row: row["pairKey"])

    with open(queue_jsonl, "a", encoding="utf-8", newline="\n") as handle:
        for row in rows:
            handle.write(json.dumps(row) + "\n")
    with open(queue_csv, "a", encoding="utf-8", newline="\n") as handle:
        for row in rows:
            handle.write(csv_line(row) + "\n")
    with open(labels_tsv, "a", encoding="utf-8", newline="\n") as handle:
        for row in rows:
            handle.write("\t".join([row["pairKey"], row["candidateAId"],
                                    row["candidateBId"], "", "", "", ""]) + "\n")
    with open(sheet_tsv, "a", encoding="utf-8", newline="\n") as handle:
        for offset, row in enumerate(rows, start=1):
            handle.write(sheet_line(base_rows + offset, row) + "\n")
    with open(args.record, "w", encoding="utf-8", newline="\n") as handle:
        for row in rows:
            handle.write(json.dumps({"pairKey": row["pairKey"],
                                     "entityKind": row["entityKind"],
                                     "stratum": row["stratum"],
                                     "weight": row["weight"]}) + "\n")

    print("band remainder: %d author pairs at stratum %s"
          % (len(band), args.stratum))
    print("stride: %d" % stride)
    print("appended: %d rows, weight %s (= %d / %d)"
          % (len(rows), decimal6(weight), len(band), len(rows)))
    print("queue rows: %d -> %d" % (base_rows, base_rows + len(rows)))
    print("label file: rows %d..%d of gold-labels.work.tsv"
          % (base_rows + 1, base_rows + len(rows)))
    print("fill label (SAME|DIFFERENT), reviewer and reviewedAt; leave unsure "
          "pairs blank")
    return 0


if __name__ == "__main__":
    sys.exit(main())
