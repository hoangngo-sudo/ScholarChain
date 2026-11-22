#!/usr/bin/env bash
# ScholarChain PreToolUse guard. Executable policy, not a suggestion.
# Exit 2 blocks the proposed tool call and prints an actionable reason.
set -uo pipefail

ROLE="${SCHOLARCHAIN_AGENT_ROLE:-${CLAUDE_AGENT_NAME:-${COPILOT_AGENT_NAME:-}}}"
if [[ "${1:-}" == "--role" && -n "${2:-}" ]]; then
  ROLE="$2"
fi

payload="$(cat 2>/dev/null || true)"
export SCHOLARCHAIN_HOOK_PAYLOAD="$payload"
export SCHOLARCHAIN_AGENT_ROLE="$ROLE"

if ! command -v python3 >/dev/null 2>&1; then
  if printf '%s' "$payload" | grep -Eiq 'terraform[[:space:]]+(apply|destroy)|git[[:space:]]+push.*(--force|[[:space:]]-f([[:space:]]|$))'; then
    echo "SCHOLARCHAIN GUARD DENIED: python3 is unavailable and the payload matches a forbidden Terraform or force-push pattern." >&2
    exit 2
  fi
  echo "SCHOLARCHAIN GUARD WARNING: python3 is unavailable; only the coarse Terraform/force-push check ran." >&2
  exit 0
fi

python3 - <<'PY'
import json
import os
import re
import sys

role = os.environ.get("SCHOLARCHAIN_AGENT_ROLE", "")
raw = os.environ.get("SCHOLARCHAIN_HOOK_PAYLOAD", "")

try:
    data = json.loads(raw or "{}")
except Exception:
    # Malformed hook payloads are not a reason to block ordinary work; the
    # outer runner still applies its own permission policy.
    sys.exit(0)

if not isinstance(data, dict):
    sys.exit(0)


def text(value):
    if isinstance(value, str):
        return value
    if value is None:
        return ""
    if isinstance(value, (dict, list)):
        return json.dumps(value)
    return str(value)


def first(mapping, *keys):
    for key in keys:
        if key in mapping and mapping[key] is not None:
            return mapping[key]
    return ""


tool = text(first(data, "tool_name", "toolName", "tool")).lower()
tool_input = first(data, "tool_input", "toolInput", "input")
if not isinstance(tool_input, dict):
    tool_input = {}

command = text(first(tool_input, "command", "cmd"))
path = text(first(tool_input, "file_path", "filePath", "path"))
content = text(first(tool_input, "new_string", "newText", "content"))

command_blob = command.lower()
path_blob = path


def deny(reason):
    sys.stderr.write(
        "SCHOLARCHAIN GUARD DENIED\n"
        f"Reason: {reason}\n"
        f"Tool: {tool or 'unknown'}\n"
        "This is executable policy. Do not retry with an obfuscated variant.\n"
        "Route the work to the owning agent, or ask the human architect for a\n"
        "ratified exception. Terraform apply/destroy, force-push, destructive AWS\n"
        "operations, secret reads, and non-factory constitutional edits are fenced.\n"
    )
    sys.exit(2)


# 1. Terraform apply/destroy anywhere in a command, including inside echo/quotes.
if re.search(r"\bterraform\s+(apply|destroy)\b", command_blob):
    deny(
        "terraform apply/destroy is reserved to the human-approved deployment gate; "
        "no agent may run it. Route planning to infra-engineer and execution to "
        "deploy-engineer after human approval."
    )

# 2. Force push.
if re.search(r"\bgit\s+push\b", command_blob) and (
    re.search(r"(^|\s)--force(\s|$)", command_blob)
    or re.search(r"(^|\s)-f(\s|$)", command_blob)
):
    deny(
        "force-push is forbidden. Publish a normal branch and open a review "
        "request; never rewrite shared history."
    )

