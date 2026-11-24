#!/usr/bin/env python3
"""Graph-correctness derived tables for Phase 16.

Measured facts only:
  * whole-graph checks computed from the export (referential integrity, duplicate
    rate, orphan rate, coauthor-edge support rate, degree summary, component,
    community, bridge and k-core counts);
  * the Spark run report's counters, copied with a line pointer;
  * a deterministic provenance audit of 20 coauthorship edges.

Usage:
    python3 -I experiments/evaluation/derive/graph_correctness.py --run-id <run-id>

Writes derived/<run-id>/graph-correctness.csv, graph-provenance-sample.csv and
graph-spark-report.csv.
"""

import argparse
import collections
import csv
import glob
import json
import os
import statistics
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")
SLICE = os.path.join(REPO, "target/phase-15-runs/p15-dblp10500-002")
EXPORT = os.path.join(SLICE, "spark/export/all")
RESOLVED_ONLY = os.path.join(SLICE, "spark/export/resolved-only")
RUN_REPORT = os.path.join(SLICE, "spark/run-report.md")
NEPTUNE_EDGES = os.path.join(SLICE, "neptune-csv/rels-coauthored-with.csv")


def fail(message):
    print("ERROR " + message, file=sys.stderr)
    raise SystemExit(2)


def read_relation(base, name):
    rows = []
    for path in sorted(glob.glob(os.path.join(base, name, "*.ndjson"))):
        with open(path, "r", encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    rows.append(json.loads(line))
    if not rows:
        fail("relation is empty or missing: " + os.path.join(base, name))
    return rows


def markdown_tables(lines):
    tables = []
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
            tables.append({"heading": heading, "header": header, "rows": rows,
                           "line": index + 1})
            index = cursor
            continue
        index += 1
    return tables


def add(rows, measure, value, rule, source):
    rows.append({"measure": measure, "value": value, "rule": rule, "source": source})


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)

    nodes = read_relation(EXPORT, "researcher-nodes")
    edges = read_relation(EXPORT, "coauthored-with")
    works = {row["workId"]: row for row in read_relation(EXPORT, "works")}
    authorship = collections.defaultdict(set)
    researchers_authorship = collections.defaultdict(set)
    for row in read_relation(EXPORT, "authored-edges"):
        # A resolved identity is authored as RESEARCHER; a provisional identity's id is its
        # mention id and appears as UNRESOLVED_MENTION. Both are authorship evidence, but the
        # strict column keeps them distinguishable.
        authorship[row["workId"]].add(row["authorId"])
        if row.get("authorKind") == "RESEARCHER":
            researchers_authorship[row["workId"]].add(row["authorId"])
    components = read_relation(RESOLVED_ONLY, "components")
    communities = read_relation(RESOLVED_ONLY, "community-membership")
    bridges = read_relation(RESOLVED_ONLY, "bridge-scores")
    cores = read_relation(RESOLVED_ONLY, "k-core-nodes")

    identities = {row["identityId"] for row in nodes}
    # A provisional identity is authored through one of its member mentions; a resolved identity
    # is authored as RESEARCHER. Both are authorship evidence for the identity.
    author_ids_of = {row["identityId"]: {row["identityId"]} | set(row.get("memberMentionIds") or [])
                     for row in nodes}
    degree = collections.Counter()
    for edge in edges:
        degree[edge["researcherA"]] += 1
        degree[edge["researcherB"]] += 1

    broken_endpoints = sum(
        1 for edge in edges
        if edge["researcherA"] not in identities or edge["researcherB"] not in identities)
    pair_keys = [edge["pairKey"] for edge in edges]
    duplicate_edges = len(pair_keys) - len(set(pair_keys))
    orphans = sum(1 for identity in identities if degree[identity] == 0)
    supported_edges = 0
    for edge in edges:
        evidence = edge.get("evidenceWorkIds") or []
        if not evidence:
            continue
        ok = True
        for work_id in evidence:
            if work_id not in works:
                ok = False
                break
            authors = authorship.get(work_id, set())
            if not (author_ids_of[edge["researcherA"]] & authors) or \
                    not (author_ids_of[edge["researcherB"]] & authors):
                ok = False
                break
        if ok:
            supported_edges += 1

    degrees = [degree[identity] for identity in identities]
    rows = []
    source_edges = ("target/phase-15-runs/p15-dblp10500-002/spark/export/all/"
                    "coauthored-with")
    add(rows, "researcher-nodes", len(nodes), "rows in researcher-nodes", "export/all/researcher-nodes")
    add(rows, "coauthorship-edges", len(edges), "rows in coauthored-with", source_edges)
    add(rows, "referential-integrity-violations", broken_endpoints,
        "edges with an endpoint absent from researcher-nodes", source_edges)
    add(rows, "duplicate-edge-pairkeys", duplicate_edges,
        "pairKey values seen more than once", source_edges)
    add(rows, "orphan-researchers", orphans,
        "identity nodes with degree 0 in coauthored-with", "export/all/researcher-nodes")
    add(rows, "orphan-rate", round(orphans / float(len(identities)), 6),
        "orphans / identity nodes", "export/all/researcher-nodes")
    add(rows, "coauthor-edge-support-rate",
        round(supported_edges / float(len(edges)), 6),
        "edges whose every evidenceWorkId exists and is authored by both endpoints "
        "(identity id or one of its member mentions)",
        source_edges + " + works + authored-edges")
    add(rows, "mean-degree", round(statistics.mean(degrees), 6), "mean distinct coauthors",
        source_edges)
    add(rows, "median-degree", statistics.median(degrees), "median distinct coauthors",
        source_edges)
    add(rows, "max-degree", max(degrees), "maximum distinct coauthors", source_edges)
    add(rows, "component-count", len({row["componentId"] for row in components}),
        "distinct componentId (resolved-only)", "export/resolved-only/components")
    add(rows, "component-max-size", max(row["componentSize"] for row in components),
        "max componentSize (resolved-only)", "export/resolved-only/components")
    add(rows, "component-singletons", sum(1 for row in components if row["componentIsSingleton"]),
        "componentIsSingleton=true", "export/resolved-only/components")
    add(rows, "community-count", len({row["communityId"] for row in communities}),
        "distinct communityId (resolved-only)", "export/resolved-only/community-membership")
    add(rows, "community-max-size", max(row["communitySize"] for row in communities),
        "max communitySize (resolved-only)", "export/resolved-only/community-membership")
    add(rows, "bridge-scores-defined", sum(1 for row in bridges if row.get("bridgeDefined")),
        "rows with bridgeDefined=true (resolved-only)", "export/resolved-only/bridge-scores")
    add(rows, "max-coreness", max(row.get("coreNumber") or 0 for row in cores),
        "max coreNumber (resolved-only)", "export/resolved-only/k-core-nodes")

    with open(os.path.join(out_dir, "graph-correctness.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["measure", "value", "rule", "source"])
        writer.writeheader()
        for row in rows:
            writer.writerow(row)

    # The Spark report's counters, copied verbatim with a line pointer.
    with open(RUN_REPORT, "r", encoding="utf-8") as handle:
        report_lines = handle.readlines()
    report_rows = []
    for table in markdown_tables(report_lines):
        if table["heading"] in ("Graph counts", "Stage", "Partition counts", "Shuffle metrics"):
            for row in table["rows"]:
                report_rows.append({
                    "table": table["heading"],
                    "key": row[0],
                    "value": " | ".join(row[1:]),
                    "source": "target/phase-15-runs/p15-dblp10500-002/spark/run-report.md:" +
                              str(table["line"]),
                })
    with open(os.path.join(out_dir, "graph-spark-report.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["table", "key", "value", "source"])
        writer.writeheader()
        for row in report_rows:
            writer.writerow(row)

    # Deterministic provenance audit: every ceil(n/20)-th edge in pairKey order.
    ordered = sorted(edges, key=lambda edge: edge["pairKey"])
    step = max(1, len(ordered) // 20)
    sample = ordered[::step][:20]
    loaded = set()
    if os.path.isfile(NEPTUNE_EDGES):
        with open(NEPTUNE_EDGES, "r", encoding="utf-8") as handle:
            header = handle.readline()
            for line in handle:
                parts = line.rstrip("\n").split(",")
                if len(parts) >= 3:
                    loaded.add((parts[1], parts[2]))
    audit = []
    for edge in sample:
        evidence = edge.get("evidenceWorkIds") or []
        works_exist = all(work_id in works for work_id in evidence)
        authored_both = all(
            author_ids_of[edge["researcherA"]] & authorship.get(work_id, set()) and
            author_ids_of[edge["researcherB"]] & authorship.get(work_id, set())
            for work_id in evidence) if evidence else False
        strict_both = all(
            (author_ids_of[edge["researcherA"]] & researchers_authorship.get(work_id, set())) and
            (author_ids_of[edge["researcherB"]] & researchers_authorship.get(work_id, set()))
            for work_id in evidence) if evidence else False
        count_matches = (len(evidence) == edge["jointPublicationCount"]
                         if not edge.get("evidenceTruncated") else
                         len(evidence) >= edge["jointPublicationCount"])
        in_neptune = (edge["researcherA"], edge["researcherB"]) in loaded or \
            (edge["researcherB"], edge["researcherA"]) in loaded
        audit.append({
            "pairKey": edge["pairKey"],
            "researcherA": edge["researcherA"],
            "researcherB": edge["researcherB"],
            "jointPublicationCount": edge["jointPublicationCount"],
            "evidenceWorkIds": len(evidence),
            "evidenceWorksExist": works_exist,
            "authoredByBothEndpoints": authored_both,
            "authoredByBothAsResearcher": strict_both,
            "countMatchesEvidence": count_matches,
            "presentInLoadedNeptuneEdges": in_neptune if loaded else "not-checked",
            "identityProvenance": edge["identityProvenance"],
            "allChecksPass": works_exist and authored_both and count_matches,
        })
    with open(os.path.join(out_dir, "graph-provenance-sample.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(audit[0].keys()))
        writer.writeheader()
        for row in audit:
            writer.writerow(row)
    passed = sum(1 for row in audit if row["allChecksPass"])
    print("WROTE graph-correctness tables for run " + arguments.run_id +
          " provenance_sample=" + str(len(audit)) + " passed=" + str(passed) +
          " neptune_checks=" + ("on" if loaded else "off"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
