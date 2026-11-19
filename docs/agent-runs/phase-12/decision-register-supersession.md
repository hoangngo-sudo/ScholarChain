# Supersession notice for `phase-12-prep/decision-register.md`

**Created:** 2026-11-19
**Work order item:** X1 (`docs/agent-runs/phase-12/work-order.md` §2.5)
**Instruction followed:** record this as a **new** record. The original
`docs/agent-runs/phase-12-prep/decision-register.md` is deliberately **not edited** — it is a
historical artefact of what was open at the time it was written, and rewriting it would destroy the
evidence that these questions were once genuinely open.

The original register is also **not tracked by git** (`docs/agent-runs/phase-12-prep/` is untracked by
decision). So the stale rows exist only in a local working copy, which is exactly why a tracked
supersession record is needed: anyone reading the work order's X1 row otherwise has no way to learn
what those rows should now say.

## Why this was needed

The register lists four decisions as `OPEN` that have since been decided. A reader treating it as
current would re-litigate settled questions or, worse, treat a decided item as a live unknown when
build decisions depend on it.

## Superseded rows

| Row | Register says | Actually now | Evidence |
|---|---|---|---|
| **DR-1** — S3 bucket model | `OPEN`; four buckets (`raw`, `curated`, `graph`, `rag`) vs one bucket with prefixes | **DECIDED: four buckets**, with an explicit prefix→bucket map | `infra/terraform/locals.tf` `bucket_names` names the four buckets; `modules/storage` creates them; `modules/core`'s `scholarchain-config.conf:78-81` carries the matching prefix map. Superseded by Phase 11 and implemented in Phase 12. |
| **DR-8** — `DERIVED_FROM` target | `OPEN`; **C1** deterministic source-record vertex with a `sch1:` id, fallback **C2**, reject **C4** | **DECIDED as C1** | Ratified as condition C1 in `ratification-packet-D2-D10.md` and transcribed to work order §2.3. Implemented as the `SourceRecord` sixth vertex label with `DERIVED_FROM` targeting a real vertex (`modules/storage/.../neptune/NeptuneSchema.scala`). |
| **DR-9** — row-level interchange | `OPEN`; Phase 6 NDJSON sibling export vs a `parquet-hadoop` pin | **DECIDED: NDJSON sibling export** | Settled in Phase 11; the Phase 6 sibling export stands and no new dependency was taken. |
| **DR-13** — adapter readiness | `OPEN`; lists "live **Bedrock** embedding" | **Bedrock was removed from the project** | Commit `c670426` — `docs(phase-12): replace Bedrock with Voyage AI and DeepSeek Flash (dimension 1024)`. Any row still naming Bedrock is describing a stack the project no longer uses. |

## What this record does not do

- It does not restate the full decision history, and it is not a replacement register.
- It does not claim DR-1, DR-8 and DR-9 were decided for good reasons that the register failed to
  capture — only that they are decided and where the decision now lives.
- It does not touch DR-13's substantive question (whether the real adapters are ready). Removing
  Bedrock from the row does **not** mean the adapters are complete; adapter production wiring remains
  open and is tracked separately.
- It records **no new decision**. If any of the above is contested, the correct response is a new
  ratified entry, not an edit here.
