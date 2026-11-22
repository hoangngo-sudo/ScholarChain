# Phase 13 — gate run from a fresh clone

Closes the Phase 13 gate item "a clean checkout runs all non-cloud validation through one script".

| Item | Value |
|---|---|
| Source | `git clone /home/mngo/projects/ScholarChain <scratch>/fresh` (local clone, not GitHub) |
| Commit | `8c2fc31`; `git status --short` in the clone: 0 lines |
| Command | `bash scripts/build/check.sh` from the clone root |
| Start / end (UTC) | 2026-11-22T07:55:05Z / 2026-11-22T08:18:47Z (about 24 minutes) |
| Result | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-22T08:18:47.334Z)`, `CHECK_EXIT=0` |
| Steps | `terraform fmt -check -recursive`, `terraform init -backend=false -lockfile=readonly`, `terraform validate`, `bash -n` on 20 shell files, `sbt check` |
| Tests | 14 sbt test summaries, **1,978 tests, 0 failed, 0 errors, 23 skipped** |
| Run by | agent, under the Phase 13 work order §5 (agents may run `check.sh`) |
| Raw log | `target/evidence/fresh-clone-gate-8c2fc31.log` (393,024 lines, mostly Hadoop test DEBUG; git-ignored), sha256 `e09e43f5fc21defc7f9d28a17eb2e63cd8c80c094488b5ce9a413bcfe30e9d62`. Committed excerpt: `raw/fresh-clone-gate-8c2fc31-excerpt.log` |

**Environment, and what "fresh" does not cover.** Same WSL2 host as development, using the
prerequisites the work order documents: JDK 17 at `~/.local/share/scholarchain/toolchain/jdk17`,
sbt, Terraform `~> 1.17.2`. The clone had no `target/` directories, so every module compiled from
scratch. It did reuse this machine's sbt/Coursier dependency cache (and any Terraform plugin cache
configured on the host), so this run does not show that a brand-new machine can download every dependency.
