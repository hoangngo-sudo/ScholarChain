#!/usr/bin/env python3
"""Retrieval-mode derived table for Phase 16.

The deployed workflow is one pipeline: resolution, deterministic graph and metric
stages, an optional semantic stage, then evidence assembly and synthesis. It has
no API switch that disables a stage, so a mode can only be classified from what
the responses actually returned. This table records those observable facts and
the mode classification used by score.py (`semantic-context` fetched means fused;
metric/path/community fetched without it means graph-only; nothing labelable
fetched means no-retrieval) so that a reader can check the classification
against the raw files.

It reads the frozen raw run only. It does not call the API and does not decide
whether a mode "should" have been reached.

Usage:
    python3 -I experiments/evaluation/derive/retrieval_modes.py --run-id <run-id>

Writes derived/<run-id>/retrieval-modes.csv and retrieval-modes.json.
"""

import argparse
import csv
import glob
import json
import os
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")

LABELABLE = ("identity", "metric", "path", "semantic-context")


def load_json(path):
    try:
        with open(path, "r", encoding="utf-8") as handle:
            return json.load(handle)
    except OSError:
        return None


def classify(kinds):
    """The same rule score.py applies, restated here so the table is self-checking."""
    if "semantic-context" in kinds:
        return "fused"
    if kinds & {"metric", "path", "community"}:
        return "graph-only"
    return "no-retrieval"


def uncertainties_of(response):
    answer = response.get("answer") or {}
    return [text for text in (answer.get("uncertainties") or []) if isinstance(text, str)]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()

    run_dir = os.path.join(EVALUATION, "raw", arguments.run_id)
    if not os.path.isdir(run_dir):
        print("ERROR no raw run directory: " + run_dir, file=sys.stderr)
        return 2
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)

    benchmark = load_json(os.path.join(EVALUATION, "benchmark-v1.json")) or {}
    rows = []
    for question in benchmark.get("questions", []):
        qid = question["id"]
        query_path = os.path.join(run_dir, qid + "-query.json")
        query = load_json(query_path)
        record = {
            "id": qid,
            "category": question.get("category"),
            "expected_decision": question.get("expected_decision"),
            "http_status": None,
            "stages": "",
            "semantic_stage_present": "",
            "semantic_items": 0,
            "labelable_items": 0,
            "evidence_items": 0,
            "evidence_kinds": "",
            "mode": "no-raw-response",
            "semantic_uncertainties": 0,
            "uncertainties": 0,
            "source": os.path.relpath(query_path, REPO),
        }
        if not query:
            rows.append(record)
            continue
        response = query.get("response") or {}
        stages = [stage for stage in (response.get("stages") or []) if isinstance(stage, str)]
        kinds = []
        for path in sorted(glob.glob(os.path.join(run_dir, qid + "-evidence-*.json"))):
            fetched = load_json(path) or {}
            body = fetched.get("response") or {}
            kind = body.get("kind")
            if kind:
                kinds.append(kind)
        kind_counts = {}
        for kind in kinds:
            kind_counts[kind] = kind_counts.get(kind, 0) + 1
        texts = uncertainties_of(response)
        record.update({
            "http_status": query.get("http_status"),
            "stages": ",".join(stages),
            "semantic_stage_present": "semantic" in stages,
            "semantic_items": kind_counts.get("semantic-context", 0),
            "labelable_items": sum(count for kind, count in kind_counts.items()
                                   if kind in LABELABLE),
            "evidence_items": len(kinds),
            "evidence_kinds": ",".join(kind + ":" + str(count)
                                       for kind, count in sorted(kind_counts.items())),
            "mode": classify(set(kinds)),
            "semantic_uncertainties": sum(
                1 for text in texts if "semantic" in text.lower() or "429" in text),
            "uncertainties": len(texts),
        })
        rows.append(record)

    by_mode = {}
    for row in rows:
        by_mode.setdefault(row["mode"], []).append(row["id"])

    semantic_stage = [row["id"] for row in rows if row["semantic_stage_present"] is True]
    semantic_items = [row["id"] for row in rows if row["semantic_items"] > 0]
    stage_without_items = [row["id"] for row in rows
                           if row["semantic_stage_present"] is True and row["semantic_items"] == 0]
    semantic_failures = [row["id"] for row in rows if row["semantic_uncertainties"] > 0]

    summary = {
        "run_id": arguments.run_id,
        "source": os.path.relpath(run_dir, REPO),
        "mode_rule": {
            "fused": "the fetched evidence includes at least one semantic-context item",
            "graph-only": "metric, path or community evidence fetched and no semantic-context item",
            "no-retrieval": "no labelable evidence fetched at all",
        },
        "counts": {
            "questions": len(rows),
            "fused": len(by_mode.get("fused", [])),
            "graph-only": len(by_mode.get("graph-only", [])),
            "no-retrieval": len(by_mode.get("no-retrieval", [])),
            "no-raw-response": len(by_mode.get("no-raw-response", [])),
            "semantic_stage_present": len(semantic_stage),
            "semantic_items_present": len(semantic_items),
            "semantic_items_total": sum(row["semantic_items"] for row in rows),
        },
        "by_mode": {mode: sorted(ids) for mode, ids in sorted(by_mode.items())},
        "semantic": {
            "stage_present": sorted(semantic_stage),
            "items_present": sorted(semantic_items),
            "stage_present_without_items": sorted(stage_without_items),
            "semantic_uncertainty": sorted(semantic_failures),
        },
        "vector_only": {
            "status": "not measured",
            "reason": "the deployed /v1/query runs resolution, graph, metric and semantic stages "
                      "in one pipeline and exposes no parameter or route that disables the "
                      "deterministic stages, so no response can be attributed to vectors alone; "
                      "the fused and graph-only modes are reported instead",
        },
        "notes": [
            "a semantic stage that runs and returns no semantic-context item is recorded as a "
            "measured fact, not scored as a retrieval mode",
            "the classification is derived from fetched evidence kinds, not from the stage list, "
            "because a stage can run and contribute nothing",
        ],
    }

    fields = ["id", "category", "expected_decision", "http_status", "stages",
              "semantic_stage_present", "semantic_items", "labelable_items", "evidence_items",
              "evidence_kinds", "mode", "semantic_uncertainties", "uncertainties", "source"]
    with open(os.path.join(out_dir, "retrieval-modes.csv"), "w", encoding="utf-8",
              newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow(row)
    with open(os.path.join(out_dir, "retrieval-modes.json"), "w", encoding="utf-8") as handle:
        json.dump(summary, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")

    print("WROTE retrieval-modes for run " + arguments.run_id +
          " fused=" + str(summary["counts"]["fused"]) +
          " graph-only=" + str(summary["counts"]["graph-only"]) +
          " no-retrieval=" + str(summary["counts"]["no-retrieval"]) +
          " semantic-items=" + str(summary["counts"]["semantic_items_total"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
