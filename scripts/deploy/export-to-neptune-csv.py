#!/usr/bin/env python3
"""Convert one Spark export into Neptune openCypher bulk-load CSV.

Writes two files that the Neptune bulk loader (format=opencypher) accepts:

  nodes-researcher.csv        :ID,:LABEL,<typed Researcher properties>
  rels-coauthored-with.csv    :ID,:START_ID,:END_ID,:TYPE,<typed COAUTHORED_WITH properties>

Why these two: the runtime graph adapter (rag/runtime/graph/NeptuneBoundedGraph.scala)
only ever matches `(:Researcher)` by id() and walks `[:COAUTHORED_WITH]`, and it
reads `weight`/`firstYear`/`lastYear` as numbers (row.long), so the headers carry
explicit types. Labels, id columns and property names come from
storage/neptune/NeptuneSchema.scala (Researcher, COAUTHORED_WITH).

`evidenceWorkIds` and `evidenceSnapshotIds` are lists in the export, but the
openCypher load format has no array type and relationship properties are
single-valued, so each list is stored as one String joined by ';'. Stable ids
(`sch1:` + 64 hex) never contain ';', so the join is lossless; the reader must
split it (recorded as a step C change to NeptuneBoundedGraph.workIdsField).

Validation, all fatal (nothing is written on failure):
  - every node id and edge id/endpoint is a stable id (sch1: + 64 lowercase hex);
  - required properties are present (Researcher.identityStatus; the edge's
    jointPublicationCount, firstCollaborationYear, lastCollaborationYear,
    identityProvenance, evidenceWorkIds);
  - no duplicate node or edge id;
  - every edge endpoint is a node in the file (no dangling relationship).

Usage:
  export-to-neptune-csv.py --export DIR --out DIR

Prints one greppable NEPTUNE_CSV line with counts and sha256 of each file.
"""

import argparse
import csv
import glob
import hashlib
import io
import json
import os
import re
import sys

STABLE_ID = re.compile(r"^sch1:[0-9a-f]{64}$")

# (property, neptune type) in NeptuneSchema order.
RESEARCHER_PROPS = [
    ("identityStatus", "String"),
    ("clusterId", "String"),
    ("memberCount", "Int"),
    ("clusterPolicyVersion", "String"),
    ("windowStartYear", "Int"),
    ("windowEndYear", "Int"),
]
RESEARCHER_REQUIRED = ["identityStatus"]

COAUTHOR_PROPS = [
    ("jointPublicationCount", "Int"),
    ("firstCollaborationYear", "Int"),
    ("lastCollaborationYear", "Int"),
    ("identityProvenance", "String"),
    ("windowStartYear", "Int"),
    ("windowEndYear", "Int"),
    ("evidenceWorkIds", "String"),
    ("evidenceSnapshotIds", "String"),
    ("evidenceTruncated", "Bool"),
    ("observationCount", "Int"),
]
COAUTHOR_REQUIRED = [
    "jointPublicationCount",
    "firstCollaborationYear",
    "lastCollaborationYear",
    "identityProvenance",
    "evidenceWorkIds",
]
LIST_PROPS = {"evidenceWorkIds", "evidenceSnapshotIds"}


def fail(msg):
    sys.exit("ERROR: " + msg)


def read_relation(export_dir, rel):
    files = sorted(glob.glob(os.path.join(export_dir, "all", rel, "*.ndjson")))
    if not files:
        fail("no .ndjson files for relation all/%s under %s" % (rel, export_dir))
    rows = []
    for path in files:
        with open(path, encoding="utf-8") as handle:
            for lineno, line in enumerate(handle, 1):
                if line.strip():
                    try:
                        rows.append(json.loads(line))
                    except ValueError as err:
                        fail("%s:%d is not JSON: %s" % (path, lineno, err))
    return rows


def cell(row, name, kind, where):
    value = row.get(name)
    if value is None:
        return ""
    if name in LIST_PROPS:
        if not isinstance(value, list):
            fail("%s: %s is not a list" % (where, name))
        for item in value:
            if not isinstance(item, str) or ";" in item or not item:
                fail("%s: %s has an element that cannot be ';'-joined: %r" % (where, name, item))
        return ";".join(value)
    if kind == "Int":
        if isinstance(value, bool) or not isinstance(value, int):
            fail("%s: %s is not an integer: %r" % (where, name, value))
        return str(value)
    if kind == "Bool":
        if not isinstance(value, bool):
            fail("%s: %s is not a boolean: %r" % (where, name, value))
        return "true" if value else "false"
    return str(value)


def require(row, names, where):
    for name in names:
        value = row.get(name)
        if value is None or value == "" or value == []:
            fail("%s: required property %s is missing or empty" % (where, name))


def stable(value, what, where):
    if not isinstance(value, str) or not STABLE_ID.match(value):
        fail("%s: %s is not a stable id: %r" % (where, what, value))
    return value


def render(header, rows):
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n", quoting=csv.QUOTE_MINIMAL)
    writer.writerow(header)
    writer.writerows(rows)
    return buf.getvalue()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--export", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    researchers = read_relation(args.export, "researcher-nodes")
    edges = read_relation(args.export, "coauthored-with")

    node_rows, node_ids = [], set()
    for i, row in enumerate(researchers):
        where = "researcher-nodes row %d" % i
        node_id = stable(row.get("identityId"), "identityId", where)
        if node_id in node_ids:
            fail("%s: duplicate identityId %s" % (where, node_id))
        require(row, RESEARCHER_REQUIRED, where)
        node_ids.add(node_id)
        node_rows.append([node_id, "Researcher"] + [cell(row, n, k, where) for n, k in RESEARCHER_PROPS])

    edge_rows, edge_ids = [], set()
    for i, row in enumerate(edges):
        where = "coauthored-with row %d" % i
        edge_id = stable(row.get("pairKey"), "pairKey", where)
        start = stable(row.get("researcherA"), "researcherA", where)
        end = stable(row.get("researcherB"), "researcherB", where)
        if edge_id in edge_ids:
            fail("%s: duplicate pairKey %s" % (where, edge_id))
        for endpoint in (start, end):
            if endpoint not in node_ids:
                fail("%s: endpoint %s is not a Researcher node in this export" % (where, endpoint))
        require(row, COAUTHOR_REQUIRED, where)
        for wid in row["evidenceWorkIds"]:
            stable(wid, "evidenceWorkIds element", where)
        edge_ids.add(edge_id)
        edge_rows.append([edge_id, start, end, "COAUTHORED_WITH"] + [cell(row, n, k, where) for n, k in COAUTHOR_PROPS])

    node_header = [":ID", ":LABEL"] + ["%s:%s" % p for p in RESEARCHER_PROPS]
    edge_header = [":ID", ":START_ID", ":END_ID", ":TYPE"] + ["%s:%s" % p for p in COAUTHOR_PROPS]

    os.makedirs(args.out, exist_ok=True)
    outputs = [
        ("nodes-researcher.csv", render(node_header, node_rows), len(node_rows)),
        ("rels-coauthored-with.csv", render(edge_header, edge_rows), len(edge_rows)),
    ]
    summary = []
    for name, text, count in outputs:
        path = os.path.join(args.out, name)
        if os.path.exists(path):
            fail("refusing to overwrite %s" % path)
        data = text.encode("utf-8")
        with open(path, "wb") as handle:
            handle.write(data)
        summary.append("%s rows=%d bytes=%d sha256=%s" % (name, count, len(data), hashlib.sha256(data).hexdigest()))
    print("NEPTUNE_CSV out=%s | %s" % (args.out, " | ".join(summary)))


if __name__ == "__main__":
    main()
