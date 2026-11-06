# Phase 8 human gate — embeddings and S3 Vectors

Status: **HUMAN DECISION RECORDED** — the human architect filled §6.1–§6.5 by hand on
11/05/26 and selected **APPROVE WITH CONDITIONS** (§6.1). Every agent-assembled statement below
is factual record only and is not an approval.

Date prepared: 2026-11-05. Phase 7 is accepted **with conditions** (11/05/26, MN, accepted
commit `e078865`). Baseline HEAD at Phase 8 start was `4b4430d`, tree clean except the
untracked `.vscode/tasks.json` that every prior phase excluded. Phase 8 was committed at
`feea562`; `origin/master` is still `4b4430d` (nothing pushed).

---

## 1. Evidence

| Item | Value |
|---|---|
| Gate command | `bash scripts/build/check.sh` (approved wrapper, no arguments) |
| Gate exit code | see `raw/gate-run-03.md` |
| `[error]` lines | see `raw/gate-run-03.md` |
| Marker | see `raw/gate-run-03.md` |
| Freshness | see `raw/gate-run-03.md` |
| Gate records | `raw/gate-run-01.md` (storage only), `raw/gate-run-02.md` (storage + rag), `raw/gate-run-03.md` (final tree after the round-02 repairs) |
| Storage report | `reports/S1a-storage-report.md` (S1a, S1c, S1d) |
| Storage ingestion report | `reports/S1b-storage-report.md` |
| Rag report | `reports/S2a-rag-report.md`, `reports/S2b-rag-report.md` (S2b, S2c, S2d) |
| Review | `reviews/S3-review-round-01.md` (REQUEST CHANGES), `reviews/S3-review-round-02.md` (REQUEST CHANGES), `reviews/S3-review-round-03.md` (CONFIRMED WITH CONDITIONS) |
| AWS requirement | `pending-aws-ingestion.md` — **PENDING — NOT SATISFIED** |
| Status | `status.md` |

## 2. What is delivered

- **Deterministic semantic documents** for researcher profiles, communities, papers,
  collaboration paths and topic/institution summaries: sorted inputs, fixed separators, no
  clock, randomness, locale or host name. Stored metrics are quoted, never recomputed.
- **Chunking** with a stated policy, word-boundary overlap and per-chunk SHA-256.
- **Embedding model versioning**: a model-version id is part of every vector key and every
  metadata bundle; a model change re-embeds instead of silently skipping.
- **Content-hash deduplication**: unchanged text under the same model is skipped; changed
  text gets a new key; the old key is enumerated in a supersession ledger.
- **Retry tracking**: bounded retries on a transient model error, per-item attempt counts,
  and a `RunLedger` stage row that carries attempts, retries, written, skipped, rejected
  and per-item failures — including a terminal **failed** row on a fatal abort.
- **Integration with the Phase 7 adapters**: records are validated by the real
  `VectorBatchPlanner` for all five required indexes, and the text pointer is carried both
  on `VectorRecord.textRef` and in the `textRef` metadata key now declared by all five
  allow-lists.
- **Ordinary-S3 text store** under the `semantic-context` prefix with a verified SHA-256.
- **Compact semantic context** for the synthesis agent, with a fixed banner stating that
  exact counts, shortest paths, components and bridge metrics come from graph or metric
  stores, never from vector similarity.
- **Retrieval scoped to one embedding model version**, with superseded and pointer-less
  hits dropped and counted.
- **Local contract and retrieval tests** with deterministic fixtures and fixed expected
  neighbours.

## 3. Review record

