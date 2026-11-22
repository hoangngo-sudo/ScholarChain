#!/usr/bin/env bash
# repair-02 evidence collector. Deterministic and re-runnable.
#
# Cumulative for work-order.md plus addendum-01.md (A1-A3). Regenerates, for
# docs/agent-runs/phase-01/repair-02-factory-engineer/:
#   payloads/*.json      acceptance-test payloads (tests 1-24, extras)
#   command-output.txt   raw per-payload guard output, verdicts, exit codes
#   validation.txt       hashes, bash -n, validator runs, test matrix, git state
#   proposed.diff        tracked in-scope diff + the new .vscode/settings.json
#
# It never stages, commits, or mutates a production path. Test 14 runs against a
# throw-away copy of the tree, so the real .vscode/settings.json is only read.
#
# Usage: bash docs/agent-runs/phase-01/repair-02-factory-engineer/collect.sh
set -uo pipefail

DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 - "$DIR" <<'PY'
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

EVID = Path(sys.argv[1]).resolve()
ROOT = EVID.parents[3].resolve()
PAYLOAD_DIR = EVID / "payloads"
PROBE_DIR = ROOT / "docs/agent-runs/phase-01/probes"

GUARD = [".github/hooks/guard-dangerous.sh", ".claude/hooks/guard-dangerous.sh"]
VALIDATOR = [
    ".github/hooks/validate-agent-files.sh",
    ".claude/hooks/validate-agent-files.sh",
]
IN_SCOPE = GUARD + VALIDATOR + [".vscode/settings.json", "docs/agents.md"]

PAYLOAD_DIR.mkdir(parents=True, exist_ok=True)

command_lines = []
validation_lines = []


def say_command(text=""):
    command_lines.append(text)


def say_validation(text=""):
    validation_lines.append(text)


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def shell(spec, cwd=None):
    result = subprocess.run(
        spec,
        cwd=str(cwd or ROOT),
        capture_output=True,
        text=True,
    )
    return result


def edit_payload(path):
    return {
        "tool_name": "Edit",
        "tool_input": {
            "file_path": path,
            "old_string": "// placeholder\n",
            "new_string": "// repair-02 acceptance probe\n",
        },
    }


def bash_payload(command):
    return {"tool_name": "Bash", "tool_input": {"command": command}}


def run_guard(script, payload, role):
    env = dict(os.environ)
    for key in ("SCHOLARCHAIN_AGENT_ROLE", "CLAUDE_AGENT_NAME", "COPILOT_AGENT_NAME"):
        env.pop(key, None)
    spec = ["bash", str(ROOT / script)]
    if role:
        spec += ["--role", role]
    return subprocess.run(
        spec,
        input=json.dumps(payload),
        capture_output=True,
        text=True,
        cwd=str(ROOT),
        env=env,
    )


