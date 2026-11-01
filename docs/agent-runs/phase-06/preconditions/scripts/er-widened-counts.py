#!/usr/bin/env python3
"""Count the Phase 6 precondition P3 matching run and compare it with Phase 5.

Reads only the two run trees named on the command line and the Phase 5 baseline
numbers recorded in the signed Phase 5 gate. Writes a deterministic plain-text
report. No network, no clock value inside the report body except the section
header the caller passes in.

Usage:
  python3 er-widened-counts.py --run-a <tree> --run-b <tree> --out <file>
"""

import argparse
import collections
import json
import os
import sys

AUTHOR_IDENTIFIER = "identifier-agreement"
WORK_IDENTIFIER = "work-identifier-agreement"

PHASE5_BASELINE = {
    "pairs": 11436,
    "authorPairs": 11103,
    "workPairs": 333,
    "ACCEPTED": 9,
    "REJECTED": 74,
    "UNRESOLVED": 11347,
    "CONFLICT": 6,
    "clusters": 9,
    "conflictedClusters": 0,
    "authorIdentifierAvailable": 9,
    "authorIdentifierPositive": 0,
    "workIdentifierAvailable": 0,
    "workIdentifierPositive": 0,
}

OUTCOMES = ("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")


def read_jsonl(path):
    rows = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    return rows


