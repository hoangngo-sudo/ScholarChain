# ScholarChain agent authority and ownership

Status: **RATIFIED** by Minh Ngo (Phase 1 human gate, 2026-10-22), amended
2026-10-23 for phase-evidence guide ownership; evidence in
`docs/agent-runs/phase-01/repair-01-factory-engineer/`. Amended again
2026-10-23 for the workspace-settings suppression artifact and the
build-definition path-class fence; evidence in
`docs/agent-runs/phase-01/repair-02-factory-engineer/`. Amended again 2026-10-23
by addendum 01 of the same order for the workspace-settings constitutional
fence, static denial of restore/patch mechanisms, and the documented
enforcement envelope; evidence in the same directory and **pending** human
ratification. Amended again 2026-10-24 by amendment 02 for the cross-build
version-compatibility rule, the Scala 2.12.21 `sparkAnalytics` pin, and the
`tests`/Spark edge exception; evidence in
`docs/agent-runs/phase-02/proposed-amendment-02.diff` and `human-gate-02.md`,
**pending** human ratification. Ratified rows are effective. Any further
constitutional change still requires a human ratification record and a session
restart before it takes effect.

Phase 0 basis: the human gate at `docs/agent-runs/phase-00/human-gate.md` is
signed RATIFIED by Minh Ngo, dated 2026-10-19, accepting commit
`246d6642e6cbfc5418abcfb3812436819f4ea26a`. The ratified seed
`.github/agents/factory-engineer.agent.md` has SHA-256
`1c5fb9058956221de0826fe92a1abd6bfeb3dcac77bf4e20dbe305c3e45e0ba2` and is not
modified by Phase 1.

## Model policy

Every role binds exactly `deepseek-flash` (DeepSeek V4.1 Flash). The following
are forbidden in every path set:

- model arrays or per-task model lists,
- `Auto`, aliases, fallbacks, or provider substitution,
- a second model family.

If `deepseek-flash` is unavailable, the role returns `BLOCKED-ON` and escalates
to the human architect. Review runs in a separate session with a separate role,
context, tools, and work order, but it uses the same model family. That is
**not cross-model validation**; shared blind spots are possible and must be
disclosed in the review report.

## Topology

The top-level orchestrator is the main Claude Code or VS Code Copilot session. It
is not represented by an agent file. It interprets human intent, decomposes
work, invokes exactly one specialist per work order, reads final reports, and
routes blocked work.

- Subagents do **not** invoke one another.
- A specialist that needs another artifact returns `BLOCKED-ON` with the
  required owner; the orchestrator routes the dependency.
- Every specialist declares `agents: []` in the active `.github` path and has no
  delegation tool in the `.claude` path.
- No agent approves its own work.

## Authority and ownership matrix

The paths below are the authoritative ownership boundaries. A path not listed
for an agent is out of scope for that agent. An agent asked to edit another
owner's artifact must decline and route to the owner named in the last column.

