# Phase 7 work order — storage adapters and loading

Status: **PREPARED** by the orchestrator, 2026-11-04. This is **not** a
ratification record and records no human decision.

**No Phase 7 gate exists.** Unlike Phase 6, this phase has no
`preconditions/human-gate.md`, no review-findings precondition pass, and no
signed decisions document. Phase 6 needed one because Phase 5 left eleven
findings; Phase 7 inherits Phase 6's residual obligations instead. Whether that
is sufficient is a human decision, recorded below as **H0**, and no order after
S0 should start before it is answered.

Baseline: HEAD `fa091e3` ("docs(phase-06): remove a stale 'nothing committed'
bullet from the gate"). Phase 6 is RATIFIED (11/4/26, initials MN, accepting
`137fd115da208d2b07291f116875c6260197f0a9`).

## Authority

- Assignment: `README.md` "Phase 7: implement storage adapters and loading"
  (lines 1350-1433), including its five adapters, five required vector indexes,
  its required tests and its gate.
- Ownership (`docs/agents.md` matrix, row `storage-engineer`):
  - `storage-engineer` owns `modules/storage/**` — loaders and adapters for S3,
    Neptune, DynamoDB, S3 Vectors and optional OpenSearch. Its own gate is
    "contract tests; bounded load test".
  - `build-engineer` owns `build.sbt`, `project/**` except
    `project/Dependencies.scala`, and the root build-policy sources.
  - `dependency-updater` owns version **values** in `project/Dependencies.scala`.
  - `infra-engineer` owns `infra/terraform/**`. No Phase 7 order may edit it, and
    Phase 7 creates **no** infrastructure.
  - `code-reviewer` is read-only in this phase.
- Constitution: `CLAUDE.md` — one writer per artifact, provenance, definition of
  done (`sbt check`), no self-ratification, destructive AWS operations blocked by
  hooks rather than convention.

## What Phase 7 already has (verified, not assumed)

- `modules/storage` exists as an **empty skeleton**: three `.gitkeep` files under
  `src/{main,test,contract}/scala`.
- `storage` **already depends on the AWS SDK**, pinned and confined:
  `software.amazon.awssdk` `s3`, `dynamodb`, `neptunedata`, `s3vectors` at
  `Dependencies.awsSdk = "2.57.3"`, declared in `build.sbt` on `storage` only,
  under the comment *"AWS SDK is confined to this module and its dependents.
  `core` must never gain an AWS SDK dependency."*
- `storage` is Scala 3.3.x only and `.dependsOn(core)`. It must not depend on
  `sparkAnalytics` (Scala 2.12, binary-incompatible) and must never import Spark.
- Phase 6 output is available: `target/phase-06-spark/s12-local-007` with 18
  Parquet tables (72 part files), four CSV load manifests, and **674** rows
  across them, every `loadState` `not-loaded`.

**So the AWS SDK is not the blocker it looks like.** The one genuine dependency
gap is recorded as **D1** below.

## Decisions that must be settled before any adapter is written

**D1 — how the loaders read the Phase 6 output.**

No Parquet artifact is declared anywhere in `build.sbt` or
`Dependencies.scala`. `storage` cannot use Spark. Three viable paths, and the
choice changes the dependency ledger and the loader design:

1. **CSV manifest handoff.** The four load manifests are already CSV on disk at
   `s12-local-007/export/manifests/<target>/`. Neptune's bulk loader reads CSV
   **from S3 itself**, so the graph path may need no reader at all. Requires
   confirming that every adapter that needs rows gets them without Parquet.
2. **`parquet-hadoop` on `storage`.** Adds `parquet-hadoop` (+ its
   `hadoop-client` surface) to a Scala 3 module. Must go through
   `dependency-updater` and the version ledger, and the `hadoop` version is
   currently `Provided` for the `hadoop` module only — so this is not a
   one-line addition.
3. **A new explicit interchange format** written by the Phase 6 exporter. Costs
   a Phase 6 amendment, which is a ratified-phase change and needs H0's cover.

Recommendation: **option 1** first, because it needs no dependency change and
because the manifests were persisted in Phase 6 precisely so a loader could read
them. Do not choose option 2 until option 1 is shown insufficient.

**D2 — the AWS boundary.**

The phase gate requires *"AWS integration tests are bounded and separately
enabled"*. The standing instruction is **do not provision AWS resources**. So
the realistic delivery is: adapters, ports, local fakes, contract tests and the
bounded integration suite **written but gated and never run**. The human should
say whether that is Phase 7 "done" or a staged delivery, because otherwise
"Phase 7 complete" will quietly mean less than the gate text says.

**D3 — OpenSearch is optional.**

The assignment makes OpenSearch conditional on hybrid retrieval or a measured hot
tier. Neither exists yet. The expected outcome is an explicit non-implementation
with a stated reason, not silence.

## Inherited obligations from Phase 6

These are live and must be carried or explicitly closed by a Phase 7 order that
owns the relevant artifact.

| Obligation | State entering Phase 7 | Who could close it |
|---|---|---|
| **E7** — `ResearcherMetrics` / `ConnectedComponents` expose no `release()` | Open | Not Phase 7; needs `spark-engineer` in `modules/spark` |
| **M3 `per-work-self-join-disclosure`** | Open — cap bounds the quadratic, does not remove it | Not Phase 7 |
| **M3 `bounded-evidence-top-k`** | `APPLIED, NOT EXERCISED` | Needs a corpus exceeding `k = 8` |
| **M3 `giant-team-cap`** | `APPLIED, NOT EXERCISED` | Needs a corpus with a 50+ author work |
| **n3** — work nodes are per source record (RR4) | Open | Storage must not imply merged works |
| **`work.sourceRecordId` vs `provenance.sourceRecordId`** | Not asserted; export keeps the top-level value | A loader that reconciles them would surface a disagreement |

