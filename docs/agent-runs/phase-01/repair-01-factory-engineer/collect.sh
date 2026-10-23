#!/usr/bin/env bash
# Regenerate the repair-01 evidence artifacts. Read-only with respect to source.
set -uo pipefail

here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd -- "$here/../../../.." && pwd)"
cd "$root" || exit 1

files=(
  "docs/agents.md"
  ".claude/agents/documentation-engineer.md"
  ".github/agents/documentation-engineer.agent.md"
)

{
  echo "repair-01 factory-engineer evidence"
  echo "utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "head: $(git rev-parse HEAD)"
  echo
  echo "## validate-agent-files.sh"
  bash .github/hooks/validate-agent-files.sh
  echo "validator_exit=$?"
  echo
  echo "## git diff --stat (scoped)"
  git --no-pager diff --stat -- "${files[@]}"
  echo
  echo "## body parity (whitespace-normalized, frontmatter stripped)"
  python3 - "${files[2]}" "${files[1]}" <<'PY'
import re
import sys
from pathlib import Path


def body(path):
    lines = Path(path).read_text(encoding="utf-8").splitlines()
    if lines and lines[0].strip() == "---":
        for index in range(1, len(lines)):
            if lines[index].strip() == "---":
                lines = lines[index + 1:]
                break
    return re.sub(r"\s+", " ", "\n".join(lines)).strip()


github = body(sys.argv[1])
claude = body(sys.argv[2])
print(f"github_body_chars: {len(github)}")
print(f"claude_body_chars: {len(claude)}")
print(f"normalized_bodies_equal: {github == claude}")
PY
  echo
  echo "## file hashes"
  sha256sum "${files[@]}"
} > "$here/validation.txt" 2>&1

git --no-pager diff -- "${files[@]}" > "$here/proposed.diff" 2>&1

cat "$here/validation.txt"
