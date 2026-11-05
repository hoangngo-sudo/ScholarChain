# Phase 6 / S1 wire fixtures

These files are **copied byte-for-byte** from the accepted Phase 4 and Phase 5 runs.
They exist to prove that the Spark-local decoders in
`dev.scholarchain.spark.io` are pinned to the wire the pipeline actually produced,
rather than to a hand-written approximation of it. No field was edited, reordered
or reformatted; each file is the exact source line, copied with its trailing
newline.

- Source run: `phase04-widened-003`, snapshot `samples-2026-10-31-widened`
- Source export root:
  `target/phase-04-pipeline/phase04-widened-003/samples-2026-10-31-widened/export/`
- Source Phase 5 run: `target/phase-05-er/phase05-widened-001/`
- Transformation performed: selection only (`head -1` of one partition).
- Wire version: `schemaVersion` / `wireVersion` `1.0.0`.
- Decoders under test: `dev.scholarchain.spark.io.Phase4Decoders`,
  `dev.scholarchain.spark.io.Phase5Decoders`, and `dev.scholarchain.spark.io.JsonLines`.

| File | Source | Line |
|---|---|---|
| `author-mention.jsonl` | `entity=author-mention/source=DBLP/part-r-00000` | 1 |
| `author-paper.jsonl` | `entity=author-paper/source=DBLP/part-r-00000` | 1 |
| `work.jsonl` | `entity=work/source=DBLP/part-r-00000` | 1 |
| `venue.jsonl` | `entity=venue/source=DBLP/part-r-00000` | 1 |
| `institution.jsonl` | `entity=institution/source=OPENALEX/part-r-00000` | 1 |
| `identity-cluster.jsonl` | `phase05-widened-001/identity-cluster/part-00000.jsonl` | 1 |
| `decided-pair.jsonl` | `phase05-widened-001/decided-pairs/part-00000.jsonl` | 1 |

SHA-256 of each committed file, so a later edit of a fixture is visible:

```text
204c87e624b9f127eacba402e6b5dd8e0824f67aff3cba9aaa1936cc283131aa  author-mention.jsonl
7e8a8c8d502d701489c25466713cc341b9236e4dc2760bbf801c5da1b6e9f3ed  author-paper.jsonl
65b548b09d81cc43efaa166d08b2c9f2f352fe9b9f7d9d4d71570e7e60b2bf8d  work.jsonl
928c6c56b5821c9c32ad2066541e602c5da77485763a03f074fc2a784c15b08b  venue.jsonl
f8237d13728a66a6fb50d55912fb1e0b296ea53f3a842ed53f1083e57f30afb0  institution.jsonl
9906b50b2583a8efe1649ba923c978ef3aa2e6237b727565382cc2d1b9b15f6c  identity-cluster.jsonl
84d7beb0d1da11a471df7d37e8d4360bfabd6a8414a28fb3e48e21c9af0f6ef3  decided-pair.jsonl
```

These lines are wire-shape evidence only. They are **not** a data set: they are
never counted, never aggregated and never cited as coverage (RR9). The
hand-checkable canonicalisation fixture is generated inside the test process
(`dev.scholarchain.spark.Phase6Fixture`) and is likewise never data.
