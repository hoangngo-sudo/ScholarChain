# Phase 3 gate — contracts, configuration, and dataset manifests

> **SIGNED**

No phase is accepted before the human architect signs this gate. This file was
prepared by the orchestrator. No value below may be pre-filled by an agent, and
no agent may sign it.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: MINH NGO
- Date of decision: 10/25/26
- Human decision: RATIFIED
- Statement recorded verbatim: I ratified phase 3 of the assignment work order
- Accepted commit hash: c299e345e275964062f96f6293fa622be6612c8e
- Signature / initials: MN

## What is being accepted

Phase 3 of the assignment work order (`README.md` lines 1051-1107), implemented
as five routed orders:

| Order | Owner | Artifact |
|---|---|---|
| A | `dependency-updater` | `typesafeConfig = "1.4.9"` in `project/Dependencies.scala` |
| B | `build-engineer` | `com.typesafe:config` declared in `core` only in `build.sbt` |
| C | `dataset-engineer` | `datasets/**`: manifest, candidates, scripts, samples, schemas, checksums, licences, README |
| D1 | `domain-engineer` | `modules/core/**`: 20 records, vocabularies, stable ids, validation, uPickle wire contract |
| D2 | `domain-engineer` | `modules/core/**`: versioned HOCON resource + env-first loader + precedence and schema-version contracts |
| E | `code-reviewer` | Read-only review, two rounds: APPROVE WITH CONDITIONS → APPROVE |

## Evidence

| Item | Location |
|---|---|
| Work order and verified dataset provenance facts | `docs/agent-runs/phase-03/work-order.md` |
| Command results and freshness proof | `docs/agent-runs/phase-03/validation.txt` |
| Specialist reports | `docs/agent-runs/phase-03/reports/` |
| Review record (both rounds) | `docs/agent-runs/phase-03/review-report.md` |
| Raw logs and integrity manifest | `docs/agent-runs/phase-03/raw/` |

## Gate criteria and status

| Criterion (assignment) | Status | Evidence |
|---|---|---|
| Every record has provenance | met | `validation.txt`; review item 1 |
| Wire-format contract tests pass | met | 52 contract tests, 0 failed, both compiler lines |
| Dataset manifest validation passes | met | `SUMMARY passed=27 failed=0` |
| Sample scripts do not silently fetch large files | met | dry run 0 bytes; allowlist + hard cap + denylist; review item 4 |
| Pair ordering and time-window tests pass | met | `CoauthorPairSpec` 10, `ValidationSpec` 20 |
| Reviewer verifies no dataset licence, identifier or source is invented | met | review round 2 item 9; unsupported values labelled `documented` / `unverified` |
| `sbt check` is the definition of done | met | `CHECK_EXIT=0`, marker 19:08:09 after last edit 19:06:03 |
| Cross-build source-compatibility law proven by execution | met | 88 unit + 52 contract tests, 0 failed, on 2.12.21 **and** 3.3.9 |

## Known limitations the human is accepting

1. **Same-family review.** Implementation and review both used `deepseek-flash`.
   This is not cross-model validation; shared blind spots remain possible.
2. **`check` scope.** `sbt check` proves the build policy and `core` on both
   compiler lines. `sparkAnalytics` has no sources in Phase 3 and reports
   `unit=0, contract=0`; no Spark behaviour is claimed.
3. **No full corpus retrieved.** Every size, record count and DOI in the manifest
   is either a bounded observation or attributed documentation. No full-snapshot
   checksum is asserted; that is obtained at ingest. The committed DBLP record
   sample is explicitly synthetic because DBLP's search API returned an anti-bot
   challenge on 2026-10-24.
4. **ORCID check-digit validation is not implemented.** Phase 3 validates the
   ORCID shape only; ISO 7064 MOD 11-2 verification is a later-phase
   requirement, recorded as such.
5. **`CoauthorPairCandidate` carries a public constructor.** Canonical ordering
   is enforced by `CoauthorPair.canonical`, `requireCanonical`, validation and
   consolidation, not by the case-class constructor. The human is accepting
   validation-time enforcement rather than construction-time enforcement.
6. **Dataset selection.** Five datasets are selected (DBLP required, OpenAlex,
   ORCID, Crossref, OpenCitations). arXiv, Semantic Scholar/S2ORC and Papers
   with Code are documented as not selected with reasons; none is presented as
   verified.
7. **Reviewer did not execute commands.** The reviewer read the archived logs.
   Re-execution would be routed to `test-engineer`.

## Post-signature actions (orchestrator)

1. Commit the phase as a single reviewed change, then record the commit hash in
   this gate by hand.
2. Restart before Phase 4.
3. Phase 4 (raw ingestion and Hadoop MapReduce) is owned by `hadoop-engineer`
   and consumes `datasets/dataset-manifest.yaml` and `modules/core` contracts.