# 3. Destructive AWS, S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, EMR ops.
dangerous = [
    (r"\baws\s+s3\s+rm\b[^\n]*--recursive\b", "recursive S3 deletion is forbidden"),
    (r"\baws\s+s3\s+rb\b[^\n]*--force\b", "forced S3 bucket removal is forbidden"),
    (r"\baws\s+s3api\s+delete-bucket\b", "S3 bucket deletion is forbidden"),
    (r"\baws\s+dynamodb\s+delete-table\b", "DynamoDB table deletion is forbidden"),
    (r"\baws\s+neptune\s+delete-db-cluster\b", "Neptune cluster deletion is forbidden"),
    (r"\baws\s+neptune\s+delete-db-instance\b", "Neptune instance deletion is forbidden"),
    (r"\baws\s+s3vectors\s+delete-vector-bucket\b", "S3 Vectors bucket deletion is forbidden"),
    (r"\baws\s+s3vectors\s+delete-vector-index\b", "S3 Vectors index deletion is forbidden"),
    (r"\baws\s+ecr\s+delete-repository\b", "ECR repository deletion is forbidden"),
    (r"\baws\s+kms\s+schedule-key-deletion\b", "KMS key deletion scheduling is forbidden"),
    (r"\baws\s+kms\s+disable-key\b", "KMS key disabling is forbidden"),
    (r"\baws\s+emr\s+terminate-clusters\b", "EMR termination requires a human-approved cleanup order"),
    (r"\baws\s+cloudformation\s+delete-stack\b", "CloudFormation stack deletion is forbidden"),
    (r"\baws\s+rds\s+delete-db-(cluster|instance)\b", "RDS deletion is forbidden"),
    (r"\baws\s+opensearch\s+delete-(domain|serverless-collection)\b", "OpenSearch deletion is forbidden"),
    # Any AWS CLI delete-*/terminate-* verb, on any service, needs the human gate.
    (r"(?:^|[\s;&|(])aws\s+[a-z0-9-]+\s+(?:delete|terminate)-[a-z0-9-]+",
     "AWS delete/terminate operations require a human-approved cleanup order"),
    # EMR scale-out or a scaling-policy change outside a reviewed plan.
    (r"\baws\s+emr\s+(modify-instance-groups|modify-instance-fleet|add-instance-groups|add-instance-fleet|put-managed-scaling-policy)\b",
     "EMR scale-out or scaling-policy changes require a human-approved plan"),
    # Destructive database statements sent through a database client.
    (r"\b(psql|mysql|sqlite3|sqlcmd|cqlsh)\b[^\n]*\b(drop\s+(table|database)|truncate|delete\s+from)\b",
     "destructive database statements (drop table/database, truncate, delete from) are forbidden"),
    # Destructive graph statements against Neptune (openCypher or Gremlin).
    (r"\bdetach\s+delete\b|\.drop\(\)", "destructive graph statements against Neptune are forbidden"),
]
for pattern, reason in dangerous:
    if re.search(pattern, command_blob):
        deny(reason)

# 4. Generic destructive AWS verbs on a protected service.
if re.search(r"\baws\b", command_blob) and re.search(
    r"\b(delete|terminate|destroy|purge)\b", command_blob
):
    if re.search(
        r"\b(s3|s3api|s3vectors|dynamodb|neptune|ecr|kms|emr|rds|opensearch|es)\b",
        command_blob,
    ):
        deny(
            "destructive AWS operation on a protected service is forbidden. "
            "Use a reviewed Terraform plan and the human gate; route cleanup to "
            "incident-responder and deploy-engineer."
        )

# 5. Secret, .env, and private-key access.
safe_env = re.compile(r"(^|/)\.env\.(example|template|sample)$", re.IGNORECASE)
secret_path = re.compile(
    r"(^|/)("
    r"\.env|\.env\.(local|development|production|staging|test)|"
    r"\.aws/credentials|"
    r"id_rsa(\.pub)?|id_ed25519(\.pub)?|"
    r"credentials(\.json)?|"
    r"[^/]+\.(pem|key|p12|pfx)"
    r")$",
    re.IGNORECASE,
)
secret_dir = re.compile(r"(^|/)secrets?/", re.IGNORECASE)