| Agent | Creates and owns | Must not do | Primary gate | Route-out owner |
|---|---|---|---|---|
| `factory-engineer` | `CLAUDE.md`; `docs/agents.md`; `.claude/agents/**`; `.claude/hooks/**`; `.claude/commands/**`; `.claude/settings.json`; `.github/agents/**`; `.github/hooks/**`; `.github/commands/**`; `.github/settings.json`; `.vscode/settings.json` (control-plane keys only); `.mcp.json`; Phase 1 bootstrap creation of `docs/agent-runs/README.md` only | Application, data, build, infrastructure, deployment, experiment, or unrelated documentation work; modifying the ratified seed; self-ratification | Human constitutional ratification; complete diff; audits; probes | Named owner for the requested artifact; human for ratification |
| `build-engineer` | `build.sbt`; `project/**` except `project/Dependencies.scala`; `.scalafmt.conf`; `.gitignore`; local `docker-compose*.yml`; `scripts/build/**`; root build-policy test sources `src/test/**` and `src/contract/**` only, which are explicitly outside the `tests/**` grant to `test-engineer`; generated, gitignored test markers `.github/.last-test-run` and `.claude/.last-test-run` written only by `markTestRun` (see the marker carve-out below) | Application source, including any root `src/main/**`; version-only maintenance; Terraform; deployment | `sbt check`; code review | `domain-engineer` and other module owners for source; `dependency-updater` for version values; `infra-engineer` for infra; `deploy-engineer` for deployment |
| `domain-engineer` | `modules/core/**`; shared domain records; stable identifiers; serialization contracts; configuration contracts | Dataset retrieval; distributed jobs; storage adapters; service routes; infrastructure | Contract tests; `sbt check`; code review | `dataset-engineer`, `hadoop-engineer`, `spark-engineer`, `storage-engineer`, `service-engineer`, `infra-engineer` |
| `dataset-engineer` | `datasets/**` including the dataset manifest, download and sampling scripts, schema notes, checksums, and license records | Hadoop analytics; Spark analytics; entity-match policy; service code | Dataset validation tests; manifest review | `hadoop-engineer`, `spark-engineer`, `entity-resolution-engineer`, `service-engineer` |
| `hadoop-engineer` | `modules/hadoop/**`; MapReduce jobs; Hadoop integration tests; counters; rejected-record formats | Spark jobs; storage clients; service APIs; Terraform | Local or EMR sample run; deterministic output checks; counters | `spark-engineer`, `storage-engineer`, `service-engineer`, `infra-engineer` |
| `entity-resolution-engineer` | `modules/entity-resolution/**`; blocking keys; match features; thresholds; calibration tools; match-decision schemas | Graph analytics; API synthesis; infrastructure; dataset acquisition | Gold-set evaluation; match-policy review | `spark-engineer`, `service-engineer`, `infra-engineer`, `dataset-engineer` |
| `spark-engineer` | `modules/spark/**`; graph construction; graph analytics; evidence-path generation; Spark graph assertions in `modules/spark/src/test/scala/**`; Scala 2.12-compatible source only | Hadoop parser ownership; runtime API; Terraform; service routes; depending on `services`, `rag`, or `storage` | Spark tests under Scala 2.12.21; sample run; output invariants | `hadoop-engineer`, `service-engineer`, `infra-engineer` |
| `storage-engineer` | `modules/storage/**`; loaders and adapters for S3, Neptune, DynamoDB, S3 Vectors, and optional OpenSearch | Terraform; answer synthesis; runtime HTTP routes; destructive data repair | Contract tests; bounded load test | `infra-engineer`, `rag-engineer`, `service-engineer`, `incident-responder` plus human for destructive work |
| `rag-engineer` | `modules/rag/**`; query plans; retrieval fusion; evidence bundles; prompts; claim verification | HTTP transport; cloud deployment; dataset acquisition; infrastructure | Retrieval and groundedness evaluation | `service-engineer`, `deploy-engineer`, `dataset-engineer`, `infra-engineer` |
| `service-engineer` | `modules/services/**`; REST models; routes; health checks; runtime composition | Hadoop and Spark algorithms; Terraform; agent constitution; build definitions | API tests; `sbt check`; code review | `hadoop-engineer`, `spark-engineer`, `infra-engineer`, `factory-engineer`, `build-engineer` |
| `test-engineer` | `tests/**` only; cross-module and adversarial tests. Designated test source trees are `tests/**` in Phase 1. Module owners retain `modules/*/src/test/**` for their own unit tests. `tests` is Scala 3.3.x only and must not depend on `sparkAnalytics`, which is Scala 2.12-only. | Production implementation; module unit tests; build or infrastructure files; depending on `sparkAnalytics` from `tests` | Exact pass and fail report; no production edits | Owning module agent; `build-engineer`; `infra-engineer`; `code-reviewer` for a verdict |
| `code-reviewer` | No writable artifact. Read-only review reports returned through the report contract and assembled by the orchestrator. | Any write, edit, execute, terminal, MCP, or delegation action | Read-only verified verdict | Requesting owner for repairs; `test-engineer` for test execution; `factory-engineer` for constitutional text |
| `infra-engineer` | `infra/terraform/**`; `scripts/deploy/**`; `scripts/smoke/**`; `scripts/reproduce/**`; `scripts/cleanup/**`; optional `.github/workflows/**` | `terraform apply`; `terraform destroy`; live deployment; application source; mutating cloud calls | `terraform fmt`; `terraform validate`; `terraform plan`; script syntax checks; security scan; human approval | Human and `deploy-engineer` for apply/deploy; module owners for source; `incident-responder` and human for destructive cleanup |
| `deploy-engineer` | `docs/deployments/**`; deployment execution reports and release records | Authoring Terraform or deployment scripts; application source; mutating cloud calls outside approved scripts | Approved plan; clean tree; smoke tests; rollback gate; human approval | `infra-engineer` for authoring; module owners for source; human for unapproved environments |
| `experiment-engineer` | `experiments/**`; `load-tests/**`; experiment manifests; raw result collectors and immutable raw results | Altering production algorithms to improve reported results; infrastructure; deployment | Reproducible run; immutable raw results; frozen inputs; cost approval | Module owners for algorithms; `infra-engineer`; `deploy-engineer`; `documentation-engineer` |
| `documentation-engineer` | `README.md`; `docs/**` except `docs/agents.md`, `docs/agent-runs/**` other than the guide `docs/agent-runs/README.md`, `docs/incidents/**`, `docs/deployments/**`, and `docs/dependencies/**`; final report; diagrams; demo script | Inventing results; changing implementation; writing human decisions | Link check; command replay; evidence review | `factory-engineer`, human/orchestrator, `incident-responder`, `deploy-engineer`, `dependency-updater`, owning implementation agent |
| `incident-responder` | `docs/incidents/**`; diagnosis reports; approved bounded recovery actions | Schema changes; destructive data repair; infrastructure authorship; application fixes | Human escalation for data, security, or destructive actions; bounded recovery | `domain-engineer`, human, `infra-engineer`, `deploy-engineer`, owning code agent |
| `dependency-updater` | Version values in `project/Dependencies.scala`; dependency update reports under `docs/dependencies/**` | Build structure; application features; major upgrades without approval | `sbt check`; vulnerability review; code review | `build-engineer` for build structure; human and `build-engineer` for major upgrades; module owners for features |
| **Human-owned** | `LICENSE`; ratification decisions; cloud approvals; commit hashes; the human decision portions of `docs/agent-runs/**` | Delegating ratification to an agent; letting an agent record a human decision | Human signature and date | Not delegable |
| **External tooling** | `.github/skills/**` and `.ai-devkit.json` are AI DevKit tooling, not project-agent artifacts | Project agents editing or regenerating them as part of application work | AI DevKit tooling governance and human approval | Not a ScholarChain agent |

