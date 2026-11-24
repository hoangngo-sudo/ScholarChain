#!/usr/bin/env python3
"""Entity-resolution derived table for Phase 16.

Measured facts only, no interpretation:
  * the reviewed figures from docs/agent-runs/phase-05/report.md, copied with a
    line pointer (the gold set is not recomputed here; it needs the human labels);
  * identity-split figures recomputed from the 10.5k export.

Usage:
    python3 -I experiments/evaluation/derive/entity_resolution.py --run-id <run-id>

Writes derived/<run-id>/entity-resolution.csv and entity-resolution-export.csv.
"""

import argparse
import collections
import csv
import glob
import json
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")
REPORT = os.path.join(REPO, "docs/agent-runs/phase-05/report.md")
EXPORT = os.path.join(REPO, "target/phase-15-runs/p15-dblp10500-002/spark/export/all")


def fail(message):
    print("ERROR " + message, file=sys.stderr)
    raise SystemExit(2)


def read_relation(name):
    rows = []
    for path in sorted(glob.glob(os.path.join(EXPORT, name, "*.ndjson"))):
        with open(path, "r", encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    rows.append(json.loads(line))
    if not rows:
        fail("relation is empty or missing: " + name)
    return rows


def cells(line):
    return [cell.strip() for cell in line.strip().strip("|").split("|")]


def clean(value):
    return value.replace("**", "").replace(",", "").strip()


def table_after(lines, heading, expected_header):
    """Rows of the first markdown table after `heading` whose header matches."""
    start = None
    for index, line in enumerate(lines):
        if line.strip() == heading:
            start = index
            break
    if start is None:
        fail("heading not found in phase-05 report: " + heading)
    for index in range(start, len(lines) - 1):
        if lines[index].strip().startswith("|") and expected_header in lines[index]:
            rows = []
            for row_index in range(index + 2, len(lines)):
                if not lines[row_index].strip().startswith("|"):
                    break
                rows.append(cells(lines[row_index]))
            return rows, index + 1
    fail("table with header '" + expected_header + "' not found after " + heading)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)

    with open(REPORT, "r", encoding="utf-8") as handle:
        lines = handle.readlines()

    rows = []

    identity, identity_line = table_after(lines, "### Researcher identity", "TP")
    for cells_row in identity:
        if len(cells_row) < 8:
            continue
        rows.append({
            "group": "entity-resolution",
            "table": "researcher-identity",
            "variant": cells_row[0],
            "tp": clean(cells_row[1]),
            "fp": clean(cells_row[2]),
            "tn": clean(cells_row[3]),
            "fn": clean(cells_row[4]),
            "precision": clean(cells_row[5]),
            "recall": clean(cells_row[6]),
            "f1": clean(cells_row[7]),
            "source": "docs/agent-runs/phase-05/report.md:" + str(identity_line),
        })

    work, work_line = table_after(lines, "### Work identity", "TP")
    for cells_row in work:
        if len(cells_row) < 8:
            continue
        rows.append({
            "group": "entity-resolution",
            "table": "work-identity",
            "variant": cells_row[0],
            "tp": clean(cells_row[1]),
            "fp": clean(cells_row[2]),
            "tn": clean(cells_row[3]),
            "fn": clean(cells_row[4]),
            "precision": clean(cells_row[5]),
            "recall": clean(cells_row[6]),
            "f1": clean(cells_row[7]),
            "source": "docs/agent-runs/phase-05/report.md:" + str(work_line),
        })

    coverage, coverage_line = table_after(lines, "## 5. Coverage and unresolved rate", "pairs")
    for cells_row in coverage:
        if len(cells_row) < 8:
            continue
        rows.append({
            "group": "entity-resolution",
            "table": "coverage",
            "variant": cells_row[0],
            "pairs": clean(cells_row[1]),
            "accepted": clean(cells_row[2]),
            "rejected": clean(cells_row[3]),
            "unresolved": clean(cells_row[4]),
            "conflict": clean(cells_row[5]),
            "precision": clean(cells_row[6]),
            "recall": clean(cells_row[7]),
            "f1": "",
            "source": "docs/agent-runs/phase-05/report.md:" + str(coverage_line),
        })

    paths, paths_line = table_after(lines, "## 6. Metrics by match path", "Path")
    for cells_row in paths:
        if len(cells_row) < 5:
            continue
        rows.append({
            "group": "entity-resolution",
            "table": "by-match-path",
            "variant": cells_row[0],
            "tp": clean(cells_row[2]),
            "fp": "",
            "tn": "",
            "fn": "",
            "precision": "",
            "recall": "",
            "f1": "",
            "author_predicted_positive": clean(cells_row[1]),
            "work_predicted_positive": clean(cells_row[3]),
            "work_tp": clean(cells_row[4]),
            "source": "docs/agent-runs/phase-05/report.md:" + str(paths_line),
        })

    fields = sorted({key for row in rows for key in row})
    with open(os.path.join(out_dir, "entity-resolution.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            writer.writerow(row)

    nodes = read_relation("researcher-nodes")
    by_name = collections.defaultdict(set)
    for node in nodes:
        by_name[node["displayName"]].add(node["identityId"])
    status = collections.Counter(node["identityStatus"] for node in nodes)
    split = {name: identities for name, identities in by_name.items() if len(identities) > 1}
    split_nodes = sum(len(identities) for identities in split.values())
    export_rows = [
        ("researcher-nodes", len(nodes), "all identity nodes in the export"),
        ("resolved-nodes", status.get("resolved", 0), "identityStatus=resolved"),
        ("provisional-nodes", status.get("provisional", 0), "identityStatus=provisional"),
        ("distinct-display-names", len(by_name), "distinct displayName values"),
        ("names-with-more-than-one-identity", len(split), "displayName mapped to >1 identityId"),
        ("nodes-in-split-names", split_nodes, "identity nodes whose name is split"),
        ("largest-identity-count-for-one-name", max(len(value) for value in split.values())
         if split else 0, "max identities per split name"),
    ]
    with open(os.path.join(out_dir, "entity-resolution-export.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.writer(handle)
        writer.writerow(["measure", "value", "rule", "source"])
        for measure, value, rule in export_rows:
            writer.writerow([measure, value, rule,
                             "target/phase-15-runs/p15-dblp10500-002/spark/export/all/"
                             "researcher-nodes"])
    print("WROTE entity-resolution tables for run " + arguments.run_id)
    return 0


if __name__ == "__main__":
    sys.exit(main())
