# Phase 6 Parquet → Phase 7 row-level ingestion — compatibility analysis (Dependency D)

Prepared by the orchestrator, 2026-11-12. **Analysis and recommendation only.** No accepted Phase 6
output contract is changed by this document; changing it requires authorisation (§5). Evidence reuses
`phase-12-prep/aws-readiness-plan.md` §8 (measured against run of record `s12-local-007`, confirmed
present).

## 1. What exists (verified 2026-11-12)

- The run of record `target/phase-06-spark/s12-local-007/export` exists with `all/`,
  `resolved-only/`, `including-provisional/` table directories and `manifests/{neptune,s3,dynamodb,
  s3-vectors}/`. Every table is `part-*.parquet`; there is **no `.ndjson`/`.jsonl` sibling**.
- `RowFormat` (`modules/storage/.../port/RowSource.scala`) implements `csv` and `ndjson`; `parquet`
  is **refused** with a typed `StorageError.UnsupportedFormat`.
- `NdjsonRowSource` reads `.ndjson`/`.jsonl`/`.json`, and its own doc comment names
  `DataFrame.write.json` as the intended producer. `CsvRowSource` reads `*.csv`.
- There is no Parquet reader anywhere in `storage`, and `storage` must not depend on
  `sparkAnalytics`.

## 2. The blocker

Phase 7 row-level loaders cannot consume the accepted Phase 6 export format. This is an
**application-level** blocker, not a Terraform problem. Existing CSV *load manifests* are an index
(one row per table, `loadState=not-loaded`), not row data — they must not be mistaken for rows.

## 3. Option comparison

| Criterion | **Option A — NDJSON sibling export** | **Option B — Parquet reader** |
|---|---|---|
| Complexity | Low: add a parallel `DataFrame.write.json` sink per table in the Phase 6 exporter | High: add `parquet-hadoop` (and its Hadoop/Jackson transitive set) and a schema-mapping reader |
| Compatibility | Storage already has `NdjsonRowSource`; no new dependency; cross-build unaffected | Must keep Parquet libs off `sparkAnalytics`'s Provided classpath conflicts; large transitive surface |
| Build impact | None (no new dependency) | New dependency + version-ledger entry (`dependency-updater`) + build change (`build-engineer`) |
| Reproducibility | NDJSON is text, diffable, language-neutral | Parquet binary; layout coupled to writer version |
| Data fidelity | NDJSON preserves arrays/nested values (matches the export's array columns) | Fidelity fine but reader must reproduce Spark's type mapping exactly |
| Maintenance | Two sinks to keep in step (Parquet + NDJSON) | One reader to maintain forever against evolving Parquet metadata |
| Reproducibility of accepted output | **Preserves** the accepted Parquet output; only adds a sibling | Leaves accepted output untouched but adds a heavy dependency |

## 4. Recommendation (advice only)

**Recommend Option A — add a row-level NDJSON sibling export, preserving the existing Parquet
output.** It is the smallest correct solution supported by the architecture: it introduces no new
dependency, reuses the existing `NdjsonRowSource`, keeps `storage` off Spark, and preserves the
accepted Phase 6 Parquet contract (the NDJSON is additive).

### Scope if authorised (Phase 12, `spark-engineer`)

1. In the Phase 6 exporter, for each exported table, additionally write `part-*.ndjson` beside the
   Parquet, one JSON object per row, with the same columns (arrays preserved as JSON arrays).
2. Add a Phase 6 module test asserting the NDJSON row count equals the Parquet row count for each
   table and that representative array columns round-trip.
3. Storage-side: no change (reader exists); add a `tests/**` (or storage contract) assertion that a
   real exported NDJSON table loads through `NdjsonRowSource` and reconciles in `LoadResult`.

### Residual gaps the NDJSON sibling does **not** fix

Derived from `aws-readiness-plan.md` §8.3 — these are separate application decisions, not format
problems:

- **Missing semantic tables:** only `semantic-researcher-profile` and `semantic-work-summary` are
  exported; three of the five vector indexes (community-summary, path-evidence,
  topic-institution-summary) have no source table yet.
- **`paper-abstract-v1` has no source text:** `Works` carries `abstractTextRef` (a pointer) but no
  abstract body; the index needs non-empty `textRef` + the long text behind it.
- **Manifest column labels ≠ loader columns:** the manifest is a coarse index; loaders must use
  `NeptuneSchema`, not the manifest's `idColumn`/`labelColumn`.

## 5. Authorisation required before changing the accepted Phase 6 contract

Adding a sibling export amends accepted Phase 6 behaviour (it adds outputs), so it must not be done
silently. This analysis was the **amendment request**, and the human architect **authorised Option A
on 2026-11-12**: add the row-level NDJSON sibling export and preserve the accepted Parquet output.

```text
AMENDMENT: Phase 6 emits a row-level NDJSON sibling export beside the accepted Parquet output.
AUTHORISED BY (HUMAN): Minh Ngo
DATE:                  2026-11-12
INITIALS:              ____________  (enter personally)
CONDITIONS:            implement in Phase 12 (spark-engineer) with a contract test that
                       NDJSON row counts match Parquet; storage reader unchanged
```

No Phase 6 file was edited in Phase 11. The Parquet export is unchanged; the NDJSON export is Phase 12
implementation work.
