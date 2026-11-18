# D7 — consolidated scope proposal for all five vector indexes

**STATUS: PROPOSAL FOR ONE SCOPE-APPROVAL DECISION. Not an approval.**
Prepared 2026-11-18 by the orchestrator from a read-only trace by `rag-engineer`. Sources: every
claim below cites `file:line` and was checked against the working tree, not recalled.

D7 asks: *which of the five vector indexes may be exercised at this milestone?* Ratification
condition **C1** requires the exact index names, source artefacts and producer-to-index mapping
before you decide. This is that mapping, plus the work and cost each scope implies.

---

## 1. The headline, before any detail

**None of the five indexes has a producer.** Every index has a renderer; **no renderer has a
production caller**, and no production code calls `SemanticIngestionPipeline.run`. The ingestion
chain itself exists end-to-end in code — the missing link is at *both* ends: an artefact → the
typed `*Input`, and a caller.

Stated plainly: this milestone cannot "exercise five indexes" by configuration. Each index is a
piece of work.

## 2. What is verifiably true today

1. All five names are declared in four places that agree: `SemanticDocument.scala:28-56`,
   `VectorIndexSchema.scala:33-128`, `StorageNames.scala:16-23`, `scholarchain-config.conf:145-150`.
2. Renderers exist for all five but are called only from tests
   (`SemanticRetrievalContractSpec.scala:62-149`); grep over `modules/*/src/main` finds no caller.
3. The write path is complete in code:
   `SemanticIngestionPipeline.run` → `workItemOf` → `VectorBatchPlanner` → `VectorStore.upsert` →
   `S3VectorsAdapter.upsert` → `S3VectorsSdkRuntime.putBatch` → `client.putVectors`. Only the first
   link and the caller are absent.
4. **Only two** semantic artefacts are exported: `semantic-researcher-profile` (40 rows) and
   `semantic-work-summary` (85 rows) (`GraphExporter.scala:283-289`). Community summaries are built
   (`SemanticBuilder.scala:145-155`) but **never written**.
5. The export manifest declares **no** vector index for any table:
   `LoadManifest.s3Vectors(..., Map.empty)` (`GraphExporter.scala:303`) — every row records
   `hasVectorIndex=false`, `vectorDimension=0`.
6. Retrieval reads **four** of the five kinds (`SemanticContextAgent.scala:204-256`).
   `paper-abstract-v1` is read by **nothing**, so it would be write-only even if populated.
7. **No abstract text exists in the repository.** DBLP, Crossref and OpenCitations all set
   `abstractTextRef = None`; OpenAlex writes only a synthetic pointer `"<openAlexWorkId>#abstract"`
   (`OpenAlexNormalizer.scala:161-163`) that no code resolves. The in-repo OpenAlex samples contain
   no `abstract` or `abstract_inverted_index` key.
8. Several metadata keys are **allowed but never emitted**, so a filter on them cannot match:
   `identityScope` (`EmbeddingMetadata.scala:72`), `researcherId`/`communityId` on the path index,
   `topicId`/`institutionId` on researcher/paper/path
   (`DeterministicRenderers.scala:154-155, 194-195, 234-235, 275-276`). Query filters are not
   validated against the allowed set (`S3VectorsSdkRuntime.scala:514-524`), so such a filter fails
   silently rather than erroring.
9. **Unenforced drift:** `ConfigLoader` only checks the five configured names are distinct
   (`ConfigLoader.scala:447-458, 560-575`). Nothing asserts configured names equal the
   `SemanticEntityKind` literals or `VectorIndexSchema`. Only the researcher anchor index is ever
   read from configuration at runtime (`AwsRuntime.scala:467-473`).
10. No index holds vectors. Nothing has been ingested in this environment.

## 3. Per-index position