candidate_paths = []
if path:
    candidate_paths.append(path)
if command:
    for token in re.findall(r"[^\s'\";|&<>]+", command):
        token = token.strip("'\"")
        if token and (
            "/" in token
            or token.startswith(".")
            or re.search(r"\.(env|pem|key|p12|pfx)$", token, re.IGNORECASE)
        ):
            candidate_paths.append(token)

for candidate in candidate_paths:
    normalized = candidate.strip("'\"")
    if safe_env.search(normalized):
        continue
    if secret_path.search(normalized) or secret_dir.search(normalized):
        deny(
            f"secret, .env, or private-key access is forbidden: {normalized}. "
            "Use AWS Secrets Manager or an approved local placeholder; never read "
            "or print credential values."
        )

if "-----BEGIN" in content and "PRIVATE KEY-----" in content:
    deny(
        "writing private-key material into the repository is forbidden. Store "
        "keys in AWS Secrets Manager or an approved local placeholder."
    )

# 6. Constitutional control-plane edits by non-factory roles.
constitutional = (
    "claude.md",
    "docs/agents.md",
    ".mcp.json",
    ".vscode/settings.json",
    ".claude/settings.json",
    ".claude/agents/",
    ".claude/hooks/",
    ".claude/commands/",
    ".github/settings.json",
    ".github/agents/",
    ".github/hooks/",
    ".github/commands/",
)
mutation_tools = {
    "edit",
    "write",
    "multiedit",
    "notebookedit",
    "apply_patch",
    "create_file",
}
is_mutation_tool = tool in mutation_tools
is_shell = tool in {"bash", "execute", "run_in_terminal"}
shell_writes = bool(
    re.search(r"(^|\s)(>|>>|tee\b|sed\s+-i|cp\b|mv\b|install\b)", command or "")
)

def normalize_path(value):
    value = value.strip("'\"`").replace("\\", "/").lower()
    while value.startswith("./"):
        value = value[2:]
    return value


if role and role not in {"factory-engineer", "human"}:
    targets = []
    if path:
        targets.append(path)
    if command and shell_writes:
        targets.extend(re.findall(r"[^\s'\";|&<>]+", command))
    for target in targets:
        normalized = normalize_path(target)
        if any(
            normalized == item
            or normalized.startswith(item)
            or item in normalized
            for item in constitutional
        ):
            deny(
                f"constitutional control-plane path {normalized} may be edited only "
                "by factory-engineer under human ratification. Route the request to "
                "factory-engineer; do not bypass the ratification gate."
            )

# 7. Build-definition paths are a path class, independent of the enclosing tree.
#    Owners: build-engineer (the whole class), dependency-updater
#    (project/Dependencies.scala version values only), human (exempt). Every other
#    role is denied, factory-engineer included: build definitions are not
#    control-plane artifacts.
def build_definition_parts(value):
    normalized = normalize_path(value).rstrip("/")
    return [part for part in normalized.split("/") if part and part != "."]


def is_build_definition(value):
    parts = build_definition_parts(value)
    if not parts:
        return False
    if parts[-1] in {"build.sbt", ".scalafmt.conf"}:
        return True
    return "project" in parts[:-1] or parts[-1] == "project"


def is_dependency_values_file(value):
    parts = build_definition_parts(value)
    return (
        len(parts) >= 2
        and parts[-1] == "dependencies.scala"
        and parts[-2] == "project"
    )