### One-writer clarifications

- `docs/agent-runs/**` is human-owned evidence assembled by the orchestrator,
  except the guide `docs/agent-runs/README.md`, which `documentation-engineer`
  maintains. The orchestrator may paste agent final reports and deterministic
  command output there. No implementation agent may rewrite a human decision, a
  signed gate, a failed probe record, or a commit hash.
- `docs/agents.md` is owned by `factory-engineer`.
- `docs/incidents/**` is owned by `incident-responder`.
- `docs/deployments/**` is owned by `deploy-engineer`.
- `docs/dependencies/**` is owned by `dependency-updater`.
- All other `docs/**` content and `README.md` are owned by
  `documentation-engineer`.
- `tests/**` is owned by `test-engineer`. A module owner owns its own
  `modules/*/src/test/**`. No two agents write the same test file.
- **Root build-policy test sources belong to `build-engineer`.** The root
  project's build-policy assertions are `src/test/**` and `src/contract/**`.
  They are explicitly outside the `tests/**` grant to `test-engineer` and
  outside `test-engineer`'s designated test trees: they assert the build
  definition (`build.sbt`), so their owner is the build definition's owner. Any
  other path under root `src/**`, in particular production `src/main/**`, is
  not granted by this bullet and requires a separate ownership amendment.
- **Generated test state is a carve-out, not control-plane authorship.**
  `.github/.last-test-run`, `.claude/.last-test-run`, and the gitignored
  `.test-gate-*.count` / `.test-gate-*.failed` files are generated, gitignored,
  non-authoritative runtime state, not control-plane artifacts. They record
  test freshness or gate attempts, never authority. `build-engineer` may write
  the two marker files only through the `markTestRun` task, because each
  control plane's Stop and SubagentStop hook reads its own marker; the hook
  scripts own the gate-state files. This carve-out implies no other authorship
  of `.github/**` or `.claude/**` by `build-engineer`, and hand-editing any
  marker is forbidden.
