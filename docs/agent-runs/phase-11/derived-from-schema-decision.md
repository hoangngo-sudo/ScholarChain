# `DERIVED_FROM` target model — decision proposal (Dependency F)

**STATUS: DECIDED — 2026-11-12 (human architect authorization).** The human architect approved
**Option C1 — an explicit `SourceRecord` vertex with stable identifiers**, with the concrete
`NeptuneSchema` amendment and the sixth-label ratification to be implemented and reviewed in Phase 12.
No graph schema is changed by this document. Prepared 2026-11-12. Evidence reuses
`phase-12-prep/aws-readiness-plan.md` §9 and DR-8.

## 1. The problem

`NeptuneSchema.DerivedFromEdge` sets `~to = sourceRecordId`, a raw upstream key (e.g. a DBLP/DOI
identifier) that is **not** a `sch1:` stable id (`NeptuneSchema.scala:147-157`). Every vertex this
schema creates is keyed on a `sch1:` id. A loaded `DERIVED_FROM` edge would therefore point at a
vertex that does not exist — a dangling edge (already flagged as a defect in the Phase 7 review,
finding F6). Nothing is broken today because **Phase 6 exports no `DERIVED_FROM` rows** and live
loading is deferred; the risk is future.

## 2. Options compared

| Option | Shape | Graph consistency | Query behaviour | Ingestion cost | Provenance fidelity |
|---|---|---|---|---|---|
| **C1 — `SourceRecord` vertex** | Mint `sch1:` = `sha256(source ␀ sourceRecordId)`; add a sixth vertex label `SourceRecord`; edge targets it; raw key kept as a property | Strong: `~to` is a real vertex; stable-id law holds; idempotent (pure function) | Enables provenance traversal `derived ← SourceRecord` | New label must be ratified; Phase 6 must emit source-record vertices; shared id derivation in `core` | Highest: the raw record is a first-class node |
| **C2 — resolve to `Work`** | At export, map the raw endpoint to the `workId` whose `sourceRecordId` matches; keep raw key as an edge property | Strong within the five labels; no new label | Provenance via the Work vertex | Depends on open Phase 6 `n3` (one work node per source record); fails when the source is not a Work | Medium: provenance collapses onto Work |
| **C3 — property only** | Do not load `DERIVED_FROM` as an edge; keep `source`, `sourceRecordId`, `transformVersion` as vertex properties | Trivially consistent | No edge traversal over provenance | Lowest | Medium: loses the relationship type |
| **C4 — keep opaque endpoint** | Load the edge at the raw id | **Dangling edge** | Broken traversal | Lowest | — |

**C4 is rejected** as a live option.

## 3. Recommendation (advice only)

**Recommend C1 (`SourceRecord` vertex)** — the only option that keeps `~to` real *and* preserves the
eight-relationship-type contract without reinterpreting `DERIVED_FROM`. It requires the human to
ratify a **sixth vertex label** (`SourceRecord`), which is a constitutional schema change.

If a sixth label is unacceptable, **fall back to C2**, which stays within the five labels but depends
on the open Phase 6 `n3` work-node rule.

### Representative schema sketch (C1, illustrative — not applied)

```text
Vertex  ~id = sch1:<sha256(source ␀ sourceRecordId)>   ~label = SourceRecord
        properties: source, sourceRecordId, ingestedRunId

Edge    ~id = derived:<sha1>   ~from = <derived vertex sch1: id>   ~to = <SourceRecord sch1: id>
        ~label = DERIVED_FROM   properties: transformVersion, runId
```

### Test examples the implementation must satisfy (Phase 12)

1. Every `DERIVED_FROM.~to` is a loaded `SourceRecord` vertex (no dangling endpoint).
2. The id is a pure function of `(source, sourceRecordId)` (idempotent reload → same id).
3. The raw key survives as a property and round-trips.

## 4. What the human must decide

1. Ratify the sixth `SourceRecord` label (C1) or accept C2.
2. If C1: authorise a `domain-engineer`/`storage-engineer` schema amendment + `NeptuneSchema`
   validation change.

Recorded as **DECIDED (Option C1)** in `aws-readiness-matrix.md` by the human architect on 2026-11-12.
No schema file was edited in Phase 11; the amendment lands in Phase 12.
