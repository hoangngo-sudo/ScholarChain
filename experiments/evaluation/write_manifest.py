#!/usr/bin/env python3
"""Assemble experiments/evaluation/manifest.json for the scored runs.

Usage:
    python3 -I experiments/evaluation/write_manifest.py --run-id <run-id> [--run-id <run-id>]
    python3 -I experiments/evaluation/write_manifest.py            # every raw run with a status

The manifest records the commands, the environment, the timestamps, the git SHA
and the checksums of every artifact a reader needs to regenerate the phase's
tables. Each run keeps its own commands, timestamps and derived tables; the
top-level `run_id`, `live_run`, `timestamps`, `commands` and `derived_tables`
describe the last run on the command line, so a single-run reader is unaffected.
It contains no secret and no token length.
"""

import argparse
import csv
import glob
import hashlib
import json
import os
import platform
import subprocess
import sys
import time

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")


def run(command):
    try:
        completed = subprocess.run(command, cwd=REPO, capture_output=True, text=True, check=False)
        return (completed.stdout or completed.stderr or "").strip()
    except Exception as error:
        return "unavailable: " + type(error).__name__


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def row_count(path):
    if not path.endswith(".csv"):
        return None
    with open(path, "r", encoding="utf-8", newline="") as handle:
        return max(0, sum(1 for _ in handle) - 1)


def derived_tables(run_id):
    derived_dir = os.path.join(EVALUATION, "derived", run_id)
    tables = {}
    for path in sorted(glob.glob(os.path.join(derived_dir, "*"))):
        if os.path.isfile(path):
            tables[os.path.basename(path)] = {
                "sha256": sha256(path),
                "bytes": os.path.getsize(path),
                "rows": row_count(path),
            }
    return tables


def run_record(run_id):
    status = None
    status_path = os.path.join(EVALUATION, "raw", run_id, "RUN-STATUS.json")
    if os.path.isfile(status_path):
        with open(status_path, "r", encoding="utf-8") as handle:
            status = json.load(handle)
    discovered = bool((status or {}).get("task_public_ips"))
    interval = (status or {}).get("query_interval_seconds") or 0
    interval_flag = " --query-interval " + str(int(interval)) if interval else ""
    commands = [
        "python3 -I experiments/evaluation/run_live.py --run-id " + run_id +
        (" --discover" if discovered else "") + " --per-minute 50" + interval_flag,
        "bash experiments/evaluation/freeze_raw.sh --run-id " + run_id,
        "python3 -I experiments/evaluation/score.py --run-id " + run_id,
        "bash experiments/evaluation/regenerate.sh --run-id " + run_id,
    ]
    return {
        "live_run": status,
        "timestamps": {
            "run_started_utc": (status or {}).get("started_utc"),
            "run_finished_utc": (status or {}).get("finished_utc"),
        },
        "commands": commands,
        "derived_tables": derived_tables(run_id),
    }


def discover_runs():
    return sorted(os.path.dirname(path) for path in
                  glob.glob(os.path.join(EVALUATION, "raw", "*", "RUN-STATUS.json")))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", action="append", default=[],
                        help="repeatable; default is every raw run with a RUN-STATUS.json")
    arguments = parser.parse_args()
    run_ids = arguments.run_id or [os.path.basename(path) for path in discover_runs()]
    if not run_ids:
        print("ERROR no run id was given and no raw run has a RUN-STATUS.json", file=sys.stderr)
        return 2

    records = {run_id: run_record(run_id) for run_id in run_ids}
    latest = run_ids[-1]

    commands = [
        "python3 -I experiments/evaluation/build_benchmark.py",
        "python3 -I experiments/evaluation/build_benchmark.py --check",
    ]
    for run_id in run_ids:
        commands.extend(records[run_id]["commands"])
    commands.append("bash scripts/build/check.sh")

    manifest = {
        "phase": 16,
        "order": "16-A",
        "orders": ["16-A", "16-D"],
        "owner": "experiment-engineer",
        "run_id": latest,
        "generated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "git_sha": run(["git", "rev-parse", "HEAD"]),
        "git_branch": run(["git", "rev-parse", "--abbrev-ref", "HEAD"]),
        "git_dirty_paths": len(run(["git", "status", "--porcelain"]).splitlines()),
        "environment": {
            "os": platform.platform(),
            "python": platform.python_version(),
            "machine": platform.machine(),
            "java": run(["java", "-version"]).splitlines()[0] if run(["java", "-version"]) else "",
        },
        "benchmark": {
            "path": "experiments/evaluation/benchmark-v1.json",
            "version": "v1",
            "sha256": sha256(os.path.join(EVALUATION, "benchmark-v1.json")),
        },
        "live_run": records[latest]["live_run"],
        "timestamps": {
            "run_started_utc": records[latest]["timestamps"].get("run_started_utc"),
            "run_finished_utc": records[latest]["timestamps"].get("run_finished_utc"),
            "manifest_written_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        },
        "commands": commands,
        "derived_tables": records[latest]["derived_tables"],
        "runs": records,
        "gaps": {
            "vector_only_retrieval": "not measured; the deployed /v1/query runs the deterministic "
                                     "and semantic stages in one pipeline with no switch that "
                                     "disables either, so fused and graph-only are reported instead",
            "ndcg": "not computed; binary labels only",
            "emr": "not run; Phase 13 deviation D-1",
            "opensearch": "not implemented",
            "phase16-eval-001": "measured before the Neptune endpoint fix, so it has no graph "
                                 "evidence; kept as recorded and compared with phase16-eval-002",
            "phase16-eval-002": "measured after the Neptune endpoint fix but before the vector "
                                 "filter repair; the semantic stage ran and returned no "
                                 "semantic-context item, so no question is scored as fused",
            "phase16-eval-003": "measured after repairs 02, 02b and 02c; /v1/query calls were "
                                 "spaced 45 s apart for the Voyage 3 requests/min embedding limit",
        },
    }
    out = os.path.join(EVALUATION, "manifest.json")
    with open(out, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")
    print("WROTE " + os.path.relpath(out, REPO) + " runs=" + str(len(run_ids)) +
          " latest=" + latest)
    return 0


if __name__ == "__main__":
    sys.exit(main())
