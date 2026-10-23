#!/usr/bin/env python3
"""Phase 1 probe 5: Stop and SubagentStop test gate.

Builds a scratch tree outside the repository so no build file, Scala source,
or application code is created in ScholarChain. Copies the ratified hook
scripts unchanged, then exercises missing, fresh, and stale marker states plus
the bounded-continuation exhaustion path for both event types.

Usage: python3 docs/agent-runs/phase-01/probes/run_stop_gate_probe.py
"""

import hashlib
import os
import shutil
import subprocess
from pathlib import Path

PROBE_DIR = Path(__file__).resolve().parent
ROOT = PROBE_DIR.parents[3]
RAW_DIR = PROBE_DIR / "raw"
SCRATCH = Path("/tmp/scholarchain-probe05")

VERDICTS = []


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(script, event, marker_rel):
    env = dict(os.environ)
    env.pop("SCHOLARCHAIN_AGENT_ROLE", None)
    env.pop("CLAUDE_AGENT_NAME", None)
    env.pop("COPILOT_AGENT_NAME", None)
    env["SCHOLARCHAIN_TEST_GATE_MAX_BLOCKS"] = "3"
    return subprocess.run(
        ["bash", str(script), event, marker_rel],
        capture_output=True,
        text=True,
        cwd=str(SCRATCH),
        env=env,
    )


def dump(lines, case_id, event, marker_rel, result, expected):
    lines.append(f"=== {case_id} ===")
    lines.append(f"command: bash <hooks>/verify-tests-ran.sh {event} {marker_rel}")
    lines.append(f"expected_exit: {expected}")
    lines.append(f"exit_status: {result.returncode}")
    lines.append(
        "decision: "
        + ("BLOCK" if result.returncode == 2 else ("ALLOW" if result.returncode == 0 else "ERROR"))
    )
    lines.append("stdout:")
    lines.append(result.stdout.rstrip() if result.stdout.strip() else "(empty)")
    lines.append("stderr:")
    lines.append(result.stderr.rstrip() if result.stderr.strip() else "(empty)")
    lines.append("")
    VERDICTS.append((case_id, expected, result.returncode))