- `.github/skills/**` and `.ai-devkit.json` are external AI DevKit tooling. They
  are not editable by any ScholarChain project agent.
- **Build-definition paths are a path class, not a tree.** Any path whose
  basename is `build.sbt`, any path under a directory named `project/`, and any
  `.scalafmt.conf` belong to `build-engineer`, except
  `project/Dependencies.scala` version values, which belong to
  `dependency-updater`. The class is independent of the enclosing tree, so
  `docs/preflight/fixtures/build/build.sbt` belongs to `build-engineer`, not to
  `documentation-engineer` under a generic `docs/**` grant. The class wins over
  any tree-based grant. `guard-dangerous.sh` rule 7 enforces it structurally for
  every role except `build-engineer`, `dependency-updater` on
  `project/Dependencies.scala`, and the exempt human.

## Cross-build version compatibility

The sbt build is a **cross-build**, not a single-Scala build. This is a
first-class rule alongside the module dependency boundaries in `CLAUDE.md`.

- `core` and `entityResolution` compile for **both** Scala 3.3.x and Scala
  2.12.x, because `sparkAnalytics` is Scala 2.12 only and depends on them.
- `sparkAnalytics` is fixed to Scala **2.12.21**; Spark 3.5.8 publishes no
  Scala 3 artifacts.
- `hadoop`, `storage`, `rag`, `services`, and `tests` remain Scala 3.3.x.

**Source-compatibility law.** Source in a cross-built module must compile under
both compilers: no Scala 3-only construct (`enum`, `given`/`using`, union or
intersection types, `*` varargs, `extension` methods) and no Scala 2-only
construct (for example procedure syntax, `do`/`while`, or existential types).
Every library a cross-built module uses must publish for both binary versions.
A cross-built module meets the definition of done only when it compiles and
tests under both compilers.

**Binary-version boundary law.** A Scala 3 module must never depend on a Scala
2.12-only module, and a Scala 2.12 module must never depend on a Scala 3-only
module. `sparkAnalytics` must not depend on `services`, `rag`, or `storage`.
Shared code belongs in a cross-built module and must satisfy the
source-compatibility law.

**Tests/Spark edge exception.** `tests` stays on Scala 3.3.x and depends on
`services`, which is Scala 3-only, so `tests` cannot be cross-built to Scala
2.12; Scala 3 and Scala 2.12 artifacts are binary incompatible and cannot share
one test classpath. `tests` therefore depends on all production modules
**except `sparkAnalytics`**. Spark graph assertions live in
`modules/spark/src/test/scala/**` and are owned by `spark-engineer`; they run
under Scala 2.12.21.

### Cross-build ownership

`project/Dependencies.scala` gains one version value, `scala212` (`2.12.21`).
Version values remain owned by `dependency-updater`; the cross-build structure
in `build.sbt` remains owned by `build-engineer`; source and tests under
`modules/spark/**` remain owned by `spark-engineer`. This rule changes no
role's tools, model, or routing and creates no new artifact class.

## Dual-path control plane

Phase 1 installs two path sets under the human work order:

- `.github/**` is the **active runtime** (VS Code Copilot agents, hooks,
  commands, and control-plane settings).
- `.claude/**` is the **assignment-faithful mirror** (Claude Code agents, hooks,
  commands, and settings).

`factory-engineer` is the sole writer of both. Role body text is
content-equivalent; only runtime-specific frontmatter and tool names differ.

### Canonical-source rule

- For every role except `factory-engineer`, the `.claude/agents/*.md` body is
  the canonical body text. The `.github/agents/*.agent.md` body is the runtime
  adaptation and must match after whitespace normalization.
- For `factory-engineer`, the ratified
  `.github/agents/factory-engineer.agent.md` seed is canonical for authority
  boundaries. `.claude/agents/factory-engineer.md` is an adapted mirror, not a
  restatement of the seed. This is the only permitted body-parity exception.
- Commands follow the same rule: `.claude/commands/*.md` is the canonical body;
  `.github/commands/*.md` mirrors it.

### Mandatory atomic-update rule

Any change to a role body, tool fence, routing description, command, or hook
logic must update both path sets in the **same work order** and the **same
ratification/commit**. Partial updates are invalid. If a runtime cannot support
a mirrored construct, the work order must document the exception before the
change is presented for ratification.