| Index | Source artefact today | Producer | Retrieval reads it | Blocker |
|---|---|---|---|---|
| `researcher-profile-v1` | **Yes** — `semantic-researcher-profile`, 40 rows | Renderer only, no caller | **Yes** | needs code |
| `collaboration-community-v1` | **No** — built, never exported | Renderer only | **Yes** | needs code |
| `paper-abstract-v1` | **No** — no abstract text anywhere | Renderer only | **No** | **needs a decision** |
| `collaboration-path-v1` | **None** — paths are computed per query, never persisted | Renderer only | **Yes** | **needs a decision** |
| `topic-institution-summary-v1` | **None** — Phase 6 never reads topics; the topic table is deliberately empty (`CanonicalTablesBuilder.scala:298-300`) | Renderer only | **Yes** | needs code |

### `researcher-profile-v1` — the only index close to usable

*Needs:* an export→`ResearcherProfileInput` builder and a production runner calling
`SemanticIngestionPipeline.run`, plus ledger wiring. Field gaps: `displayName`, `topics`,
`institutions`, `coauthorNames`, `evidenceWorkIds` have no exported source; `identityStatus` and
`summarySentence` have no target.

*Owners:* `rag-engineer` (builder, runner); `spark-engineer` (widen the export or record the fields
as unavailable); `domain-engineer` (is identity scope a filter or a metadata fact?).

### `collaboration-community-v1`

*Needs:* export `semantic-community-summary`; add `topMemberNames`, `sharedTopics`, `institutions`
and the year window to that frame; builder; runner.

*Owners:* `spark-engineer` (export + frame), `rag-engineer` (builder/runner), `domain-engineer`
(should community retrieval accept `topicId`/`institutionId`, which can never match today?).

### `paper-abstract-v1` — a decision before any work

Two independent blockers. It is **unreachable from retrieval** (no `Paper` request exists in
`SemanticContextAgent`), and **there is no abstract text in the repository** — only a pointer that
nothing resolves. Making this index real needs abstract acquisition, which is a **provenance and
licensing question**, not just an engineering task: the dataset licences in `datasets/licenses/`
govern what may be stored and re-served. This is why it is classed *needs a decision* rather than
*needs code*.

### `collaboration-path-v1` — a decision before any work

There is **no artefact at all**. Shortest paths are computed per query by `PathFinderAgent.find`
and never persisted, so there is nothing with a stable id to embed. Either a static path artefact
model is defined (with a `pathId` policy) or this index is dropped for the milestone. Embedding
per-query paths at request time would be a different design entirely.

### `topic-institution-summary-v1` — the most work

Phase 4 does produce topic rows (`ExternalNormalizeJob.scala:479-482`) but Phase 6 never reads them
(`CanonicalTables.scala:193-197`), and there is no researcher→institution affiliation aggregation.
*Needs:* topic ingestion into Phase 6, affiliation aggregation, export, builder, runner, plus a
decision on the summary grain and on the `topicId`-only vector key versus the
`topicId@institutionId` document id (`SemanticIngestionPipeline.scala:641`).

## 4. Validation required for any approved scope

Per index, before any claim that it is "exercised":

1. **Provenance** — record input snapshot, checksum, licence, source, transformation code and output
   location for the artefact that feeds it (`CLAUDE.md` requires this for every transformation).
2. **Count** — actual documents ingested, and the count read back from the index. A write that
   silently drops documents is the failure mode this catches.
3. **Retrieval** — at least one real query per index returning evidence, with the query text and raw
   response recorded. An index that answers nothing is not exercised.
4. **Filter honesty** — demonstrate that any filter used actually matches, given finding 8. A filter
   on a key that is never emitted returns nothing and looks like "no results" rather than a defect.
5. **Negative control** — a query for something outside the corpus returns empty rather than
   fabricating, since fabricated evidence is indistinguishable from measured evidence at the API
   boundary.

## 5. Cost — and the finding that changes the argument

- **Embeddings: $0 for this milestone.** `voyage-4-lite` is **$0.02 per 1M tokens** and the first
  **200 million tokens are free for every account** (Voyage pricing, verified 2026-11-18).
  10,000 documents at ~200 tokens each is **~2M tokens — about 1% of the free allowance**.