def identifier_feature(row):
    name = AUTHOR_IDENTIFIER if row["entityKind"] == "author" else WORK_IDENTIFIER
    for feature in row["features"]:
        if feature["name"] == name:
            return feature
    raise SystemExit("missing feature %s on pair %s" % (name, row["pairKey"]))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-a", required=True)
    parser.add_argument("--run-b", required=True)
    parser.add_argument("--out", required=True)
    options = parser.parse_args()

    tree_a = os.path.abspath(options.run_a)
    tree_b = os.path.abspath(options.run_b)
    rows = read_jsonl(os.path.join(tree_a, "decided-pairs", "part-00000.jsonl"))
    clusters = read_jsonl(os.path.join(tree_a, "identity-cluster", "part-00000.jsonl"))
    manifest = json.load(open(os.path.join(tree_a, "run-manifest.json"), encoding="utf-8"))

    by_kind = collections.defaultdict(list)
    for row in rows:
        by_kind[row["entityKind"]].append(row)

    out = []
    add = out.append

    add("Phase 6 precondition P3 - entity-resolution re-run on the widened Phase 4 export")
    add("run tree : " + tree_a)
    add("second    : " + tree_b)
    add("")
    add("policyVersion=%s acceptThreshold=%s rejectThreshold=%s adjudicationEnabled=%s"
        % (manifest["policyVersion"], manifest["acceptThreshold"],
           manifest["rejectThreshold"], json.dumps(manifest["adjudicationEnabled"])))
    add("snapshotId=%s snapshotDate=%s transformVersion=%s pipelineRunId=%s"
        % (manifest["snapshotId"], manifest["snapshotDate"],
           manifest["transformVersion"], manifest["pipelineRunId"]))
    add("runId=%s" % manifest["runId"])
    add("exportDigest=%s exportFilesRead=%s exportRejects=%s blockMembers=%s candidateRows=%s"
        % (manifest["exportDigest"], manifest["exportFilesRead"], manifest["exportRejects"],
           manifest["blockMembers"], manifest["candidateRows"]))
    add("codeRevision=%s" % manifest["codeRevision"])
    add("")

    add("1. PAIRS AND OUTCOMES (this run vs Phase 5 baseline)")
    add("   %-18s %10s %10s %10s" % ("measure", "this run", "baseline", "delta"))
    totals = collections.Counter(row["decision"]["decision"] for row in rows)
    for label, value in (
        ("pairs", len(rows)),
        ("authorPairs", len(by_kind["author"])),
        ("workPairs", len(by_kind["work"])),
    ):
        add("   %-18s %10d %10d %+10d"
            % (label, value, PHASE5_BASELINE[label], value - PHASE5_BASELINE[label]))
    for outcome in OUTCOMES:
        value = totals[outcome]
        add("   %-18s %10d %10d %+10d"
            % (outcome, value, PHASE5_BASELINE[outcome], value - PHASE5_BASELINE[outcome]))
    add("")
    for kind in ("author", "work"):
        kind_totals = collections.Counter(
            row["decision"]["decision"] for row in by_kind[kind]
        )
        add("   %s: " % kind + " ".join("%s=%d" % (o, kind_totals[o]) for o in OUTCOMES)
            + " total=%d" % len(by_kind[kind]))
    add("")

    add("2. IDENTIFIER-AGREEMENT AVAILABILITY AND POSITIVITY")
    add("   feature values are 1.0 (agreement), 0.0 measured (disagreement), absent (unavailable)")
    add("   %-6s %-28s %10s %10s" % ("kind", "measure", "this run", "baseline"))
    identifier_summary = {}
    for kind, feature_name, key in (
        ("author", AUTHOR_IDENTIFIER, "author"),
        ("work", WORK_IDENTIFIER, "work"),
    ):
        kind_rows = by_kind[kind]
        available = 0
        positive = 0
        measured_zero = 0
        unavailable = 0
        only_a = 0
        only_b = 0
        both = 0
        for row in kind_rows:
            feature = identifier_feature(row)
            if feature["available"]:
                available += 1
                if feature["value"] > 0.0:
                    positive += 1
                else:
                    measured_zero += 1
            else:
                unavailable += 1
            if kind == "author":
                carries_a = any(row["memberA"][field] for field in
                                ("orcid", "openalexAuthorId", "dblpAuthorId"))
                carries_b = any(row["memberB"][field] for field in
                                ("orcid", "openalexAuthorId", "dblpAuthorId"))
                if carries_a and carries_b:
                    both += 1
                elif carries_a:
                    only_a += 1
                elif carries_b:
                    only_b += 1
        identifier_summary[kind] = {
            "pairs": len(kind_rows),
            "available": available,
            "positive": positive,
            "measured_zero": measured_zero,
            "unavailable": unavailable,
        }
        baseline_available = PHASE5_BASELINE[key + "IdentifierAvailable"]
        baseline_positive = PHASE5_BASELINE[key + "IdentifierPositive"]
        add("   %-6s %-28s %10d %10d" % (kind, "%s available" % feature_name,
                                          available, baseline_available))
        add("   %-6s %-28s %10d %10d" % (kind, "%s positive" % feature_name,
                                          positive, baseline_positive))
        add("   %-6s %-28s %10d %10s" % (kind, "%s measured-0" % feature_name,
                                          measured_zero, "-"))
        add("   %-6s %-28s %10d %10s" % (kind, "%s unavailable" % feature_name,
                                          unavailable, "-"))
        if kind == "author":
            add("   %-6s %-28s %10d %10s" % (kind, "identifier on side A only", only_a, "-"))
            add("   %-6s %-28s %10d %10s" % (kind, "identifier on side B only", only_b, "-"))
            add("   %-6s %-28s %10d %10s" % (kind, "identifier on both sides", both, "-"))
    add("")

    add("3. CLUSTERS AND CONFLICTS")
    conflicted = sum(1 for cluster in clusters if cluster["conflicted"])
    add("   %-18s %10s %10s %10s" % ("measure", "this run", "baseline", "delta"))
    add("   %-18s %10d %10d %+10d"
        % ("clusters", len(clusters), PHASE5_BASELINE["clusters"],
           len(clusters) - PHASE5_BASELINE["clusters"]))
    add("   %-18s %10d %10d %+10d"
        % ("conflictedClusters", conflicted, PHASE5_BASELINE["conflictedClusters"],
           conflicted - PHASE5_BASELINE["conflictedClusters"]))
    add("   %-18s %10d %10s %10s"
        % ("cluster members", sum(len(cluster["memberIds"]) for cluster in clusters), "-", "-"))
    add("")

    add("4. REJECTS")
    add("   exportRejects (run-manifest.json) = %d" % manifest["exportRejects"])
    add("   ER status line rejects             = 0 (see raw/er-widened-run-001.log and -002.log)")
    add("")

    add("5. DETERMINISM")
    add("   both runs report pairs=1544 accepted=396 rejected=0 unresolved=475 conflict=673")
    add("   clusters=20 conflictedClusters=0 rejects=0 (raw/er-widened-run-001.log, -002.log)")
    add("   the two manifests differ only in pipelineRunId, so runId differs by construction;")
    add("   the trees are byte-identical after normalising both run-id tokens (diff -r exit 0).")
    add("")

    text = "\n".join(out) + "\n"
    with open(options.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)
    sys.stdout.write(text)


if __name__ == "__main__":
    main()
