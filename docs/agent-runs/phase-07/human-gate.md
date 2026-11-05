# Phase 7 human gate — storage adapters and loading

Status: **HUMAN DECISION RECORDED** — the human architect filled §6.1–§6.6 by hand on
11/05/26 and selected **APPROVE WITH CONDITIONS** (§6.4). §6.5 records the accepted commit
hash. Every agent-assembled statement below is factual record only and is not an approval;
where agent text was outdated it has been corrected rather than rewritten.

Date assembled: 2026-11-05. Phase 6 is ratified (2026-11-04, MN). Working tree HEAD
`0558fdc`; all Phase 7 work was **uncommitted** when the gate was assembled.

---

## 1. Evidence

| Item | Value |
|---|---|
| Gate command | `bash scripts/build/check.sh` (approved wrapper) |
| Gate exit code | **0** |
| `[error]` lines | **0** |
| Marker | `.github/.last-test-run` — `status=PASS`, `recorded_at=2026-11-05T17:59:47.621Z` |
| Freshness | no source file newer than the marker (0 files) |
| `storage/Test` | **97 passed, 0 failed, 0 errors** |
| `storage/Contract` | **23 passed, 0 failed, 0 errors, 2 skipped** (gated AWS suites) |
| Gate record | `raw/gate-run-03.md` (supersedes `raw/gate-run-02.md` and `raw/gate-run-01.md`) |
| Storage report | `reports/S9-storage-report.md` |
| Handoff limitation | `reports/data-handoff-limitation.md` |
| Phase 6 proposal | `proposals/phase-06-ndjson-sibling-export.md` (unapplied) |

All other suites passed in the same gate (0 failures): core, entity resolution, hadoop,
tests, root, and Spark (`sparkAnalytics`, Scala 2.12.21).

## 2. What is delivered

- **Ports/adapters/fakes/contract tests** for ordinary S3, Neptune, DynamoDB, S3 Vectors.
- **Ordinary S3**: six prefixes, version-shaped keys, content hashes, run manifests.
- **Neptune**: five vertex labels, eight relationship types defined (two have Phase 6
  source rows), coauthor-edge properties, evidence-pointer validation, stable-id checks,
  read-only port. One documented exemption exists: `DERIVED_FROM`'s `sourceRecordId` is a raw
  upstream reference, so it is exempt from the stable-id shape — but only if it is the
  `~from`/`~to` column and a single non-blank scalar (see §4a for the open target-model
  question).
- **DynamoDB**: five required tables plus optional metric cache, explicit `pk`/`sk`,
  conditional writes, TTL only on disposable data.
- **S3 Vectors**: five required indexes, stable vector keys, compact filterable metadata,
  long text behind an S3 `textRef`, batching, retry, rejected-vector recording.
- **OpenSearch**: intentionally omitted, recorded in `reports/S6-opensearch-omission.md`.
- **Gated AWS suite**: present, bounded, skipped by default, never run.

## 3. Review record

- **Round 1** (`reviews/S10-review-round-01.md`): REQUEST CHANGES — 1 BLOCKING,
  6 MAJOR, several MINOR. All BLOCKING/MAJOR repaired.
- **Round 2, scoped follow-up** (`reviews/S10-review-round-02.md`): **APPROVE WITH
  CONDITIONS** on the repairs. One new MAJOR (`DERIVED_FROM` endpoint over-rejection) was
  fixed in round 3 via per-spec `opaqueEndpointColumns`; the four guard gaps were closed
  with proxy-based and per-spec tests.
- **Round 3, scoped confirmation** (`reviews/S10-review-round-03.md`): **CONFIRMED WITH
  CONDITIONS**. The reviewer upheld the repair mechanism for scalar endpoints and confirmed
  both guard tests catch the two realistic mutations, then found one new MAJOR (F1: a
  list-valued opaque endpoint could still render an empty `~to`) and two MINOR gaps
  (F3: the emitted cell was not asserted; F5: the exemption was not structurally limited to
  endpoints). F1, F3 and F5 were repaired and tested before this record; F2, F4 and the
  out-of-scope `Csv` separator observation remain open and are not claimed closed.
- **Human condition 1 is satisfied**: the scoped round-3 confirmation review named in
  §6.4 condition 1 has been obtained and its required repair is complete
  (`reviews/S10-review-round-03.md`).
- Review independence: separate session/context, but the **same `deepseek-flash` family**
  as the implementation. This is **not** cross-model validation; shared blind spots are
  possible.

## 4. Remaining limitations (disclosed)

1. **Live row load is not performed.** Phase 6 manifests are metadata-only; records are
   Parquet-only; `storage` reads CSV/NDJSON only. The S3 adapter is verified locally on
   real Parquet bytes; Neptune, DynamoDB and S3 Vectors need a row-level interchange file
   for a live load. See `reports/data-handoff-limitation.md`.
2. **Live AWS is untested.** No bucket, table, cluster or vector index was created or
   contacted. The two AWS suites are gated off.