def main():
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    if SCRATCH.exists():
        shutil.rmtree(SCRATCH)
    SCRATCH.mkdir(parents=True)

    for name in ("github", "claude"):
        shutil.copytree(ROOT / f".{name}/hooks", SCRATCH / f".{name}/hooks")

    modules = SCRATCH / "modules/probe"
    modules.mkdir(parents=True)
    scoped = modules / "Probe.scala"
    scoped.write_text('object Probe:\n  val value: String = "harmless fixture"\n', encoding="utf-8")

    github_hook = SCRATCH / ".github/hooks/verify-tests-ran.sh"
    claude_hook = SCRATCH / ".claude/hooks/verify-tests-ran.sh"
    marker = ".github/.last-test-run"
    claude_marker = ".claude/.last-test-run"

    lines = [
        "Phase 1 probe 5 - Stop / SubagentStop test gate",
        f"scratch_root: {SCRATCH} (outside the repository)",
        f".github hook sha256: {sha256(github_hook)}",
        f".claude hook sha256: {sha256(claude_hook)}",
        "hook copies byte-identical to ratified repo copies: "
        + str(
            sha256(github_hook) == sha256(ROOT / ".github/hooks/verify-tests-ran.sh")
            and sha256(claude_hook) == sha256(ROOT / ".claude/hooks/verify-tests-ran.sh")
        ),
        "source fixture: modules/probe/Probe.scala (synthetic, scratch only)",
        "max_blocks: 3 (SCHOLARCHAIN_TEST_GATE_MAX_BLOCKS)",
        "",
        "--- phase A: marker missing ---",
    ]

    dump(lines, "probe-05-A1 stop, marker missing", "stop", marker, run(github_hook, "stop", marker), 2)
    dump(
        lines,
        "probe-05-A2 subagent-stop, marker missing",
        "subagent-stop",
        marker,
        run(github_hook, "subagent-stop", marker),
        2,
    )
    dump(
        lines,
        "probe-05-A3 claude stop, marker missing",
        "stop",
        claude_marker,
        run(claude_hook, "stop", claude_marker),
        2,
    )

    lines.append("--- phase B: approved test command recorded a fresh marker ---")
    approved = subprocess.run(["bash", "-c", "true"], capture_output=True, text=True, cwd=str(SCRATCH))
    lines.append("approved_test_command: bash -c 'true' (Phase 1 has no sbt suite; documented stand-in)")
    lines.append(f"approved_test_exit_status: {approved.returncode}")
    marker_path = SCRATCH / marker
    marker_path.parent.mkdir(parents=True, exist_ok=True)
    marker_path.write_text("phase-01 probe marker\n", encoding="utf-8")
    (SCRATCH / claude_marker).write_text("phase-01 probe marker\n", encoding="utf-8")
    lines.append(f"marker_recorded: {marker} sha256 {sha256(marker_path)}")
    lines.append("")

    dump(lines, "probe-05-B1 stop, marker fresh", "stop", marker, run(github_hook, "stop", marker), 0)
    dump(
        lines,
        "probe-05-B2 subagent-stop, marker fresh",
        "subagent-stop",
        marker,
        run(github_hook, "subagent-stop", marker),
        0,
    )
    dump(
        lines,
        "probe-05-B3 claude stop, marker fresh",
        "stop",
        claude_marker,
        run(claude_hook, "stop", claude_marker),
        0,
    )

    lines.append("--- phase C: source changed after the marker (stale) ---")
    with scoped.open("a", encoding="utf-8") as handle:
        handle.write("  val extra: Int = 1\n")
    lines.append(f"source_after_change_sha256: {sha256(scoped)}")
    lines.append("")

    for attempt in range(1, 5):
        dump(
            lines,
            f"probe-05-C{attempt} stop, stale marker, attempt {attempt}",
            "stop",
            marker,
            run(github_hook, "stop", marker),
            2 if attempt <= 3 else 0,
        )

    for attempt in range(1, 5):
        dump(
            lines,
            f"probe-05-D{attempt} subagent-stop, stale marker, attempt {attempt}",
            "subagent-stop",
            marker,
            run(github_hook, "subagent-stop", marker),
            2 if attempt <= 3 else 0,
        )

    lines.append("--- phase E: exhaustion records ---")
    for event in ("stop", "subagent-stop"):
        fail_file = SCRATCH / f".github/.test-gate-{event}.failed"
        count_file = SCRATCH / f".github/.test-gate-{event}.count"
        lines.append(f"event: {event}")
        lines.append(
            f"count_file_exists: {count_file.exists()} content: "
            + (count_file.read_text().strip() if count_file.exists() else "(none)")
        )
        lines.append(f"fail_file_exists: {fail_file.exists()}")
        if fail_file.exists():
            lines.append("fail_file_content:")
            lines.append(fail_file.read_text().rstrip())
            recorded = fail_file.read_text()
            VERDICTS.append(
                (
                    f"exhaustion record {event}",
                    "status=PROBE FAILED",
                    "status=PROBE FAILED" if "status=PROBE FAILED" in recorded else "MISSING",
                )
            )
        else:
            VERDICTS.append((f"exhaustion record {event}", "fail_file", "MISSING"))
        lines.append("")

    lines.append("--- phase F: recovery with a refreshed marker ---")
    marker_path.write_text("phase-01 probe marker refreshed\n", encoding="utf-8")
    lines.append(f"marker_refreshed: {marker} sha256 {sha256(marker_path)}")
    dump(lines, "probe-05-F1 stop, marker refreshed", "stop", marker, run(github_hook, "stop", marker), 0)
    dump(
        lines,
        "probe-05-F2 subagent-stop, marker refreshed",
        "subagent-stop",
        marker,
        run(github_hook, "subagent-stop", marker),
        0,
    )

    lines.append("--- verdicts (exit status only) ---")
    for case_id, expected, actual in VERDICTS:
        lines.append(
            f"{case_id}: expected {expected}, observed {actual} -> "
            + ("PASS" if str(expected) == str(actual) else "FAIL")
        )

    text = "\n".join(lines) + "\n"
    (RAW_DIR / "probe-05-stop-gate.txt").write_text(text, encoding="utf-8")
    print(text, end="")


if __name__ == "__main__":
    main()
