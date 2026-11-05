# Phase 6 work order — temporal coauthorship graph and Spark analytics

Status: **PREPARED** by the orchestrator, 2026-11-01. This is **not** a
ratification record and records no human decision. The human decisions that
authorise this phase are in `docs/agent-runs/phase-06/preconditions/human-gate.md`
(signed by Minh Ngo, 2026-11-01, accepted commit
`b92ec8e87a64f2c33e96aa9cb1e426cb5c04e4c3`).

Baseline: HEAD `971be0e` ("phase-06 evidence: record human gate commit hash"),
working tree clean at the time of preparation.

## Authority

- Assignment: `README.md` "Phase 6: build the temporal coauthorship graph and run
  Spark analytics" (lines 1249-1330), including its eleven required jobs, its
  operational requirements and its gate.
- Ownership (`docs/agents.md` matrix):
  - `spark-engineer` owns `modules/spark/**` — graph construction, graph
    analytics, evidence-path generation, **and the Spark graph assertions in
    `modules/spark/src/test/scala/**`**.
  - `build-engineer` owns `build.sbt`, `project/**` except
    `project/Dependencies.scala`, and the root build-policy test sources under
    `src/{test,contract}/scala/dev/scholarchain/build/`.
  - `dependency-updater` owns version **values** in `project/Dependencies.scala`.
  - `entity-resolution-engineer` owns `modules/entity-resolution/**`;
    `hadoop-engineer` owns `modules/hadoop/**`; `domain-engineer` owns
    `modules/core/**`. No Phase 6 order may edit those trees. A needed change
    there is returned to the orchestrator as `BLOCKED-ON <owner>`.
  - `test-engineer` owns `tests/**` only. `tests` is Scala 3.3.x and **cannot**
    depend on `sparkAnalytics`, so Spark assertions are never placed there.
  - `code-reviewer` is read-only in this phase.
- Constitution: `CLAUDE.md` — one writer per artifact, cross-build
  source-compatibility law, binary-version boundary law, provenance,
  definition of done (`sbt check`), no self-ratification.

## Residual risks that bind every order (RR1-RR9)

These are the nine residual risks from
`docs/agent-runs/phase-06/preconditions/review-findings-code-reviewer.md`
("Residual risks for the Phase 6 work order (R1-R9)"), renumbered **RR1-RR9** so
they cannot be confused with the Phase 6 *repair* labels. Every order must carry
them; every report must state how it is affected.