- **S3 Vectors storage: negligible, and VERIFY.** 10,000 vectors × 1024 dimensions × 4 bytes ≈
  **41 MB**. At any plausible per-GB rate this is under a cent. **The AWS Price List API exposes no
  service code containing "vector"** (checked 2026-11-18), so the exact rate could not be retrieved
  there and is not stated here rather than guessed.
- **S3 Vectors requests: trivial.** 10,000 vectors ÷ 500 per `PutVectors` call = **20 calls**, plus
  query traffic. Both are far below the published 1,000 requests/sec/index limit.
- **The transient egress proxy**, only if an index needs external calls: cents per window at
  $7.36/month-equivalent (D10, approved 2026-11-18).

**Combined incremental cost of any D7 scope: effectively $0 within the free token allowance.**
The binding constraint is **not** the vectors — it is **Neptune at $67.89/month** for any window
that runs the graph side, which consumes the `$25` cumulative ceiling on its own. So D7 is
affordable at any scope; the budget pressure lives in D4's runtime windows, not here.

## 6. Scope options for your decision

| Option | Indexes | Work | Dependencies | Cost |
|---|---|---|---|---|
| **A — minimum honest** | `researcher-profile-v1` | builder + runner + ledger wiring; widen or accept export gaps | none beyond code | **$0** |
| **B — as above +** | A **+** `collaboration-community-v1` | plus community-summary export and frame fields | one Spark export | **$0** |
| **C — all five** | all | plus topic ingestion into Phase 6, affiliation aggregation, a path artefact model, **and abstract acquisition with a licensing decision** | **three decisions** (`domain-engineer` / human) | **$0** in tokens |

My recommendation is **A**, with B as the stretch if the community export is cheap, because A is
the only index whose source artefact exists today and whose retrieval path already asks for it. C is
not a bigger version of A — it needs decisions about data that does not exist in the repository,
including one (abstracts) with licensing consequences.

Approving C without those decisions would produce an approval the code cannot honour.

## 7. Decision — **DECIDED 2026-11-18 (human): scope A**

**Approved scope: A — `researcher-profile-v1` only.**

- **Scope approved:** **A ☑**   B ☐   C ☐   Other: —
- **`paper-abstract-v1`:** **excluded for this milestone** (no abstract text exists in the
  repository; acquisition is a licensing decision, not taken here)
- **`collaboration-path-v1`:** **excluded for this milestone** (no persisted artefact; paths are
  per-query and carry no stable id)
- **`topic-institution-summary-v1`:** **excluded** (Phase 6 does not read the Phase 4 topic output
  and no affiliation aggregation exists)
- **`collaboration-community-v1`:** **excluded** (built but not exported)
- **Config-vs-literal drift cross-check** (finding 9): **not answered by this decision** — remains
  an open follow-up, owner `domain-engineer`. Recorded because the drift is real whether or not a
  test is added: `ConfigLoader` checks distinctness only.

**Consequence, stated so it is not mistaken later:** with scope A, exactly one of five indexes may
be claimed as exercised. Any document or report asserting that the milestone populated five vector
indexes would be false, and the other four must be described as **defined, provisioned and empty**.
The Terraform module still creates all five indexes (`locals.vector_index_names`) because the
schema contract requires five; creating them is not exercising them.

- **Decided by / date / initials:** human architect (MN), 2026-11-18

## 8. What this proposal does not establish

- No index has been ingested, so no index is proven to work against S3 Vectors.
- The S3 Vectors storage rate is unverified (§5) and is the one number an approval should not be
  read as if it were measured.
- Whether S3 Vectors errors or silently returns empty for a filter on an unemitted key is unknown;
  §4.4 is written to expose that either way.
- Whether abstracts exist in any retained upstream snapshot **outside** this repository is unknown;
  §3 treats that as a decision, not an assumption.
