# Phase 12 port-binding proposal — the four remaining workflow ports

> **STATUS: PROPOSED — NOT RATIFIED.**
> Assembled by the orchestrator, 2026-11-16, from repository evidence only. No resource created, no
> live call made. Binding names and owners follow `modules/services/.../runtime/AwsPorts.scala`.

## 0. Headline finding — three of the four ports share one blocker

The `directory`, `metrics` and `communities` ports are all specified to read the **Phase 5 / Phase 6
exported relations**. Those relations are written by Spark and stored in the `curated`/`graph`
prefixes.

**Two halves of that path exist; the middle does not.**

| Half | Status | Evidence |
|---|---|---|
| Row-level readers | **exist** | `modules/storage/.../source/NdjsonRowSource.scala`, `CsvRowSource.scala` |
| Export relation names | **exist** | `semantic-researcher-profile`, `semantic-work-summary`, `community-membership`, `bridge-scores`, `bridge-participation` |
| **NDJSON sibling export** | **DOES NOT EXIST** | `grep -rln "ndjson" modules/spark/src/main/scala` returns **nothing** |

Dependency **D** was decided in Phase 11 as "Option A — NDJSON sibling export, preserves Parquet,
adds no dependency" but is recorded as *DECIDED — AWAITING IMPLEMENTATION*. This proposal confirms,
by search, that it was never implemented.

Consequence: a live `MetricStore` or `CommunityStore` today would have **nothing to read**. Writing
those adapters before the export exists would produce code that compiles, passes against fixtures,
and can never return a real answer — the exact failure mode Phase 11 warned about.

## 1. What each port requires

| Port | Contract (summary) | Specified backing data |
|---|---|---|
| `directory` | `findByNormalizedName`, `findById`, `all` | Phase 5 identity outputs: canonical clusters plus their source identifiers |
| `metrics` | `metrics`, `rank`, `catalogue` | Phase 6 exported metric tables (`ResearcherMetricsBuilder`, policy `phase-06-s3-researcher-metrics-1`) |
| `communities` | `community`, `largestCommunities`, `bridges`, `memberships`, `catalogue` | `community-membership`, `bridge-scores`, `bridge-participation` |
| `audit` | `append`, `size` | **nothing** — append-only sink, storage choice is free |

## 2. Recommendation per port

| Port | Recommendation | Blocker | Owner |
|---|---|---|---|
| `audit` | **Bindable now.** DynamoDB conditional put into a dedicated append-only table, mirroring the pattern already proven by `DynamoDbAdapter` (`attribute_not_exists` on the partition key). No Phase 5/6 data needed. | none | `storage-engineer` (adapter) + `service-engineer` (binding) |
| `metrics` | Read the Phase 6 metric relation from `curated` via `NdjsonRowSource`, index in memory at start-up. At the supervisor-approved 10.5k-50k work scale this is small; `rank` over the whole population is a sort, not a scan of a live store. | **D — no NDJSON export** | `spark-engineer` (export) then `rag-engineer` (adapter) |
| `communities` | Same read path over `community-membership` / `bridge-scores` / `bridge-participation`. | **D — no NDJSON export** | `spark-engineer` then `rag-engineer` |
| `directory` | Load the Phase 5 canonical-cluster output the same way, building the normalised-name index at start-up. | **D**, plus confirmation of which Phase 5 artifact is authoritative | `spark-engineer` then `rag-engineer` |

**Why in-memory rather than a database per port:** the supervisor approved two dataset sizes of
roughly 10,500 and 50,000 works. Indexing those relations in the service is bounded, costs nothing,
adds no service to operate, and keeps the `$25` gross ceiling intact. A DynamoDB copy of every metric
row would add cost and a second source of truth for no measured benefit at this scale.

## 3. The `audit` choice in more detail

`AuditStore` has exactly one write and no read or delete — deliberately, so a record can never be
amended to match a later story. Three candidates:

| Option | Fit | Cost | Note |
|---|---|---|---|
| DynamoDB conditional put | Strong: `attribute_not_exists` gives write-once semantics natively; the adapter pattern already exists | ~$0 at this volume | **Recommended** |
| S3 append-only object per record | Workable, but "append" becomes "unique key per record"; no read path is required, so the benefit is small | ~$0 | Consider if a single audit prefix is preferred for provenance |
| Neptune | Wrong shape — a graph store is not an append log | n/a | Reject |

Recommendation: **DynamoDB**, with the table name added to the catalogue rather than invented ad hoc.
That is a `storage-engineer` change to `DynamoTables` **and** a `infra-engineer` change to the
Terraform catalogue, and the two must move together — the DynamoDB slice already proves how that
coupling drifts when it is hand-maintained in two places.

## 4. Proposed sequencing

1. **`spark-engineer`** — implement Dependency D: write an NDJSON sibling alongside every Parquet
   export, same directory, same partition convention. This unblocks three ports at once and was
   already decided.
2. **`storage-engineer`** — add the audit table to `DynamoTables`; implement the DynamoDB-backed
   `AuditStore`.
3. **`rag-engineer`** — implement `directory`, `metrics` and `communities` over `NdjsonRowSource`
   plus in-memory indexes, with the catalogue values read from the producing run rather than
   guessed.
4. **`infra-engineer`** — add the audit table to the Terraform catalogue, in the same change as
   step 2.
5. **`service-engineer`** — bind all four in `AwsPorts`; `AwsPorts.missing` then empties and
   `SCHOLARCHAIN_RUNTIME=aws` can start.

Only after step 5 can the supervisor's ordering be honoured: **live service → HTTP endpoints →
pipeline on real DBLP → demonstrated functionality → then scale.**

## 5. What this means for the live-service milestone

The `$25` ceiling and the supervisor's "end-to-end before scale" ordering both point the same way:
**Dependency D is the single highest-value item on the board.** It is small, already decided,
unblocks three of the four remaining ports, and is a prerequisite for every experiment that
follows. Building more Terraform, or any scalability harness, before it would invert the required
order.

## 6. What remains a human decision

- Which Phase 5 artifact is authoritative for the canonical researcher directory (canonical
  clusters versus source identifiers versus a joined view).
- Whether audit lives in DynamoDB (recommended) or a dedicated S3 append prefix.
- Whether the in-memory index approach is acceptable at the approved scale, or whether a 50k-work
  run is expected to grow enough that a persistent read store becomes necessary.
