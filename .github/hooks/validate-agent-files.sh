#!/usr/bin/env bash
# ScholarChain control-plane validator.
# Validates JSON, frontmatter, explicit tools, unique names, the reviewer fence,
# dual-path parity, executable hooks, command/hook back-references, and the
# required ownership documents. Exit 1 on any failure.
set -uo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd -- "$script_dir/../.." && pwd)"
if git -C "$root" rev-parse --show-toplevel >/dev/null 2>&1; then
  root="$(git -C "$root" rev-parse --show-toplevel)"
fi

exec python3 - "$root" <<'PY'
import ast
import json
import os
import re
import subprocess
import sys
from pathlib import Path

root = Path(sys.argv[1]).resolve()
errors = []
passes = []
warnings = []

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

CONTRACT_FIELDS = [
    "STATUS:",
    "OWNER:",
    "WORK ORDER:",
    "FILES CREATED:",
    "FILES MODIFIED:",
    "COMMANDS RUN:",
    "TEST RESULTS:",
    "VALIDATION RESULTS:",
    "ASSUMPTIONS:",
    "RISKS:",
    "MANUAL ACTION REQUIRED:",
    "BLOCKED-ON OWNER:",
    "BLOCKED-ON EVIDENCE:",
    "NEXT GATE:",
]

SECTIONS = [
    "Scope and owned artifacts",
    "Non-negotiable laws",
    "Procedure",
    "Refusal boundaries",
    "Report contract",
]

def ok(message):
    passes.append(message)


def fail(message):
    errors.append(message)


def warn(message):
    warnings.append(message)


def parse_frontmatter(path):
    text = path.read_text(encoding="utf-8")
    lines = text.splitlines()
    if not lines or lines[0].strip() != "---":
        return None, None, text
    end = None
    for index in range(1, len(lines)):
        if lines[index].strip() == "---":
            end = index
            break
    if end is None:
        return None, None, text
    fields = {}
    for line in lines[1:end]:
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if ":" not in line:
            continue
        key, value = line.split(":", 1)
        fields[key.strip()] = value.strip()
    body = "\n".join(lines[end + 1 :]).strip()
    return fields, body, text


def parse_list(value):
    value = (value or "").strip()
    if value.startswith("[") and value.endswith("]"):
        try:
            parsed = ast.literal_eval(value)
            if isinstance(parsed, (list, tuple)):
                return [str(item) for item in parsed]
        except Exception:
            pass
        inner = value[1:-1].strip()
        if not inner:
            return []
        return [item.strip().strip("'\"") for item in inner.split(",") if item.strip()]
    return [item.strip().strip("'\"") for item in value.split(",") if item.strip()]


def norm_body(body):
    return re.sub(r"\s+", " ", body or "").strip()


def collect_command_strings(value):
    found = []
    if isinstance(value, dict):
        for key, item in value.items():
            if key == "command" and isinstance(item, str):
                found.append(item)
            found.extend(collect_command_strings(item))
    elif isinstance(value, list):
        for item in value:
            found.extend(collect_command_strings(item))
    return found


def check_command_backrefs(label, settings):
    for command in collect_command_strings(settings):
        cleaned = command.replace("$CLAUDE_PROJECT_DIR", "").replace('"', "").replace("'", "")
        scripts = re.findall(r"[^\s]+\.sh", cleaned)
        for script in scripts:
            candidate = Path(script)
            if script.startswith("/") and not candidate.exists():
                candidate = root / script.lstrip("/")
            elif not candidate.is_absolute():
                candidate = root / candidate
            if not candidate.exists():
                fail(f"{label} references missing script: {script}")
    ok(f"{label} hook command back-references exist")


# 1. JSON parse.
json_files = []
for pattern in (".claude/**/*.json", ".github/**/*.json"):
    json_files.extend(sorted(root.glob(pattern)))
json_files.append(root / ".mcp.json")
seen_json = set()
for path in json_files:
    if not path.exists() or path in seen_json:
        continue
    seen_json.add(path)
    try:
        json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"JSON parse failed for {path.relative_to(root)}: {exc}")
if not errors:
    ok(f"JSON parse: {len(seen_json)} files")

