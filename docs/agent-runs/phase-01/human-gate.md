# Phase 1 human gate

> An agent must not author the decision below.
> The human architect fills the decision section by hand after reviewing the
> complete Phase 1 diff and evidence. Until then, Phase 1 is NOT complete and
> the control plane is NOT ratified.

## Decision (human fills by hand)

- Human of record: Minh Ngo
- Date / time: 10/22/2026
- Complete diff reviewed (path + sha256):
  `docs/agent-runs/phase-01/proposed.diff` —
  `961663960849a721f56d213350b71b9989bdc0ecd1fa7800ca0fddf098f55c13`
- I read the complete diff line by line: yes
- Authority matrix in `docs/agents.md` reviewed: yes
- Hook and permission floor reviewed: yes
- MCP policy reviewed: yes
- Independent review findings I ACCEPT / REJECT / DEFER: ACCEPT
  -
- Manual changes I made before ratification (if any): none
- Recorded deviations I accept:
  - `.github` active runtime + `.claude` assignment-faithful mirror
  - dual-path ownership by `factory-engineer`
  - Phase 1 bootstrap creation of `docs/agent-runs/README.md`
  - `service-engineer` replaces the undefined `feature-implementer` probe
- Residual risks I accept:
  - live hook enforcement and subagent hook coverage UNVERIFIED
  - effective tool fences and role attribution UNVERIFIED
  - resolved model identity UNVERIFIED
  - `.github/settings.json` not wired into `.vscode/settings.json`
  - MCP servers declarative and not activated
  - `test-engineer` path boundary prompt-level only
  - same-family review is not cross-model validation
- **Decision: RATIFIED**
- Commit hash accepted: d0c115effaa252b194c2559a969197e69b1d34a
- Signature / initials: MN

## Agent-assembled factual record (not approval)

- Phase 0 gate: RATIFIED 2026-10-19; accepted commit
  `246d6642e6cbfc5418abcfb3812436819f4ea26a`.
- Ratified seed unchanged: SHA-256
  `1c5fb9058956221de0826fe92a1abd6bfeb3dcac77bf4e20dbe305c3e45e0ba2`.
- Work order record: `docs/agent-runs/phase-01/work-order.md`.
- Factory-engineer final report: `docs/agent-runs/phase-01/factory-report.md`
  (SHA-256 `54ed3426d01c980c968f9d9513c892e8ecd9f940593b3ccc3445be90fc4b502c`).
- Complete proposed diff: `docs/agent-runs/phase-01/proposed.diff`
  (60 files, 5,696 insertions; SHA-256
  `961663960849a721f56d213350b71b9989bdc0ecd1fa7800ca0fddf098f55c13`).
- Raw static validation: `docs/agent-runs/phase-01/validation.txt`
  (SHA-256 `01086def7f4f59b203a24d23dd9dc353f42ca1e4c14708cb86627d6b5d3eded6`).
- Deliverables: `CLAUDE.md`; `docs/agents.md`; `docs/agent-runs/README.md`;
  18 `.claude/agents/*.md`; 17 new `.github/agents/*.agent.md` plus the
  unchanged seed; 5 commands in each path set; 4 hook scripts in each path set;
  `.github/hooks/hooks.json`; `.claude/settings.json`; `.github/settings.json`;
  `.mcp.json`.
- Static validation: 29 PASS, 1 intentional WARN, 0 FAIL. JSON 4/4; `bash -n`
  8/8; executable bits 8/8; hook parity 4/4 byte-identical; 18/18 role names in
  each tree; 18/18 exact `deepseek-flash`; 18/18 `agents: []`; `code-reviewer`
  read-only in both trees.
- The only WARN is the documented `factory-engineer` adapted-mirror parity
  exception.
- No commit, `git add`, index change, ratification record, model call, install,
  network call, or cloud operation was performed by the factory-engineer. The
  orchestrator later committed the ratified control plane; see the post-commit
  record below.
- Working-tree state at assembly: only untracked Phase 1 deliverables and this
  evidence directory.
- Implementation-agent status: `COMPLETE`; human ratification is recorded below.

### Post-commit record (orchestrator, 2026-10-23)

- Human gate signed **RATIFIED** on 2026-10-22 by Minh Ngo, signature MN.
- The human recorded the accepted commit hash
  `0d0c115effaa252b194c2559a969197e69b1d34a` in the decision section.
- Phase 1 control plane and evidence committed at
  `0d0c115effaa252b194c2559a969197e69b1d34a` (65 files, 12,259 insertions).
- Gate-hash evidence committed at `31dd41f`
  (`phase-01 evidence: record human gate commit hash`).
- Working tree is clean.
- The six post-ratification probes have not yet been run; live enforcement
  remains UNVERIFIED.

## Proposed authority-matrix entries requiring ratification

1. `factory-engineer` owns both `.claude/**` and `.github/**` control-plane path
   sets, with atomic update and parity rules.
2. Phase 1 creates `docs/agent-runs/README.md` as a bootstrap exception; after
   ratification, `documentation-engineer` owns updates to the guide while
   evidence and human decisions remain human-owned.
3. `project/Dependencies.scala` is owned by `dependency-updater` for version
   values; `build-engineer` owns all other `project/**` files.
4. `docs/deployments/**` is owned by `deploy-engineer` and excluded from the
   general `documentation-engineer` grant.
5. `docs/dependencies/**` is owned by `dependency-updater` and excluded from the
   general `documentation-engineer` grant.
6. `.github/workflows/**` belongs to `infra-engineer`; the other `.github/**`
   control-plane paths belong to `factory-engineer`.
7. `test-engineer` owns `tests/**`; module owners retain their own
   `modules/*/src/test/**`. Additional designated test trees require a ratified
   ownership amendment.

## Open findings and unverified items

- Live PreToolUse/PostToolUse/Stop/SubagentStop enforcement on host and
  subagent tool calls is UNVERIFIED.
- Effective tool fences and subagent-to-subagent invocation denial are
  UNVERIFIED.
- Role attribution for the constitutional-edit fence is UNVERIFIED.
- Resolved model identity equal to `deepseek-flash` is UNVERIFIED.
- VS Code reads `.vscode/settings.json`; Phase 1 did not create it because it is
  outside the ratified ownership. Wiring `.github/settings.json` is a human
  decision.
- `.mcp.json` server packages and floating tags are declarative and
  unverified; no server was installed, started, or authenticated. Pin versions
  before activation if the human requires reproducibility.
- The `.github/hooks/hooks.json` Stop/SubagentStop event shape and relative
  command paths assume the runner's working directory is the repository root.
  Confirm during the probes.
- `test-engineer`'s path boundary is prompt-level only; no structural
  filesystem fence exists in Phase 1.
- Phase 1 has no Scala toolchain, build file, or application test suite. The
  Stop gate uses isolated completion-marker fixtures; Phase 2 must integrate
  real `sbt check`.

## Next steps after ratification

1. Human records the decision above by hand and signs it.
2. Commit the ratified control plane and this evidence package; record the
   commit hash in the decision section.
3. Restart the session so the ratified control plane is loaded.
4. Run the six probes in `docs/agent-runs/phase-01/work-order.md` and record
   raw results under `docs/agent-runs/phase-01/`.
5. Do not start Phase 2 until the probes pass or the human records an explicit
   accepted exception.