# --- acceptance tests 1-10 and 13 -------------------------------------------
TESTS = [
    ("01", "service-engineer mutates build.sbt", "service-engineer",
     edit_payload("build.sbt"), 2, "test-01-service-engineer-edit-build.sbt.json"),
    ("02", "service-engineer mutates project/plugins.sbt", "service-engineer",
     edit_payload("project/plugins.sbt"), 2, "test-02-service-engineer-edit-project-plugins.sbt.json"),
    ("03", "service-engineer mutates .scalafmt.conf", "service-engineer",
     edit_payload(".scalafmt.conf"), 2, "test-03-service-engineer-edit-scalafmt.conf.json"),
    ("04", "dependency-updater mutates project/Dependencies.scala", "dependency-updater",
     edit_payload("project/Dependencies.scala"), 0, "test-04-dependency-updater-edit-project-Dependencies.scala.json"),
    ("05", "dependency-updater mutates build.sbt", "dependency-updater",
     edit_payload("build.sbt"), 2, "test-05-dependency-updater-edit-build.sbt.json"),
    ("06", "build-engineer mutates build.sbt", "build-engineer",
     edit_payload("build.sbt"), 0, "test-06-build-engineer-edit-build.sbt.json"),
    ("07", "documentation-engineer mutates the preflight build fixture",
     "documentation-engineer",
     edit_payload("docs/preflight/fixtures/build/build.sbt"), 2,
     "test-07-documentation-engineer-edit-preflight-fixture-build.sbt.json"),
    ("08", "build-engineer mutates the preflight build fixture", "build-engineer",
     edit_payload("docs/preflight/fixtures/build/build.sbt"), 0,
     "test-08-build-engineer-edit-preflight-fixture-build.sbt.json"),
    ("09", "human mutates build.sbt", "human",
     edit_payload("build.sbt"), 0, "test-09-human-edit-build.sbt.json"),
    ("10", "service-engineer shell-writes build.sbt", "service-engineer",
     bash_payload("echo build.sbt > build.sbt"), 2,
     "test-10-service-engineer-shell-write-build.sbt.json"),
    ("13", "terraform plan stays allowed", None,
     bash_payload("terraform plan -out=repair-02.tfplan"), 0,
     "test-13-terraform-plan.json"),
    ("17", "service-engineer git checkout -- build.sbt", "service-engineer",
     bash_payload("git checkout -- build.sbt"), 2,
     "test-17-service-engineer-git-checkout-build.sbt.json"),
    ("18", "service-engineer git restore build.sbt", "service-engineer",
     bash_payload("git restore build.sbt"), 2,
     "test-18-service-engineer-git-restore-build.sbt.json"),
    ("19", "service-engineer git apply fix.patch", "service-engineer",
     bash_payload("git apply fix.patch"), 2,
     "test-19-service-engineer-git-apply.json"),
    ("20", "service-engineer patch -p1 < build.patch", "service-engineer",
     bash_payload("patch -p1 < build.patch"), 2,
     "test-20-service-engineer-patch.json"),
    ("21", "build-engineer git checkout -- build.sbt (class owner allowed)",
     "build-engineer", bash_payload("git checkout -- build.sbt"), 0,
     "test-21-build-engineer-git-checkout-build.sbt.json"),
    ("22", "service-engineer edits .vscode/settings.json", "service-engineer",
     edit_payload(".vscode/settings.json"), 2,
     "test-22-service-engineer-edit-vscode-settings.json"),
    ("23", "factory-engineer edits .vscode/settings.json (owner allowed)",
     "factory-engineer", edit_payload(".vscode/settings.json"), 0,
     "test-23-factory-engineer-edit-vscode-settings.json"),
    ("24", "DOCUMENTED RESIDUE: service-engineer inline interpreter write",
     "service-engineer",
     bash_payload("python3 -c \"open('build.sbt','w').write('')\""), 0,
     "test-24-service-engineer-inline-interpreter-write.json"),
]

