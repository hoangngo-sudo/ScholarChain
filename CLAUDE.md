# ScholarChain

ScholarChain is a Scala 3 research-software system that turns bibliographic
datasets into an evidence-backed coauthorship graph and a Graph-RAG query
workflow. The required stack is Scala 3, Hadoop MapReduce on Amazon EMR,
Apache Spark on Amazon EMR, Amazon Neptune, Amazon DynamoDB, Amazon S3,
Amazon S3 Vectors, optional OpenSearch, Amazon Bedrock, ECS Fargate, and
Terraform.

This file is shared project memory. Role authority, one-writer ownership, and
routing live in @docs/agents.md. The matrix there is authoritative; do not infer
permission from this summary.

## Model policy

Every role binds exactly `deepseek-flash` (DeepSeek V4.1 Flash). Model arrays,
Auto, aliases, fallbacks, and a second model family are forbidden. If the model
is unavailable, stop and escalate to the human architect. Review runs in a
separate session with a separate role and context, but it uses the same model
family; that is not cross-model validation, and shared blind spots must be
disclosed.

## Module dependency boundaries

The sbt build is a one-way dependency graph. Cycles are forbidden. A production
module may depend only on the modules listed for it.

| Module | Directory (authority) | sbt project (Phase 2) | May depend on |
|---|---|---|---|
| `core` | `modules/core/**` | `core` | Nothing inside ScholarChain |
| `hadoop` | `modules/hadoop/**` | `hadoop` | `core` |
| `entity-resolution` | `modules/entity-resolution/**` | `entityResolution` | `core` |
| `spark` | `modules/spark/**` | `sparkAnalytics` | `core`, `entity-resolution` |
| `storage` | `modules/storage/**` | `storage` | `core` |
| `rag` | `modules/rag/**` | `rag` | `core`, `storage` |
| `services` | `modules/services/**` | `services` | `core`, `rag`, `storage` |
| `tests` | `tests/**` | test scope | All production modules, test scope only |

`spark` must not depend on `services`. `services` must not import Hadoop or Spark
job internals. `core` must not import AWS SDK clients, service routes, or
distributed execution code. `datasets/**`, `infra/**`, and `experiments/**` are
not production sbt modules and must not be imported by production code.

The Phase 2 build-engineer must reconcile the authority paths
`modules/entity-resolution/**` and `modules/spark/**` with the sbt project names
`entityResolution` and `sparkAnalytics` without changing artifact ownership.

## One owner per artifact

Every artifact class has exactly one creating and owning agent, recorded in
`docs/agents.md`. An agent asked to edit another owner's artifact must decline,
name the correct owner, and return the request to the top-level orchestrator.
Subagents never invoke one another. All routing passes through the orchestrator.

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
