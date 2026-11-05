# Proposal: smallest compliant row-level handoff from Phase 6

Status: **PROPOSAL ONLY — NOT AUTHORISED, NOT APPLIED.** Phase 6 is ratified.
Changing `modules/spark/**` is a ratified-phase amendment and is outside Phase 7's
authority (`storage-engineer` owns `modules/storage/**` only). This document requests a
human decision; no source was modified.

Date: 2026-11-05.

## Problem (one sentence)

Phase 6 writes records as Parquet only, while `storage` can read only CSV/NDJSON, so
the Neptune/DynamoDB/S3 Vectors adapters cannot perform a live row load without a
row-level interchange file.

## Options and cost

| Option | Change | Dependencies | Ratified-phase impact | Cost |
|---|---|---|---|---|
| **A (recommended)** NDJSON siblings from the Phase 6 exporter | `GraphExporter` also writes each table as NDJSON | **none** | Phase 6 amendment + gate re-run | Small |
| B `parquet-hadoop` in `storage` | Add Parquet reader to a Scala 3 module | `parquet-hadoop` + `hadoop-client-*` (large transitive graph); new pins via `dependency-updater` | None to Phase 6 | Large, and `rag`/`services` inherit the dependency |
| C Post-process Parquet in a Spark job | New Scala 2.12 converter job | none | New artifact + gate | Medium |

## Recommended minimal proposal (Option A)

**Owner:** `spark-engineer` (Phase 6 amendment). **Not** implemented in Phase 7.

### Exact shape

In `modules/spark/src/main/scala/dev/scholarchain/spark/export/GraphExporter.scala`,
inside the existing `writeFrame` (the same place `ParquetSink.write` is called), after
the Parquet write, also write the **same bounded, sorted frame** as newline-delimited
JSON to a sibling directory:

```
<exportRoot>/<scope>/<table>/            # existing Parquet (unchanged)
<exportRoot>/<scope>/<table>-ndjson/     # new: part-*.ndjson, one JSON object per line
```

Use Spark's native writer (`frame.write.mode("overwrite").json(path)`), or
`frame.toJSON` and write text. **No new library**: NDJSON is native to Spark and
`ujson`/`uPickle` is already a `core` dependency that `storage` inherits.

### Acceptance checks (must be part of the amendment's gate)

1. Every table's NDJSON row count equals its Parquet row count and its manifest
   `rowCount`.
2. Every `~id`-bearing column round-trips as the same `sch1:` string.
3. Array columns (`evidenceWorkIds`, `memberMentionIds`) survive as JSON arrays, not
   a delimited string.
4. No table is written empty when it has rows (the Phase 6 N-1 guard still holds).
5. `storage`'s `NdjsonRowSource` reads one exported table and reproduces its column set.

### Why this is the smallest compliant option

- Zero new dependencies; no change to `build.sbt` or `Dependencies.scala`.
- It writes data the exporter already holds in memory; no new computation.
- It preserves the scope-per-prefix rule (NDJSON lives under the same scope directory).
- It does not touch the four CSV manifests or their `not-loaded` contract.
- It is reversible: the extra directory is derived output, not a new source of truth.

### Risks and mitigations

- **Type fidelity.** Spark JSON may render nulls/empty arrays differently. Mitigation:
  write from the same explicit-schema frame and add check (1)–(3) above.
- **Export size/time.** Output roughly doubles for these tables (674 rows, so trivial at
  this scale; RR1 still forbids calling it scale evidence).
- **Ratified-phase churn.** Requires a Phase 6 gate re-run and a human decision. This is
  why it is a proposal, not an action.

## Decision requested

Choose one:

- [ ] **A** — authorise `spark-engineer` to add NDJSON siblings to the Phase 6 exporter,
      with the acceptance checks above, as a Phase 6 amendment.
- [ ] **B** — authorise `dependency-updater` to pin `parquet-hadoop` for `storage` and
      `storage-engineer` to add a `ParquetRowSource`.
- [ ] **C** — defer the live row load; Phase 7 closes as local verification only.

No option is selected here. Selecting one is a human decision.
