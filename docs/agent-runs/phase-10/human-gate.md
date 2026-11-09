# Phase 10 human gate — RESTful microservices

**HUMAN DECISION RECORDED: APPROVE WITH CONDITIONS.** Sections §1–§5 and §7–§9 are
agent-assembled factual records. Section §6 is the human architect's decision as provided on
2026-11-09. The signature and date shown were set outside this drafting step; the orchestrator did
not fill or infer them. The accepted commit hash is intentionally blank until the implementation
commit exists and the human records it.

Date prepared: 2026-11-09. Phase 9 is accepted at `948a473` (record `ce6dfe7`). Phase 10 was
implemented locally and **has not been pushed**; `origin/master` remains `ce6dfe7`.

---

## 1. Evidence

| Item | Value |
|---|---|
| Work order | `work-order.md` |
| Decisions | `decisions.md` |
| Status | `status.md` |
| Review findings | `review-findings.md` — REQUEST CHANGES, verdict on the first implementation |
| Review response / repairs | `review-response.md` |
| Focused tests after repairs | `raw/focused-tests-after-repair.txt` — 59 unit + 5 contract, exit 0 |
| Failed gate run 01 | `raw/gate-run-01-failed-excerpt.txt` — compile failure, preserved, superseded |
| Abandoned gate run 02 | `raw/gate-run-02-abandoned.txt` — stopped after a review repair changed the tree; not a pass |
| Final gate run 03 | `raw/gate-command-output.txt` — **exit 0, 0 errors, PASS** |
| Git-size audit | `git-size-audit.md` |
| AWS dependency register | `status.md` and `work-order.md` §10 |

## 2. Final gate result

Quoted from `raw/gate-command-output.txt`; the full 50 MB log is not committed.

| Field | Value |
|---|---|
| Command | `bash scripts/build/check.sh` |
| Completed | `2026-11-09T16:02:12.541Z` |
| Exit code | **0** |
| `[error]` lines | **0** |
| Marker | `status=PASS`, `recorded_at=2026-11-09T16:02:12.541Z` |
| Freshness | **0** tracked files newer than the marker (excluding `target/`) |
| `services/Test` | **59 passed**, 0 failed, 0 errors (14 suites) |
| `services/Contract` | **5 passed**, 0 failed, 0 errors (1 suite) |
| Spark block | **332 passed**, 0 failed, 0 errors |
| Full log | 50,418,133 bytes; SHA-256 `dc3d39c3f9c2c16514b7ade21d058fbb04df88b25c0eb70db994df27b49c9805` |

Verbatim footer:

```text
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.github/.last-test-run
scripts/build/check.sh: recorded /home/mngo/projects/ScholarChain/.claude/.last-test-run
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-09T16:02:12.541Z)
GATE3_EXIT=0
```

## 3. Delivered surface

| Method | Path | Role | Auth | Success |
|---|---|---|---|---|
| POST | `/v1/query` | query | bearer | `200` / `202` |
| GET | `/v1/jobs/{jobId}` | jobs | bearer | `200` |
| GET | `/v1/jobs/{jobId}/result` | jobs | bearer | `200` / `409` |
| GET | `/v1/evidence/{evidenceId}` | evidence | bearer | `200` |
| GET | `/v1/graph/nodes/{nodeId}` | graph | bearer | `200` |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | graph | bearer | `200` |
| GET | `/v1/explain/{queryId}` | explain | bearer | `200` |
| GET | `/healthz` | ops | none | `200` |
| GET | `/readyz` | ops | none | `200` / `503` |
| GET | `/metrics` | ops | none | `200` when enabled, else `404` |

The router is transport-neutral; the deployable adapter is the JDK HTTP server (`decisions.md` D1).
No new dependency and no version-ledger change. Routes call the real Phase 9
`CollaborationWorkflow` through `WorkflowGateway`; no retrieval, graph or synthesis algorithm is
copied into the service layer.

## 4. Gate criteria

| Criterion | Status |
|---|---|
| Routes do not embed retrieval algorithms | Satisfied by construction; reviewed |
| Error responses include trace ids | Satisfied; covered by tests |
| Health checks expose no secrets | Satisfied; covered by tests |
| Request/response examples match contract tests | Satisfied by a live shape test |
| End-to-end API test reaches an evidence-backed answer | `LifecycleApiSpec` over the real workflow |
| `sbt check` | **PASS** — exit 0, 0 errors, marker fresh |

