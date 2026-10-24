# Phase 2 accepted residuals

Two review findings are accepted rather than repaired. They were accepted by the
orchestrator and are **not ratified** by the human architect; the human may
reject them at the Phase 2 gate.

## m-4 — two exact tool versions live outside the dependency ledger

`.scalafmt.conf` pins formatter `3.11.5`; `project/build.properties` pins
`sbt.version=1.13.0`. Neither has a row in `project/Dependencies.scala`.

Why accepted:
- sbt reads `project/build.properties` before it compiles `project/**`, so the
  sbt version cannot be read from the ledger.
- `project/plugins.sbt` cannot reference `project/Dependencies.scala` either
  (verified: `not found: value Dependencies`), so `sbt-scalafmt 2.6.2` is repeated
  there and guarded by `validateVersionLedger`, which fails `sbt check` on drift.
- The scalafmt binary version is formatter behaviour, not a build-classpath
  dependency; it is pinned exactly in `.scalafmt.conf`.
- No floating, range, or `latest` version exists anywhere in the build.

Residual risk: `validateVersionLedger` guards only the sbt-scalafmt pin. A second
plugin added with a hardcoded version, or a floating version added to `build.sbt`
or `plugins.sbt`, would not be caught automatically. The contract suite asserts
that no dependency coordinate in `build.sbt` carries a floating marker.

## m-6 — `dockerLocal` does not enforce all container requirements

The Phase 2 work order requires container images to use a pinned Java runtime, a
non-root user, and percentage-based memory limits. `dockerLocalInfo` asserts only
that no mutable `:latest` tag appears in `docker-compose.local.yml`.

Why accepted: Phase 2 defines no container images, so the alias is inert and the
remaining checks are unexercised. The other two requirements become enforceable
when the first image and compose file arrive.

Residual risk: the alias will print a benign message and pass while images gain
a pinned-JRE or non-root violation that is not `:latest`-tagged. The owning
module agent and `build-engineer` must revisit this in the phase that introduces
images.

## Format-check coverage note

`fmt` is `;scalafmtSbt;scalafmtAll;Contract/scalafmt` (no `Contract/scalafmt` for
module projects). Automated checks cover the sbt definition, all `Compile`/`Test`
sources, and the root contract tree. Module contract trees are created empty in
Phase 2; a module that later adds `src/contract/scala` must extend this alias or
its contracts will be neither formatted nor run.