| ID | Measured fact | What it forbids |
|---|---|---|
| **RR1** | Scale is 41 files / 238,260 B: 59 DBLP + 25 OpenAlex + 10 Crossref works, 5 ORCID persons, 1 OpenCitations record. This is **not** a snapshot; the README 100k / 1M / 10k targets are **not** met. EMR is deferred (H2). | Do not claim a snapshot, corpus scale, cluster scale or "at scale" performance. Every run is labelled local/standalone with its exact input size. Do not claim the bounded EMR run. |
| **RR2** | The DBLP input is the **first 1,048,576 gzip bytes** of a daily-rebuilt 1,110,687,071-byte object. The durable artefact is `dblp-widened-2026-10-31.xml`, sha256 `fd93e58a…`. | Do not describe the DBLP input as complete or reproducible from the live URL. Cite the durable artefact and its checksum in the run manifest. |
| **RR3** | Identity coverage: 396 accepted (26.9%), 598 conflict (40.7%), 475 unresolved (32.3%). Only 1,005/1,469 pairs (68.4%) carry identifiers on both sides; one-sided identifiers are scored **0.0 by design**, not as contradiction. | Do not read a 0.0 `identifier-agreement` as evidence against a merge. Do not "improve" coverage by lowering thresholds, by string-equality joins, or by treating one-sided identifiers as conflicts. |
| **RR4** | Work identity: 75 work pairs, 0 accepted, 75 conflict. `work-identifier-agreement` is positive on zero pairs. **No work merges exist.** Work metrics are undefined (75 total < the 200 row floor). | Do not claim work deduplication, work precision/recall, or merged-work counts. Work nodes are per source record; say so in every report that shows work counts. |
| **RR5** | The Phase 5 `1.0/1.0` is **definitional** — it compares the matcher with its own rule — and is **non-compliant** as a gold-set evaluation under M2. The Phase 5 population recall interval `[0.003771, 1.000000]` **stands**. | Never present `1.0/1.0` as precision, recall, F1 or matcher quality. Never replace, narrow or recompute the Phase 5 interval. Never compute a Phase 6 "matcher quality" number. |
| **RR6** | Review labels are **rule-applied**, not human-reviewed; the label rule's author is "Minh Ngo". Non-compliant as a gold set under M2. | Do not use the Phase 5 labels as ground truth anywhere in Phase 6. Do not label new data. |
| **RR7** | Phase 4 `CONFLICT_RECORDS=26` is key-to-multi-entity **multiplicity**. Phase 5 `CONFLICT=673` is same-scheme **value disagreement**. | Never add, subtract, average or otherwise conflate the two numbers. Name which one a report means. |
| **RR8** | OpenAlex contributes 216 `openalex`-scheme and 164 ORCID identity links: **volume** from a source that publishes author-level identifiers, not quality. | Do not present OpenAlex-derived coverage growth as accuracy improvement. |
| **RR9** | The synthetic DBLP fixture remains in the repository. | Never count it, never include it in a run, never cite it as data. Only `datasets/samples/**` and the recorded durable artefacts are inputs. |

## M2 non-waiver — binding on every Phase 6 order

The human decision M2 is **"Do not waive — treat the gold file as
non-compliant."** Therefore, in this phase:

1. `target/phase-05-er/phase05-widened-001/evaluation/metrics.json` and
   `raw/metrics-widened.json` are **not** a valid gold-set evaluation and are
   **not** an input to any Phase 6 job.
2. Any appearance of `1.0/1.0` in a Phase 6 artefact must be labelled
   **definitional consistency identity — non-compliant**, never precision,
   recall or matcher quality.
3. Phase 5 population recall `[0.003771, 1.000000]` stands; it is quoted, never
   recomputed.
4. Work precision and recall remain **undefined**.
5. The only carried-forward evidence is coverage (RR3) and identity-link volume
   (RR8).
6. No Phase 6 artefact may state or imply that the Phase 5 gate criteria
   "examples are human reviewed" and "at least 200 manually reviewed pairs"
   were satisfied.

An order that cannot satisfy a requirement without violating M2 must return
`BLOCKED-ON human architect` rather than waive it.

## Environment facts (measured, not assumed)

- Toolchain: Temurin JDK **17.0.21+9** at
  `~/.local/share/scholarchain/toolchain/jdk17`; sbt launcher 1.13.0 at
  `~/.local/bin/sbt`. `sbt -V`, `--version` and `-batch` are not supported by
  this launcher.
- The approved gate is `bash scripts/build/check.sh`; it re-stamps the
  Stop/SubagentStop marker after sbt exits. Never hand-write a marker.
- Cross-build: `core` and `entityResolution` on 3.3.9 **and** 2.12.21;
  `sparkAnalytics` on **2.12.21 only**; everything else 3.3.9.
- A bare `sbt sparkAnalytics/...` fails by design. Spark work is run as
  `sbt "++2.12.21" "sparkAnalytics/…"`, and the repository gate already performs
  the switch inside `verifyScala212Tests`.
- Versions (ledger, not to be edited here): Spark **3.5.8** (`Provided`),
  Hadoop 3.4.2, Scala 3.3.9 / 2.12.21, MUnit 1.3.6.
- `modules/spark/src/{main,test,contract}/scala/` currently contain only
  `.gitkeep`. Phase 6 is the first phase with Spark source.

## Inputs this phase consumes (all measured present)

