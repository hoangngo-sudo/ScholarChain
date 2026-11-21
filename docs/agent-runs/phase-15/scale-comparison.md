# Phase 15 — real-data pipeline at three sizes: measured comparison

Recorded 2026-11-20. Supervisor ruling 1 asks for execution times, resource use, and the difference
between two dataset sizes, together with what could not be evaluated. Every number below comes from a
`run-summary.txt` or `spark/run-report.md` under `target/phase-15-runs/<run>/`.

**Environment, for all runs:** local WSL2 on one host. 10 CPUs, 26 GB memory cap plus 7 GB swap
(host 39.7 GB). Hadoop runs on `LocalJobRunner` with 2 reducers. Spark runs `master=local[2]` in a
forked JVM. **Not EMR**; times are for a single machine and say nothing about cluster scaling.

**Bounds, for all runs:** max block size 16, max author team size 100, max pairs per work 50,000.
Heaps: ER 20g (12g for run `p15-dblp2000-001`, which is superseded), Spark 16g. **Input:** deterministic
prefix slices of the verified 2026-11-19 DBLP dump (`real-data-slices.md`), with the declared venue
bias: DAC dominates the 2k and 10.5k slices, IGARSS the 50k slice.

## Results

| | **2,000 works** | **10,500 works** | **50,000 works** |
|---|---|---|---|
| Run | `p15-dblp2000-002` | `p15-dblp10500-002` | `p15-dblp50000-001` |
| Code | `0dc8580` | Hadoop/ER `fbe3b14`; Spark the fix later committed as `0dc8580` | `0dc8580` |
| Input SHA-256 | `678e494e…` | `fa0f26e2…` | `7dd52f16…` |
| **Hadoop** | 149 s · 2.6 GB RSS | 556 s · 2.1 GB | **2,194 s** · 4.0 GB |
| DBLP accepted / rejected | 1,997 / 3 | 10,495 / 5 | 49,994 / 6 |
| Blocking: accepted members · oversize blocks | 58,288 · 158 | 300,600 · 910 | 1,549,476 · 4,579 |
| Match candidates | 78,803 | 501,353 | **3,031,025** |
| Coauthor pairs emitted | 17,159 | 86,123 | 492,292 |
| Max team size | 33 | 39 | 62 |
| Export size on disk | 153 MB | 851 MB | 4.7 GB |
| **Entity resolution** | 33 s · 2.9 GB | 117 s · 13.0 GB | **FAILED** after 96 s · 16.8 GB |
| **Spark** | 251 s · 17.9 GB | 498 s · 18.6 GB | not run |
| Researcher nodes / works / authored edges | 295 / 2,023 / 7,692 | 3,021 / 10,521 / 39,751 | — |
| Tables / rows exported | 18 / 15,816 | 18 / 104,424 | — |
| **End to end** | **OK, 433 s** | **OK, 1,171 s** (stage sum) | **Not completed** |

Spark's peak RSS is mostly the 16 GB heap it was given, not demand. It is close to flat across sizes
and should not be read as Spark's actual need.

## Scaling observations (two points, single machine)

- **Hadoop** time grew 3.7× from 2k to 10.5k (5.25× data) and 3.9× from 10.5k to 50k (4.8× data):
  roughly linear in works.
- **Match candidates** grew 6.4× and then 6.0×, faster than the data. They drive both the export size
  and entity resolution's memory.
- **Entity resolution memory** grew 4.4× (2.9 → 13.0 GB) for 5.25× data. It loads the whole Hadoop
  export into memory. Extrapolating, 50k would need roughly 75 GB, about 3× this host's cap.
- **Spark** time grew 2.0× for 5.25× data.

These are two data points on one machine with different venue mixes. They are **not** an elasticity
experiment.

## What could not be evaluated

**50k end to end.** Hadoop succeeded. Entity resolution failed:

```
java.lang.OutOfMemoryError: UTF16 String size is 1206320391, should be less than 1073741823
  at dev.scholarchain.entityresolution.input.Phase4Reader$.readEntity(Phase4Reader.scala:305)
```

`Phase4Reader.readEntity` reads each export part file into a single `String`. The two `match-candidate`
parts are 1,206,320,391 and 1,204,348,379 bytes, above the JVM limit of about 1.07 billion characters.
A larger heap cannot fix this. Even with streaming reads, the whole-export-in-memory design would not
fit 50k on this host, as estimated above.

### Entity-resolution scale defects (owner `entity-resolution-engineer`)

1. **Write side:** `EntityResolutionMain.writeOutputs` builds whole output files with `mkString`,
   which failed at 2 GB (`run-p15-dblp10500-001.md` attempt 3). A streaming-write fix exists
   **uncommitted** in worktree `.claude/worktrees/wizardly-bell-338b01`.
2. **Read side:** `Phase4Reader.readEntity` buffers a whole part file. Not addressed.
3. **Design:** resolution holds the whole export in memory. Not addressed.

## Defects already fixed to reach this point

- **Spark** (`0dc8580`): exponential plan growth in split-component counting and in k-core, plus the
  semantic guard on verbatim titles, each with a regression test.
- **Runner** (`scripts/reproduce/run-local-pipeline.sh`, uncommitted): six fixes, recorded in
  `phase-13/local-pipeline-runner-evidence.md`.
