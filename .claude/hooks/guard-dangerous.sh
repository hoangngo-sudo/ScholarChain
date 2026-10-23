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

sys.exit(0)
PY