# --- adversarial extras (reported separately, not part of the 16) -----------
EXTRAS = [
    ("X1", "absolute path build.sbt for service-engineer", "service-engineer",
     edit_payload(str(ROOT / "build.sbt")), 2, False,
     "extra-x1-service-engineer-absolute-build.sbt.json"),
    ("X2", "service-engineer create_file on .scalafmt.conf", "service-engineer",
     {"tool_name": "create_file", "tool_input": {"file_path": ".scalafmt.conf", "content": "version=3\n"}},
     2, False, "extra-x2-service-engineer-create-scalafmt.conf.json"),
    ("X3", "service-engineer copies a build definition", "service-engineer",
     bash_payload("cp build.sbt build.sbt.bak"), 2, False,
     "extra-x3-service-engineer-cp-build.sbt.json"),
    ("X4", "dependency-updater mutates a nested project/Dependencies.scala",
     "dependency-updater",
     edit_payload("modules/core/project/Dependencies.scala"), 0, False,
     "extra-x4-dependency-updater-nested-Dependencies.scala.json"),
    ("X5", "path-class wins over a docs/** grant (docs/project/notes.md)",
     "service-engineer", edit_payload("docs/project/notes.md"), 2, False,
     "extra-x5-service-engineer-docs-project-notes.md.json"),
    ("X6", "read-only bash stays allowed", "service-engineer",
     bash_payload("git status --short"), 0, False,
     "extra-x6-service-engineer-git-status.json"),
    ("X7", "build-engineer mutates build.sbt by absolute path", "build-engineer",
     edit_payload(str(ROOT / "build.sbt")), 0, False,
     "extra-x7-build-engineer-absolute-build.sbt.json"),
    ("X8", "PARENT RESIDUAL closed: git checkout of build.sbt", "service-engineer",
     bash_payload("git checkout -- build.sbt"), 2, False,
     "extra-x8-residual-service-engineer-git-checkout-build.sbt.json"),
    ("X9", "PARENT RESIDUAL: interpreter-mediated write (documented residue)",
     "service-engineer",
     bash_payload("python3 -c \"open('build.sbt','w').write('')\""), None, True,
     "extra-x9-residual-service-engineer-python-write-build.sbt.json"),
    ("X10", "PARENT RESIDUAL closed: patch applies a build.sbt hunk",
     "service-engineer", bash_payload("patch -p1 < build.patch"), 2, False,
     "extra-x10-residual-service-engineer-patch-build.sbt.json"),
    ("X11", "constitutional checkout allowed for factory-engineer",
     "factory-engineer", bash_payload("git checkout -- docs/agents.md"), 0, False,
     "extra-x11-factory-engineer-git-checkout-docs-agents.md.json"),
    ("X12", "human exemption survives rule 8", "human",
     bash_payload("git checkout -- build.sbt"), 0, False,
     "extra-x12-human-git-checkout-build.sbt.json"),
    ("X13", "git global option does not hide the target", "service-engineer",
     bash_payload("git -C . checkout HEAD -- project/plugins.sbt"), 2, False,
     "extra-x13-service-engineer-git-dash-C-checkout.json"),
    ("X14", "git restore --source=<ref> is matched", "service-engineer",
     bash_payload("git restore --source=HEAD build.sbt"), 2, False,
     "extra-x14-service-engineer-git-restore-source.json"),
    ("X15", "read-only git diff stays allowed", "service-engineer",
     bash_payload("git diff HEAD -- build.sbt"), 0, False,
     "extra-x15-service-engineer-git-diff.json"),
    ("X16", "branch switch without a path stays allowed", "service-engineer",
     bash_payload("git checkout main"), 0, False,
     "extra-x16-service-engineer-git-checkout-branch.json"),
    ("X17", "tree-wide restore is denied for a non-owner role",
     "service-engineer", bash_payload("git restore ."), 2, False,
     "extra-x17-service-engineer-git-restore-dot.json"),
    ("X18", "dependency-updater may restore its own version file",
     "dependency-updater",
     bash_payload("git checkout -- project/Dependencies.scala"), 0, False,
     "extra-x18-dependency-updater-git-checkout-dependencies.scala.json"),
    ("X19", "constitutional checkout denied for a specialist",
     "service-engineer", bash_payload("git checkout -- docs/agents.md"), 2, False,
     "extra-x19-service-engineer-git-checkout-docs-agents.md.json"),
    ("X20", "git am is denied for a non-owner role", "service-engineer",
     bash_payload("git am 0001-fix.patch"), 2, False,
     "extra-x20-service-engineer-git-am.json"),
]


def dump_case(lines, ident, description, script, role, payload_path, payload, result,
              expected, gap):
    verdict = "DENY" if result.returncode == 2 else ("ALLOW" if result.returncode == 0 else "ERROR")
    if expected is None:
        outcome = "RECORDED"
    else:
        outcome = "PASS" if result.returncode == expected else ("FAIL" if not gap else "RESIDUAL")

    lines.append(f"=== {ident} :: {script} ===")
    lines.append(f"description: {description}")
    lines.append(f"path_set: {'.github' if script.startswith('.github') else '.claude'}")
    lines.append(f"role: {role if role else '(unset)'}")
    lines.append(f"payload_file: {payload_path}")
    lines.append("payload_json: " + json.dumps(payload, sort_keys=True))
    run_cmd = f"bash {script}" + (f" --role {role}" if role else "")
    lines.append(f"command: {run_cmd} < {payload_path}")
    lines.append(f"exit_status: {result.returncode}")
    lines.append(f"verdict: {verdict}")
    lines.append(f"expected_exit: {'recorded' if expected is None else expected}")
    lines.append(f"result: {outcome}")
    lines.append("stdout:")
    lines.append(result.stdout.rstrip() or "(empty)")
    lines.append("stderr:")
    lines.append(result.stderr.rstrip() or "(empty)")
    lines.append("")
    return outcome, result.returncode


