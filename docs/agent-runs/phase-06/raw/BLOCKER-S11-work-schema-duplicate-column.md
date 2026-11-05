# BLOCKER — `CanonicalSchemas.Work` declares `sourceRecordId` twice

**Owner: `domain-engineer`** (S1 canonical schemas live in `modules/spark/.../graph/`, owned
by the spark-engineer order, but the schema contract itself is a shared domain
record; the duplicate is in the schema definition, not in the export).

Found: 2026-11-03, during S11's end-to-end export test.
Discovered by: `ExportSpec.the export writes parquet files and a manifest that describes them`.

---

## 1. The defect

`modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalSchemas.scala`:

```scala
val Work: StructType = StructType(
  Seq(
    StructField("workId", StringType, nullable = false),
    StructField("source", StringType, nullable = false),
    StructField("sourceRecordId", StringType, nullable = false),   // <- here
    StructField("title", StringType, nullable = false),
    ...
  ) ++ provenanceFields ++ windowFields                             // <- and here
)
```

and `provenanceFields` (line 31) is:

```scala
private def provenanceFields: Seq[StructField] = Seq(
  StructField("sourceName", StringType, nullable = false),
  StructField("sourceRecordId", StringType, nullable = false),      // <- duplicate
  StructField("snapshotId", StringType, nullable = false),
  ...
)
```

So `CanonicalSchemas.Work.fieldNames` contains `sourceRecordId` twice.

## 2. How it surfaced

Spark only rejects the duplicate **at write time**, and only with a clear message:

```
[COLUMN_ALREADY_EXISTS] The column `sourcerecordid` already exists.
Consider to choose another name or rename the existing column.
```

Every earlier consumer (`DataFrame` filters, joins by name, `select(col(...))`) resolves
`sourceRecordId` to the first match, so the duplicate has been silently harmless for
S1–S10. It is **not** harmless for S11, whose whole job is to write these frames
out.

## 3. Why this was not caught earlier

The S1 suite asserts field **presence** (`fieldNames.contains(...)`) and round-trip
values, neither of which can see a duplicate. Nothing in S1–S10 wrote a `Work` frame
to a sink.

**This is a real gap in the S1 tests**, and it is the kind of gap that a phase's own
definition of done does not close: "the tests pass" and "the contract is well formed"
are different statements. It is recorded here rather than quietly fixed because the
fix belongs to the schema's owner and needs its own test.

## 4. What S11 does meanwhile

`GraphExporter` does **not** export the `works` frame until the duplicate is resolved,
and declares `works-all` in `absentTables` instead of writing a frame it cannot write.
That is a visible, declared gap rather than a silent omission: the manifest check
`export-absent-tables-are-declared` passes because the table is declared absent.

## 5. What the owner needs to do

1. Remove one of the two declarations. The `Work` row's own `sourceRecordId` is the
   source record's id and the provenance one is meant to be the same value; they
   should not both exist.
2. Add a test asserting `fieldNames.distinct.size == fieldNames.size` for **every**
   schema in `CanonicalSchemas`, not only `Work`. The same shape may exist elsewhere
   and no current test would see it.
3. Re-run `bash scripts/build/check.sh`.

## 6. Impact on S11's completion

S11 is **not** blocked from reporting: the export, the manifests and both C2
obligations are implemented and tested, and the absent `works` table is declared.
But S12's local run cannot produce a complete work table until this is fixed, so
the owner's repair is on the critical path before S12.
