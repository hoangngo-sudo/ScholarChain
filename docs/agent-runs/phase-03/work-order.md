# Phase 3 work order — contracts, configuration, dataset manifests

Status: PREPARED by the orchestrator, 2026-10-24. Not a ratification record.
This file is evidence assembly by the orchestrator; it records no human decision.

Phase 2 is closed: HEAD `dd1b9dc`, tree clean, all Phase 2 gates signed
(`human-gate.md`, `human-gate-02.md`, `human-gate-03.md`, `phase-gate.md`).

## Authority

- Assignment: `README.md` "Phase 3: define contracts, configuration, and dataset
  manifests" (lines 1051-1107); dataset manifest requirements (`README.md`
  "Dataset manifest", lines 469-515); core data model (`README.md` "Core data
  model", lines 552-639); configuration (`README.md` "Configuration", lines
  2629-2683).
- Ownership: `docs/agents.md` matrix. `dataset-engineer` owns `datasets/**`;
  `domain-engineer` owns `modules/core/**`. Work is issued as **separate work
  orders**; the two specialists never invoke each other.
- Phase gate: every record has provenance; wire-format contract tests pass;
  dataset manifest validation passes; sample scripts do not silently fetch large
  files; pair ordering and time-window tests pass; the reviewer verifies that no
  dataset license, identifier, or source is invented.

## Orchestrator routing

The phase text requires a configuration loader over "environment variables plus
versioned HOCON or YAML files". `core` has no HOCON/YAML parser today and must
not hand-roll one. Two build-owner orders therefore precede the domain order:

1. `dependency-updater` — add one version value, `typesafeConfig = "1.4.9"`, to
   `project/Dependencies.scala` (`com.typesafe:config` is a pure-Java artifact
   already resolved in the local coursier cache, so it is available on both
   Scala lines). Version values only.
2. `build-engineer` — add `"com.typesafe" % "config" % Dependencies.typesafeConfig`
   to the `core` project's `libraryDependencies` in `build.sbt` as build
   structure, and re-run the build policy checks.
3. `dataset-engineer` — create `datasets/**`.
4. `domain-engineer` — create `modules/core/**` contracts, identifiers,
   configuration, serialization and validation tests.

Orders 1 and 2 are build-owner routing required by the phase text, not a
widening of either specialist's scope. Orders 3 and 4 remain separate and
independent: `dataset-engineer` never edits `modules/core/**` and
`domain-engineer` never edits `datasets/**`.

## Non-negotiable constraints for every order

- Bind exactly `deepseek-flash`. No substitution, no fallback, no second family.
- Never invoke another subagent. Return `BLOCKED-ON` with the owner instead.
- Never read secrets, credentials, `.env` files, or private keys.
- Never mutate the cloud, run `terraform apply`/`docker push`, or download a
  full corpus.
- Source in `core` is **cross-built**: it must compile under Scala 3.3.9 **and**
  Scala 2.12.21. No `enum`, `given`/`using`, union/intersection types, `*`
  varargs, or `extension` methods; no Scala 2-only constructs either. Model the
  required "enums" as `sealed abstract class` + `case object` values, following
  the source-compatibility law in `CLAUDE.md`.
- `sbt check` is the repository definition of done. The approved command is
  `bash scripts/build/check.sh` (it re-stamps the test marker after sbt exits).
- Preserve every existing file behaviour; add, do not weaken, build policy.

## Order A — dependency-updater

Scope: `project/Dependencies.scala` version values only.

- Add `val typesafeConfig: String = "1.4.9"` with a comment stating it is a
  pure-Java library (`com.typesafe:config`), consumed by `core` as the HOCON
  parser, and published for both binary lines because it carries no Scala
  suffix.
- Do not change any other version. Do not touch `build.sbt`.
- Run `bash scripts/build/check.sh` and report the exact result.

## Order B — build-engineer

Scope: `build.sbt` build structure; `scripts/build/**` if and only if a policy
check needs updating (prefer no change).

- Add the `com.typesafe:config` dependency to `core` only, using
  `Dependencies.typesafeConfig`; never write the version literal.
- Keep the dependency out of every other module; `core` is the single owner of
  configuration contracts.
- Prove the module graph, version ledger and contract-configuration validators
  still pass, and that both compiler lines resolve the artifact.
- Run `bash scripts/build/check.sh` and report the exact result.

## Order C — dataset-engineer

Scope: `datasets/**` only.

Deliverables:

1. `datasets/dataset-manifest.yaml` covering DBLP (required seed) and the four
   selected enrichments: OpenAlex, ORCID, Crossref, OpenCitations. Each entry
   carries every field demanded by `README.md` "Dataset manifest": name and
   purpose, official source and documentation links, license or reuse terms,
   snapshot or retrieval date, retrieval command or script, format and
   compression, expected and observed size, S3 raw prefix, SHA-256/ETag
   policy, schema version, selected subset rule, incremental update strategy,
   linkage fields, privacy considerations, known omissions, validation
   commands, owning agent.
2. `datasets/candidates.yaml` (or a manifest section) listing arXiv, Semantic
   Scholar/S2ORC, and Papers with Code as **not selected** in Phase 3, with the
   exact reason each one is unselected and what must be verified before use.
