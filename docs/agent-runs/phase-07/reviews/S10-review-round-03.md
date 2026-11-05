# Phase 7 S10 review round 3 — confirmation of the opaque-endpoint repair

- Date: 2026-11-05
- Terminology: "round 3" here means the **third review round** (the confirmation review the
  human named in `human-gate.md` §6.4 condition 1). `S10-review-round-02.md` also uses
  "round 3" to mean *the repairs made after review round 2*; those repairs are what this
  round reviewed.
- Role: `code-reviewer` (read-only; no write, edit, execute, terminal, MCP or delegation tool)
- Scope requested: the `DERIVED_FROM` / `EdgeSpec.opaqueEndpointColumns` repair and the guard
  tests added for it, nothing else.
- Independence disclosure: separate session and context, **same `deepseek-flash` family** as
  the implementation. This is **not** cross-model validation; shared blind spots are possible.

## Reviewer verdict

**CONFIRMED WITH CONDITIONS** — "the repair's mechanism is correct for scalar endpoints and
both guard tests do catch the two realistic mutations, but the 'no blank `~to`' invariant has
one reachable hole (F1) and the exemption is broader than documented (F5)."

## Findings as returned

| # | Severity | Substance |
|---|---|---|
| F1 | **MAJOR** | `StorageValue.TextList` bypassed the opaque-endpoint presence invariant: `isPresent` accepted any non-empty list, `render` joined it, so `TextList(Vector(""))` produced an empty `~to`, `TextList(Vector(" "))` a whitespace `~to`, and `TextList(Vector("a", ""))` a trailing-separator cell. Reachable through `NdjsonRowSource`, which maps any JSON array-of-strings field to `TextList`. |
| F2 | MINOR | The rejection test alone would still pass if `opaqueEndpointColumns` were removed entirely, because the stable-id check rejects the same value with a reason that also names the column. It is only meaningful paired with the acceptance test. |
| F3 | MINOR | Neither guard test asserted the emitted CSV, so the acceptance test proved "not rejected", not "the raw reference reached `~to`". |
| F4 | NIT | `Text("   ")`, `NullValue`, absent and `TextList` shapes were not covered by the rejection test. |
| F5 | MINOR | `opaqueEndpointColumns` was documented as exempting *an endpoint*, but nothing structurally restricted it to `fromColumn`/`toColumn`; naming `edgeId` would exempt the `~id` from the stable-id check. |
| F6 | **MAJOR (deferred)** | `DERIVED_FROM`'s exempted endpoint cannot match any vertex id this schema creates (every vertex keys on a `sch1:` stable id), so the exemption converts a local rejection into an edge whose target is absent from the graph. Source-verifiable part only; Neptune loader behaviour was explicitly not verified. Deferred with Option C. |

Conditions raised: **C1** close the `TextList` hole and test it (required before commit);
C2 restrict or test the endpoint-only exemption; C3 assert the emitted `~to`; C4 decide the
`DERIVED_FROM` target model before any live load; C5 record this review and confirm the gate
marker postdates the repair.

The reviewer also confirmed (§4) that nothing in the reviewed scope contradicts the Phase 7
disclosures in `human-gate.md` §4, and noted two out-of-scope observations it did not grade:
`Csv.render` does not quote the `;` separator, and `render` emits `Text` untrimmed.

The reviewer could not verify gate freshness from source and stated the claims it re-read
(`storage/Test` counts, exit 0) as claims rather than reproduced evidence — correct behaviour
for a read-only role.

## Repairs applied after the review (orchestrator, 2026-11-05)

| Condition | Repair | Evidence |
|---|---|---|
| **C1** | `validateEdge` now runs `scalarEndpoint` over every opaque column: the value must be exactly one non-blank `Text`. A list is rejected with "must be a single value, not a list"; anything else with "must be one non-blank scalar value". | new test "DERIVED_FROM rejects a list-valued or whitespace-only opaque sourceRecordId" covers `TextList(Vector(""))`, `TextList(Vector("   "))`, `TextList(Vector.empty)`, `Text("   ")`, `NullValue` and a single-element list |
| **C2 (F5)** | `validateEdge` rejects every row when `opaqueEndpointColumns` names a column outside `{fromColumn, toColumn}`, so a spec cannot exempt the `~id` or a stable-id property. | new test "an opaque exemption that names a non-endpoint column rejects every row" |
| **C3 (F3)** | the acceptance test now asserts the emitted `~to` cell equals the raw reference. | `NeptuneCsvSpec` acceptance test, emitted-cell assertion |
| **F4 (partial)** | the rejection test covers the blank/whitespace/list/null shapes above; the mixed `TextList(Vector("a", ""))` case is now rejected by the list rule rather than asserted separately. | same test |
| **C4 (F6)** | not repaired by design: recorded as an open design question for the live-load phase, see `human-gate.md` §4a. | disclosure only |
| **C5** | this record plus a fresh gate run (`raw/gate-run-03.md`) after the repair. | gate record |

Test evidence for the repair itself, before the gate:

```
sbt "storage/testOnly dev.scholarchain.storage.neptune.NeptuneCsvSpec"
[info] Passed: Total 12, Failed 0, Errors 0, Passed 12
```

F2 and the out-of-scope `Csv` separator observation remain open and are not claimed closed.
