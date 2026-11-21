# Phase 13 P0-2 — `scripts/build/check.sh` Terraform and shell-syntax steps: evidence

Recorded 2026-11-20. Base commit `fbe3b14` plus the uncommitted change described here.

**Ownership note.** `scripts/build/**` is owned by `build-engineer` (`docs/agents.md`). The
orchestrator session made this change inline under the human-approved Phase 13 scope
(`work-order.md` §7). It should be reviewed as a `build-engineer` artifact.

## What changed

New step 2b runs **before** `sbt check`. Every check fails the gate through `die`, so a failure
exits 1 in seconds, and both markers stay untouched, as with an sbt failure:

1. `terraform -chdir=infra/terraform fmt -check -recursive`
2. `terraform -chdir=infra/terraform init -backend=false -lockfile=readonly -input=false`. This needs
   no AWS credentials, never touches state or the backend, and refuses to change the committed
   `.terraform.lock.hcl`. On a clean checkout it downloads the pinned provider once.
3. `terraform -chdir=infra/terraform validate`
4. `bash -n` on every `*.sh` under `scripts/`, `.claude/hooks/` and `.github/hooks/`. This checks
   syntax only and executes nothing.

If `terraform` is missing from `PATH`, the gate fails rather than skipping the step, because the
README Phase 13 says to "exit nonzero on any failed gate". Terraform `~> 1.17.2` is now a documented
prerequisite of the gate.

The marker gains three lines: `terraform_fmt=PASS`, `terraform_validate=PASS` and
`shell_syntax=PASS files=<n>`. The stop hook (`verify-tests-ran.sh`) compares only file
modification times, so the new keys do not affect it.

This closes the gap recorded in `phase-12/work-order.md` §3 ("`scripts/build/check.sh` contains no
Terraform step").

## Failure probes (each probe file was created, run, then deleted)

| Probe | Temporary file | Gate output | Exit | Markers |
|---|---|---|---|---|
| Bad formatting | `infra/terraform/zz_gate_probe.tf` (`probe_value="x"`, unindented) | `zz_gate_probe.tf` then `terraform fmt -check FAILED` | 1 | untouched |
| Undefined reference | same path, `value = var.zz_does_not_exist` | `Error: Reference to undeclared input variable`, then `terraform validate FAILED` | 1 | untouched |
| Shell syntax | `scripts/zz_gate_probe.sh` (unclosed `if`) | `line 3: syntax error: unexpected end of file`, then `bash -n FAILED` | 1 | untouched |

"Untouched" was checked by comparing `stat -c %Y` of both markers before and after: identical.
Afterwards `git status --short infra/` was empty and both probe files were gone.

## Passing run

`bash scripts/build/check.sh` → exit 0, 0 `[error]` lines:

```
scripts/build/check.sh: terraform fmt -check -recursive (/home/mngo/projects/ScholarChain/infra/terraform)
scripts/build/check.sh: terraform init -backend=false -lockfile=readonly
scripts/build/check.sh: terraform validate
scripts/build/check.sh: bash -n PASS for 15 shell files
scripts/build/check.sh: running `sbt check` in /home/mngo/projects/ScholarChain (JAVA_HOME=...)
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-20T08:15:30.807Z)
```

The marker head as written:

```
status=PASS
recorded_at=2026-11-20T08:15:30.807Z
sbt_version=1.13.0
scala3_line=3.3.9
scala212_line=2.12.21
gate=sbt check EXIT 0 via scripts/build/check.sh
terraform_fmt=PASS
terraform_validate=PASS
shell_syntax=PASS files=15
```

## Not shown

- A run from a fresh clone (README gate item 1, "clean checkout") has not been recorded yet. The
  `init` step is designed for it, but that is not proof.
