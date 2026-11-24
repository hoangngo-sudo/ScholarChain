#!/usr/bin/env python3
"""Reproducibility facts for Phase 16, with pointers, not conclusions.

Usage:
    python3 -I experiments/evaluation/derive/reproducibility.py --run-id <run-id>

Writes derived/<run-id>/reproducibility.json and raw-checksums.txt.
"""

import argparse
import glob
import hashlib
import json
import os
import platform
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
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


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    arguments = parser.parse_args()
    out_dir = os.path.join(EVALUATION, "derived", arguments.run_id)
    os.makedirs(out_dir, exist_ok=True)
    run_dir = os.path.join(EVALUATION, "raw", arguments.run_id)

    status = None
    status_path = os.path.join(run_dir, "RUN-STATUS.json")
    if os.path.isfile(status_path):
        with open(status_path, "r", encoding="utf-8") as handle:
            status = json.load(handle)

    marker_paths = [os.path.join(REPO, ".github", ".last-test-run"),
                    os.path.join(REPO, ".claude", ".last-test-run")]
    markers = {}
    for path in marker_paths:
        if os.path.isfile(path):
            with open(path, "r", encoding="utf-8", errors="replace") as handle:
                markers[os.path.relpath(path, REPO)] = handle.read().strip()[:2000]

    dirty = run(["git", "status", "--porcelain"]).splitlines()
    facts = {
        "run_id": arguments.run_id,
        "git": {
            "head": run(["git", "rev-parse", "HEAD"]),
            "branch": run(["git", "rev-parse", "--abbrev-ref", "HEAD"]),
            "dirty_paths": len(dirty),
            "dirty_sample": dirty[:40],
            "note": "the working tree includes the uncommitted Phase 16 artifacts by design",
        },
        "environment": {
            "os": platform.platform(),
            "python": platform.python_version(),
            "machine": platform.machine(),
            "java": run(["java", "-version"]).splitlines()[0] if run(["java", "-version"]) else "",
            "sbt_launcher": open(os.path.join(REPO, "project", "build.properties"),
                                 "r", encoding="utf-8").read().strip()
            if os.path.isfile(os.path.join(REPO, "project", "build.properties")) else "",
        },
        "run": status,
        "gate_markers": markers,
        "artifacts": {
            "benchmark": {"path": "experiments/evaluation/benchmark-v1.json",
                          "sha256": sha256(os.path.join(EVALUATION, "benchmark-v1.json"))},
            "scripts": {
                name: sha256(os.path.join(EVALUATION, name))
                for name in ("build_benchmark.py", "score.py", "run_live.py", "regenerate.sh")
                if os.path.isfile(os.path.join(EVALUATION, name))
            },
            "derived_scripts": {
                os.path.basename(path): sha256(path)
                for path in sorted(glob.glob(os.path.join(EVALUATION, "derive", "*.py")))
            },
        },
        "pointers": {
            "entity_resolution_gold_set": "docs/agent-runs/phase-05/report.md (sections 4-6)",
            "spark_pipeline_run": "target/phase-15-runs/p15-dblp10500-002/spark/run-report.md",
            "scale_comparison": "docs/agent-runs/phase-15/scale-comparison.md",
            "elasticity_raw": "experiments/elasticity/raw/",
            "elasticity_derived": "experiments/elasticity/derived/",
            "contract_test_command": "bash scripts/build/check.sh",
            "live_run_status": "experiments/evaluation/raw/" + arguments.run_id + "/RUN-STATUS.json",
        },
        "regenerate": "bash experiments/evaluation/regenerate.sh --run-id " + arguments.run_id,
    }

    checksum_path = os.path.join(out_dir, "raw-checksums.txt")
    files = sorted(path for path in glob.glob(os.path.join(run_dir, "**", "*"), recursive=True)
                   if os.path.isfile(path))
    with open(checksum_path, "w", encoding="utf-8") as handle:
        for path in files:
            handle.write(sha256(path) + "  " + os.path.relpath(path, REPO) + "\n")
    facts["artifacts"]["raw_files"] = len(files)
    facts["artifacts"]["raw_checksums"] = os.path.relpath(checksum_path, REPO)

    with open(os.path.join(out_dir, "reproducibility.json"), "w", encoding="utf-8") as handle:
        json.dump(facts, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")
    print("WROTE reproducibility facts for run " + arguments.run_id +
          " raw_files=" + str(len(files)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
