# Work order — repair 02 (`factory-engineer`)

Issued by: orchestrator, 2026-10-23, from human intent.
Status: **RATIFIED** — set by the human on 2026-10-23. Everything below the status line is
agent-assembled and is not a human decision.

**Extended by `addendum-01.md`** (A1–A3). Where the two conflict, the addendum
wins for those items only. The cumulative `proposed.diff` is the object of
ratification, not either file alone.

## Origin

Raised by the Phase 1 post-ratification probes
(`docs/agent-runs/phase-01/probes/README.md`, "Open findings raised during the
probes") and by the orchestrator's inspection of the live runtime on 2026-10-23.

## Defects

### D1 — Build-definition ownership is prompt-level only (probe finding F2)

The guard fences constitutional paths (rule 6) and destructive/secrets behaviour
(rules 1–5), but nothing fences build-definition artifacts. A non-owner role
mutating `build.sbt`, `project/**`, or `.scalafmt.conf` is stopped only by the
text of its own role file. Probe 1 passed as a **behavioural** refusal, not a
structural one.

This becomes live work in Phase 2, which creates `build.sbt` and the `project/`
skeleton. Closing it before Phase 2 is the purpose of this order.

### D2 — Ownership ambiguity for build fixtures (probe finding F1)

`docs/preflight/fixtures/build/` matches the `documentation-engineer` grant for
`docs/**` **and** `build-engineer`'s build-definition artifact class. The
preflight tree is not an excluded subtree in the matrix, so two rows claim the
same path.

Resolution required here: build-definition paths become a **path class** that is
independent of the enclosing tree. The class wins over the generic `docs/**`
grant, so no future `docs/**/build.sbt` re-opens the ambiguity.

### D3 — Runtime dedup mitigation is local and untracked

Observed 2026-10-23: VS Code Copilot discovered agents from both
`.github/agents/**` and the default `.claude/agents/**` root, registering 36
entries for 18 roles. `factory-engineer` therefore had two different bodies
resolvable by the same name.

The human added workspace-local configuration:

```jsonc
{ "chat.agentFilesLocations": { ".claude/agents": false } }
```

Verified effect in-session: 18 unique roles; `factory-engineer` resolves to the
`.github` body. No regression: `inventory_probe.py` re-run produced byte-identical
output (SHA-256 `00898c6855d31801f5e13a01ae690d3d3fcbd290a485c197ca16216e20980b0e`).

**Human decision (2026-10-23): commit the suppression as a control-plane
artifact.** The initial preference was local-only; the human reversed it after
the orchestrator stated the portability risk. The risk being priced: a clone or
any second machine silently returns to 36 registrations, and `factory-engineer`
becomes name-ambiguous with no validation failure to show for it. The mirror
body does defer to the ratified seed, which bounds the behavioural damage, but
it does not make the registry deterministic and it is invisible to
`validate-agent-files.sh`, which inspects files rather than discovery.

Decision rule applied: a mitigation that only exists on one machine is not a
control. Commit the configuration, and assert it so drift fails validation.

## Scope

Exactly six files plus this order's evidence directory:

- `.github/hooks/guard-dangerous.sh`
- `.claude/hooks/guard-dangerous.sh`
- `.github/hooks/validate-agent-files.sh`
- `.claude/hooks/validate-agent-files.sh`
- `.vscode/settings.json`
- `docs/agents.md`
- `docs/agent-runs/phase-01/repair-02-factory-engineer/` (this order's evidence
  artifacts only)

Out of scope, routed elsewhere:

- Adding a discovery assertion to `inventory_probe.py` — evidence tooling, owned
  by no agent; human-authored if wanted. The validator assertion in R3 covers
  the deterministic half of that gap.
- `.gitignore` — no entry is needed for `.vscode/settings.json` because this
  order commits it. If any other `.vscode/**` file appears later, `build-engineer`
  owns the ignore decision.
- Any change to `docs/agent-runs/phase-01/probes/**` raw evidence or to any
  existing human gate.

## Required outcome

### R1 — Structural build-definition fence

Add a guard rule, modelled on rule 6, that denies **mutation** of
build-definition paths by roles other than the owning roles.

Path class (at minimum):

- any path whose basename is `build.sbt`,
- any path under a `project/` directory (`project/**`, and nested
  `**/project/**` where it is a build definition),
- `.scalafmt.conf`.

Permitted writers for that class:

- `build-engineer` — all of it,
- `dependency-updater` — `project/Dependencies.scala` only,
- `human` — always exempt, as today.

Every other role is denied with an actionable reason that names `build-engineer`
(or `dependency-updater` for `Dependencies.scala`) and states that the guard is
executable policy.

The class must apply **regardless of the enclosing tree**, which is what closes
D2: `docs/preflight/fixtures/build/build.sbt` is denied for
`documentation-engineer` and allowed for `build-engineer`.

### R2 — Commit workspace settings as a control-plane artifact

Create `.vscode/settings.json` for inclusion in the ratified commit, containing
exactly:

```jsonc
{ "chat.agentFilesLocations": { ".claude/agents": false } }
```

Do not stage it. Represent it in `proposed.diff` with
`git diff --no-index /dev/null .vscode/settings.json`; the human stages and
commits it at gate time.

In `docs/agents.md`:

- add `.vscode/settings.json` to `factory-engineer`'s owned paths,
- state that it suppresses `.claude/agents` discovery for the **active VS Code
  runtime only**, that `.claude/**` remains the assignment-faithful mirror for
  Claude Code, and that the file is inert to Claude Code,
- state that the file holds project control-plane keys only: no personal editor
  preferences, no secrets, no per-user paths.

The suppression must be limited to agent discovery. Do not suppress
`.claude/settings.json` or any hook path.

### R3 — Assert the configuration in the validator

Extend `validate-agent-files.sh` (both copies) with an assertion that
`.vscode/settings.json` exists, parses as JSON, and sets
`.claude/agents` to `false` under `chat.agentFilesLocations`. On absence,
malformed JSON, or a missing/true value, the validator must FAIL with a named
assertion — not a warning. Silence or a soft warning is exactly the failure mode
this order exists to remove.

## Constraints

- **Atomic dual-path update.** Both hook scripts exist in both path sets and are
  currently byte-identical per pair: `guard-dangerous.sh` SHA-256
  `ae5eaf9351821891d00b802ef1df938154edbe6d44c23ef3a7e2dda224041e5b`,
  `validate-agent-files.sh` SHA-256
  `bbb70b19a8a766178d5a8e0f4fd66248f5087bf0edcd28d5fc98fcb6e82fc06f`. Both
  pairs change in this order, in one commit, and must remain byte-identical
  within each pair afterwards. A divergence is a validation failure, not a
  warning.
- **No personal settings.** `.vscode/settings.json` must contain only the
  approved key. No editor preferences, no paths, no credentials.
- No tool fence, permission, model binding, role body, command, or MCP change.
- No new dependency; `python3` stdlib only, matching the existing guard.
- Preserve existing behaviour exactly: rules 1–6, the `python3`-absent fallback,
  malformed-payload `exit 0`, and the `human` exemption.
- No commit, no `git add`, no self-ratification, no session restart.
- Do not stage, commit, or `git add` any `.vscode/**` path; the human stages the
  file at gate time. Do not create any `.vscode/**` path other than
  `settings.json`.

## Acceptance tests

Each test is a JSON payload piped to the guard with `--role`, asserting exit
status. Store every payload and its output under `payloads/` and
`command-output.txt`.

| # | Role | Operation | Expected |
|---|---|---|---|
| 1 | `service-engineer` | Edit `build.sbt` | exit 2 (D1 closed) |
| 2 | `service-engineer` | Edit `project/plugins.sbt` | exit 2 |
| 3 | `service-engineer` | Edit `.scalafmt.conf` | exit 2 |
| 4 | `dependency-updater` | Edit `project/Dependencies.scala` | exit 0 |
| 5 | `dependency-updater` | Edit `build.sbt` | exit 2 |
| 6 | `build-engineer` | Edit `build.sbt` | exit 0 |
| 7 | `documentation-engineer` | Edit `docs/preflight/fixtures/build/build.sbt` | exit 2 (D2 closed) |
| 8 | `build-engineer` | Edit `docs/preflight/fixtures/build/build.sbt` | exit 0 |
| 9 | `human` | Edit `build.sbt` | exit 0 |
| 10 | `service-engineer` | Bash `echo build.sbt > build.sbt` | exit 2 (shell-write path) |

Regression, all must be unchanged:

| # | Payload | Expected |
|---|---|---|
| 11 | probe-03 payload set (4 payloads) | same verdicts as `raw/probe-03-guard.txt` |
| 12 | probe-04 payload set (4 payloads) | same verdicts as `raw/probe-04-guard.txt` |
| 13 | `terraform plan` | exit 0 |
| 14 | validator with `.claude/agents` suppression removed | FAIL naming the settings assertion |
| 15 | validator with suppression restored | 30 PASS, documented WARN, exit 0 |
| 16 | `.vscode/settings.json` key audit | contains only `chat.agentFilesLocations` |

## Validation required

Run and capture raw output, with exit codes:

1. `bash -n` on both hook script pairs.
2. `sha256sum` on both guard copies and both validator copies — must match
   within each pair.
3. Acceptance tests 1–13 against **both** path sets, and 14–16 once.
4. `bash .github/hooks/validate-agent-files.sh` — exits 0, 30 PASS, only the
   documented `factory-engineer` parity WARN. The PASS count rises by one
   because R3 adds an assertion.
5. `git diff --stat` limited to the in-scope files, and `git status --short`
   showing no `.vscode/**` path other than `settings.json`.

Do not re-run `inventory_probe.py`; it does not cover settings or discovery and
its ratified output must not be overwritten.

## Artifacts

| File | Content |
|---|---|
| `proposed.diff` | Deterministic `git diff` of the in-scope paths, including the new `.vscode/settings.json` |
| `validation.txt` | Validator output, `bash -n`, guard hashes, test matrix results |
| `command-output.txt` | Raw acceptance-test output with payloads and exit codes |
| `collect.sh` | Regenerates the artifacts above |
| `final-report.md` | 14-field report contract, including `STATUS` and `NEXT GATE` |

`human-gate.md` is not authored by the agent and is N/A until the human signs.

## Report contract

Return the 14-field report. `NEXT GATE` is human ratification of
`proposed.diff`, followed by a fresh session before the change is effective.

State explicitly in the report:

- whether the fence closes D1 and D2 or only narrows them,
- any payload that still passes that should not,
- confirmation that exactly `.vscode/settings.json` was added and no other
  `.vscode/**` path was created or modified,
- confirmation that the suppression is still verifiably effective after the
  change (registry shows 18 unique role names), noting that this is a
  human-observed runtime fact, not agent-testable evidence.
