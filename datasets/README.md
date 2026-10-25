# datasets

Provenance and reproducibility records for every ScholarChain dataset. Owner:
`dataset-engineer`. This directory contains metadata, bounded samples and
validation scripts only. It contains no corpus.

## What the tree contains

| Path | Contents |
|---|---|
| `dataset-manifest.yaml` | One entry per selected dataset (DBLP as the required seed, plus OpenAlex, ORCID, Crossref, OpenCitations): source and documentation links, licence, snapshot date and precision, retrieval command, format, expected and observed size, S3 raw prefix, integrity policy, schema version, selected subset rule, update strategy, linkage fields, privacy, limitations, validation commands, owning agent and evidence class. |
| `candidates.yaml` | Datasets evaluated and **not selected** (arXiv, Semantic Scholar, Papers with Code), each with the reason and what must be verified before use. |
| `scripts/validate_manifest.sh` | Offline validation entry point. Wraps `scripts/validate_manifest.py`. |
| `scripts/validate_manifest.py` | Deterministic, dependency-free validator. No network access, no writes. |
| `scripts/fetch_sample.sh` | Bounded sample fetcher with an allowlist, a denylist and a hard byte cap. Dry-run by default. |
| `scripts/generate_sample.py` | Deterministic derivation of `samples/generated/linkage-sample.jsonl`. |
| `samples/` | Tiny committed sample files plus `samples/README.md`, which records origin, retrieval date, licence, exact byte size and sha256 for each one. |
| `schemas/` | Per-dataset schema notes, the committed DBLP DTD, and `identifier-normalisation.md`. |
| `checksums/` | `samples.sha256` for the committed artefacts and `integrity-policy.md` for full-snapshot integrity. |
| `licenses/` | One licence record per selected dataset with the exact quoted statement, its URL and the access date. |

## Validate the manifest and samples (offline)

```sh
sh datasets/scripts/validate_manifest.sh
```

The script prints one `PASS`/`FAIL` line per check and a final
`SUMMARY passed=N failed=0`, then exits 0. Any failure prints the offending
file and field and exits non-zero. Run it from the repository root or from any
directory; it resolves its own location.

Offline checks that touch the committed bytes only:

```sh
sh datasets/scripts/fetch_sample.sh --verify-only
python3 datasets/scripts/generate_sample.py --check
```

## Fetch samples (bounded, dry-run by default)

The fetcher never downloads corpus data. With no arguments it prints the plan
and fetches nothing:

```sh
sh datasets/scripts/fetch_sample.sh
```

A real fetch requires **both** `--confirm` and `--max-bytes N`. `N` may never
exceed `262144` bytes (256 KiB); the planning default is `65536`.

```sh
sh datasets/scripts/fetch_sample.sh --confirm --max-bytes 65536 --only crossref_work
```

- `--only NAME` restricts the run to one allowlist entry; the accepted names are
  printed by the dry run.
- There is no option to supply a URL. A caller cannot introduce an arbitrary or
  full-corpus endpoint.
- Every fetch is written atomically to a temporary file, size-checked,
  sha256-verified against `checksums/samples.sha256`, and only then renamed into
  place. A checksum mismatch leaves the committed sample untouched and exits
  non-zero.
- Every full-corpus or archive URL (`*.tar.gz`, `*.zip`, `*.xml.gz`, `s3://...`,
  `--no-sign-request`) is on a runtime denylist and is unreachable even if the
  allowlist is edited.

## Regenerate the derived sample

```sh
python3 datasets/scripts/generate_sample.py
```

The generator uses seed **20261024** and only the committed raw samples. It
orders rows by `sha256("20261024" + U+001F + row_id)` ascending, keeps at most
100 rows, sorts JSON keys, fixes separators and writes no timestamp, hostname or
path, so a rerun is byte-identical. `--check` recomputes in memory, compares
byte-for-byte with the committed file and never writes.

## Observed vs synthetic labelling

Every committed sample states its class in `samples/README.md`, and every derived
row carries `evidence_kind`:

- **observed** — retrieved by `dataset-engineer` from the named source on
  2026-10-24 with a bounded request. An API response is observed evidence about
  that response only, not about a snapshot's field set.
- **synthetic** — written by hand to exercise a schema. Synthetic fixtures carry an
  XML or JSON marker, use reserved names such as `example.invalid`, must never
  be loaded as if they were real records, and must never be counted in a
  coverage or size claim.
- **documented** — read from an official page or from the Phase 3 work order
  appendix, but not independently re-measured. Recorded as documented, never
  promoted to observed.
- **unverified** — not confirmed. Never used for a selected dataset; see below.

## Full snapshots and large raw data never enter git

Only bounded samples and metadata are committed. Total committed sample payload
is capped at 1 MiB (currently checked by the validator), and no file under
`datasets/` may exceed 256 KiB. Full dumps (DBLP, OpenAlex, ORCID, Crossref,
OpenCitations) stay outside the repository and are fetched, if at all, by an
EMR-scale ingestion owned by the downstream agent named in the manifest entry.
Checksums for full snapshots are computed at ingest and recorded in the
immutable run manifest; this repository never asserts a checksum value it did
not observe.

## Escalation when a licence is `unverified`

A dataset whose licence is `unverified` **must not be used**:

1. Do not add it to `dataset-manifest.yaml` as a selected dataset. The validator
   fails a selected dataset whose licence status is `unverified` or whose
   statement is empty.
2. Record it in `candidates.yaml` as not selected, with the reason and the
   verification that is required.
3. Route the decision to the human architect through the top-level
   orchestrator. `dataset-engineer` does not adjudicate an unknown licence and
   does not guess one.
4. Only after a human decision and a documented licence quote with a URL and
   access date may the dataset be promoted to selected.

## Related

- Assignment requirements for the dataset manifest: `README.md` at the
  repository root, "Dataset manifest".
- Role authority and routing: `docs/agents.md`.
