# Phase 10 git-size audit (read-only)

Recorded by the orchestrator, 2026-11-09, in response to the human instruction to audit the
oversized Phase 9 gate logs **before any push** and report options. No option below has been
executed. Every history rewrite would change an accepted commit hash, so none is authorized.

## Measurements

| Item | Value |
|---|---|
| Tracked log 1 | `docs/agent-runs/phase-09/raw/S-gate-run-04-command-output.txt` — 50,794,998 bytes |
| Tracked log 2 | `docs/agent-runs/phase-09/raw/S-gate-run-06-command-output.txt` — 50,538,567 bytes |
| Tracked log 3 | `docs/agent-runs/phase-09/raw/S-gate-run-07-command-output.txt` — 50,515,614 bytes |
| Total tracked log bytes | ~151.8 MB across three files |
| `.git` directory | 52 MB (loose objects; `size-pack: 0 bytes`) |
| `origin/master` | `ce6dfe7`; nothing has been pushed |

The blobs compress well in Git but the working tree and every clone carry the full text. A future
clone pays both the pack size and the checkout size.

## Options

| Option | Action | Effect on history | Authorization |
|---|---|---|---|
| A | Leave as-is; never push these logs again | none | none needed |
| B | Stop tracking future gate logs: add a `.gitignore` rule and store only a bounded excerpt plus a SHA-256 in `raw/` | none for existing commits; new commits only | `build-engineer` for `.gitignore`, orchestrator for evidence |
| C | Keep the three existing blobs but store a compressed `.txt.gz` and delete the plain files in a **new** commit | history retains the plain blobs in old commits; repository does not shrink | none for the new commit; old blobs remain |
| D | Rewrite `phase-09` commits to replace the files with excerpts | changes `948a473` / `ce6dfe7` hashes; destroys the human-accepted hash | **requires explicit human authorization** |
| E | `git filter-repo`/BFG across all history to purge the blobs | rewrites every affected hash; requires a coordinated force-push | **requires explicit human authorization and a fresh gate** |

## Recommendation

- **Now:** option A (no push) plus option B for Phase 10 evidence. Phase 10 raw gate output is
  captured as an excerpt (footer, counts, error lines) with the full log kept outside the repository
  or truncated to a bounded size.
- **Later, only with authorization:** option E, if repository size becomes a real delivery problem.
  It must be a separate human-authorized operation, followed by a fresh full gate and a new accepted
  hash. It is not part of Phase 10.