**Phase 7 must not present any of these as closed.** In particular, a loader that
writes a work node must carry the RR4 wording: one node per source record, no
merge implied.

## Residual risks that bind every order (RR1-RR9)

The nine residual risks from
`docs/agent-runs/phase-06/preconditions/review-findings-code-reviewer.md` remain
in force, and Phase 7 is more exposed to some of them than Phase 6 was, because
it **persists** the data rather than computing over it:

| ID | Binding effect on Phase 7 |
|---|---|
| **RR1** | Every loaded row comes from a 41-file / 238,260 B corpus. No load may be described as loading a snapshot or a corpus scale. Loading is not evidence of scale behaviour. |
| **RR2** | The DBLP input's durable artefact and checksum (`fd93e58a…`) must be carried into the S3 manifest chain, not re-described as complete. |
| **RR3** | Identity coverage figures travel with the loaded identity data. A Neptune or DynamoDB consumer must not read one-sided identifiers as contradiction. |
| **RR4** | **Work nodes are one per source record; zero work merges exist.** A storage schema that names a merged-work key would create the false impression the assignment forbids. |
| **RR5** | `1.0/1.0` is definitional and non-compliant under M2. It must not appear in any store, manifest or loader test as matcher quality. |
| **RR6** | Phase 5 labels are rule-applied, not human-reviewed. No loader may treat them as ground truth. |
| **RR7** | `CONFLICT_RECORDS=26` (multiplicity) and `CONFLICT=673` (value disagreement) must never be summed, averaged or conflated in a store or a manifest. |
| **RR8** | OpenAlex identity-link volume is not accuracy. A cache table must not imply otherwise. |
| **RR9** | The synthetic DBLP fixture must never reach a loader, a test container or a bucket. |

## Orders

| Order | Owner | Scope | Gate |
|---|---|---|---|
| **S0** | orchestrator + human | Answer **H0**, **D1**, **D2**, **D3**; record them in `decisions.md`. No code. | Human answers recorded |
| **S1** | `storage-engineer` | Ports and adapter interfaces for the five targets, plus the config/identifier contracts. No AWS call, no credentials. | `sbt check`; contract tests |
| **S2** | `storage-engineer` | S3 adapter: the six prefixes (raw, curated, graph, semantic-context, reports, logs), versioned keys, run manifests, content hashes, source references. | Contract tests on a local fake |
| **S3** | `storage-engineer` | Neptune adapter: bulk-loader manifests for Researcher, Work, Venue, Institution, Topic and selected context nodes; the eight relationship types; coauthor-edge properties (`jointPublicationCount`, first/last year, window, evidence pointer); idempotent identifiers; parameterized openCypher; **read-only runtime credentials**. | Contract tests; Neptune edge endpoint/evidence validation |
| **S4** | `storage-engineer` | DynamoDB adapter: `RunLedger`, `EntityLinkCache`, `QuerySession`, `EvidenceBundle`, `ArtifactRegistry`; optional `ResearcherMetricCache` only with a stated access pattern; explicit partition/sort keys; conditional writes; TTL only where genuinely disposable. | Contract tests; conditional-write tests |
| **S5** | `storage-engineer` | S3 Vectors adapter: vector-bucket and index abstractions, stable vector keys, compact filterable metadata, **long text in ordinary S3 with only references in vector metadata**; batch writes, retry of transient failures, rejected-vector recording. Five indexes: `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`. | Contract tests; duplicate-key and malformed-metadata tests |
| **S6** | `storage-engineer` | OpenSearch: implement or record a reasoned non-implementation per **D3**. Silence is not acceptable. | Decision recorded |
| **S7** | `storage-engineer` | Local fakes / test containers; serialization round-trip; idempotent reload; missing and malformed metadata; duplicate vector keys. | `sbt check` |
| **S8** | `storage-engineer` | The bounded AWS integration suite, **written and gated behind an explicit profile, not run**. Documents the exact command a human would run to enable it. | Suite present, skipped by default, gated |
| **S9** | `storage-engineer` | Report: schemas, keys, indexes, metadata fields, batch sizes, retry policy, idempotency strategy, service limits **captured from current documentation at the time of writing**, cleanup procedures. | Report present; no invented limits |
| **S10** | `code-reviewer` | Read-only review of the phase. | Review report |
| **S11** | human | Sign `docs/agent-runs/phase-07/human-gate.md`. | Signed |

## Definition of done

`sbt check` is the repository definition of done. Phase 7 additionally requires:

- Every adapter has a port, a fake, and a contract test that runs by default.
- The bounded AWS suite exists and **does not** run by default.
- No credential value appears in any file; credentials come only from AWS Secrets
  Manager or an approved local placeholder.
- No infrastructure is created. Phase 7 writes no Terraform.
- Every service limit quoted in S9 cites current documentation with the date it
  was read. An invented or remembered limit is a defect, not an approximation.
- No destructive operation is implemented. Deletion is Phase 7's explicit
  non-goal and stays denied to every agent.

## Open question the human must answer (H0)

Phase 6 was gated because Phase 5 left eleven unresolved findings. Phase 7
inherits six open obligations and a fully ratified Phase 6, and has no
preconditions pass of its own. **Does Phase 7 need a preconditions gate before S1,
or does the Phase 6 ratification cover it?**

If the answer is "no gate", that should be recorded explicitly, because the
absence of a gate is otherwise indistinguishable from an oversight — and this
phase can create the first writes to real AWS stores.