3. `datasets/scripts/` — bounded, idempotent download and sample-generation
   scripts. Hard requirements: dry-run by default, explicit `--confirm` for a
   real fetch, `--max-bytes`/row caps, no full-corpus download path that runs
   without an explicit size confirmation, deterministic sampling with a recorded
   seed, atomic writes, checksum verification, and a non-zero exit on checksum
   mismatch. Scripts must also support `--verify-only` against
   `datasets/checksums/`.
4. `datasets/samples/` — small, legal, representative sample files, committed,
   with a `README` recording origin, retrieval date, license, exact byte size
   and sha256. Total committed sample payload must stay under 1 MiB. If a real
   download is not possible in this environment, commit **synthetic fixtures
   explicitly labelled synthetic** and say so in the manifest; never present a
   synthetic record as an observed dataset record.
5. `datasets/schemas/` — schema notes per selected dataset: record anatomy,
   required/optional fields, identifier forms, encoding, nullability, and the
   schema version used by the manifest.
6. `datasets/checksums/` — checksum records for the samples, and the documented
   integrity policy for full snapshots (the full-snapshot checksums are not
   committed as values unless actually observed; state how they are obtained).
7. `datasets/licenses/` — one record per selected dataset with the exact quoted
   license statement, its URL, and the access date. Quote only from the verified
   facts below or from a source the agent retrieves itself; otherwise record
   `UNVERIFIED` and stop short of asserting a license.
8. `datasets/README.md` — how to validate the manifest and samples.
9. A validation entry point that can be run offline and deterministically (for
   example `datasets/scripts/validate_manifest.py` or a POSIX shell equivalent),
   plus its exact output recorded for the report. It must fail on: a missing
   required manifest field, a URL that is not `https`, a license entry marked
   `UNVERIFIED` in a selected dataset, a sample without a checksum, a sample over
   the size cap, or a script that lacks the dry-run/confirm guard.

Verified provenance facts (retrieved by the orchestrator on 2026-10-24; the
specialist may quote these and must not embellish them):

- **DBLP** — `https://dblp.org/xml/README.txt` (legal information, version
  2019-11-22): metadata "is released under the CC0 1.0 Public Domain Dedication
  license", with Open Data Commons ODC-BY 1.0 as a secondary license for
  compatibility; copyright Schloss Dagstuhl – Leibniz Center for Informatics.
  `https://dblp.org/xml/` listed `dblp.xml.gz` at 1.0G last modified
  2026-10-24 01:53, with `dblp.xml.gz.md5` (46 bytes) and `dblp.dtd` (13K).
- **OpenAlex** — `https://openalex.org/about` states "Our data is CC0, our code
  is open source, and our governance is transparent." Snapshot documentation
  (`https://help.openalex.org/download-all-data/openalex-snapshot`, updated
  2026-09-24): complete snapshot in `s3://openalex`, anonymous access with
  `--no-sign-request`, JSON Lines (~745 GB compressed; the page separately
  states works alone are ~615 GB) or Parquet (~770 GB) formats, bucket root
  carries `LICENSE.txt` and `RELEASE_NOTES.txt`, one `manifest.json` per entity
  and per format written last, ~626 million records in the September 2026
  release, quarterly public releases.
- **ORCID** — `https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/`
  links the annual public data file to CC0; the 2025 file is DOI
  `10.23640/07243.30375589.v1`, and the same page also lists the 2024 file
  `10.23640/07243.27151305.v1`, the 2023 file `10.23640/07243.24204912.v1`, the
  2022 file `10.23640/07243.21220892.v6` and the 2021 file
  `10.23640/07243.16750535.v1`. Files are `.tar.gz`; from 2018 onward records are
  XML only, organised by the last three digits of the ORCID iD, with a separate
  activities archive; JSON requires the ORCID conversion library.
- **Crossref** — `https://www.crossref.org/documentation/retrieve-metadata/rest-api/`:
  "almost none of the metadata is subject to copyright, and you may use it for
  any purpose. Some abstracts contained in the metadata may be subject to
  copyright by publishers or authors." `https://www.crossref.org/services/metadata-retrieval/public-data-file/`:
  2026 public data file is 208 GB, 180M records, JSON-lines in `.tar.gz`, all
  records registered up to part of March 2026, file DOI `10.13003/nggf-vt1j`,
  release notes DOI `10.64000/7s70g-drz77`, sample torrent on
  academictorrents.com.
- **OpenCitations** — `https://opencitations.net/about` (governance page):
  "The data held in any of the OpenCitations datasets are available under a
  Creative Commons public domain dedication (CC0)"; the website text is CC BY 4.0
  and software is ISC. `https://download.opencitations.net/`: OpenCitations Meta
  latest dump 2026-06-27 (147M+ bibliographic entities; CSV 8.4 GB zipped /
  56 GB uncompressed), OpenCitations Index latest dump 2026-07-28 (2.5 billion+
  citations; CSV 36 GB zipped / 250 GB uncompressed).