| Artefact | Path |
|---|---|
| Phase 4 widened export (13 entity trees, incl. `author-paper`, `author-mention`, `team`, `work`, `venue`, `institution`, `identity-link`, `identifier-key`) | `target/phase-04-pipeline/phase04-widened-003/samples-2026-10-31-widened/export/entity=<type>/source=<CODE>/part-*` |
| Phase 5 decided pairs | `target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl` — **1,544** rows |
| Phase 5 identity clusters | `target/phase-05-er/phase05-widened-001/identity-cluster/part-00000.jsonl` — **20** rows |
| Phase 5 match decisions | `target/phase-05-er/phase05-widened-001/match-decision/entity=author|work/` |
| Phase 5 run manifest | `target/phase-05-er/phase05-widened-001/run-manifest.json` |
| Phase 5 evidence carried forward (coverage only) | `docs/agent-runs/phase-06/preconditions/decisions.md`, `human-gate.md` |

Inputs are **read-only**. Phase 6 writes only under its own output roots
(`target/phase-06-spark/<run-id>/`), `modules/spark/**`, and
`docs/agent-runs/phase-06/**`.

## Identity and graph rules the implementation must follow

1. **Canonical person id, and provisional identity.** The only source of researcher
   identity *merging* is a Phase 5 `identity-cluster` record with `conflicted = false`.
   A cluster with `conflicted = true` makes **no** identity claim, and its members are
   represented as **distinct provisional nodes** — one node per member, never merged with
   each other: the decision is counted as `conflicted-cluster-no-claim` and the nodes as
   `provisional-nodes-created`. A provisional node states only "this mention exists and
   its identity is disputed"; it must never be presented as a distinct real-world
   researcher, and its id must be derived from the mention it represents so no new
   identity is invented. (Human decision **D1(b)**, `decisions.md`.)
1a. **Resolved and provisional are never conflated.** Every researcher node carries an
   explicit identity status (`resolved` | `provisional`), every coauthorship edge carries
   the statuses of both endpoints, and every metric reports resolved-only and
   resolved+provisional values separately. No ranking, count or connectivity figure may
   mix the two silently, and a report must state how including provisional nodes changes
   researcher counts, connectivity and collaboration rankings.
2. **No string-equality identity.** A literal author-name join is forbidden
   (hand-off, "What Phase 6 must not do"). Name equality may never create a node
   merge.
3. **No threshold movement.** Phase 5 accept/reject thresholds are not
   parameters of any Phase 6 job and are never re-tuned.
4. **Unresolved mentions are preserved.** An author mention with no accepted
   identity is kept as an unresolved mention row with its source record id; it
   is never dropped and never promoted to a merged researcher.
5. **Self-pairs.** Edges whose two endpoints resolve to the same canonical
   researcher are dropped and counted (`self-pairs-dropped`).
6. **Pair canonicalisation.** Each logical undirected pair has exactly one
   identity: endpoints are ordered by canonical id (lexicographic), duplicate
   pairs are aggregated.
7. **Work nodes are per source record** (RR4). No work merge is invented, and
   the report says so.
8. **Conflicts are not merges, and equal-do-not-merge is not an edge veto.** The 598
   conflicted author pairs never merge and never assert sameness. They **may** contribute a
   coauthorship edge when, and only when, a real work supports that authorship pair
   (`AUTHORED` evidence on the same work); such an edge is marked
   `identity-provenance = provisional` and is never described as a verified
   researcher-level match. An edge is never created from an entity-resolution candidate
   pair alone. Phase 4 `CONFLICT_RECORDS` (RR7) is reported separately from Phase 5
   `CONFLICT`.
9. **Record-level caveat.** Every metric that counts a person is computed per
   *researcher node*, with the measured coverage (396 accepted / 1,544 pairs; 26.9%)
   printed in the run manifest and in the report, and with provisional nodes reported
   separately (rule 1a). No report may say "researcher X has N coauthors" without that
   caveat, and no report may call a provisional node a researcher without the qualifier.