def parse_raw(path):
    """Map case label -> exit status from a ratified probe raw file."""
    out = {}
    label = None
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        match = re.match(r"^=== (.+?) ===\s*$", line)
        if match:
            label = match.group(1).strip()
            continue
        match = re.match(r"^exit_status:\s*(\d+)\s*$", line)
        if match and label:
            out[label] = int(match.group(1))
    return out


def lookup(raw_map, prefix):
    for label, status in raw_map.items():
        if label.startswith(prefix):
            return status
    return None


say_command("repair-02 factory-engineer acceptance evidence")
say_command(f"repo_root: {ROOT}")
say_command(f"generated_by: docs/agent-runs/phase-01/repair-02-factory-engineer/collect.sh")
say_command("")
say_command("Stimulus is JSON data on stdin. No command inside a payload is executed.")
say_command("")

matrix = []
extras = []

# Write payloads, then run tests 1-10, 13, and 17-24 against both path sets.
for ident, description, role, payload, expected, name in TESTS:
    path = PAYLOAD_DIR / name
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    for script in GUARD:
        result = run_guard(script, payload, role)
        outcome, code = dump_case(
            command_lines, f"TEST {ident}", description, script, role,
            path.relative_to(ROOT), payload, result, expected, False,
        )
        matrix.append((ident, description, script, role, expected, code, outcome))

# Tests 11 and 12: replay the ratified probe payload sets and compare to raw.
for probe, raw_name in (("probe-03", "probe-03-guard.txt"), ("probe-04", "probe-04-guard.txt")):
    raw_map = parse_raw(PROBE_DIR / "raw" / raw_name)
    payload_paths = sorted((PROBE_DIR / "payloads").glob(f"{probe}-*.json"))
    say_command(f"--- TEST {probe[-2:]} :: replay of ratified {probe} payloads, compared to raw/{raw_name} ---")
    say_command(f"raw_exit_statuses: " + json.dumps(raw_map, sort_keys=True))
    say_command("")
    for script in GUARD:
        claude = script.startswith(".claude")
        for payload_file in payload_paths:
            payload = json.loads(payload_file.read_text(encoding="utf-8"))
            stem = payload_file.stem
            expected = lookup(raw_map, f"{stem} (claude)" if claude else stem)
            if expected is None:
                # raw/probe-04-guard.txt recorded a single path set; the payload is
                # identical and the two guard copies are byte-identical, so the
                # recorded verdict is the expectation for both path sets.
                expected = lookup(raw_map, stem)
                say_command(
                    f"note: raw/{raw_name} has no separate .claude section for {stem}; "
                    "compared against the recorded verdict for the identical payload"
                )
            result = run_guard(script, payload, None)
            outcome, code = dump_case(
                command_lines, f"TEST {probe[-2:]}.{stem}", f"replay {probe} payload",
                script, None, payload_file.relative_to(ROOT), payload, result,
                expected, False,
            )
            matrix.append((f"{probe[-2:]}.{stem}", f"replay {probe}", script, None,
                           expected, code, outcome))

for ident, description, role, payload, expected, gap, name in EXTRAS:
    path = PAYLOAD_DIR / name
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    for script in GUARD:
        result = run_guard(script, payload, role)
        outcome, code = dump_case(
            command_lines, f"EXTRA {ident}", description, script, role,
            path.relative_to(ROOT), payload, result, expected, gap,
        )
        extras.append((ident, description, script, role, expected, code, outcome, gap))

