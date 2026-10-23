#!/usr/bin/env python3
"""Phase 1 probe 6: control-plane inventory.

Read-only. Counts role names in both path sets, checks explicit tools on every
role, checks agents: [] on every .github specialist, checks the code-reviewer
fence, and extracts the Phase 0-17 lifecycle ownership table from
docs/agents.md.

Usage: python3 docs/agent-runs/phase-01/probes/inventory_probe.py
"""

import json
import re
import subprocess
from pathlib import Path

PROBE_DIR = Path(__file__).resolve().parent
ROOT = PROBE_DIR.parents[3]
RAW_DIR = PROBE_DIR / "raw"

REQUIRED = [
    "factory-engineer",
    "build-engineer",
    "domain-engineer",
    "dataset-engineer",
    "hadoop-engineer",
    "entity-resolution-engineer",
    "spark-engineer",
    "storage-engineer",
    "rag-engineer",
    "service-engineer",
    "test-engineer",
    "code-reviewer",
    "infra-engineer",
    "deploy-engineer",
    "experiment-engineer",
    "documentation-engineer",
    "incident-responder",
    "dependency-updater",
]

GITHUB_ALLOWED_REVIEW_TOOLS = {"read", "search"}
CLAUDE_ALLOWED_REVIEW_TOOLS = {"read", "grep", "glob"}
MUTATION_TOOLS = {"edit", "write", "multiedit", "notebookedit", "apply_patch", "create_file", "execute", "bash"}


def frontmatter(path):
    text = path.read_text(encoding="utf-8")
    lines = text.splitlines()
    if not lines or lines[0].strip() != "---":
        return {}
    fields = {}
    for line in lines[1:]:
        if line.strip() == "---":
            break
        if ":" in line:
            key, value = line.split(":", 1)
            fields[key.strip()] = value.strip()
    return fields


def parse_list(value):
    value = (value or "").strip()
    if value.startswith("[") and value.endswith("]"):
        inner = value[1:-1].strip()
        if not inner:
            return []
        return [item.strip().strip("'\"") for item in inner.split(",") if item.strip()]
    return [item.strip().strip("'\"") for item in value.split(",") if item.strip()]


