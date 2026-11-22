# ScholarChain

ScholarChain is a Scala 3 research-software system that turns bibliographic
datasets into an evidence-backed coauthorship graph and a Graph-RAG query
workflow. The required stack is Scala 3, Hadoop MapReduce on Amazon EMR,
Apache Spark on Amazon EMR, Amazon Neptune, Amazon DynamoDB, Amazon S3,
Amazon S3 Vectors, optional OpenSearch, Amazon Bedrock, ECS Fargate, and
Terraform.

This file is shared project memory. Role authority, one-writer ownership, and
routing live in @docs/agents.md. The matrix there is authoritative; do not infer
permission from this summary. The map is imported here:

@docs/agents.md

## Model policy

Every role binds exactly `deepseek-flash` (DeepSeek V4.1 Flash). Model arrays,
Auto, aliases, fallbacks, and a second model family are forbidden. If the model
is unavailable, stop and escalate to the human architect. Review runs in a
separate session with a separate role and context, but it uses the same model
family; that is not cross-model validation, and shared blind spots must be
disclosed.

## Module dependency boundaries and version compatibility

The sbt build is a **cross-build**, not a single-Scala build. Its module graph is
one-way and acyclic: a production module may depend only on the modules listed
for it, and only when they can share a binary Scala version. Cycles are
forbidden.

| Module | Directory (authority) | sbt project (Phase 2) | Scala versions | May depend on |
|---|---|---|---|---|
| `core` | `modules/core/**` | `core` | 3.3.x and 2.12.x | Nothing inside ScholarChain |
| `hadoop` | `modules/hadoop/**` | `hadoop` | 3.3.x | `core` |
| `entity-resolution` | `modules/entity-resolution/**` | `entityResolution` | 3.3.x and 2.12.x | `core` |
| `spark` | `modules/spark/**` | `sparkAnalytics` | 2.12.21 only | `core`, `entity-resolution` |
| `storage` | `modules/storage/**` | `storage` | 3.3.x | `core` |
| `rag` | `modules/rag/**` | `rag` | 3.3.x | `core`, `storage` |
| `services` | `modules/services/**` | `services` | 3.3.x | `core`, `rag`, `storage` |
| `tests` | `tests/**` | test scope | 3.3.x | All production modules **except `sparkAnalytics`**, test scope only |

`core` and `entityResolution` compile for **both** Scala 3.3.x and Scala 2.12.x,
because `sparkAnalytics` is Scala 2.12 only and depends on them.
`sparkAnalytics` is fixed to Scala **2.12.21**; Spark 3.5.8 publishes no Scala 3
artifacts. `hadoop`, `storage`, `rag`, `services`, and `tests` remain Scala
3.3.x.

**Source-compatibility law.** Source in a cross-built module must compile under
both compilers: it uses no Scala 3-only construct (`enum`, `given`/`using`,
union or intersection types, `*` varargs, `extension` methods) and no Scala
2-only construct (for example procedure syntax, `do`/`while`, or existential
types). Every library a cross-built module uses must publish for both binary
versions. A cross-built module meets the definition of done only when it
compiles and tests under both compilers.

**Binary-version boundary law.** A Scala 3 module must never depend on a Scala
2.12-only module, and a Scala 2.12 module must never depend on a Scala 3-only
module. `sparkAnalytics` must not depend on `services`, `rag`, or `storage`.
Shared code belongs in a cross-built module and must satisfy the
source-compatibility law.

`spark` must not depend on `services`. `services` must not import Hadoop or Spark
job internals. `core` must not import AWS SDK clients, service routes, or
distributed execution code. `datasets/**`, `infra/**`, and `experiments/**` are
not production sbt modules and must not be imported by production code.

**Tests/Spark edge exception.** `tests` stays on Scala 3.3.x and depends on
`services`, which is Scala 3-only, so `tests` cannot be cross-built to Scala
2.12; Scala 3 and Scala 2.12 artifacts are binary incompatible and cannot share
one test classpath. `tests` therefore depends on all production modules
**except `sparkAnalytics`**. Spark graph assertions live in
`modules/spark/src/test/scala/**`, owned by `spark-engineer`, and run under Scala
2.12.21.

The Phase 2 build-engineer must reconcile the authority paths
`modules/entity-resolution/**` and `modules/spark/**` with the sbt project names
`entityResolution` and `sparkAnalytics` without changing artifact ownership.

## One owner per artifact

Every artifact class has exactly one creating and owning agent, recorded in
`docs/agents.md`. An agent asked to edit another owner's artifact must decline,
name the correct owner, and return the request to the top-level orchestrator.
Subagents never invoke one another. All routing passes through the orchestrator.

## Control model

- The main Claude Code session is the orchestrator. It routes work orders to the owning subagent and
  never does a specialist's work itself.
- **One fresh orchestrator session per phase.** A phase starts in a new session (or after `/clear`),
  from the ratified repository state, so stale conversation context never carries into the next phase.
- A subagent that cannot finish returns `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER` and
  `BLOCKED-ON EVIDENCE`. The orchestrator routes that report to the named owner; the blocked agent is
  re-run in a fresh context after the repair is validated.

Reviewers are read-only. `code-reviewer` exposes no write, edit, execute,
terminal, MCP, or delegation tool in either control-plane path set.

## Definition of done

`sbt check` is the repository definition of done. A source-changing agent must
run it, or the Phase-appropriate approved subset, before reporting completion.
Phase 1 uses isolated completion-marker fixtures because the Scala toolchain is
installed in Phase 2. Infrastructure changes additionally require:

- `terraform fmt -check`
- `terraform validate`
- `terraform plan` reviewed by a human; `terraform apply` and
  `terraform destroy` remain denied to every agent.

## Behavior, tests, and provenance

- Every behavior change requires a feature test that fails before the change and
  passes after it.
- Every data transformation records its input snapshot, checksum, license,
  source, transformation code, and output location.
- Every runtime or performance claim records the exact command, environment,
  scale, raw output, and timestamp. Self-reported model behavior is not
  evidence.
- Never invent results. Failed and incomplete runs are preserved.

## Security invariants

- Secrets come only from AWS Secrets Manager or approved local placeholders.
  Never commit credential values, private keys, or populated `.env` files.
- All AWS infrastructure is created and changed through Terraform held in
  `infra/terraform/**`. Direct AWS console mutation is forbidden as an
  implementation path.
- Deployment executes only approved, source-controlled scripts in approved
  environments after an explicit human gate.
- Images use immutable Git SHA tags. No mutable `latest` deployment tag.
- Destructive AWS, S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR
  operations are blocked by executable hooks, not by convention.

## Control plane

The active runtime is `.github/**` (VS Code Copilot). The assignment-faithful
mirror is `.claude/**`. `factory-engineer` is the sole writer of both. Any role
body change updates both path sets in one work order; `validate-agent-files.sh`
enforces role-name parity and normalized body parity, with the ratified
`factory-engineer` seed as a documented exception.

No constitutional change is effective before human ratification and a session
restart. This file is constitutional.