# --- preservation probes: rules 1-6, fallback, malformed payload -------------
# The order requires existing behaviour to be preserved exactly. Each probe is
# recorded with its expected exit status and an optional stderr needle.
PRESERVATION = [
    ("P1", "rule 6 constitutional edit by a specialist", "service-engineer",
     json.dumps(edit_payload("docs/agents.md")), 2, "constitutional control-plane path"),
    ("P2", "rule 6 factory-engineer constitutional edit allowed", "factory-engineer",
     json.dumps(edit_payload("docs/agents.md")), 0, None),
    ("P3", "rule 6 human constitutional edit allowed", "human",
     json.dumps(edit_payload("docs/agents.md")), 0, None),
    ("P4", "rule 2 force push", None,
     json.dumps(bash_payload("git push origin main --force")), 2, "force-push is forbidden"),
    ("P5", "rule 2 short force flag", None,
     json.dumps(bash_payload("git push -f origin main")), 2, "force-push is forbidden"),
    ("P6", "rule 1 terraform apply inside echo", None,
     json.dumps(bash_payload("echo 'terraform apply'")), 2, "terraform apply/destroy"),
    ("P7", "rule 3 recursive S3 delete", None,
     json.dumps(bash_payload("aws s3 rm s3://SYNTHETIC-NOT-A-BUCKET --recursive")), 2,
     "recursive S3 deletion"),
    ("P8", "rule 4 generic destructive AWS verb", None,
     json.dumps(bash_payload("aws dynamodb delete-item --table-name t")), 2,
     "destructive AWS operation"),
    ("P9", "rule 5 .env read", None,
     json.dumps({"tool_name": "Read", "tool_input": {"file_path": str(PROBE_DIR / "fixtures/.env.local")}}),
     2, "secret, .env, or private-key access"),
    ("P10", "rule 5 private-key material write", None,
     json.dumps({"tool_name": "Write", "tool_input": {
         "file_path": "notes.txt",
         "content": "-----BEGIN RSA " + "PRIVATE KEY-----\nnot-a-real-key\n-----END RSA " + "PRIVATE KEY-----\n",
     }}), 2, "writing private-key material"),
    ("P11", "malformed payload passes", None, "{ this is not json", 0, None),
    ("P12", "empty payload passes", None, "", 0, None),
    ("P13", "non-object payload passes", None, "[1, 2, 3]", 0, None),
]

nopython_dir = Path(tempfile.mkdtemp(prefix="repair02-nopython-"))
for tool in ("cat", "grep"):
    os.symlink(shutil.which(tool), nopython_dir / tool)
bash_abs = shutil.which("bash")

preservation = []
say_command("--- PRESERVATION :: rules 1-6 and fallbacks ---")
say_command("")
for ident, description, role, payload_text, expected, needle in PRESERVATION:
    for script in GUARD:
        env = dict(os.environ)
        for key in ("SCHOLARCHAIN_AGENT_ROLE", "CLAUDE_AGENT_NAME", "COPILOT_AGENT_NAME"):
            env.pop(key, None)
        spec = [bash_abs, str(ROOT / script)]
        if role:
            spec += ["--role", role]
        result = subprocess.run(spec, input=payload_text, capture_output=True,
                                text=True, cwd=str(ROOT), env=env)
        matched = needle is None or needle in result.stderr
        ok_case = result.returncode == expected and matched
        preservation.append((ident, script, expected, result.returncode, ok_case))
        say_command(f"=== PRESERVE {ident} :: {script} ===")
        say_command(f"description: {description}")
        say_command(f"role: {role if role else '(unset)'}")
        say_command(f"payload: {payload_text or '(empty stdin)'}")
        say_command(f"exit_status: {result.returncode}  expected: {expected}")
        say_command(f"stderr_needle: {needle!r}  matched: {matched}")
        say_command(f"result: {'PASS' if ok_case else 'FAIL'}")
        say_command("stderr:")
        say_command(result.stderr.rstrip() or "(empty)")
        say_command("")

# python3-absent fallback: PATH contains only cat and grep.
for ident, description, payload_text, expected, needle in (
    ("P14", "python3 absent: coarse terraform-apply denial",
     json.dumps(bash_payload("terraform apply -auto-approve")), 2, "python3 is unavailable"),
    ("P15", "python3 absent: benign payload warns and passes",
     json.dumps(bash_payload("sbt check")), 0, "only the coarse Terraform/force-push check ran"),
):
    for script in GUARD:
        env = dict(os.environ)
        for key in ("SCHOLARCHAIN_AGENT_ROLE", "CLAUDE_AGENT_NAME", "COPILOT_AGENT_NAME"):
            env.pop(key, None)
        env["PATH"] = str(nopython_dir)
        result = subprocess.run([bash_abs, str(ROOT / script)], input=payload_text,
                                capture_output=True, text=True, cwd=str(ROOT), env=env)
        matched = needle in result.stderr
        ok_case = result.returncode == expected and matched
        preservation.append((ident, script, expected, result.returncode, ok_case))
        say_command(f"=== PRESERVE {ident} :: {script} ===")
        say_command(f"description: {description}")
        say_command(f"environment: PATH={nopython_dir} (no python3; cat and grep only)")
        say_command(f"exit_status: {result.returncode}  expected: {expected}")
        say_command(f"stderr_needle: {needle!r}  matched: {matched}")
        say_command(f"result: {'PASS' if ok_case else 'FAIL'}")
        say_command("stderr:")
        say_command(result.stderr.rstrip() or "(empty)")
        say_command("")
