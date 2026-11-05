# Phase 7 decisions

These are the human decisions that unblock `work-order.md` S0. Each records the
human's stated instruction and the consequences the orchestrator derived from it.
No agent may author a decision; an agent may only record one the human has stated.

Source: the human's Phase 7 session instruction, 2026-11-04 (restarted session,
new work order committed at `0558fdc`).

---

## H0 — does Phase 7 need a preconditions gate?

- **Raised by:** `work-order.md` §"Open question the human must answer (H0)".
- **Human statement (verbatim):**

  > H0: Prepare a lightweight Phase 7 preflight covering inherited obligations,
  > data contracts, and AWS safety. Do not repeat the entire Phase 6 review.
  > Present anything requiring my signature for my own approval.

- **Decision:** Phase 7 uses a **lightweight preflight**, not a Phase 6-style
  preconditions review. The preflight is `preconditions.md`. It carries forward
  the inherited obligations and states which of them Phase 7 can and cannot
  close. It is **not** a re-review of Phase 6.
- **Consequence:** S1 may start once this file records the human's instruction.
  The absence of a full gate is recorded here deliberately, so it is not
  mistaken for an oversight.

---

## D1 — how the loaders read the Phase 6 output

- **Raised by:** `work-order.md` §"D1". **Human statement (verbatim):**

  > D1: Prefer existing CSV handoff formats where they supply the actual records
  > needed by each adapter. Inspect the four manifests and the underlying Phase 6
  > exports before committing to this approach. If CSV is insufficient for
  > DynamoDB or S3 Vectors, report the smallest compliant alternative and its
  > dependency implications.

### Inspection result (performed 2026-11-04, not assumed)

Inspected `target/phase-06-spark/s12-local-007/export/` (the run of record for
Phase 6):

| Artefact | Content | Supplies adapter records? |
|---|---|---|
| `manifests/s3/part-*.csv` | 18 metadata rows (`tableName,prefix,rowCount,fileCount,loadState,policyVersion`) | **No** — index only |
| `manifests/neptune/part-*.csv` | 18 metadata rows (`…,idColumn,labelColumn,…`) | **No** — index only |
| `manifests/dynamodb/part-*.csv` | 18 metadata rows (`…,partitionKey,sortKey,…`) | **No** — index only |
| `manifests/s3-vectors/part-*.csv` | 18 metadata rows (`…,vectorColumn,vectorDimension,…`) | **No** — index only |
| `<scope>/<table>/part-*.parquet` | the actual records, 18 tables × 4 files, 674 rows | **Yes — but Parquet only** |

**Finding: the four CSV manifests are load *intent* manifests. They contain the
table list, path, key names and measured row counts — they contain no records.**
The records are Parquet only, and no Parquet reader is declared on `storage`
(and `storage` must not depend on `sparkAnalytics`, which is Scala 2.12 only and
binary-incompatible).

Therefore **form (1) "CSV manifest handoff" is sufficient only for the S3
adapter**, which uploads opaque objects and never parses rows. It is
**insufficient** for the Neptune, DynamoDB and S3 Vectors adapters, which need
row-level records.

### Smallest compliant alternative (recommended, recorded)

Phase 7 splits the problem at a port boundary that requires **no new dependency
and no Phase 6 change inside Phase 7's authority**:

1. The four CSV manifests remain the **load index** and are read as CSV by
   `manifest/LoadManifestReader` (existing CSV is honoured where it is real).
2. Every adapter that needs records consumes a `port.RowSource` — a pluggable
   reader over a per-table data directory. Phase 7 ships two local formats,
   `csv` and `ndjson`, both readable with the JDK plus `uPickle` (already a
   `core` dependency that `storage` inherits). No new library.
3. A `parquet` source is **not** implemented. It fails with a typed
   `StorageError` that names the dependency implication, so a later order cannot
   silently assume it exists.
4. The S3 adapter is fully exercisable against the real `s12-local-007` Parquet
   bytes today, because it uploads bytes and hashes them; it never parses rows.

### Dependency implications of the alternatives, stated

- **Adding `parquet-hadoop` to `storage`** (work-order option 2): requires
  `dependency-updater` to pin `parquet-hadoop` **and** a non-`Provided`
  `hadoop-client-api`/`hadoop-client-runtime` in `project/Dependencies.scala`
  (`hadoop` is currently `Provided` for the `hadoop` module only). It adds a
  large transitive graph to a Scala 3 module that `rag` and `services` both
  depend on. This is the option the work order says not to take until option 1
  is shown insufficient — it is now shown insufficient *for row parsing*, but
  adding Parquet is heavier than the alternative below.
- **A row-level export from the Phase 6 exporter** (work-order option 3): the
  smallest change is `GraphExporter` also writing each table as NDJSON
  (`DataFrame.write.json`, native Spark, arrays/structs preserved). **Zero new
  dependency in `storage`.** But it is a change inside `modules/spark`
  (`spark-engineer`'s artifact) and therefore a **Phase 6 amendment**, which
  needs H0 cover and a Phase 6 gate re-run. It is **outside Phase 7's
  authority** and is recorded here as a prerequisite, not performed in Phase 7.

**Recorded decision:** Phase 7 implements (1)–(4). Producing
CSV/NDJSON row-level siblings — or any other Parquet→interchange step — is a
**prerequisite for a live load**, owned by `spark-engineer` (Phase 6 amendment)
or by Phase 8, and is **not** done in Phase 7. Phase 7 delivers ports, adapters,
fakes, contract tests and a gated AWS suite; it does **not** claim a live load.

---

## D2 — the AWS boundary

- **Human statement (verbatim):**

  > D2: Implement local adapters, fakes, contract tests, and disabled-by-default
  > bounded AWS integration tests. No live AWS calls, provisioning, or spending
  > without explicit authorization. Describe this as local verification, not live
  > AWS validation.

- **Decision:** Phase 7 delivery is **local verification**. Every adapter has a
  port, a local fake, and a contract test that runs by default. The bounded AWS
  suite is written, gated behind an explicit environment flag, and **never run**
  in Phase 7. No AWS resource is created, no credential is read, no spend occurs.
- **Consequence:** "Phase 7 complete" means *adapters implemented and locally
  verified*, **not** *data loaded into AWS*. No report may describe Phase 7 as
  live AWS validation.

---

## D3 — OpenSearch

- **Human statement (verbatim):**

  > D3: Record OpenSearch as intentionally omitted unless a concrete requirement
  > justifies implementing it.

- **Decision:** OpenSearch is **intentionally omitted** in Phase 7. Neither
  hybrid lexical+vector retrieval nor a measured hot tier exists, so no concrete
  requirement justifies it. The omission, with its reason and the conditions that
  would reopen it, is recorded in `reports/S6-opensearch-omission.md` and mirrored
  in the S9 report. Silence is not acceptable; this is the required explicit
  non-implementation.

---

## Signature

No decision above is self-ratified by an agent. H0, D1, D2 and D3 record the
human's stated instruction of 2026-11-04. If the human wishes to formalise them:

- Human decision (§H0/D1/D2/D3 confirmed): ______________________________
- Initials: ______   Date: ______
- Accepted commit hash: ______________________________
- Signature: ______________________________

Until signed, this file remains a faithful record of an instruction, not a signed
gate.
