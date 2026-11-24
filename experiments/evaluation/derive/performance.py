#!/usr/bin/env python3
"""Performance and elasticity derived tables for Phase 16.

Reads only the frozen Phase 15 derived summaries. It runs no load and measures
nothing new; every row points at the file and line it came from.

Usage:
    python3 -I experiments/evaluation/derive/performance.py --run-id <run-id>

Writes derived/<run-id>/performance-stages.csv, performance-runs.csv and
performance-measures.csv.
"""

import argparse
import csv
import glob
import json
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")
SOURCE = os.path.join(REPO, "experiments", "elasticity", "derived")


def tables(lines):
    found = []
    heading = ""
    index = 0
    while index < len(lines):
        line = lines[index]
        if line.startswith("#"):
            heading = line.strip("#").strip()
        if line.strip().startswith("|") and index + 1 < len(lines) and \
                set(lines[index + 1].strip().replace("|", "").replace(" ", "")) <= set("-:"):
            header = [cell.strip() for cell in line.strip().strip("|").split("|")]
            rows = []
            cursor = index + 2
            while cursor < len(lines) and lines[cursor].strip().startswith("|"):
                rows.append([cell.strip() for cell in lines[cursor].strip().strip("|").split("|")])
                cursor += 1
            found.append({"heading": heading, "header": header, "rows": rows, "line": index + 1})
            index = cursor
            continue
        index += 1
    return found


def bullets(lines, heading):
    found = []
    start = None
    for index, line in enumerate(lines):
        if line.strip() == heading:
            start = index
            break
    if start is None:
        return found
    for index in range(start + 1, len(lines)):
        line = lines[index]
        if line.startswith("#"):
            break
        if line.strip().startswith("- "):
            found.append((line.strip()[2:].strip(), index + 1))
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)

    stage_rows = []
    run_rows = []
    measure_rows = []

    for path in sorted(glob.glob(os.path.join(SOURCE, "*", "summary.md"))):
        run_source = os.path.basename(os.path.dirname(path))
        with open(path, "r", encoding="utf-8") as handle:
            lines = handle.readlines()
        relative = os.path.relpath(path, REPO)
        commit = ""
        window = ""
        requests = ""
        for index, line in enumerate(lines):
            if line.startswith("- Commit:"):
                commit = line.split("`")[1] if "`" in line else line.split(":", 1)[1].strip()
            elif line.startswith("- UTC:"):
                window = line.split(":", 1)[1].strip()
            elif line.startswith("- Requests sent:"):
                requests = line.split(":", 1)[1].strip()

        result = {}
        for text, line_number in bullets(lines, "## Result"):
            if ":" in text:
                key, value = text.split(":", 1)
                result[key.strip().lower().replace(" ", "_")] = value.strip()

        for table in tables(lines):
            if table["heading"] == "Stages":
                for row in table["rows"]:
                    if len(row) < 10:
                        continue
                    stage_rows.append({
                        "run_id": run_source,
                        "stage": row[0],
                        "kind": row[1],
                        "clients": row[2],
                        "utc_start": row[3],
                        "utc_end": row[4],
                        "requests": row[5],
                        "expected_status": row[6],
                        "p50_ms": row[7],
                        "p95_ms": row[8],
                        "p99_ms": row[9],
                        "source": relative + ":" + str(table["line"]),
                    })
            if table["heading"] == "Measured":
                for row in table["rows"]:
                    if len(row) < 2:
                        continue
                    measure_rows.append({
                        "run_id": run_source,
                        "table": table["heading"],
                        "measure": row[0],
                        "value": " | ".join(row[1:]),
                        "source": relative + ":" + str(table["line"]),
                    })

        run_rows.append({
            "run_id": run_source,
            "commit": commit,
            "utc_window": window,
            "requests_sent": requests,
            "scale_out_events": result.get("scale-out_events", ""),
            "scale_in_events": result.get("scale-in_events", ""),
            "gate": result.get("gate_(at_least_one_of_each)", result.get("gate", "")),
            "source": relative,
        })

    for path in sorted(glob.glob(os.path.join(SOURCE, "failure-step-*.md"))):
        with open(path, "r", encoding="utf-8") as handle:
            lines = handle.readlines()
        relative = os.path.relpath(path, REPO)
        for text, line_number in bullets(lines, "## Measured"):
            measure, value = (text.split(":", 1) + [""])[:2]
            measure_rows.append({
                "run_id": os.path.basename(path)[:-3],
                "table": "failure-step",
                "measure": measure.strip(),
                "value": value.strip(),
                "source": relative + ":" + str(line_number),
            })

    def write(name, rows, fields):
        with open(os.path.join(out_dir, name), "w", encoding="utf-8", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=fields)
            writer.writeheader()
            for row in rows:
                writer.writerow(row)

    write("performance-stages.csv", stage_rows,
          ["run_id", "stage", "kind", "clients", "utc_start", "utc_end", "requests",
           "expected_status", "p50_ms", "p95_ms", "p99_ms", "source"])
    write("performance-runs.csv", run_rows,
          ["run_id", "commit", "utc_window", "requests_sent", "scale_out_events",
           "scale_in_events", "gate", "source"])
    write("performance-measures.csv", measure_rows, ["run_id", "table", "measure", "value",
                                                     "source"])
    print("WROTE performance tables for run " + arguments.run_id + " runs=" + str(len(run_rows)) +
          " stages=" + str(len(stage_rows)) + " measures=" + str(len(measure_rows)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
