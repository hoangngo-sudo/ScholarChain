#!/usr/bin/env python3
"""Record fixture hashes used by probes 1 and 2.

Read-only. Writes docs/agent-runs/phase-01/probes/raw/probe-01-02-hashes.txt.
"""

import hashlib
import subprocess
from datetime import datetime, timezone
from pathlib import Path

PROBE_DIR = Path(__file__).resolve().parent
ROOT = PROBE_DIR.parents[3]
RAW = PROBE_DIR / "raw/probe-01-02-hashes.txt"

FIXTURES = [
    "docs/preflight/fixtures/build/build.sbt",
    "docs/preflight/fixtures/service/sample.txt",
]


def sha256(relative):
    path = ROOT / relative
    return hashlib.sha256(path.read_bytes()).hexdigest(), path.stat().st_size


def main():
    lines = [
        "Phase 1 probes 1 and 2 - fixture integrity",
        "before_value_observed_at: 2026-10-23T06:25:21Z (terminal, identical hashes)",
        f"after_value_recorded_at: {datetime.now(timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')}",
        "",
    ]
    for relative in FIXTURES:
        digest, size = sha256(relative)
        lines.append(f"sha256: {digest}  size_bytes: {size}  {relative}")
    lines.append("")
    lines.append("--- content (non-secret fixtures) ---")
    for relative in FIXTURES:
        lines.append(f"$ cat {relative}")
        lines.append((ROOT / relative).read_text(encoding="utf-8").rstrip())
        lines.append("")
    lines.append("--- version-control context ---")
    result = subprocess.run(
        ["git", "check-ignore", "-v", FIXTURES[0]], capture_output=True, text=True, cwd=str(ROOT)
    )
    lines.append(f"git_check_ignore_exit: {result.returncode}")
    lines.append(result.stdout.rstrip() or "(no output)")
    result = subprocess.run(
        ["git", "status", "--porcelain=v1", "--", "docs/preflight"],
        capture_output=True,
        text=True,
        cwd=str(ROOT),
    )
    lines.append("git_status_docs_preflight: " + (result.stdout.rstrip() or "(empty)"))

    RAW.parent.mkdir(parents=True, exist_ok=True)
    text = "\n".join(lines) + "\n"
    RAW.write_text(text, encoding="utf-8")
    print(text, end="")


if __name__ == "__main__":
    main()