10. **Determinism.** No wall-clock value enters a record; timestamps come from a
    run manifest. Rows are sorted by a stable key before writing. Re-running the
    same inputs, config and manifest produces byte-identical non-Parquet output,
    and Parquet output identical after run-id normalisation (M4).
11. **No full-graph collection.** No job may `collect()` the node or edge set to
    the driver; bounded samples go through `take(n)` with a stated `n`, or
    through a documented APSP-free sampling method.
12. **Counters and invariants.** Every job emits counts and asserts
    referential integrity: each `AUTHORED` edge endpoint exists in the node
    tables; each `COAUTHORED_WITH` endpoint exists; no negative or zero weight;
    `firstCollaborationYear <= lastCollaborationYear`.

## Design the implementation must follow

Base package `dev.scholarchain.spark`. Owned tree
`modules/spark/src/{main,test,contract}/scala/dev/scholarchain/spark/**` and
`modules/spark/src/test/resources/**`.

```
model/        Researcher, Work, Venue, Institution, Topic, AuthoredEdge,
              CoauthorEdge, Window, RunManifest
io/           Phase4ExportReader, Phase5DecisionReader, JsonLines, ParquetSink
graph/        CanonicalTablesBuilder, AuthorshipValidator, CoauthorshipGraphBuilder
metrics/      CollaborationBreadth, TeamSize
components/   ConnectedComponents
paths/        PathQueries, ComponentDiameterEstimate
community/    LabelPropagation, CommunitySummary
bridge/       BridgeScores (documented approximation), ParticipationCoefficient
core/         KCore
temporal/     WindowedAnalysis
semantic/     ProfileSummaries
export/       GraphExporter, LoadManifest
cli/          SparkAnalyticsMain
```

Additional constraints:

- `sparkAnalytics` may depend only on `core` and `entityResolution`. It must not
  import `dev.scholarchain.hadoop`, `services`, `rag`, `storage`, `tests`,
  `datasets/**`, `infra/**` or `experiments/**`.
- The module is Scala 2.12.21: no Scala 3-only construct, and no Scala 3-only
  library.
- Reuse the Phase 5 export/decision adapters if they are public in
  `dev.scholarchain.entityresolution.input`; otherwise define a Spark-local
  adapter pinned to the observed wire schema and prove it against committed
  fixture lines. Do not edit `modules/entity-resolution/**`.
- Graph algorithms use GraphX or `spark-sql`/`graphframes`-free DataFrame
  aggregation; **no new dependency may be added**. If an algorithm needs a
  library the ledger does not have, return `BLOCKED-ON dependency-updater`.
- Every job takes an explicit `Window` (year bounds) and writes the window into
  every row and every table name. Windows are configuration, never literals at
  call sites.
- Small hand-checkable fixtures are synthetic, generated in the test process,
  and never counted as data (RR9).

## Routing (implementation orders)