- **Round 01** (`reviews/S3-review-round-01.md`): **REQUEST CHANGES** — no BLOCKING,
  5 MAJOR, 10 MINOR, 3 nits.
  - M1 mixed-model retrieval — repaired; verified FIXED in round 02.
  - M2 fatal abort left `status=started` — repaired in three stages: the terminal `failed` row
    (S1d), a total three-attempt terminal write (S2e), verified in code.
  - M3 cost/object counts and stale report references — object counts measured and reported;
    **no cost figure is measured or modeled**, so this gate item stays **partially
    unsatisfied**; work-order references corrected.
  - M4 stale gate/status records — repaired (`status.md` rewritten, `raw/gate-run-02.md` added,
    this file's gate reference now matches the run that exists).
  - M5 replaced content never superseded — repaired (supersession ledger plus orphan-chunk
    retirement for shrinking documents; **nothing is deleted**).
  - MINOR m1–m6, m8, m10 repaired; m7, m9 and n1–n3 recorded as disclosed limitations in §4.
- **Round 02** (`reviews/S3-review-round-02.md`): **REQUEST CHANGES** — no BLOCKING, 5 MAJOR
  still partial, plus new findings NF1–NF9. Repaired by S2e (terminal-row totality, mandatory
  supersession ledger) and S2f (orphan-chunk retirement), and by corrections to this file and
  `status.md`.
- **Round 03** (`reviews/S3-review-round-03.md`), scoped confirmation of the repairs:
  **CONFIRMED WITH CONDITIONS** — no BLOCKING, no MAJOR. NF1–NF7 FIXED, NF8 carried and
  disclosed in §4.11; three MINOR documentation conditions (N1–N3) applied to this file and
  `status.md` before the human decision is taken.
- Review independence: a separate session and context, but the **same `deepseek-flash`
  family** as the implementation. This is **not** cross-model validation; shared blind spots
  are possible.

## 4. Remaining limitations (disclosed, not fixed)

1. **No live AWS ingestion.** No vector index, S3 write, DynamoDB write or Bedrock
   invocation occurred. The README requirement for a bounded ingestion of at least 10,000
   vectors is **PENDING — NOT SATISFIED**.
2. **No cost, throughput or latency measurement, measured or modeled.** Live figures are
   PENDING with the ingestion.
3. **The embedding model is a deterministic local test double**; Bedrock's descriptor is
   declared but disabled and returns a typed error without a network call.
4. **The S3-backed content-hash ledger rewrites one TSV object per accepted chunk**
   (quadratic at 10,000 vectors); `BlobSupersessionLedger.record` has the same
   read-modify-write shape; and text objects are model-version scoped, so a model upgrade
   duplicates identical text. Recorded as a live cost risk.
5. **Live deletion of superseded vectors is not implemented.** The supersession ledger makes
   stale keys enumerable — including retired chunk keys when a document shrinks and a ledger
   directory is supplied — but the vectors and text objects remain in place. Deleting live
   data requires separate human approval and a destructive-path hook.
   Orphan detection is limited to the **documents present in the run**: a sibling document of
   the same document type that was not re-rendered would have its chunks retired if a
   directory is supplied, so a run must re-render every document of a type it retires. An
   in-memory ledger cannot be enumerated at all, and in that case the run succeeds with
   `orphansSuperseded == 0` rather than failing. `orphansSuperseded` is reported in the run
   result but **not** in the `RunLedger` stage row.
   A retired key enters the same dropped set as a replaced key, so retrieval would also
   suppress a future valid vector with that key. That is unreachable today because a vector
   key embeds the text hash and identical text is skipped rather than re-written, but it is
   not enforced by a test.
6. **`topic-institution-summary` uses the topic's stable id as the vector entity id**, so two
   institutions of one topic share an entity id. The institution and topic ids are carried
   on the retrieved context item and rendered, but the institution is not part of the
   vector identity.
7. **`InMemoryVectorStore` ranks by Euclidean distance** while indexes declare `cosine`;
   equivalent only because every vector is L2-normalised. The local embedder's tokenisation
   depends on JDK Unicode tables while its id stays `local-hashing-v1`; the golden test
   fails loudly on a JDK change.
8. **Retrieval without a supersession ledger returns stale vectors**, and an ingestion run
   without a ledger cannot enumerate the vectors it replaced. Ingestion therefore **requires**
   a supersession ledger (a compile-time parameter); retrieval keeps it optional and calls
   that path a disclosed fallback.
9. **The terminal-stage fallbacks lose measurement.** If the measured stage row cannot be
   written, the pipeline retries with normalised counters and finally with an all-zero row;
   the last of those proves the run ended but not what it measured.
10. **Inherited Phase 6 and Phase 7 obligations remain open**: E7, `per-work-self-join`,
    the two M3 items, n3, OpenSearch omission, and the `DERIVED_FROM` target-model question.
    Phase 8 does not claim any of them closed.
11. **The supersession ledger validates the shape of an entry, not its meaning.** A caller
    that swaps `previousVectorKey` and `nextVectorKey` records a backwards supersession, and
    retrieval would then drop the current vector instead of the stale one. Today the only
    caller is the ingestion pipeline, which records the direction correctly; a future caller
    must not construct entries by hand.
12. **The gate console is not committed.** `raw/gate-run-03.md` records its line count and
    SHA-256, but the console itself lives outside the repository, so an auditor cannot
    re-derive the hash. The marker in `.github/.last-test-run` is the in-repository evidence
    for the same run.

## 5. Scope statement

Phase 8 changed `modules/storage/**` and `modules/rag/**` and added
`docs/agent-runs/phase-08/**`. No Terraform, no infrastructure, no deployment script, no
service route, no Phase 6 or Phase 9 artifact, and no `tests/**` change.

## 6. Human decisions (to be hand-filled by the human of record)

### 6.1 Accept the Phase 8 local verification

- [ ] APPROVE Phase 8 as delivered (local verification only)
- [x] APPROVE WITH CONDITIONS (list): 
1. This approval covers LOCAL VERIFICATION ONLY: the gate recorded in
   raw/gate-run-03.md (exit 0, 0 [error], marker 2026-11-06T03:33:45.670Z), the three review rounds, and the disclosed limitations in section 4.
2. The README Phase 8 requirement for a bounded AWS ingestion of at least 10,000 vectors is NOT met and is NOT accepted by this approval.
3. Approval becomes effective only after the Phase 8 sources are committed and the accepted commit hash is recorded in section 6.4.
4. Limitations 1-12 in section 4 are accepted as disclosed, not waived.
5. The DERIVED_FROM target-model question remains open for the live-loading phase and is not decided here.
- [ ] REQUEST CHANGES (list): ______________________________________________________

Initials: MN   Date: 11/05/26

### 6.2 Acknowledge that AWS ingestion is NOT satisfied

- [x] I acknowledge the AWS ingestion requirement is PENDING — NOT SATISFIED
- [ ] I authorise a separate live-ingestion phase (requires Terraform plan review first)

Initials: MN   Date: 11/05/26

### 6.3 Accept or waive the remaining limitations

Accepted limitations: all disclosed limitations in section 4, items 1-12, including: no live AWS ingestion; no cost, throughput or latency figures; local deterministic test double instead of a real embedding model; quadratic blob-ledger writes; no live deletion of superseded vectors and the retired-key suppression caveat; topic-institution sharing a vector entity id; Euclidean-vs-cosine local ranking and JDK Unicode dependence; retrieval without a supersession ledger returning stale vectors; terminal-row fallbacks losing measurement;shape-not-meaning validation in the supersession ledger; the uncommitted gate console; and the inherited Phase 6/7 obligations.

Initials: MN   Date: 11/05/26

### 6.4 Commit acceptance

- Accepted commit hash: feea5627401d681c9ac97150d08a6eadbd787f60
- (Recorded on 11/05/26 from the post-commit record in §7, at the human's explicit
  instruction. The agent did not choose or infer this hash; it is the commit that contains
  this file's signed §6.1–§6.3.)

### 6.5 Signature

- Human: Minh Ngo
- Initials: MN   Date: 11/05/26
- Signature: MN

---

No approval field in §6.1, §6.2, §6.3 or §6.5 was written by an agent.

---

## 7. Post-commit record (agent-assembled; not part of the decision)

- Phase 8 was committed at **`feea562`** — "feat(phase-08): add semantic embeddings and S3
  Vectors ingestion" — 45 files, 12,195 insertions, 7 deletions, on branch `master`.
- **Superseded history:** an earlier pair of commits (`4322f0b` feature, `458ea76` hash
  record) was created and then removed at the human's request with `git reset --mixed
  4b4430d`, which preserved every file change. `feea562` is the commit that carries the
  Phase 8 work, and it is the hash recorded in §6.4. Any reference to `4322f0b` elsewhere in
  the phase record refers to that removed attempt and is not the accepted commit.
- The commit carries `modules/storage/**`, `modules/rag/**` and `docs/agent-runs/phase-08/**`
  only. `.vscode/tasks.json` remains untracked and excluded, as in every previous phase commit.
- **Nothing was pushed.** `origin/master` still points at `4b4430d`.
- **No AWS resource was created, changed or destroyed**, no Terraform was run, and no
  deployment script was executed.
- The gate cited in §1 (`raw/gate-run-03.md`) covers the tree this commit contains: the
  marker `2026-11-06T03:33:45.670Z` postdates every source change in it.
- This file could not contain the hash of the commit that introduced it, so §6.4 is updated
  by a separate follow-up commit, following the Phase 1/3/4/6/7 precedent.
