#!/usr/bin/env python3
"""Agentic-software-factory derived tables for Phase 16.

Counted by script from docs/agent-runs/**; no number here is typed by hand.
Every counter is defined by a line pattern and every matched line is written to
factory-events.csv or factory-review-findings.csv, so a reader can audit a count
by opening the named file and line.

Definitions:
  blocked_on_event   a report line `BLOCKED-ON OWNER: <owner>` (one terminal
                     status per report); `active` when the owner is not "none"
  repair_directory   a directory named repair* under a phase directory
  human_gate         a file named human-gate.md, phase-gate.md or
                     elasticity-gate.md that records RATIFIED or APPROVE
  human_decision     a line stating a human decision or instruction
  review_finding     a line that starts a review finding (B1, M2, m3, N1, ...)
                     with a severity word on the line or in the enclosing heading
  hook_denial        a line that names a hook/guard AND a denial/block
  substantial_rewrite a line stating that a human rewrote an agent artifact
Usage:
    python3 -I experiments/evaluation/derive/factory_metrics.py --run-id <run-id>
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
RUNS = os.path.join(REPO, "docs", "agent-runs")

SEVERITY = re.compile(r"\b(BLOCKING|BLOCKER|MAJOR|MINOR|NIT)\b", re.IGNORECASE)
SEVERITY_HEADING = re.compile(r"^#{2,5}\s+\**\s*(BLOCKING|BLOCKER|MAJOR|MINOR|NIT)\b",
                              re.IGNORECASE)
FINDING = re.compile(r"^\s*(?:#{2,5}\s+|[-*]\s+(?:\*\*)?|\|\s*)([BMNbmn]\d{1,2})(?![\w])")
BLOCKED = re.compile(r"^\s*BLOCKED-ON OWNER:\s*(.*)$")
HOOK = re.compile(r"(hook|guard|verify-tests-ran|guard\.py)", re.IGNORECASE)
DENIAL = re.compile(r"(denied|blocked|refused|rejected|tripped)", re.IGNORECASE)
DECISION = re.compile(r"(human decision|human instruction|the human (?:said|asked|decided|"
                      r"ratified|approved))", re.IGNORECASE)
REWRITE = re.compile(r"(human[^.]{0,40}rewr|rewr[^.]{0,40}\bby\b[^.]{0,20}human)",
                     re.IGNORECASE)


def phase_of(path):
    relative = os.path.relpath(path, RUNS)
    parts = relative.split(os.sep)
    return parts[0] if parts else ""


def normalize_severity(word):
    upper = word.upper()
    if upper in ("BLOCKING", "BLOCKER"):
        return "BLOCKING"
    return upper


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)

    events = []
    findings = []
    markdown = sorted(glob.glob(os.path.join(RUNS, "**", "*.md"), recursive=True))

    for path in markdown:
        relative = os.path.relpath(path, REPO)
        phase = phase_of(path)
        lowered = relative.lower()
        is_review = "review" in lowered
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            lines = handle.readlines()
        current_severity = None
        for number, raw in enumerate(lines, 1):
            line = raw.rstrip("\n")
            match = BLOCKED.match(line)
            if match:
                owner = match.group(1).strip()
                events.append({
                    "kind": "blocked_on_event",
                    "phase": phase,
                    "file": relative,
                    "line": number,
                    "detail": owner,
                    "active": "" if owner.lower().startswith("none") else "yes",
                })
            if HOOK.search(line) and DENIAL.search(line):
                events.append({"kind": "hook_denial", "phase": phase, "file": relative,
                               "line": number, "detail": line.strip()[:300], "active": ""})
            if DECISION.search(line):
                events.append({"kind": "human_decision", "phase": phase, "file": relative,
                               "line": number, "detail": line.strip()[:300], "active": ""})
            if REWRITE.search(line):
                events.append({"kind": "substantial_rewrite", "phase": phase, "file": relative,
                               "line": number, "detail": line.strip()[:300], "active": ""})
            if is_review:
                heading = SEVERITY_HEADING.match(line)
                if heading:
                    current_severity = normalize_severity(heading.group(1))
                    continue
                finding = FINDING.match(line)
                if finding:
                    on_line = SEVERITY.search(line[:120])
                    severity = normalize_severity(on_line.group(1)) if on_line else \
                        current_severity or "UNLABELLED"
                    findings.append({
                        "phase": phase,
                        "file": relative,
                        "line": number,
                        "finding": finding.group(1),
                        "severity": severity,
                        "excerpt": line.strip()[:300],
                    })

    for path in sorted(glob.glob(os.path.join(RUNS, "*", "repair*"))):
        if os.path.isdir(path):
            events.append({"kind": "repair_directory", "phase": phase_of(path),
                           "file": os.path.relpath(path, REPO), "line": 0, "detail": "",
                           "active": ""})

    gate_files = sorted(glob.glob(os.path.join(RUNS, "**", "*-gate.md"), recursive=True))
    for path in gate_files:
        try:
            text = open(path, "r", encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        if "RATIFIED" in text or "APPROVE" in text:
            events.append({"kind": "human_gate", "phase": phase_of(path),
                           "file": os.path.relpath(path, REPO), "line": 0,
                           "detail": "", "active": ""})

    with open(os.path.join(out_dir, "factory-events.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["kind", "phase", "file", "line", "detail",
                                                    "active"])
        writer.writeheader()
        for row in events:
            writer.writerow(row)

    with open(os.path.join(out_dir, "factory-review-findings.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["phase", "file", "line", "finding",
                                                    "severity", "excerpt"])
        writer.writeheader()
        for row in findings:
            writer.writerow(row)

    by_kind = collections.Counter(row["kind"] for row in events)
    active_blocks = collections.Counter(row["phase"] for row in events
                                        if row["kind"] == "blocked_on_event" and row["active"])
    by_phase = collections.Counter(row["phase"] for row in events
                                   if row["kind"] in ("blocked_on_event", "repair_directory",
                                                      "human_gate"))
    severity = collections.Counter(row["severity"] for row in findings)
    summary = {
        "run_id": arguments.run_id,
        "rules": {
            "blocked_on_event": "line matches ^BLOCKED-ON OWNER: (.)* in docs/agent-runs/**/*.md",
            "active_block": "a blocked_on_event whose owner text does not start with 'none'",
            "repair_directory": "a directory named repair* under docs/agent-runs/<phase>/",
            "human_gate": "a *-gate.md file recording RATIFIED or APPROVE",
            "human_decision": "a line matching 'human decision|human instruction|the human said|"
                              "asked|decided|ratified|approved'",
            "review_finding": "a line starting a finding id Bn/Mn/mn/nn/Nn, with severity from "
                              "the line or the enclosing severity heading",
            "hook_denial": "a line naming a hook/guard and a denial/block word",
            "substantial_rewrite": "a line matching 'human ... rewr' or 'rewr ... by ... human'",
        },
        "counts": {
            "events_by_kind": dict(sorted(by_kind.items())),
            "events_by_phase": dict(sorted(by_phase.items())),
            "active_blocks_by_phase": dict(sorted(active_blocks.items())),
            "review_findings_by_severity": dict(sorted(severity.items())),
            "review_findings_total": len(findings),
            "markdown_files_scanned": len(markdown),
        },
        "disclosure": (
            "Counts are lexical. A finding id that a review repeats in prose is counted once per "
            "line; the matched lines are in factory-review-findings.csv so the count is auditable. "
            "The lexer cannot tell a new finding from a quoted one."),
    }
    with open(os.path.join(out_dir, "factory-summary.json"), "w", encoding="utf-8") as handle:
        json.dump(summary, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")
    print("WROTE factory tables for run " + arguments.run_id + " " +
          json.dumps(summary["counts"], sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
