# Order C — `dataset-engineer`

```text
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: Phase 3 Order C (+ review repair)
SCOPE: datasets/** only
```

## Deliverables

| Path | Content |
|---|---|
| `datasets/dataset-manifest.yaml` | Five selected datasets; every README "Dataset manifest" field; per-entry `evidence_status` with `observed` / `documented` / `unverified` classes |
| `datasets/candidates.yaml` | arXiv, Semantic Scholar/S2ORC, Papers with Code as `selected: false` with reasons and verification requirements |
| `datasets/scripts/fetch_sample.sh` | Dry-run by default; real fetch requires `--confirm` **and** `--max-bytes N` (hard cap 262144); HTTPS-only fixed allowlist; full-corpus denylist; atomic temp-file install; checksum verification; non-zero exit on mismatch |
| `datasets/scripts/generate_sample.py` | Offline, seeded (20261024), byte-identical rerun |
| `datasets/scripts/validate_manifest.{sh,py}` | 27 deterministic, offline checks |
| `datasets/samples/**` | Six observed bounded API/documentation samples plus one explicit SYNTHETIC DBLP fixture; total payload 17,452 bytes (limit 1,048,576) |
| `datasets/schemas/**` | Per-dataset schema notes, identifier normalisation note, real `dblp.dtd` |
| `datasets/checksums/**` | Sample sha256 records and the full-snapshot integrity policy (no unobserved checksum asserted) |
| `datasets/licenses/**` | One record per selected dataset with the exact quoted statement, URL and access date 2026-10-24 |
| `datasets/README.md` | Validation, bounded fetch, regeneration, labelling, no-snapshot-in-git and unverified-licence escalation |

## Datasets selected

| Dataset | Required | Snapshot recorded | Evidence status |
|---|---|---|---|
| DBLP | yes (seed) | 2026-10-24 (daily rebuild; day precision) | observed |
| OpenAlex | no | 2026-09 (month precision; exact release day not stated) | observed sample + documented snapshot facts |
| ORCID | no | 2025 (annual public data file) | observed sample + documented file DOIs |
| Crossref | no | 2026-03 (public data file covers records through part of March 2026) | observed sample + documented corpus facts |
| OpenCitations | no | 2026-07-28 (Index dump) | observed sample + documented dump facts |

Not selected and why: arXiv (metadata licence not stated on the bulk-data page;
articles not redistributable), Semantic Scholar/S2ORC (datasets API returned
HTTP 429 on 2026-10-24; licence unverified), Papers with Code (not retrieved;
availability, licence and schema unverified).

## Verification

```text
SUMMARY passed=27 failed=0
ALL CHECKS PASSED
```

```text
dry run complete: 0 bytes fetched, 0 files written.
```

- Regeneration ran twice with `sha256 f0b7948d…bb66bd92` both times (4,147 bytes,
  5 sources, seed 20261024).
- `du -sh datasets` → 292K; no file above 262144 bytes.
- `bash scripts/build/check.sh` → exit 0 after every write.

## Honesty notes carried in the artifacts

- A matching author name is not evidence of identity.
- No full corpus was downloaded; full-snapshot checksums are obtained at ingest
  and stored in the immutable run manifest, never restated as observed values.
- The synthetic DBLP fixture is labelled as synthetic in the file itself, in the
  samples README and in the generated data.
- DBLP's search API returned an anti-bot challenge on 2026-10-24, so no DBLP
  record-level sample exists; that is recorded as a limitation.
- Subset counts are INPUT counts, not the README's 1,000,000 graph-edge scale
  target; that target is produced later by the Spark graph build.

## Review-driven repairs applied

F-01 `datasets/README.md` created; F-03 quantitative claims attributed to the
work-order appendix with access date; F-04 Crossref no longer described as CC0;
F-05 generator input count corrected to five named sources; F-06 DBLP licence
identified by URL; F-07 OpenCitations `raw_prefix` split into two
`${RAW_BUCKET}` templates; F-10 ORCID check-digit verification explicitly
deferred; subset-rule units clarified.