### Parity-check rule

`validate-agent-files.sh` enforces:

- the same 18 role names in both trees,
- an explicit `tools:` field in every role,
- exact `deepseek-flash` in every role,
- no mutation tool for `code-reviewer`,
- normalized body parity for all roles, with `factory-engineer` reported as the
  sole intentional exception,
- command presence and back-reference integrity,
- executable hook scripts and parseable JSON.

Any other divergence is a validation failure, not a warning.

### Bootstrap exceptions for Phase 1

The human work order directs two bootstrap exceptions, recorded here as proposed
authority-matrix entries:

1. **Dual-path ownership.** The ratified Phase 0 seed grants
   `factory-engineer` authority over `.github/**`, `CLAUDE.md`,
   `docs/agents.md`, and `.mcp.json`. The Phase 1 work order extends that
   authority to `.claude/**` so one writer can keep both path sets atomic. The
   seed itself is not modified.
2. **Phase-evidence guide.** `docs/agent-runs/README.md` is created in Phase 1 by
   `factory-engineer` so the phase-evidence format exists before Phase 1
   evidence is recorded; that is a one-time bootstrap origin, not ongoing
   ownership. After ratification, `documentation-engineer` owns updates to the
   guide only; the evidence and human decisions remain human-owned and no agent
   may rewrite them.

### Runtime wiring notes

- `.github/commands/**` is the seed's ratified control-plane path. VS Code
  prompt-file wiring for these command bodies is a later ratifiable change.
- `.claude/commands/**` is the assignment-faithful slash-command path.
- `.vscode/settings.json` is a `factory-engineer`-owned control-plane artifact
  with exactly one purpose: agent-discovery suppression for the active VS Code
  runtime (see below). `.github/settings.json` remains the canonical Copilot
  control-plane record for hook and subagent behaviour.
- Hook execution, effective tool fences, subagent hook coverage, and resolved
  model identity remain **UNVERIFIED** until the post-ratification probes.

### Workspace-settings discovery suppression

Both control-plane path sets are agent trees. VS Code Copilot discovers agents
from `.github/agents/**` **and** from the default `.claude/agents/**` root, which
registered 36 entries for 18 roles and made `factory-engineer` resolvable under
two different bodies. `.vscode/settings.json` therefore holds exactly:

```jsonc
{ "chat.agentFilesLocations": { ".claude/agents": false } }
```

Boundaries of that file:

- It takes effect for the **active VS Code runtime only**; it is inert data to
  Claude Code.
- `.claude/**` remains the assignment-faithful mirror for Claude Code and is
  unaffected. `.claude/agents/**`, `.claude/commands/**`, `.claude/hooks/**`,
  and `.claude/settings.json` keep their full authority in that runtime, and the
  dual-path atomic-update and parity rules still apply.
- The suppression is limited to **agent discovery**. `.claude/settings.json` and
  every hook path stay registered and must never be suppressed, because
  suppressing them would silently disable executable policy in the mirror.
- The file holds **project control-plane keys only**: no personal editor
  preferences, no secrets, no per-user paths, no machine-specific settings.
- `validate-agent-files.sh` asserts the key on every run. Absence, malformed
  JSON, a missing key, or a non-`false` value fails validation; drift cannot be
  silent.
- `guard-dangerous.sh` rule 6 treats the file as constitutional, so any role
  other than `factory-engineer` — and anything but the exempt human — is denied
  mutation at write time rather than detected afterwards.

## Lifecycle routing: assignment Phases 0–17

The orchestrator invokes one owner per work order unless a phase explicitly
requires separate orders. A phase with two names uses separate orders and
separate reports; the specialists do not invoke each other.

