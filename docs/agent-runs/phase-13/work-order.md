# Phase 13 work order — reproducible build, deployment, and experiment automation

> **STATUS: DRAFT for human approval.** Drafted 2026-11-20 from `README.md` §"Phase 13" (lines
> 1873–1955) and the scope the human architect agreed in session on 2026-11-20. Nothing in this
> document is evidence that a script ran. Each item becomes DONE only with recorded output.

## 0. Context and the deadline

- Phase 12 is accepted with conditions (`phase-12/human-gate.md`, accepted commit `1e435737…`).
- About six days remain to submission. Supervisor ruling 3 (`phase-12/work-order.md` §0.2) fixes the
  order: live service with verified endpoints, then the pipeline on real DBLP data, then a
  demonstration of the functionality, and only then experiments.
- So this phase **prioritises** the scripts that ruling depends on, and **records** the rest as
  deviations rather than leaving them silently missing.

## 1. Baseline — what exists at the start of Phase 13

| # | README script | Repository path | State at baseline |
|---|---|---|---|
| 1 | `check.sh` | `scripts/build/check.sh` | Runs the sbt gate and writes the test markers. **No Terraform step** (0 occurrences), the gap recorded in `phase-12/work-order.md` §3 |
| 2 | `package.sh` | — | **Missing.** No Hadoop/Spark job jars exist; the image is built from the runtime classpath (`HANDOFF.md` decision 4) |
| 3 | `plan.sh` | `scripts/deploy/plan.sh` | Saves the plan and prints `PLAN_SHA256` |
| 4 | `deploy.sh` | `scripts/deploy/deploy.sh` | `--approve` gate and plan-checksum handling present |
| 5 | `smoke-test.sh` | `scripts/smoke/smoke-test.sh` | **Infrastructure only** (for example DynamoDB `TableStatus`). No HTTP, query, or evidence check |
| 6 | `run-bounded-pipeline.sh` | `scripts/reproduce/run-bounded-pipeline.sh` | **EMR only**, and blocked because no job jars exist |
| 7 | `run-experiment.sh` | — | **Missing** |
| 8 | `archive-evidence.sh` | — | **Missing** |
| 9 | `cleanup.sh` | `scripts/cleanup/cleanup.sh` | Present |
| — | `rollback.sh` (Phase 12) | `scripts/deploy/rollback.sh` | Present |

Paths stay under the existing `scripts/<area>/` layout. The README allows "or equivalent commands",
and moving scripts would break the paths that Phase 12 evidence cites.

## 2. Scope — in priority order

### P0-1. `scripts/smoke/smoke-test.sh` — HTTP checks against the live service

This closes Phase 13 gate item 4 and is also the Phase 14 endpoint proof. The routes are taken from
`modules/services/.../http/Router.scala`:

| Check | Request | Pass condition |
|---|---|---|
| Liveness | `GET /healthz` | 200 |
| Readiness | `GET /readyz` | 200 |
| Bounded query | `POST /v1/query` with `Authorization: Bearer $SCHOLARCHAIN_API_TOKEN` and `Idempotency-Key` | 2xx with a job or result id |
| Result | `GET /v1/jobs/<id>/result` (bounded poll) | 200 |
| Evidence | `GET /v1/evidence/<id>` for one returned claim | 200 |
| Idempotency | Repeat the same query with the same `Idempotency-Key` | Response carries `Idempotency-Replayed: true` |
| Error path | `POST /v1/query` with no bearer token | 401, or the documented rejection status |

Additional requirements:
- New flags `--base-url` and `--http-only`. The existing infrastructure checks stay and remain the default.
- The token is read from the environment and is **never printed**.
- Every request has `--max-time`, and the result poll has a bounded number of attempts.
- Each check prints one `SMOKE <name> status=PASS|FAIL http=<code>` line, and the script ends
  `SMOKE_EXIT=<n>`.

**Honest limit:** while the service runs `SCHOLARCHAIN_RUNTIME=local` it binds no graph store, so
query, result and evidence prove the HTTP contract only, not Graph-RAG. A Graph-RAG claim requires
the same script to pass against `runtime=aws` after the Phase 15 data load.

### P0-2. `scripts/build/check.sh` — add a Terraform step

- Run `terraform -chdir=infra/terraform fmt -check -recursive` and `terraform -chdir=infra/terraform validate`.
- Use `init -backend=false` when no provider cache exists. This needs no AWS credentials.
- Any failure makes the gate exit non-zero, and the marker records a FAIL.
- `bash -n` on every `scripts/**/*.sh`, if not already covered.

### P0-3. Local bounded pipeline — `scripts/reproduce/run-local-pipeline.sh`