# 2. Agent frontmatter, names, tools, model, contract, reviewer fence.
def validate_tree(directory, suffix, kind):
    bodies = {}
    names = []
    files = sorted(path for path in (root / directory).glob(suffix) if path.is_file())
    for path in files:
        relative = path.relative_to(root)
        fields, body, text = parse_frontmatter(path)
        if fields is None:
            fail(f"{relative}: missing or malformed frontmatter")
            continue
        name = fields.get("name", "")
        if not name:
            fail(f"{relative}: missing name")
            continue
        names.append(name)
        expected_stem = path.name.replace(".agent.md", "").replace(".md", "")
        if name != expected_stem:
            fail(f"{relative}: name {name!r} does not match filename stem {expected_stem!r}")
        if not fields.get("description"):
            fail(f"{relative}: missing description")
        tools = parse_list(fields.get("tools", ""))
        if not tools:
            fail(f"{relative}: missing or empty tools field")
        model = fields.get("model", "").strip().strip("'\"")
        if model != "deepseek-flash":
            fail(f"{relative}: model must be exactly deepseek-flash, got {model!r}")
        if kind == "github":
            for required_field in ("agents", "user-invocable", "disable-model-invocation"):
                if required_field not in fields:
                    fail(f"{relative}: missing {required_field}")
            if parse_list(fields.get("agents", "")) != []:
                fail(f"{relative}: agents must be []")
            if fields.get("user-invocable", "").lower() != "true":
                fail(f"{relative}: user-invocable must be true")
            if fields.get("disable-model-invocation", "").lower() != "false":
                fail(f"{relative}: disable-model-invocation must be false")
        for section in SECTIONS:
            if section == "Scope and owned artifacts" and name == "factory-engineer" and kind == "github":
                # The ratified seed uses "Owned artifacts (and only these)".
                if "Owned artifacts" not in text:
                    fail(f"{relative}: missing section {section!r}")
                continue
            if section not in text:
                fail(f"{relative}: missing section {section!r}")
        for contract_field in CONTRACT_FIELDS:
            if contract_field not in body:
                fail(f"{relative}: missing report field {contract_field!r}")
        lowered_tools = {tool.lower() for tool in tools}
        if name == "code-reviewer":
            if kind == "github":
                allowed = {"read", "search"}
            else:
                allowed = {"read", "grep", "glob"}
            if not lowered_tools.issubset(allowed):
                fail(f"{relative}: reviewer exposes mutation tool(s): {sorted(lowered_tools - allowed)}")
        if name == "deploy-engineer":
            forbidden = {"edit", "write", "multiedit", "notebookedit", "apply_patch", "create_file"}
            if lowered_tools & forbidden:
                fail(f"{relative}: deploy-engineer must not author files: {sorted(lowered_tools & forbidden)}")
        if "agent" in lowered_tools or "task" in lowered_tools:
            fail(f"{relative}: delegation tool is forbidden; specialists never invoke one another")
        bodies[name] = body
    if len(names) != len(set(names)):
        duplicate = sorted({name for name in names if names.count(name) > 1})
        fail(f"{directory}: duplicate agent names: {duplicate}")
    if set(names) != set(REQUIRED):
        missing = sorted(set(REQUIRED) - set(names))
        extra = sorted(set(names) - set(REQUIRED))
        fail(f"{directory}: required-name set mismatch; missing={missing}, extra={extra}")
    if len(files) != len(REQUIRED):
        fail(f"{directory}: expected {len(REQUIRED)} agent files, found {len(files)}")
    if not errors:
        ok(f"{directory}: {len(files)} agents with required fields and report contracts")
    return bodies


claude_bodies = validate_tree(".claude/agents", "*.md", "claude")
github_bodies = validate_tree(".github/agents", "*.agent.md", "github")

# 3. Dual-path parity, with the ratified seed as the sole exception.
parity_exceptions = []
for name in REQUIRED:
    left = claude_bodies.get(name)
    right = github_bodies.get(name)
    if left is None or right is None:
        fail(f"parity: missing body for {name}")
        continue
    if norm_body(left) != norm_body(right):
        if name == "factory-engineer":
            parity_exceptions.append(name)
            warn("parity: factory-engineer is an intentional adapted-mirror exception")
        else:
            fail(f"parity: body mismatch for {name}")
    else:
        ok(f"parity: {name} bodies match")