| Phase | Purpose | Responsible agent | Primary gate |
|---|---|---|---|
| 0 | Plant the seed agent | Human-launched orchestrator; `factory-engineer` seed | Human reads the seed; no authority outside the control plane; committed and restarted |
| 1 | Build the control plane | `factory-engineer` | Constitutional diff; audits; probes; human ratification |
| 2 | Build and repository skeleton | `build-engineer` | `sbt Test/compile`; stable `sbt check`; code review |
| 3 | Contracts, configuration, dataset manifests | `dataset-engineer` and `domain-engineer` in separate orders | Provenance on every record; contract tests |
| 4 | Raw ingestion and Hadoop MapReduce | `hadoop-engineer` | Deterministic sample run; counter checks |
| 5 | Entity resolution | `entity-resolution-engineer` | Gold-set evaluation; match-policy review |
| 6 | Temporal coauthorship graph and Spark analytics | `spark-engineer` | Spark tests; output invariants |
| 7 | Storage adapters and loading | `storage-engineer` | Contract tests; bounded load test |
| 8 | Embeddings and S3 Vectors | `storage-engineer` and `rag-engineer` in separate orders | Retrieval contract tests |
| 9 | Runtime collaboration-analysis agents | `rag-engineer` | Groundedness evaluation |
| 10 | RESTful microservices | `service-engineer` | API tests; `sbt check` |
| 11 | Adversarial testing and full repository review | `test-engineer`, then `code-reviewer` | Exact pass/fail report; read-only verdict |
| 12 | AWS infrastructure in Terraform | `infra-engineer` | `fmt`, `validate`, `plan`, security scan; no apply |
| 13 | Reproducible build, deploy, and experiment automation | `infra-engineer` | Script syntax; code review |
| 14 | Apply and deploy through human approval | `deploy-engineer` | Approved plan; clean tree; smoke tests; rollback gate |
| 15 | Data pipeline and elasticity experiments | `experiment-engineer` | Reproducible runs; immutable raw results; cost approval |
| 16 | Evaluate data quality, retrieval, answers, and the agentic factory | `experiment-engineer` and `documentation-engineer` in separate orders | Frozen raw outputs; evaluation report |
| 17 | Documentation, final review, and release | `documentation-engineer`, then `code-reviewer` | Link check; command replay; evidence review |

## Escalation rules

| Trigger | Required route | Rule |
|---|---|---|
| Constitutional change | `factory-engineer` prepares; human ratifies | No agent may widen its own tools, ownership, or autonomy. No self-ratification. A fresh session is required before the change is effective. |
| Data destruction | `incident-responder` diagnoses; human approves; `deploy-engineer` or `storage-engineer` executes only an approved bounded action | No agent may delete datasets, tables, graph data, vector indexes, or buckets. Recursive S3 deletion is blocked. |
| Security change | `infra-engineer` proposes; `code-reviewer` reviews read-only; human approves | Secrets stay in AWS Secrets Manager or approved local placeholders. No credential values are read, printed, or committed. |
| Terraform apply or destroy | `infra-engineer` plans; human approves; `deploy-engineer` executes an approved script | `terraform apply` and `terraform destroy` are denied to every agent by hook and permission policy. The human gate is mandatory. |
| Deployment | `deploy-engineer` under the Phase 14 human gate | Clean tree, approved plan, approved environment, smoke tests, and a rollback target are required. Deployment never authorizes infrastructure authorship. |
| Expensive scale change | `experiment-engineer` proposes; human approves the cost and scale | No unbounded corpus, cluster, or embedding run. Record the budget and stop condition. |
| Ambiguous ownership | Orchestrator stops and asks the human | No agent guesses, self-assigns, or edits another owner's artifact. Return `BLOCKED-ON` with the ambiguity and candidate owners. |
| Cross-owner dependency | Orchestrator routes a new work order to the owner | A specialist returns `BLOCKED-ON` with evidence and the required owner; it never reroutes itself. |

## Reviewer separation

`code-reviewer` is read-only in both path sets:

- `.github/agents/code-reviewer.agent.md` exposes only `read` and `search`.
- `.claude/agents/code-reviewer.md` exposes only `Read`, `Grep`, and `Glob`.

It has no write, edit, execute, terminal, MCP, or delegation tool. It cannot run
tests; it reviews test evidence produced by `test-engineer` or the executing
agent. It reports defects with file and line references and refuses to repair
them. Repairs route to the owning agent, followed by a fresh review.

## Human gates

The human architect owns ratification, cloud approvals, cost approval, and
destructive-change approval. At minimum:

- Phase 0 seed acceptance.
- Phase 1 constitutional ratification and restart.
- Phase 12 review of Terraform plans and estimated cost.
- Phase 14 approval to apply and deploy.
- Phase 15 approval of expensive scale.
- Any destructive data, security-sensitive, or irreversible action.