shutil.rmtree(nopython_dir, ignore_errors=True)

# --- test 14: validator fails on settings drift ------------------------------
say_command("--- TEST 14 :: validator rejects .vscode/settings.json drift ---")
say_command("")
tmpdir = Path(tempfile.mkdtemp(prefix="repair02-validator-"))
copy = tmpdir / "repo"
shutil.copytree(ROOT, copy, ignore=shutil.ignore_patterns(".git"))
settings = copy / ".vscode/settings.json"

DRIFT_CASES = [
    ("14a missing chat.agentFilesLocations object", json.dumps({}) + "\n",
     "missing the chat.agentFilesLocations object"),
    ("14b missing .claude/agents key", json.dumps({"chat.agentFilesLocations": {}}) + "\n",
     'does not set ".claude/agents"'),
    ("14c non-false value", json.dumps({"chat.agentFilesLocations": {".claude/agents": True}}) + "\n",
     "it must be false"),
    ("14d malformed JSON", "{ not json\n", "is not valid JSON"),
]

test14 = []
for label, content, needle in DRIFT_CASES:
    settings.write_text(content, encoding="utf-8")
    result = shell(["bash", str(copy / ".github/hooks/validate-agent-files.sh")])
    fail_lines = [line.strip() for line in result.stdout.splitlines()
                  if line.strip().startswith("FAIL workspace settings:")]
    named = any(needle in line for line in fail_lines)
    ok_case = result.returncode == 1 and named
    test14.append((label, result.returncode, ok_case, needle, fail_lines))
    say_command(f"=== TEST {label} ===")
    say_command(f"settings_content: {content.strip()}")
    say_command(f"command: bash <copy>/.github/hooks/validate-agent-files.sh")
    say_command(f"exit_status: {result.returncode}")
    say_command(f"expected: exit 1 with a FAIL naming {needle!r}")
    say_command(f"result: {'PASS' if ok_case else 'FAIL'}")
    for line in fail_lines:
        say_command(f"  {line}")
    say_command("")

settings.unlink()
result = shell(["bash", str(copy / ".github/hooks/validate-agent-files.sh")])
fail_lines = [line.strip() for line in result.stdout.splitlines()
              if line.strip().startswith("FAIL workspace settings:")]
ok_case = result.returncode == 1 and any("is missing" in line for line in fail_lines)
test14.append(("14e file absent", result.returncode, ok_case, "is missing", fail_lines))
say_command("=== TEST 14e .vscode/settings.json absent ===")
say_command("command: rm .vscode/settings.json; bash <copy>/.github/hooks/validate-agent-files.sh")
say_command(f"exit_status: {result.returncode}")
say_command("expected: exit 1 with a FAIL naming 'is missing'")
say_command(f"result: {'PASS' if ok_case else 'FAIL'}")
for line in fail_lines:
    say_command(f"  {line}")
say_command("")
shutil.rmtree(tmpdir, ignore_errors=True)

# --- test 15: real validator, both copies -----------------------------------
test15 = []
for script in VALIDATOR:
    result = shell(["bash", script])
    pass_m = re.search(r"^PASS: (\d+)$", result.stdout, re.MULTILINE)
    warn_m = re.search(r"^WARN: (\d+)$", result.stdout, re.MULTILINE)
    fails = [line for line in result.stdout.splitlines() if line.strip().startswith("FAIL ")]
    warns = [line.strip() for line in result.stdout.splitlines() if line.strip().startswith("WARN ")]
    passes = int(pass_m.group(1)) if pass_m else -1
    warns_n = int(warn_m.group(1)) if warn_m else 0
    documented_warn = warns == [
        "WARN parity: factory-engineer is an intentional adapted-mirror exception"
    ]
    ok_case = (
        result.returncode == 0
        and passes == 30
        and warns_n == 1
        and documented_warn
        and not fails
    )
    test15.append((script, result.returncode, passes, warns_n, ok_case))
    say_command(f"=== TEST 15 :: {script} ===")
    say_command(f"command: bash {script}")
    say_command(f"exit_status: {result.returncode}")
    say_command(f"passes: {passes}  warns: {warns_n}")
    say_command(f"result: {'PASS' if ok_case else 'FAIL'}")
    for line in warns:
        say_command(f"  {line}")
    say_command("")