- Wrap the three commands already proven in Phases 4–6, recorded in `phase-04/validation.txt`,
  `phase-06/preconditions/raw/er-widened-run-002.log` and `target/phase-06-spark/s12-local-*/run.txt`:
  1. `hadoop/Test/runMain dev.scholarchain.hadoop.cli.LocalPipelineMain`
  2. `entityResolution/runMain dev.scholarchain.entityresolution.cli.EntityResolutionMain`
  3. `++2.12.21 sparkAnalytics/Test/runMain dev.scholarchain.spark.cli.SparkAnalyticsMain`
- Inputs: a DBLP slice from `phase-15/real-data-slices.md`, plus the existing small external samples.
- Record the input SHA-256, run id, start/end UTC per stage, exit codes, peak RSS, output paths and
  the raw logs. This gives the execution times ruling 1 requires for both sizes.
- **No AWS calls.** Uploading outputs to S3 stays a separate step for the human operator.
- This is the **declared substitute for EMR** (§4 D-1). `run-bounded-pipeline.sh` is kept unchanged.

### P1-4. `scripts/archive-evidence.sh`

- Copy into `evidence/<UTC>-<shortsha>/` (git-ignored) or an approved S3 prefix:
  - the gate markers;
  - plan files and `PLAN_SHA256` lines;
  - image tag and digest;
  - pipeline run logs and manifests;
  - smoke output.
- Write a `MANIFEST.sha256` over everything copied.
- No AWS calls unless `--s3-prefix` is given. A metric export is optional and read-only.

## 3. Requirements for every script (README "Automation requirements")

- `set -euo pipefail`; no interactive prompts in agent-run scripts.
- No secrets in source or output. Tokens come from the environment and are never echoed.
- Timeouts on every cloud or HTTP call. Retries only for idempotent reads.
- Greppable step markers and an explicit final exit-code line.
- Must run from a clean checkout once the documented prerequisites are installed (JDK 17 path, sbt,
  terraform `~> 1.17.2`, AWS CLI v2).

## 4. Deviations to record, not silently omit

| ID | README item | Decision | Reason |
|---|---|---|---|
| D-1 | `package.sh` building Hadoop/Spark artifacts; EMR pipeline execution | **Deferred.** The local runner (P0-3) is the pipeline path | No `sbt-assembly`, and each build change costs a gate. The EMR cluster is not applied (Phase 12 gate condition 1) |
| D-2 | `package.sh` building images | Record the existing manual image build (`HANDOFF.md` decision 4) as the documented command; no new script | The image already exists with an immutable SHA tag (`:9993288`) |
| D-3 | `run-experiment.sh` | **Minimal or deferred.** Decide after Phase 15 shows whether any elasticity experiment fits the budget | Ruling 3 puts experiments last; the $25 ceiling |
| D-4 | Optional GitHub Actions | Not built | Optional in the README; scripts remain the interface |
| D-5 | `deploy.sh` used for the Phase 12/14 applies | Applies so far were manual `terraform apply` runs (`phase-12/human-gate.md` §3) | Recorded fact; later applies should go through `plan.sh` / `deploy.sh` |

## 5. Ownership

`infra-engineer` owns `scripts/**` (`docs/agents.md`). The human runs every AWS-mutating command. Agents
may run `check.sh`, `bash -n`, the local pipeline, and read-only smoke checks.

## 6. Verification and gate

| README gate item | How it will be shown | Planned status |
|---|---|---|
| A clean checkout runs all non-cloud validation through one script | `scripts/build/check.sh` from a fresh clone, raw output recorded | **Met 2026-11-22** at `8c2fc31`: PASS, 1,978 tests (`fresh-clone-gate-evidence.md`) |
| Terraform planning reproducible; plan checksum archived | `plan.sh` output plus `archive-evidence.sh` copy | P1-4 |
| Deployment cannot proceed without human approval | `deploy.sh` without `--approve` → refused, output recorded | **Recorded 2026-11-22**: `DEPLOY_EXIT=2` (`deploy-refusal-evidence.md`) |
| Smoke tests exercise a real bounded collaboration query | `smoke-test.sh --http-only` against the live service | P0-1; real only after `runtime=aws` |
| Same scripts used in README reproduction and the final demo | README and demo script cite these paths | Phase 17 |

Every new script gets `bash -n`, a recorded run (or a recorded refusal), and the full `check.sh` gate
before commit.

## 7. Approval

- [x] Human architect approved this scope and the deviations in §4 in session on 2026-11-20 ("Approve, start smoke").
  Initials: ____ (to be added by the human)