## Phase 2 naming reconciliation

The authority matrix uses the directory paths
`modules/entity-resolution/**` and `modules/spark/**`. The Phase 2 work order
uses the sbt project names `entityResolution` and `sparkAnalytics`.
`build-engineer` must resolve the project/directory naming in Phase 2 without
changing artifact ownership. The owning agents remain
`entity-resolution-engineer` and `spark-engineer`. If the final directory name
changes, `factory-engineer` records the mapping in a ratified amendment; no
module owner may claim another owner's directory.

## Hook and settings policy

Phase 1 installs mirrored executable policy:

- `.claude/settings.json` and `.github/hooks/hooks.json` wire PreToolUse,
  PostToolUse, Stop, and SubagentStop events.
- `guard-dangerous.sh` blocks `terraform apply` and `terraform destroy`
  (including the literal string inside an `echo`), force pushes, destructive
  AWS S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR operations, recursive
  S3 deletion, secret and `.env` reads, private-key material, edits to ratified
  constitutional files by non-factory roles (including `.vscode/settings.json`),
  mutation of build-definition paths by roles other than `build-engineer`,
  `dependency-updater` (on `project/Dependencies.scala` only), and the exempt
  human, `git checkout`/`git restore` of a protected path by a role that does not
  own it, and `git apply`, `git am`, and `patch` by any role except
  `build-engineer` and the exempt human.
- `format-scala.sh` runs only when a Scala file changed and exits harmlessly
  when `scalafmt` or `sbt` is absent.
- `verify-tests-ran.sh` requires a test marker newer than relevant source
  changes for Stop and SubagentStop, allows completion when no source changed,
  and bounds hook-induced continuations. The monitored source envelope is
  `build.sbt`, `project/**`, `modules/**`, `tests/**`, `datasets/**`,
  `infra/**`, `experiments/**`, and root `src/**`, so a change to a build-policy
  test source under `src/test/**` or `src/contract/**` also requires a fresh
  marker. The hook enumerates candidates with
  `git ls-files --cached --others --exclude-standard`, so `.gitignore` is
  authoritative for the exclusion: generated build state such as `target/`,
  `.bsp/`, `.metals/`, `.bloop/`, and `.scala-build/`, plus the gitignored test
  markers and gate-state files, never counts as a source change, while a new
  untracked source file still does. Exhaustion records a failure marker; it
  never forges a pass.
- `validate-agent-files.sh` validates JSON, frontmatter, explicit tools, unique
  names, the reviewer fence, dual-path parity, executable hooks, command
  back-references, and the workspace-settings discovery suppression.

Hook execution and effective enforcement are **UNVERIFIED** until the
post-ratification probes. A hook is executable policy, not evidence of a
successful probe.

### Known limits of the guard

`guard-dangerous.sh` is executable policy over a defined command and payload
envelope. It is **not a sandbox**. Inside the envelope it is enforced:
enumerated mutation tools with a readable file path, the shell-write grammar the
guard recognizes, statically readable `git checkout`/`git restore` targets, and
the patch mechanisms it denies outright because their targets cannot be read.
Outside that envelope the guard is silent by construction, and silence is not
permission:

- **Inline interpreter writes are not parsed.** `python3 -c`, `node -e`,
  `bash -c` with heredocs, `perl -e`, and equivalents can write any path the
  process can reach, and the guard sees only the command string it does not
  model.
- **Self-resolving commands are outside the envelope.** Variables, `eval`,
  `find -exec`, generated or downloaded patch files, nested shells, and scripts
  that compute their own targets defeat static matching by construction. The
  guard reads command text, not the syscalls that follow.

Those cases remain prompt-level ownership obligations plus human review. The
guard's denial text describes what was matched and why; it does not claim that
protected paths are unreachable, and no reader may treat a passing command as a
proof of ownership. Only an OS-level or container boundary — read-only mounts, a
sandboxed user, a filesystem ACL, or an equivalent kernel-enforced control —
actually closes the remaining class. Adopting one is a separate ratifiable
decision, not a guard edit.

## MCP policy

`.mcp.json` is declarative and **not activated**. It defines four least-privilege
servers:

- read-only GitHub repository, issue, and pull-request inspection,
- read-only AWS API inspection,
- Terraform provider and resource documentation,
- AWS documentation lookup.

