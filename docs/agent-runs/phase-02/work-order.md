# Phase 2 work order — build and repository skeleton

Status: **EXECUTED**
Phase: 2 (assignment `README.md` lines 986-1060)
Responsible agent: `build-engineer`
Supporting owner: `dependency-updater` (version values in `project/Dependencies.scala`)
Date: 2026-10-24
Orchestrator: VS Code Copilot session, `deepseek-flash` (DeepSeek V4.1 Flash)

This record is assembled by the orchestrator from the executed work orders. It is
evidence, not a decision. The human decision is in `phase-gate.md`.

## Entry condition

Phase 1 gate ratified and committed (`b88c75a`), evidence hash recorded at
`aeeb481`, tree clean. Post-restart registry confirmed 18 unique roles with
`factory-engineer` resolving to the `.github` body.

## Toolchain provisioned for this phase

The host had no JVM. Provisioned user-locally (no root, outside the repository):

| Component | Version | Source | Checksum |
|---|---|---|---|
| Temurin JDK | 17.0.21+9 | `api.adoptium.net` (`/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse`) | tarball sha256 `8b9b611d917e3dfd8419d3566b5949226f69b052fed7e109c1368add1dfe8711` |
| sbt launcher | 1.13.0 | Maven Central `org/scala-sbt/sbt-launch/1.13.0` | jar sha256 `18d4a733eae2f70fd4d71a46e9da21d2eb7c9bf6ee85a67be9a9800e7c01403e`, Maven sha1 `751b1defb63ec11b3485624d7e91bfc36415b533` |

Locations: `~/.local/share/scholarchain/toolchain/{jdk17,sbt-launch.jar}`, wrapper
`~/.local/bin/sbt`. `project/build.properties` pins `sbt.version=1.13.0`.

## Work orders issued

1. **`build-engineer`** — create the sbt multi-project build and skeleton:
   `build.sbt`, `project/build.properties`, `project/plugins.sbt`,
   `.scalafmt.conf`, `.gitignore`, empty module source roots. `build.sbt` reads all
   versions from `project/Dependencies.scala` and must not author that file.
2. **`dependency-updater`** — create `project/Dependencies.scala` (single version
   ledger) and `docs/dependencies/phase-02-version-ledger.md`.
3. **`build-engineer`** (repair round 1) — format `BuildDefinitionSpec`, fix the
   Scala 3 version assertion, produce the active-runtime test marker.
4. **`code-reviewer`** (round 1, read-only) — gate review. Verdict: REQUEST
   CHANGES (M-1 contract suite was a proven no-op; M-2 root `src/**` unowned).
5. **`build-engineer`** (repair round 2) — fix `Contract` wiring, enforce
   configuration mappings in `validateModuleGraph`, run each suite once.
6. **`factory-engineer`** — prepare (do not apply) the ownership amendment for
   M-2/m-2/m-3.
7. **`dependency-updater`** — append resolution addendum to the ledger report.
8. **`code-reviewer`** (round 2, read-only) — re-review. Verdict: APPROVE WITH
   CONDITIONS (conditional on human ratification of the amendment).
9. **`build-engineer` / `dependency-updater` / `factory-engineer`** — close the
   four remaining non-constitutional findings.

## Deliverables

- `build.sbt` — build policy: Scala 3, module graph, scopes, aliases, gates.
- `project/Dependencies.scala` — nine exact pins, owned by `dependency-updater`.
- `project/plugins.sbt`, `project/build.properties`.
- `.scalafmt.conf` — Scala 3 dialect, formatter `3.11.5`.
- `.gitignore` — original four entries preserved; build outputs and both markers added.
- `modules/{core,hadoop,entity-resolution,spark,storage,rag,services}/src/{main,test,contract}/scala/`
- `tests/src/{test,contract}/scala/`
- `src/test/scala/dev/scholarchain/build/BuildDefinitionSpec.scala` — build-policy assertions.
- `src/contract/scala/dev/scholarchain/build/BuildPolicyContractSpec.scala` — alias/gate assertions.
- `docs/dependencies/phase-02-version-ledger.md` — ledger record plus Addendum 01.

## Constitutional prerequisite (open)

`docs/agent-runs/phase-02/proposed-amendment.diff` closes M-2/m-2/m-3. It is
prepared and unapplied. Phase 2 is not complete until the human ratifies it,
it is applied exactly, committed, and the session restarts.