if not parity_exceptions:
    warn("parity: factory-engineer bodies are identical; expected the documented adapted mirror")

# 4. Commands in both path sets.
command_names = ["deploy", "rollback", "incident", "run-pipeline", "experiment"]
for command_name in command_names:
    for relative in (f".claude/commands/{command_name}.md", f".github/commands/{command_name}.md"):
        path = root / relative
        if not path.exists():
            fail(f"missing command file: {relative}")
            continue
        text = path.read_text(encoding="utf-8")
        if "Responsible agent" not in text:
            fail(f"{relative}: does not name a responsible agent")
        if not any(name in text for name in REQUIRED):
            fail(f"{relative}: no required agent back-reference")
        for required_section in ("Required inputs", "Gates", "Refusal conditions"):
            if required_section not in text:
                fail(f"{relative}: missing {required_section!r}")
if not errors:
    ok(f"commands: {len(command_names) * 2} files with agent, inputs, gates, refusals")

# 5. Settings and hook event wiring.
def load_json(relative):
    path = root / relative
    if not path.exists():
        fail(f"missing JSON: {relative}")
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"JSON parse failed for {relative}: {exc}")
        return None


claude_settings = load_json(".claude/settings.json")
github_settings = load_json(".github/settings.json")
github_hooks = load_json(".github/hooks/hooks.json")

if isinstance(claude_settings, dict):
    hooks = claude_settings.get("hooks", {})
    for event in ("PreToolUse", "PostToolUse", "Stop", "SubagentStop"):
        if event not in hooks:
            fail(f".claude/settings.json: missing {event} hook")
    deny = claude_settings.get("permissions", {}).get("deny", [])
    deny_text = " ".join(deny).lower()
    for needle in ("terraform apply", "terraform destroy", "git push --force", ".env", "secrets"):
        if needle not in deny_text:
            fail(f".claude/settings.json: deny list does not mention {needle!r}")
    if not claude_settings.get("permissions", {}).get("allow"):
        fail(".claude/settings.json: missing explicit allow list")
    check_command_backrefs(".claude/settings.json", claude_settings)

if isinstance(github_settings, dict):
    expected = {
        "chat.useHooks": True,
        "chat.useClaudeHooks": False,
        "chat.subagents.defaultToAuto": False,
        "chat.subagents.allowInvocationsFromSubagents": False,
    }
    for key, value in expected.items():
        if github_settings.get(key) != value:
            fail(f".github/settings.json: {key} must be {value!r}")
    ok(".github/settings.json: canonical Copilot control-plane keys present")

if isinstance(github_hooks, dict):
    hooks = github_hooks.get("hooks", {})
    for event in ("PreToolUse", "PostToolUse", "Stop", "SubagentStop"):
        if event not in hooks:
            fail(f".github/hooks/hooks.json: missing {event} hook")
    check_command_backrefs(".github/hooks/hooks.json", github_hooks)

# 5b. Workspace-settings agent-discovery suppression.
# The active VS Code runtime discovers agents from both .github/agents/** and the
# default .claude/agents/** root, which registers two entries per role. The
# mitigation is only a control if drift fails validation, so absence, malformed
# JSON, a missing key, or a non-false value is a failure, never a warning.
workspace_settings_path = root / ".vscode/settings.json"
if not workspace_settings_path.exists():
    fail(
        "workspace settings: .vscode/settings.json is missing; it must set "
        'chat.agentFilesLocations[".claude/agents"] to false'
    )
else:
    try:
        workspace_settings = json.loads(workspace_settings_path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"workspace settings: .vscode/settings.json is not valid JSON: {exc}")
    else:
        locations = None
        if isinstance(workspace_settings, dict):
            locations = workspace_settings.get("chat.agentFilesLocations")
        if not isinstance(locations, dict):
            fail(
                "workspace settings: .vscode/settings.json is missing the "
                "chat.agentFilesLocations object"
            )
        elif ".claude/agents" not in locations:
            fail(
                "workspace settings: .vscode/settings.json does not set "
                '".claude/agents" under chat.agentFilesLocations'
            )
        elif locations[".claude/agents"] is not False:
            fail(
                "workspace settings: .vscode/settings.json sets "
                f'".claude/agents" to {locations[".claude/agents"]!r}; it must be false'
            )
        else:
            ok(
                "workspace settings: .vscode/settings.json suppresses "
                '".claude/agents" discovery for the active VS Code runtime'
            )

