# Raw log index (Phase 6 preconditions)

The three Phase 4 run logs were compressed losslessly before commit so that the
repository does not gain ~33 MB of DEBUG text. The **uncompressed bytes are the
evidence**; the `.gz` files reproduce them exactly.

Command used, on 2026-11-01, from this directory:

```sh
gzip -9 -n phase4-widened-run-001.log phase4-widened-run-002.log phase4-widened-run-003.log
```

`-n` omits the timestamp from the gzip header, so recompressing the same bytes
yields the same archive.

| Uncompressed file (cited by the reports) | Bytes | sha256 of uncompressed bytes | Archive | Archive bytes | sha256 of archive |
|---|---:|---|---|---:|---|
| `phase4-widened-run-001.log` | 6,812,064 | `06a5801c72e77d71934b8411f8920412221675abb9731f638cf7d8d78bfad5df` | `phase4-widened-run-001.log.gz` | 553,960 | `8b283c8f49304ece685661a5132f1da593212af0cacc8ddce79a4ea8d2e38e6e` |
| `phase4-widened-run-002.log` | 12,951,483 | `da239f4605c505211b52160fb33a8c126e8e9f727513b0ec6a3b89f8370f8e6b` | `phase4-widened-run-002.log.gz` | 796,371 | `e883f9619d9100d6050e9ab4e49dab6ec6a941256f30bae7dbf09fac2229643d` |
| `phase4-widened-run-003.log` | 12,962,671 | `7147ed18a52ca0728e275cb22cb9afc0c8773672d19484196903273442cdacf9` | `phase4-widened-run-003.log.gz` | 796,096 | `d0f108ed115ab9dd2445c6da80f47ae6a2d407b8811df14e1182b32a053dea7b` |

`report-hadoop-engineer-run-02.md` cites the uncompressed names and the
uncompressed sha256 of runs 002 and 003; those values are unchanged and the
archives reproduce them with `gunzip -c`.

Already-compressed gate logs, unchanged:

- `sbt-check-p2.log.gz` (4,164,218 B, produced by `scripts/build/check.sh`)
- `sbt-check-p3.log.gz` (produced by `scripts/build/check.sh`)

Every other file in this directory is stored as produced by its owner.
