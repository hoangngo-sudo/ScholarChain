# Phase 6 → Phase 7 data handoff: the actual limitation

Date: 2026-11-05. Status: **documented limitation**, not a bug in Phase 7 and not a
closed gap.

## What Phase 6 produced

The Phase 6 run of record is `target/phase-06-spark/s12-local-007` (see
`reports/S9-storage-report.md` §2):

- **18 exported tables**, 4 Parquet files each, **674 rows** total, under
  `export/{all,resolved-only,including-provisional}/<table>/`.
- **Four CSV manifests** under `export/manifests/{s3,neptune,dynamodb,s3-vectors}/`,
  one `part-*.csv` each, **18 metadata rows** each.

## The limitation

The CSV manifests are **metadata only**. Each row names a table, its source path, its
measured row count, and the target's key columns. **No manifest contains records.**

The records exist only as **Parquet**. `storage` declares no Parquet reader and must
not depend on `sparkAnalytics` (Scala 2.12, binary-incompatible). Consequently:

| Adapter | Can it load the real Phase 6 output today? | Why |
|---|---|---|
| S3 (ordinary) | **Yes** | It uploads bytes and hashes them; it never parses Parquet. Verified locally against the real `researcher-nodes` table (4 files). |
| Neptune | **No, not a live row load** | Bulk load needs CSV records. Phase 7 can build and validate Neptune CSV from rows, but the rows must come from an interchange file. |
| DynamoDB | **No, not a live item load** | Items need row values; Parquet is unreadable here. |
| S3 Vectors | **No, not a live vector load** | Vector payloads/metadata need row values; long text must already be in ordinary S3. |

## What Phase 7 accepts

`port.RowSource` accepts **CSV** and **NDJSON** only (`RowFormat`). `parquet` is
refused with a typed `StorageError.UnsupportedFormat` whose message names the
dependency implication and points at `decisions.md` D1. This is deliberate: a loader
must not silently assume a format it cannot read.

The four CSV manifests are still used, as the **load index** (`LoadManifest`), which is
the part of the handoff that genuinely is CSV.

## Consequence

Phase 7 is **local verification**: adapters, fakes, contract tests and a gated AWS
suite are complete and exercised locally. A **live** load of real records requires a
row-level interchange file first. See
`proposals/phase-06-ndjson-sibling-export.md` for the smallest compliant proposal.

## Evidence

- `docs/agent-runs/phase-07/decisions.md` D1 (inspection result and alternatives).
- `modules/storage/src/main/scala/dev/scholarchain/storage/port/RowSource.scala`
  (`RowFormat.parse` refuses Parquet).
- `modules/storage/src/test/.../s3/TableUploaderSpec.scala` (real Phase 6 Parquet bytes
  uploaded and hashed, existence-guarded).
- `reports/S9-storage-report.md` §2 and §8.
