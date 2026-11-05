# S10 — read-only review request

Date: 2026-11-04. Reviewer: `code-reviewer` (read-only). Owner of the reviewed code:
`storage-engineer`. This file is the request, not the verdict.

## Scope

Review the Phase 7 implementation and records, under owner scope
`modules/storage/**` and `docs/agent-runs/phase-07/**` only:

1. `modules/storage/src/main/scala/dev/scholarchain/storage/**` — ports, adapters,
   fakes, config, ids, manifest reader, row sources.
2. `modules/storage/src/test/**` and `modules/storage/src/contract/**` — tests.
3. `docs/agent-runs/phase-07/{decisions.md,preconditions.md,reports/**}`.

Do **not** review Phase 6 sources, `build.sbt`, or `infra/**`; Phase 7 changed none.

## Questions

1. **Gate conformance.** Does each requirement hold in code, not just in prose?
   - Long text is not stuffed into vector metadata (metadata size caps + `textRef`).
   - Neptune identifiers match Spark output identifiers (`sch1:` validation, pass-through).
   - `COAUTHORED_WITH` edges are traceable to supporting work evidence (`evidenceWorkIds`
     required, every element a stable id).
   - DynamoDB keys support the stated access patterns; access patterns are asserted.
   - Loaders are idempotent (stable keys; conditional writes; duplicate-key handling).
   - AWS integration tests are bounded and separately enabled (2 gated, 2 skipped).
   - Deletion is not implemented anywhere.
2. **Honesty.** Does any report claim a live AWS load, matcher quality, corpus scale, or
   close an inherited obligation that Phase 7 did not close?
3. **Failure handling.** Are malformed rows / metadata / manifest rows rejected with a
   reason rather than silently dropped or padded?
4. **One-writer / authority.** Did any file outside `modules/storage/**` and
   `docs/agent-runs/phase-07/**` change?
5. **D1 honesty.** Is the Parquet-is-not-readable limitation stated where a reader
   would hit it (code error message, report, decisions), rather than hidden?

## Evidence to cite

- `storage/Test/test` and `storage/Contract/test` output (counts in the S9 report §1).
- `bash scripts/build/check.sh` result.
- `git status --porcelain` for the changed-file boundary.

## Verdict format

APPROVE / APPROVE WITH CONDITIONS / REQUEST CHANGES, with severity-ranked findings
(BLOCKING / MAJOR / MINOR / NIT) and the exact file and line for each.