No server receives unrestricted cloud-write capability. Secret values are never
stored; environment entries use placeholders. Every server's trust boundary is
documented in the file. Installation, activation, and token provision require a
separate human-authorized step.

## Proposed authority-matrix entries for ratification

1. `factory-engineer` owns both `.claude/**` and `.github/**` control-plane path
   sets, with the atomic-update and parity rules above.
2. Phase 1 creates `docs/agent-runs/README.md` as a one-time bootstrap
   exception, not ongoing `factory-engineer` ownership; after ratification,
   `documentation-engineer` owns updates to the guide only while the evidence
   and human decisions remain human-owned.
3. `project/Dependencies.scala` is owned by `dependency-updater` for version
   values; `build-engineer` owns all other `project/**` files and routes
   dependency additions to `dependency-updater`.
4. `docs/deployments/**` is owned by `deploy-engineer` and excluded from the
   general `documentation-engineer` grant.
5. `docs/dependencies/**` is owned by `dependency-updater` and excluded from the
   general `documentation-engineer` grant.
6. `.github/workflows/**` belongs to `infra-engineer`; the other `.github/**`
   control-plane paths belong to `factory-engineer`.
7. `test-engineer` owns `tests/**`; module owners retain their own
   `modules/*/src/test/**`. Additional designated test trees require a ratified
   ownership amendment.
8. `.vscode/settings.json` is owned by `factory-engineer` as a control-plane
   artifact holding project control-plane keys only, currently the
   `.claude/agents` discovery suppression. It carries no personal preferences,
   secrets, or per-user paths. It is in `guard-dangerous.sh` rule 6's
   constitutional path list, so a non-owner role is denied at write time, and it
   is asserted by `validate-agent-files.sh` so drift fails validation.
9. Build-definition paths (`build.sbt`, `project/**` except
   `project/Dependencies.scala` version values, `.scalafmt.conf`) are a path
   class that overrides any tree-based grant, including `docs/**`.
10. Root build-policy test sources `src/test/**` and `src/contract/**` are
    owned by `build-engineer` as build-policy assertions and are explicitly
    outside `test-engineer`'s `tests/**` grant; any other root `src/**` path,
    including production `src/main/**`, is unassigned until a further ratified
    amendment. The gitignored test markers `.github/.last-test-run` and
    `.claude/.last-test-run` are generated, non-authoritative state that
    `build-engineer`'s `markTestRun` may write without implying any other
    authority over `.github/**` or `.claude/**`.

## Enforcement status

| Control | Status |
|---|---|
| Static JSON, shell syntax, frontmatter, parity audits | Verified by Phase 1 validation commands |
| Hook executable bits | Verified by Phase 1 validation commands |
| Live hook enforcement on host and subagent tool calls | **UNVERIFIED** |
| Role attribution for the constitutional-edit fence (`SCHOLARCHAIN_AGENT_ROLE`, `CLAUDE_AGENT_NAME`, `COPILOT_AGENT_NAME`, or `--role`) | **UNVERIFIED** |
| Build-definition path-class fence (guard rule 7) | Behavior verified by the repair-02 acceptance tests against both path sets; live runtime attribution **UNVERIFIED** |
| Workspace-settings constitutional fence (guard rule 6) | Behavior verified by the repair-02 addendum-01 acceptance tests against both path sets; live runtime attribution **UNVERIFIED** |
| Static restore/patch denial (guard rule 8) | Behavior verified by the repair-02 addendum-01 acceptance tests against both path sets; live runtime attribution **UNVERIFIED** |
| Inline interpreter writes and self-resolving commands | **Outside the guard envelope** by design; prompt-level ownership plus human review, with no structural control |
| Effective tool fences in the runtime | **UNVERIFIED** |
| Subagent-to-subagent invocation denial | **UNVERIFIED** |
| Resolved model identity equals `deepseek-flash` | **UNVERIFIED** |
| MCP server behavior and trust boundaries | **UNVERIFIED**; not activated |
| Workspace-settings discovery suppression | Asserted by `validate-agent-files.sh` (fails on drift); single-registry effect is a human-observed runtime fact, not agent-testable |

No constitutional change is effective before human ratification and a session
restart. This document is constitutional.