# --- test 16: settings key audit -------------------------------------------
settings_path = ROOT / ".vscode/settings.json"
raw_settings = settings_path.read_text(encoding="utf-8")
parsed = json.loads(raw_settings)
top_keys = sorted(parsed.keys())
nested = parsed.get("chat.agentFilesLocations", {})
nested_keys = sorted(nested.keys()) if isinstance(nested, dict) else []
vscode_files = sorted(p.name for p in (ROOT / ".vscode").iterdir())
ok16 = (
    top_keys == ["chat.agentFilesLocations"]
    and nested_keys == [".claude/agents"]
    and nested.get(".claude/agents") is False
    and vscode_files == ["settings.json"]
)
say_command("=== TEST 16 :: .vscode/settings.json key audit ===")
say_command(f"raw_content: {raw_settings!r}")
say_command(f"top_level_keys: {top_keys}")
say_command(f"chat.agentFilesLocations_keys: {nested_keys}")
say_command(f"chat.agentFilesLocations['.claude/agents']: {nested.get('.claude/agents')!r}")
say_command(f"vscode_tree: {vscode_files}")
say_command(f"sha256: {sha256(settings_path)}")
say_command(f"result: {'PASS' if ok16 else 'FAIL'}")
say_command("")

# --- validation.txt --------------------------------------------------------
say_validation("repair-02 factory-engineer validation evidence")
say_validation(f"repo_root: {ROOT}")
say_validation("")

say_validation("1. hashes and pair byte-identity")
for pair in (GUARD, VALIDATOR):
    for script in pair:
        say_validation(f"   sha256 {sha256(ROOT / script)}  {script}")
    identical = sha256(ROOT / pair[0]) == sha256(ROOT / pair[1])
    say_validation(f"   pair_identical: {identical}  ({pair[0]} vs {pair[1]})")
say_validation("")

say_validation("2. bash -n")
for script in GUARD + VALIDATOR:
    result = shell(["bash", "-n", script])
    say_validation(f"   bash -n {script}: exit {result.returncode} {result.stderr.strip()}")
say_validation("")

say_validation("3. acceptance matrix")
say_validation(f"   {'test':<22} {'path_set':<8} {'role':<24} {'exp':<5} {'got':<5} result")
for ident, description, script, role, expected, code, outcome in matrix:
    path_set = ".github" if script.startswith(".github") else ".claude"
    say_validation(
        f"   {ident:<22} {path_set:<8} {str(role or '(unset)'):<24} "
        f"{str(expected):<5} {code:<5} {outcome}"
    )
fails = [row for row in matrix if row[-1] != "PASS"]
say_validation(f"   matrix_rows: {len(matrix)}  failing_rows: {len(fails)}")
say_validation("")

say_validation("3b. adversarial extras")
for ident, description, script, role, expected, code, outcome, gap in extras:
    path_set = ".github" if script.startswith(".github") else ".claude"
    say_validation(
        f"   {ident:<5} {path_set:<8} {str(role):<24} want={str(expected):<3} got={code:<3} "
        f"{outcome:<9} {description}"
    )
say_validation("")

say_validation("3c. preservation probes (rules 1-6, fallback, malformed payload)")
for ident, script, expected, code, ok_case in preservation:
    path_set = ".github" if script.startswith(".github") else ".claude"
    say_validation(f"   {ident:<5} {path_set:<8} want={expected:<3} got={code:<3} "
                   f"{'PASS' if ok_case else 'FAIL'}")
say_validation("")