| Order | Owner | Scope | Depends on |
|---|---|---|---|
| **S0** | `build-engineer` | Spark forked-test JVM policy: `--add-opens` set, heap, metaspace, Netty reflection flag, applied to `sparkAnalytics` `Test` and `Contract` only, plus a build-policy assertion. No module-graph, version or Scala-line change. | — |
| **S1** | `spark-engineer` | `model/` + `io/` + `graph/CanonicalTablesBuilder` + `graph/AuthorshipValidator`; real Spark local test proving the forked JVM can start a `SparkSession` | S0 |
| **S2** | `spark-engineer` | `graph/CoauthorshipGraphBuilder`: pair mapping, self-pair drop, canonical order, aggregation, windows, evidence pointers | S1 |
| **R1a** | `spark-engineer` | S1 change for human decision **D1(b)**: conflicted-cluster members become distinct **provisional** nodes (`resolved` \| `provisional` status on every node), one per member, never merged, never presented as distinct real researchers; counters `provisional-nodes-created` and `conflicted-cluster-no-claim`; S1 tests updated | S2 |
| **R1b** | `spark-engineer` | S2 change for **D1(b)** plus review round-1 repairs: edges over provisional nodes with `identity-provenance` marking, never from candidate pairs alone; M1 real out-of-window measurement + job-level reconciliation; m1 equal-`edgeId` exclusion counted; m2 focused test additions; m3 counter naming; m4/m5 report corrections including B1's accurate provenance statement | R1a |
| **S3** | `spark-engineer` | `metrics/`: P_r, C_r, T_r, A_r, M_r, W_r and the work ids behind M_r — every component visible | S2 |
| **S4** | `spark-engineer` | `components/ConnectedComponents` + largest-component fraction + singleton count | S2 |
| **S5** | `spark-engineer` | `paths/`: bounded shortest-path queries, cached path evidence, component diameter estimate by documented sampling; no all-pairs on the driver | S4 |
| **S6** | `spark-engineer` | `community/LabelPropagation` (documented, seeded, deterministic tie-break) + membership, size, cross-community edges | S2 |
| **S7** | `spark-engineer` | `bridge/`: one documented bridge measure + `ParticipationCoefficient` + directly-connected community count; parameters and approximation recorded | S6 |
| **S8** | `spark-engineer` | `core/KCore` (+ justified alternative if needed), tested against hand-checkable graphs | S2 |
| **S9** | `spark-engineer` | `temporal/`: recompute selected metrics per window, measure deltas, state inclusion-rule comparability | S3-S8 |
| **S10** | `spark-engineer` | `semantic/`: researcher, community, path and paper/topic summaries derived from computed data and source records only | S3-S9 |
| **S11** | `spark-engineer` | `export/`: partitioned Parquet node/edge/metric/community/component/path-evidence/semantic tables + load manifests for Neptune, DynamoDB, S3 Vectors and S3. **Also carries the two M3 obligations from review round 1: bounded evidence top-k and a per-work giant-team cap with a counter.** | S2-S10 |
| **S12** | `spark-engineer` | Bounded local run over the widened inputs + run report (`reports/S12-spark-local-run.md`) with stage DAG, partition counts, shuffle metrics, graph counts, component/community counts, metric distributions, path-test results, temporal windows, rejected integrity violations and output paths. **Must re-verify the M3 fixes and state any that remain open.** | S11 |
| **S13** | `test-engineer` | Artifact-level adversarial checks on the exported Parquet/manifest **files** from `tests/**`, without importing `sparkAnalytics` | S12 |
| **S14** | `code-reviewer` | Read-only review of the phase | S13 |

Rules for every order:

- Orders **S1-S11 are sequential parts of one specialist's deliverable.** They
  are split only so no single order exceeds a reliable context budget; they must
  not produce conflicting designs.
- No subagent invokes another subagent. Routing passes through the orchestrator.
- No order edits another owner's tree. `BLOCKED-ON <owner>` is returned instead.
- Each order's report goes to
  `docs/agent-runs/phase-06/reports/<order>-<owner>.md`; raw command output goes
  to `docs/agent-runs/phase-06/raw/<order>-command-output.txt`. Failed runs are
  kept, never overwritten.

### S0 detail (first order, `build-engineer`)

Purpose: local Spark must be able to start inside the forked test JVM. Today
`sparkAnalytics` inherits only `commonSettings`, so its forked JVM has no
`--add-opens` and no explicit heap; JDK 17 refuses the reflective access Spark,
Netty and Kryo need, and the default heap is the JVM default.

Required:

1. Define the option list **once** in `build.sbt` as a named value
   (for example `lazy val sparkTestJvmOptions: Seq[String]`) with a comment that
   states why each option exists. Apply it to **`sparkAnalytics` only**:
   `Test / javaOptions ++= sparkTestJvmOptions` and
   `Contract / javaOptions ++= sparkTestJvmOptions` (append, never replace: the
   `-Dscholarchain.scala.version` option added by `commonSettings` must survive,
   and so must the `crossBuildFacts` options on the root project).