## 5. Review and repairs

The first read-only review returned **REQUEST CHANGES** (one blocking, six major, nine minor, eight
nits). Every blocking and major finding was repaired. A second read-only review returned
**APPROVE WITH CONDITIONS**: it closed B1 and every major finding and named seven minor findings
(N1–N7). Those were repaired, focused tests were rerun (**59 unit + 5 contract = 64 passed**), and
the tree was frozen for the final gate. Full detail is in `review-findings.md` and
`review-response.md`. The reviewer ran no tests and no gate; its verdict is a static reading.

## 6. Human decision

| Field | Value |
|---|---|
| Decision | **APPROVE WITH CONDITIONS** |
| Signature | MN |
| Date | 11/09/26 |
| Accepted commit hash | *to be recorded by the human after reviewing the Phase 10 implementation commit* |

### Conditions

1. **Local acceptance only.** Phase 10 is approved based on its local implementation and
   verification. The final gate passed with exit code 0, zero errors, 59 service tests, 5 contract
   tests, and 332 Spark tests.
2. **Production security remains pending.** TLS termination, secure service-to-service
   authentication, and deployment configurations must be reviewed before exposing APIs on AWS.
3. **Known limitations are acknowledged.** Graph neighborhood depth is limited to one hop, and the
   current service runtime uses local fixtures rather than live project datasets. These limitations
   must remain documented until addressed.
4. **Concurrency and scaling require cloud validation.** Local tests do not establish that the
   microservices scale independently or behave correctly under production concurrency and
   infrastructure failures.
5. **AWS integration remains incomplete.** Real Neptune, S3 Vectors, and Bedrock integrations,
   row-level data ingestion, and the outstanding architecture decisions must be resolved before the
   relevant cloud deployment and ingestion tests.
6. **The live vector requirement remains pending.** Ingestion of at least 10,000 vectors into AWS
   remains PENDING — NOT SATISFIED. This approval does not waive that requirement.
7. **Review findings remain traceable.** The blocking and major defects were repaired. The
   subsequent minor repairs were locally tested, but no additional independent review of those
   final changes is claimed.
8. **No cloud deployment authorization.** This decision permits continued local development. It
   does not authorize Terraform apply, AWS resource provisioning, deployment, or cloud spending.

### Notes / Rationale

I reviewed the Phase 10 implementation and its verification evidence. The project now exposes the
existing Phase 9 collaboration-analysis workflow through RESTful APIs with authentication, input
validation, bounded execution, error handling, and supporting tests.

The final verification passed, and the major review findings were addressed. I consider the
remaining documented limitations acceptable for continued local development, provided they are
tracked and resolved before production deployment where necessary.

I approve Phase 10 with the conditions above.

**The decision, conditions, notes, signature and date above are the human architect's. The
accepted commit hash is not set; no commit hash may be recorded here until the human accepts the
Phase 10 implementation commit.**

## 7. Open risks and limitations

- The JDK HTTP adapter is not a production edge server. TLS must terminate at the deployment front
  end; the bearer token must not cross an untrusted network.
- `depth` is fixed at 1 by the current bounded graph template; `depth > 1` is `422`.
- The local runtime is a bounded fixture, not a dataset reading.
- Shared Phase 9 stores are read-only by inspection except the audit sink, which is synchronised;
  this is a documented assumption, not a runtime-verified guarantee.
- Explain on an incomplete async job returns `404`; the job endpoint returns
  `409 JOB_NOT_FINISHED`.

## 8. AWS readiness carried forward

| Dependency | State |
|---|---|
| Real Neptune runtime | **OPEN** |
| Real S3 Vectors runtime | **OPEN** |
| Real embedding model (Bedrock) | **OPEN** |
| Phase 6 Parquet → row-level ingestion | **OPEN** |
| S3 bucket architecture | **OPEN — human decision** |
| `DERIVED_FROM` target model | **OPEN — human decision** |
| ≥ 10,000 live vectors | **PENDING — NOT SATISFIED** |

No AWS infrastructure was provisioned and no live AWS call was made.

## 9. What was not done

- No push, amend, reset, rebase or history rewrite.
- No commit. The accepted Phase 9 hashes are untouched.
- No deployment, image, ECS service or Terraform change.
- The human decision and the accepted commit hash are left blank for the human.