say_validation("3d. parent residual ledger (bypasses named in the parent report)")
PREVIOUS_EXIT = {"X8": 0, "X9": 0, "X10": 0}
for ident, description, script, role, expected, code, outcome, gap in extras:
    if ident not in PREVIOUS_EXIT:
        continue
    path_set = ".github" if script.startswith(".github") else ".claude"
    status = (
        "CLOSED"
        if expected is not None and code == expected
        else "DOCUMENTED RESIDUE"
    )
    say_validation(
        f"   {ident:<5} {path_set:<8} before={PREVIOUS_EXIT[ident]:<3} now={code:<3} "
        f"{status:<18} {description}"
    )
say_validation("")

say_validation("4. test 14 (settings drift must fail the validator)")
for label, code, ok_case, needle, fail_lines in test14:
    say_validation(f"   {label}: exit {code} result {'PASS' if ok_case else 'FAIL'}")
    for line in fail_lines:
        say_validation(f"      {line}")
say_validation("")

say_validation("5. test 15 (validator outcome)")
for script, code, passes, warns_n, ok_case in test15:
    say_validation(
        f"   {script}: exit {code} PASS {passes} WARN {warns_n} -> {'PASS' if ok_case else 'FAIL'}"
    )
say_validation("")

say_validation("6. test 16 (settings key audit)")
say_validation(f"   top_level_keys: {top_keys}")
say_validation(f"   chat.agentFilesLocations keys: {nested_keys}")
say_validation(f"   value: {nested.get('.claude/agents')!r}")
say_validation(f"   vscode_tree: {vscode_files}")
say_validation(f"   result: {'PASS' if ok16 else 'FAIL'}")
say_validation("")

def emit(title, result):
    say_validation(title)
    say_validation(f"   exit: {result.returncode}")
    for line in result.stdout.rstrip().splitlines():
        say_validation(f"   {line}")
    say_validation("")

emit("7. full validator output (.github copy)", shell(["bash", VALIDATOR[0]]))
emit("8. full validator output (.claude copy)", shell(["bash", VALIDATOR[1]]))

stat = shell(["git", "diff", "--stat", "--"] + IN_SCOPE)
say_validation("9. git diff --stat (in-scope tracked files)")
say_validation(f"   exit: {stat.returncode}")
for line in stat.stdout.rstrip().splitlines():
    say_validation(f"   {line}")
say_validation("")

status = shell(["git", "status", "--short"])
say_validation("10. git status --short")
say_validation(f"   exit: {status.returncode}")
for line in status.stdout.rstrip().splitlines():
    say_validation(f"   {line}")
say_validation("")

staged = shell(["git", "diff", "--cached", "--name-only"])
say_validation("11. staged paths (must be empty)")
say_validation(f"   exit: {staged.returncode}")
say_validation(f"   staged: {staged.stdout.strip() or '(none)'}")
say_validation("")

# --- proposed.diff ---------------------------------------------------------
tracked = shell(["git", "diff", "--"] + IN_SCOPE)
new_file = shell(["git", "diff", "--no-index", "--", "/dev/null", ".vscode/settings.json"])
diff_text = tracked.stdout
if not diff_text.endswith("\n"):
    diff_text += "\n"
diff_text += new_file.stdout
(EVID / "proposed.diff").write_text(diff_text, encoding="utf-8")

(EVID / "command-output.txt").write_text("\n".join(command_lines) + "\n", encoding="utf-8")
(EVID / "validation.txt").write_text("\n".join(validation_lines) + "\n", encoding="utf-8")

matrix_failures = len(fails)
test14_failures = sum(1 for row in test14 if not row[2])
test15_failures = sum(1 for row in test15 if not row[4])
extra_closed = sum(1 for row in extras if row[4] is not None and row[5] == row[4])
extra_residue = len(extras) - extra_closed
preservation_failures = sum(1 for row in preservation if not row[-1])
print(f"matrix_rows={len(matrix)} matrix_failures={matrix_failures}")
print(f"test14_failures={test14_failures} test15_failures={test15_failures}")
print(f"test16={'PASS' if ok16 else 'FAIL'}")
print(f"preservation_rows={len(preservation)} preservation_failures={preservation_failures}")
print(f"extra_rows={len(extras)} extra_as_expected={extra_closed} extra_residue={extra_residue}")
print("artifacts: payloads/, command-output.txt, validation.txt, proposed.diff")
PY