if role and role not in {"build-engineer", "human"}:
    build_targets = []
    if is_mutation_tool and path:
        build_targets.append(path)
    if is_shell and command and shell_writes:
        build_targets.extend(re.findall(r"[^\s'\";|&<>]+", command))
    for target in build_targets:
        if not is_build_definition(target):
            continue
        if role == "dependency-updater" and is_dependency_values_file(target):
            continue
        owner = (
            "dependency-updater"
            if is_dependency_values_file(target)
            else "build-engineer"
        )
        deny(
            f"build-definition path {normalize_path(target)} is owned by {owner} and "
            "may not be created or mutated by this role. Build-definition ownership "
            "is a path class that applies regardless of the enclosing tree, so a "
            f"fixture copy under docs/ is fenced too. Route the change to {owner}; "
            "this guard is executable policy, not a suggestion."
        )


# 8. Restore and patch mechanisms restore or apply file content without a
#    shell-write operator, so rule 6 and rule 7 never see them. Two cases:
#    (a) the target is statically readable (git checkout/restore) and is matched
#        against the same protected classes, with the per-path owner;
#    (b) the mechanism resolves its own targets (git apply, git am, patch) and
#        cannot be verified statically, so it is denied for non-owner roles and
#        the message says exactly that rather than implying a path match.
def protected_owner(value):
    if is_build_definition(value):
        return (
            "dependency-updater"
            if is_dependency_values_file(value)
            else "build-engineer"
        )
    normalized = normalize_path(value)
    if any(
        normalized == item or normalized.startswith(item) or item in normalized
        for item in constitutional
    ):
        return "factory-engineer"
    return None


def restore_targets(command_text):
    """Statically readable targets of git checkout -- / git restore."""
    targets = []
    for segment in re.split(r"(?:;|&&|\|\||\||\n)", command_text or ""):
        tokens = re.findall(r"[^\s'\";|&<>]+", segment)
        for index, token in enumerate(tokens):
            if token.lower() != "git":
                continue
            cursor = index + 1
            while cursor < len(tokens) and tokens[cursor].startswith("-"):
                cursor += 2 if tokens[cursor] in {"-C", "-c"} else 1
            if cursor >= len(tokens):
                break
            subcommand = tokens[cursor].lower()
            rest = tokens[cursor + 1:]
            if subcommand == "checkout":
                if "--" in rest:
                    targets.extend(rest[rest.index("--") + 1:])
                break
            if subcommand == "restore":
                paths = [item for item in rest if not item.startswith("-") and item != "--"]
                targets.extend(paths or ["."])
                break
    return targets


if role and role != "human":
    tree_wide = False
    for target in restore_targets(command) if is_shell else []:
        cleaned = target.strip("'\"`")
        if cleaned in {".", "./", "*", ":/"}:
            tree_wide = True
            continue
        owner = protected_owner(cleaned)
        if owner and owner != role:
            deny(
                f"git checkout/restore targets the protected path {normalize_path(cleaned)}, "
                f"which is owned by {owner}; this role may not rewrite it from the index "
                "or another commit. Route the change to "
                f"{owner}; do not bypass the ratification gate."
            )
    if tree_wide:
        deny(
            "a tree-wide git checkout/restore ('.' or an empty target) rewrites every "
            "tracked file, including build-definition and constitutional paths that "
            "this role does not own, and the guard cannot scope the result. Restore "
            "only the paths you own, or route the change to build-engineer or "
            "factory-engineer as appropriate."
        )

if role and role not in {"build-engineer", "human"} and is_shell:
    mechanism = None
    git_patch = re.search(r"\bgit\s+(apply|am)\b", command_blob)
    if git_patch:
        mechanism = git_patch.group(0)
    elif re.search(r"(^|[;&|()]\s*)patch\b", command_blob):
        mechanism = "patch"
    if mechanism:
        deny(
            f"{mechanism} takes its targets from the patch file itself, so the guard "
            "cannot verify statically whether a build-definition or constitutional "
            "path is touched. Patch application is denied for this role on that "
            "basis, not because a protected path was matched. Route it to "
            "build-engineer for build definitions or factory-engineer for "
            "constitutional paths."
        )

sys.exit(0)
PY