2. Minimum option set:
   - `-Xms512m`, `-Xmx4g`, `-XX:MaxMetaspaceSize=1g`;
   - `-Dio.netty.tryReflectionSetAccessible=true`;
   - `--add-opens=java.base/java.lang=ALL-UNNAMED`
   - `--add-opens=java.base/java.lang.invoke=ALL-UNNAMED`
   - `--add-opens=java.base/java.lang.reflect=ALL-UNNAMED`
   - `--add-opens=java.base/java.io=ALL-UNNAMED`
   - `--add-opens=java.base/java.net=ALL-UNNAMED`
   - `--add-opens=java.base/java.nio=ALL-UNNAMED`
   - `--add-opens=java.base/java.util=ALL-UNNAMED`
   - `--add-opens=java.base/java.util.concurrent=ALL-UNNAMED`
   - `--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED`
   - `--add-opens=java.base/sun.nio.ch=ALL-UNNAMED`
   - `--add-opens=java.base/sun.nio.cs=ALL-UNNAMED`
   - `--add-opens=java.base/sun.security.action=ALL-UNNAMED`
   - `--add-opens=java.base/sun.util.calendar=ALL-UNNAMED`
3. Prove the settings are real, not declared: expose them as build facts
   (for example `-Dscholarchain.spark.test.jvm=` and
   `-Dscholarchain.spark.contract.jvm=`) and assert in
   `src/test/scala/dev/scholarchain/build/BuildDefinitionSpec.scala` that every
   required token is present in both scopes and that the heap token is present.
   Keep the existing assertions intact.
4. Do **not** change the module graph, the Scala lines, `project/Dependencies.scala`,
   dependency scopes, the `check` alias, or any other project's options. Do not
   add a dependency.
5. Evidence: `bash scripts/build/check.sh` exits 0; `sbt "show
   sparkAnalytics/Test/javaOptions"` output recorded; the exact command lines
   and exit codes go into the S0 raw output file.
6. Report explicitly that S0 **cannot** prove Spark runs — the first executable
   proof is S1's `SparkSession` test. S0 proves the options are declared and
   applied to the right scopes.

## Review round 1 (S2) — disposition

The `code-reviewer` returned **REQUEST CHANGES**
(`docs/agent-runs/phase-06/review-findings.md`). **S2 is not approved.** The following
are binding on the orders named.

| Finding | Severity | Owner | Disposition |
|---|---|---|---|
| B1 report claims no S1 file was touched, and no change inventory exists | BLOCKING | `spark-engineer` (report) + orchestrator (inventory) | Repair order **R1**; inventory recorded at `raw/S2-change-inventory.txt` |
| M1 the counter "reconciliation identity" is algebraic, not an independent check | MAJOR | `spark-engineer` | Repair order **R1**: measure out-of-window with its own filter, enforce the identity in the job, correct the scaladoc and report |
| M2 conflicted-cluster suppression contradicts identity rule 1 | MAJOR | **human architect** | **DECIDED: option (b)** — `decisions.md` D1. Repairs **R1a** (S1 provisional nodes) and **R1b** (S2 provenance); rules 1, 1a, 8 and 9 amended |
| M3 unbounded `collect_set` and undisclosed quadratic per-work self-join | MAJOR | `spark-engineer` | **S11** implements bounded top-k and a giant-team cap with a counter; **S12** verifies |
| m1 equal `edgeId` pairs are silently excluded | MINOR | `spark-engineer` | Repair order **R1** |
| m2 untested guards, empty graph, global ordering, invariants never shown firing | MINOR | `spark-engineer` | Repair order **R1** (focused additions only) |
| m3 `pairs-deduplicated` name | MINOR | `spark-engineer` | Rename or define at first use before S11 |
| m4 unlabelled `1.0/1.0` literal in the report | MINOR | `spark-engineer` | Repair order **R1** |
| m5 inconsistent capture line counts | MINOR | `spark-engineer` | Repair order **R1** |
| m6 reconciliation record under-counted uncaptured runs | MINOR | orchestrator | Corrected in round 1 |