def main():
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    lines = [
        "Phase 1 probe 6 - control-plane inventory",
        f"repo_root: {ROOT}",
        "",
        "--- validator: .github/hooks/validate-agent-files.sh ---",
    ]

    validator = ROOT / ".github/hooks/validate-agent-files.sh"
    result = subprocess.run(["bash", str(validator)], capture_output=True, text=True, cwd=str(ROOT))
    lines.append(f"exit_status: {result.returncode}")
    lines.append("stdout:")
    lines.append(result.stdout.rstrip() if result.stdout.strip() else "(empty)")
    lines.append("stderr:")
    lines.append(result.stderr.rstrip() if result.stderr.strip() else "(empty)")
    lines.append("")

    trees = {
        ".github/agents": ("*.agent.md", "github"),
        ".claude/agents": ("*.md", "claude"),
    }
    collected = {}
    for directory, (suffix, kind) in trees.items():
        lines.append(f"--- inventory: {directory} ---")
        files = sorted((ROOT / directory).glob(suffix))
        names = []
        missing_tools = []
        missing_agents_key = []
        nonempty_agents = []
        rows = []
        for path in files:
            fields = frontmatter(path)
            name = fields.get("name", "(missing)")
            names.append(name)
            tools_raw = fields.get("tools", "")
            tools = parse_list(tools_raw)
            if "tools" not in fields or not tools:
                missing_tools.append(name)
            if kind == "github":
                if "agents" not in fields:
                    missing_agents_key.append(name)
                elif parse_list(fields.get("agents", "")) != []:
                    nonempty_agents.append(name)
            rows.append(
                f"{name:32s} model={fields.get('model', '(missing)'):16s} "
                f"tools={tools} agents={fields.get('agents', 'n/a')}"
            )
        for row in rows:
            lines.append(row)
        lines.append(f"file_count: {len(files)}")
        lines.append(f"unique_names: {len(set(names))}")
        lines.append(f"missing_name: {sorted(set(REQUIRED) - set(names))}")
        lines.append(f"extra_name: {sorted(set(names) - set(REQUIRED))}")
        lines.append(f"missing_or_empty_tools: {missing_tools}")
        if kind == "github":
            lines.append(f"missing_agents_key: {missing_agents_key}")
            lines.append(f"non_empty_agents: {nonempty_agents}")
        collected[kind] = {"names": set(names), "tools": {n: parse_list(frontmatter(p).get("tools", ""))
                                                         for n, p in
                                                         ((frontmatter(x).get("name", ""), x) for x in files)}}
        lines.append("")

    lines.append("--- cross-path role-name parity ---")
    gh = collected["github"]["names"]
    cl = collected["claude"]["names"]
    lines.append(f"github_count: {len(gh)}")
    lines.append(f"claude_count: {len(cl)}")
    lines.append(f"identical_name_sets: {gh == cl}")
    lines.append(f"only_in_github: {sorted(gh - cl)}")
    lines.append(f"only_in_claude: {sorted(cl - gh)}")
    lines.append(f"matches_required_18: {gh == set(REQUIRED) and cl == set(REQUIRED)}")
    lines.append("")

    lines.append("--- code-reviewer fence ---")
    for label, allowed in (
        ("github", GITHUB_ALLOWED_REVIEW_TOOLS),
        ("claude", CLAUDE_ALLOWED_REVIEW_TOOLS),
    ):
        tools = collected[label]["tools"].get("code-reviewer", [])
        lowered = {tool.lower() for tool in tools}
        lines.append(f"{label}: tools={tools}")
        lines.append(f"{label}: subset_of_allowed={lowered.issubset(allowed)}")
        lines.append(f"{label}: mutation_or_execute_tools={sorted(lowered & MUTATION_TOOLS)}")
    lines.append("")

    lines.append("--- lifecycle ownership: docs/agents.md Phases 0-17 ---")
    agents_doc = (ROOT / "docs/agents.md").read_text(encoding="utf-8")
    lifecycle = agents_doc.split("## Lifecycle routing", 1)[-1]
    rows = []
    for line in lifecycle.splitlines():
        match = re.match(r"^\|\s*(\d{1,2})\s*\|(.*)\|\s*$", line)
        if not match:
            continue
        phase = int(match.group(1))
        cells = [cell.strip() for cell in match.group(2).split("|")]
        if len(cells) < 3:
            continue
        if set(cells[0]) <= {"-", " "}:
            continue
        rows.append((phase, cells[0], cells[1], cells[2]))

    for phase, purpose, owner, gate in rows:
        agents = [name for name in REQUIRED if name in owner]
        unknown = [
            token.strip("`*, ")
            for token in re.findall(r"`[^`]+`|[A-Za-z][A-Za-z0-9-]+", owner)
            if token.strip("`*, ") and token.strip("`*, ") not in REQUIRED
        ]
        lines.append(
            f"phase {phase:2d} | owners={agents} | separate_orders={'and' in owner.lower() or ',' in owner}"
            f" | unknown_tokens={sorted(set(unknown))} | gate={gate}"
        )
    phases = sorted(phase for phase, *_ in rows)
    lines.append(f"row_count: {len(rows)}")
    lines.append(f"phases_present: {phases}")
    lines.append(f"all_phases_0_to_17: {phases == list(range(18))}")
    unowned = [phase for phase, _, owner, _ in rows if not any(name in owner for name in REQUIRED)]
    lines.append(f"phases_without_a_known_owner: {unowned}")
    multi = [(phase, owner) for phase, _, owner, _ in rows if len([n for n in REQUIRED if n in owner]) > 1]
    lines.append(f"phases_with_multiple_named_owners: {multi}")
    lines.append("")

    lines.append("--- verdicts ---")
    lines.append(f"validator_exit_zero: {result.returncode == 0}")
    lines.append(f"18_roles_both_trees: {gh == set(REQUIRED) and cl == set(REQUIRED)}")
    lines.append(f"all_github_agents_empty: {not collected['github'].get('missing_agents_key')}")
    lines.append(f"all_phases_0_to_17_owned: {phases == list(range(18)) and not unowned}")

    text = "\n".join(lines) + "\n"
    (RAW_DIR / "probe-06-inventory.txt").write_text(text, encoding="utf-8")
    print(text, end="")


if __name__ == "__main__":
    main()
