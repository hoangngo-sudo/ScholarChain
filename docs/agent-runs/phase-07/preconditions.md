# Phase 7 lightweight preflight (H0)

Status: prepared by the orchestrator, 2026-11-04, in response to the human's H0
instruction. This is **not** a Phase 6-style preconditions review and does not
re-open Phase 6. It answers three questions: what Phase 7 inherits, what data
contracts it must honour, and what AWS safety rules bind it.

Baseline: HEAD `0558fdc`. Phase 6 RATIFIED (2026-11-04, MN, accepting
`137fd115da208d2b07291f116875c6260197f0a9`). Phase 7 creates no infrastructure
and writes no Terraform.

---

## 1. Inherited obligations (carried, not closed)

Phase 7 must **never** present any of these as closed. It may only *avoid making
them worse*, or name the owner who can close them.

| ID | Obligation | Phase 7 effect |
|---|---|---|
| **E7** | `ResearcherMetrics` / `ConnectedComponents` expose no `release()` | Not Phase 7. `spark-engineer` / `spark`. Phase 7 does not touch `modules/spark`. |
| **M3 `per-work-self-join-disclosure`** | cap bounds the quadratic, does not remove it | Not Phase 7. Disclosure travels into the S9 report unchanged. |
| **M3 `bounded-evidence-top-k`** | `APPLIED, NOT EXERCISED` | Not Phase 7. Storage must not claim evidence arrays are bounded-by-load; it carries whatever Phase 6 wrote. |
| **M3 `giant-team-cap`** | `APPLIED, NOT EXERCISED` | Same as above. |
| **n3** | work nodes are **one per source record** (RR4) | **Phase 7 must carry this wording.** Any work-node schema/key must not imply a merged work. |
| **`work.sourceRecordId` vs `provenance.sourceRecordId`** | never asserted | Phase 7 keeps the top-level `sourceRecordId` as exported. A loader that reconciles them is out of scope and would surface a Phase 6 disagreement; Phase 7 does not assert equality or inequality. |

## 2. Residual risks RR1–RR9 (bind every order)

| ID | Binding effect on Phase 7 |
|---|---|
| RR1 | Loading 674 rows from a 41-file / 238,260 B corpus is **not** scale evidence. No load may be described as loading a snapshot or corpus scale. |
| RR2 | The DBLP input's durable artefact and checksum (`fd93e58a…`) must be carried into the S3 manifest chain, not re-described as complete. |
| RR3 | Identity coverage figures travel with the identity data; a consumer must not read one-sided identifiers as contradiction. |
| RR4 | Work nodes are one per source record; zero work merges. No merged-work key. |
| RR5 | `1.0/1.0` is definitional and non-compliant under M2; it must not appear in any store, manifest or loader test as matcher quality. |
| RR6 | Phase 5 labels are rule-applied, not human-reviewed; no loader may treat them as ground truth. |
| RR7 | `CONFLICT_RECORDS=26` (multiplicity) and `CONFLICT=673` (value disagreement) must never be summed, averaged or conflated. |
| RR8 | OpenAlex identity-link volume is not accuracy; no cache table may imply otherwise. |
| RR9 | The synthetic DBLP fixture must never reach a loader, a test container or a bucket. Phase 7 test fixtures are hand-authored and synthetic; they are never the Phase 6 DBLP fixture. |

## 3. Data contracts Phase 7 consumes

- **Input root of record:** `target/phase-06-spark/s12-local-007/export/`.
- **18 tables**, 4 Parquet files each, **674 rows**, every manifest `loadState`
  `not-loaded`, `policyVersion = phase-06-s11-load-manifest-1`.
- **Four manifests** in `export/manifests/{s3,neptune,dynamodb,s3-vectors}/`,
  one `part-*.csv` each, 18 data rows each.
- **Identifier contract:** every identifier is `sch1:` + lowercase-hex SHA-256
  (see `dev.scholarchain.core.ids.StableId`). Phase 7 must not invent a second
  id scheme. Neptune ids are the Spark-emitted ids verbatim.
- **Scope contract:** every per-scope frame carries `identityScope`
  (`resolved-only` / `including-provisional`); scopes are never combined in one
  artefact. `semantic-researcher-profile` is a union table and is written once
  under `all` with the scope column retained (Phase 6 N-1 fix).
- **Long-text fields** (must go to ordinary S3, never vector metadata):
  `summarySentence` in `semantic-researcher-profile`, `semantic-work-summary`;
  `title` in `semantic-work-summary`.

## 4. AWS safety rules that bind Phase 7

- **No live AWS call, no provisioning, no spend.** D2.
- **No credentials in any file.** Secrets only from AWS Secrets Manager or an
  approved local placeholder. Phase 7 reads none.
- **No infrastructure.** Phase 7 writes no Terraform and creates no resource.
- **No destructive operation.** Deletion is an explicit Phase 7 non-goal and
  stays denied to every agent. No adapter implements delete.
- **Runtime graph credentials are read-only** (Neptune adapter contract).
- **Immutable, versioned keys.** S3 object keys are versioned; no mutable
  `latest`.

## 5. What Phase 7 may and may not touch

- May write: `modules/storage/**`, `docs/agent-runs/phase-07/**`.
- May not write: `build.sbt`, `project/**`, `infra/terraform/**`,
  `modules/spark/**`, `modules/core/**`, any other module, or any Phase 6
  artifact. Any need to leave these bounds is escalated to the human.

## 6. Definition of done for Phase 7 (from the work order)

- `sbt check` passes.
- Every adapter has a port, a fake, and a contract test that runs by default.
- The bounded AWS suite exists and does not run by default.
- No credential value appears in any file.
- No infrastructure is created.
- Every service limit in S9 cites current documentation with the date read.
- No destructive operation is implemented.