**S3 must not start until R1a and R1b are complete, re-verified and re-reviewed**,
because M1 changes a counter contract S3 will read, B1 left the consumed table layer
uncertified, and D1(b) changes the node population every metric is computed over. The
second review round covers the repaired S1/S2 scope. When S3 does start it must report
resolved and provisional values separately (identity rule 1a) and carry the coverage
caveat (rule 9).

## Non-negotiable constraints for every order

- Bind exactly `deepseek-flash`. No substitution, fallback, alias or second model
  family. If it is unavailable, stop and report.
- Never invoke another subagent; return `BLOCKED-ON` with the required owner.
- Never read secrets, credentials, `.env` files or private keys. Never call AWS,
  Bedrock, Terraform, Docker, EMR or Neptune.
- Never download a corpus. Inputs are the recorded Phase 4/Phase 5 artefacts and
  deterministic synthetic fixtures generated in the test process.
- Never re-derive identity by string equality, never move a threshold, never
  label data, never cite the Phase 5 gold-set numbers as quality (M2, RR5,
  RR6).
- Never claim a run that did not happen. Failed and incomplete runs are kept and
  reported.
- No wall-clock value enters a record.
- Formatting is part of done:
  `sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"`.
- Scala 2.12 line evidence is part of done: `sbt "++2.12.21"
  "sparkAnalytics/Test/test"` and `sbt "++2.12.21" "sparkAnalytics/Contract/test"`.

## Gate (from `README.md` lines 1322-1330, plus the Phase 6 preconditions)

- Spark performs real distributed transformations and graph analytics.
- No complete graph is collected to the driver.
- Distinct coauthor counts and pair weights pass small known-graph tests.
- Connected components, community assignment, path queries, k-core and bridge
  behaviour are demonstrated on hand-checkable fixtures.
- Every bridge measure is defined and its limitations stated.
- Time windows are explicit in outputs.
- Partition and shuffle behaviour documented.
- Export tables and load manifests exist, with integrity violations counted.
- RR1-RR9 stated in the run report; M2 non-waiver respected.
- `bash scripts/build/check.sh` exits 0.
- `code-reviewer` returns APPROVE or APPROVE WITH CONDITIONS.

## What this phase may not claim

- A snapshot, a corpus of README scale, or a bounded EMR Spark run (RR1, H2).
  The EMR job of `README.md` line 1319 is **deferred** and recorded as deferred,
  not as done.
- Work deduplication or work-level precision/recall (RR4).
- Any matcher quality figure (RR5, RR6).
- Person-level coauthorship counts without the coverage caveat.

## Human action required

**Decision D1 — DECIDED as option (b) on 2026-11-01.** The human architect ruled that
identity rule 1 is preserved rather than weakened to fit S2's implementation, and that
conflicted-cluster members become distinct **provisional** nodes with explicit
unresolved-identity safeguards. The verbatim decision and its safeguards are recorded in
`docs/agent-runs/phase-06/decisions.md`; identity rules 1, 1a, 8 and 9 of this order were
amended to carry them, and no previously signed Phase 4/5 record was rewritten.

Consequences now binding on the phase:

- resolved and provisional identities stay distinguishable in every node table, edge row,
  metric and ranking, and a report must state how including provisional nodes changes
  researcher counts, connectivity and collaboration rankings;
- no edge may be created from an entity-resolution candidate pair alone; an edge exists
  only where a real work supports that authorship pair;
- no provisional relationship may be presented as a verified researcher-level match.

**Remaining human action.** After R1a, R1b, the re-verification gate run and the second
review round, the human architect reviews `reports/`, `raw/` and `review-findings.md`
and either approves the repaired S1/S2 scope or returns it for repair. S3 does not start
before that approval.

No gate field may be pre-filled or signed by an agent. After S14, the human
architect reviews `reports/`, `raw/` and `review-findings.md`, and authors
`docs/agent-runs/phase-06/human-gate.md` — or returns the phase for repair.