- **arXiv (candidate only)** — `https://info.arxiv.org/help/bulk_data.html`:
  bulk metadata via OAI-PMH or the arXiv API; "Most articles submitted to arXiv
  are submitted with the default arXiv license ... does not assign copyright to
  arXiv, nor grant arXiv the right to grant any specific rights to others. We are
  thus unable to grant others the right to distribute arXiv articles." The
  metadata license is **not stated on that page** — record it as unverified.
- **Semantic Scholar (candidate only)** — `https://api.semanticscholar.org/api-docs/datasets`
  returned HTTP 429 on 2026-10-24, so availability and license are
  **unverified**.
- **Papers with Code (candidate only)** — not retrieved in this work order;
  availability, license and schema are **unverified**.

Prohibitions for this order: no invented license, snapshot date, checksum,
identifier, record count or size; no committed raw restricted content; no
network fetch without an explicit bounded command; no edits outside
`datasets/**`.

## Order D — domain-engineer

Scope: `modules/core/**` only (production `src/main/scala`, unit tests under
`src/test/scala`, contract tests and frozen wire examples under
`src/contract/scala`).

Deliverables:

1. Immutable records, each carrying `schemaVersion` and `provenance` where the
   record describes derived or observed data: `WorkRecord`, `AuthorMention`,
   `CanonicalResearcher`, `AuthorshipRecord`, `PublicationTeam`,
   `CoauthorPairCandidate`, `CoauthorEdge`, `ResearcherMetrics`, `Venue`,
   `Institution`, `Topic`, `Provenance`, `MatchDecision`, `GraphNode`,
   `GraphEdge`, `EvidenceItem`, `EvidenceBundle`, `QueryPlan`, `AnswerClaim`,
   `AnswerResponse`.
2. Sealed-trait "enums" (cross-build safe) for source type, match outcome
   (`ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT`), evidence type,
   collaboration metric, query operation, and verification status, with stable
   string codes and a total, testable parse function that rejects unknown codes.
3. Stable identifier functions for work, researcher, coauthor edge, graph edge,
   evidence, chunk/profile and run IDs, implementing the assignment's principles
   (namespace + authoritative source ID; canonical external identifier else a
   versioned ScholarChain identity; hash of canonical ordered researcher IDs +
   graph window + policy version; timestamp-independent run ID stored with an
   immutable run manifest). Hash functions must be deterministic, documented,
   versioned, and validated for input shape before hashing.
4. Canonical undirected-pair rule for coauthorship and a single constructor path
   that orders pairs deterministically and rejects a non-canonical pair, plus
   deterministic duplicate consolidation.
5. Wire-format contract: uPickle is the single JSON codec. Freeze representative
   JSON examples in the contract tree and assert exact round-trip and exact
   field names. Unknown `schemaVersion` values must be rejected, not coerced.
6. Validation layer that returns typed errors (no exceptions used as control
   flow across module boundaries) and rejects at minimum: missing provenance,
   confidence outside `[0.0, 1.0]`, unsupported schema version, malformed stable
   ID, non-canonical undirected pair order, and a time window whose start year
   exceeds its end year.
7. Configuration contracts: a versioned HOCON resource plus a loader that
   resolves environment variables first, then the versioned HOCON file, then only
   explicitly documented non-environment defaults. Bucket names, endpoints,
   AWS account IDs, model IDs, graph windows, bridge-algorithm parameters and
   thresholds must never be hardcoded. A missing required environment value must
   fail fast with a typed error that names the key and never prints a secret.
   Configuration precedence must be proven by a contract test.
8. Tests: unit tests for validation and identifiers, contract tests for
   serialization, frozen wire examples, configuration precedence and
   schema-version rejection. Tests must pass under **both** Scala 3.3.9 and
   Scala 2.12.21.

DoD for this order, beyond `bash scripts/build/check.sh`:

- `bash scripts/build/check.sh` exits 0.
- `sbt "++2.12.21" "core/Test/test" "core/Contract/test"` exits 0 and reports the
  suite list, because the `check` alias only executes Spark suites on the 2.12
  line. This is the only way to prove the source-compatibility law by execution.

Prohibitions: no AWS SDK clients, service routes, Hadoop/Spark internals or
storage adapters in `core`; no edits outside `modules/core/**`; no version
values or build structure changes (route those to `dependency-updater` /
`build-engineer`).

## Order E — independent review

`code-reviewer` reviews read-only after both implementation orders report. It
must verify specifically that no dataset license, identifier, source, size or
record count was invented; that the manifest fields map to the assignment; that
sample files are legal and small; that scripts cannot silently fetch a large
file; that every record has provenance; and that pair ordering, time-window,
confidence and schema-version tests exist and pass. Verdict required:
`APPROVE`, `APPROVE WITH CONDITIONS`, or `REQUEST CHANGES`, with file-and-line
findings.

Same-family review (DeepSeek only): shared blind spots are possible and must be
disclosed in the review report; this is not cross-model validation.

## Evidence to assemble

`docs/agent-runs/phase-03/`: this work order, each specialist final report
verbatim, raw command logs, `validation.txt`, `review-report.md`, `phase-gate.md`
and `human-gate.md` with the human decision fields left blank for hand signing.