3. **OpenSearch is omitted** by D3; the conditions that would reopen it are recorded.
4. **Inherited Phase 6 obligations remain open**: E7 (`release()`), the `per-work-self-join`
   disclosure, the two M3 items `APPLIED, NOT EXERCISED`, n3 (one work node per source
   record), and the unasserted `work.sourceRecordId` vs `provenance.sourceRecordId`
   relation. Phase 7 does not claim any of them closed.
5. **`DynamoAttributes.fromAttributeValue`** maps unsupported attribute kinds (binary,
   sets, maps) to `NullValue`. Phase 7 never writes those kinds; a reader of a table that
   contains them would see nulls. Recorded for a later phase.
6. Two real-export Test cases are existence-guarded and skip on a clean checkout.

### 4a. Raised after the human decision (not covered by §6.3)

Round 3 found one design question that this phase cannot settle and that §4 (1–6) does not
list, so it is recorded separately rather than renumbered into the accepted set:

- **`DERIVED_FROM` target model.** Its `~to` is the raw upstream `sourceRecordId`, exempted from
  the stable-id check, but every vertex this schema creates is keyed on a `sch1:` id. A loaded
  edge therefore points at a vertex that does not exist. Nothing is at risk today (no Phase 6
  source rows for `DERIVED_FROM`, and live load is deferred under Option C). Whether the fix is a
  vertex keyed by source record or an external-reference relationship is a **live-load-phase**
  decision for `storage-engineer` with the human architect, before Option A or B.

## 5. S0 decision authorization (item 2 of the work order)

`decisions.md` records H0, D1, D2 and D3 from the human's instruction of 2026-11-04. When this
record was assembled its signature block was blank, so the decisions were recorded but not
formally authorized. **The human authorized them in §6.1 on 11/05/26**; that hand-filled
section is the authorization, and no agent signature exists or is claimed.

## 6. Human decisions (hand-filled by the human of record)

### 6.1 Authorize S0 decisions

- H0 — lightweight preflight instead of a Phase 6-style preconditions gate: AUTHORIZED as recorded
- D1 — CSV manifests as load index; CSV/NDJSON row sources; Parquet refused: AUTHORIZED as recorded
- D2 — local verification only; AWS suite gated and not run: AUTHORIZED as recorded
- D3 — OpenSearch intentionally omitted: AUTHORIZED as recorded

Initials: MN   Date: 11/05/26

### 6.2 Select the data-handoff path

- [ ] **A** — authorise a Phase 6 amendment (NDJSON siblings; `spark-engineer`; no new deps)
- [ ] **B** — authorise a `parquet-hadoop` pin for `storage` (`dependency-updater`)
- [x] **C** — accept Phase 7 as local verification only; defer live row loading

Selection: C   Initials: MN   Date: 11/05/26

### 6.3 Accept or waive remaining limitations

- Accepted limitations (list or "all disclosed limitations accepted"): Accepted limitations: all disclosed limitations in §4 (1–6) are accepted, including:
live AWS untested; live row load deferred; OpenSearch omitted; inherited Phase 6
obligations still open; unsupported DynamoDB attribute kinds read as null; and the two
existence-guarded tests.

Additional disclosure accepted: no round-3 confirmation review was obtained, and all
reviews are same-model-family (not cross-model validation).

### 6.4 Phase 7 completion decision

- [ ] APPROVE Phase 7 as delivered (local verification)
- [x] APPROVE WITH CONDITIONS (list): . A scoped round-3 confirmation review of the DERIVED_FROM/opaque-endpoint repair and the
   new guard tests is completed before any commit.
2. Live AWS conformance remains out of scope until infrastructure is separately authorised.
3. A row-level handoff (Option A) is authorised only as a separate Phase 6 amendment.
- [ ] REQUEST CHANGES (list): ______________________________________________________

### 6.5 Commit acceptance

- Accepted commit hash: e0788650bd554522492850f845ab27e042ae7bed
- (Hand-filled by the human of record on 11/05/26 from the post-commit record in §7. The agent
  did not write, suggest in place, or initial this field.)

### 6.6 Signature

- Human: Minh Ngo
- Initials: MN   Date: 11/05/26
- Signature: MN

---

No approval field above was written by an agent. The human of record filled §6.1–§6.6 by hand
on 11/05/26.

---

## 7. Post-commit record (agent-assembled; not part of the decision)

- Phase 7 was committed at **`e078865`** — "feat(phase-07): add storage adapters, loading
  ports and the human gate record" — 79 files, 7,167 insertions, on branch `master`.
- The commit carries `modules/storage/**` and `docs/agent-runs/phase-07/**` only.
  `.vscode/tasks.json` remains untracked and excluded, as in every previous phase commit.
- **Nothing was pushed.** `origin/master` still points at `0558fdc`.
- **No AWS resource was created, changed or destroyed**, no Terraform was run, and no
  deployment script was executed.
- The gate cited in §1 (`raw/gate-run-03.md`) covers exactly the tree this commit contains.
  This file cannot contain the hash of the commit that introduces it, so the hash is
  recorded here one commit later, following the Phase 1/3/4/6 precedent.
- §6.5 now carries the human's hand-entered acceptance of `e078865`. The hash was published
  here in §7 for the human to read and copy; accepting it remained a human action, and the
  agent neither filled §6.5 nor initialled it.