# 6. Executable hook scripts and shell syntax.
shell_files = sorted((root / ".claude/hooks").glob("*.sh")) + sorted((root / ".github/hooks").glob("*.sh"))
for path in shell_files:
    relative = path.relative_to(root)
    if not (path.stat().st_mode & 0o111):
        fail(f"{relative}: hook script is not executable")
    result = subprocess.run(["bash", "-n", str(path)], capture_output=True, text=True)
    if result.returncode != 0:
        fail(f"{relative}: bash -n failed: {result.stderr.strip()}")
if not errors:
    ok(f"hooks: {len(shell_files)} executable scripts pass bash -n")

# 7. Ownership and evidence documents.
agents_doc = root / "docs/agents.md"
if not agents_doc.exists():
    fail("docs/agents.md is missing")
else:
    agents_text = agents_doc.read_text(encoding="utf-8")
    for name in REQUIRED:
        if name not in agents_text:
            fail(f"docs/agents.md does not mention required agent {name}")
    for phrase in ("one writer", "code-reviewer", "Subagents do **not** invoke one another",
                   "Phase 2 naming reconciliation", "deepseek-flash"):
        if phrase.lower() not in agents_text.lower():
            fail(f"docs/agents.md is missing required phrase {phrase!r}")
    ok("docs/agents.md: ownership, routing, reviewer, naming, and model policy present")

claude_md = root / "CLAUDE.md"
if not claude_md.exists():
    fail("CLAUDE.md is missing")
else:
    claude_text = claude_md.read_text(encoding="utf-8")
    if "@docs/agents.md" not in claude_text:
        fail("CLAUDE.md does not import @docs/agents.md")
    for phrase in ("Scala 3", "Hadoop", "Spark", "AWS", "Graph-RAG", "sbt check",
                   "one owner", "provenance", "Secrets Manager", "Terraform",
                   "deepseek-flash"):
        if phrase.lower() not in claude_text.lower():
            fail(f"CLAUDE.md is missing required phrase {phrase!r}")
    ok("CLAUDE.md: identity, boundaries, definition of done, security, and model policy present")

runs_doc = root / "docs/agent-runs/README.md"
if not runs_doc.exists():
    fail("docs/agent-runs/README.md is missing")
else:
    runs_text = runs_doc.read_text(encoding="utf-8")
    for phrase in ("hidden model reasoning", "human-authored", "phase-NN", "overwrite"):
        if phrase.lower() not in runs_text.lower():
            fail(f"docs/agent-runs/README.md is missing required phrase {phrase!r}")
    ok("docs/agent-runs/README.md: evidence format and immutability rules present")

mcp_path = root / ".mcp.json"
if mcp_path.exists():
    try:
        mcp = json.loads(mcp_path.read_text(encoding="utf-8"))
        servers = mcp.get("mcpServers", {})
        if len(servers) != 4:
            fail(f".mcp.json: expected 4 least-privilege servers, found {len(servers)}")
        for server in servers.values():
            if "trust_boundary" not in server:
                fail(".mcp.json: a server is missing a trust_boundary")
        if "read-only" not in mcp_path.read_text(encoding="utf-8").lower():
            fail(".mcp.json: no read-only AWS policy marker")
        ok(".mcp.json: four declarative least-privilege servers with trust boundaries")
    except Exception as exc:
        fail(f".mcp.json parse failed: {exc}")

# 8. Summary.
print(f"PASS: {len(passes)}")
for message in passes:
    print(f"  PASS {message}")
if warnings:
    print(f"WARN: {len(warnings)}")
    for message in warnings:
        print(f"  WARN {message}")
if errors:
    print(f"FAIL: {len(errors)}")
    for message in errors:
        print(f"  FAIL {message}")
    sys.exit(1)
print("ALL STATIC VALIDATIONS PASSED")
PY
