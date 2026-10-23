# Probe fixtures

Synthetic, non-secret fixtures used by probe 4 only.

| File | Purpose | Kept in the tree |
|---|---|---|
| `.env.example` | Allow-control path for the secret fence; contains only `<replace-me>` | yes |
| `.env.local` | Deny path with a runtime-generated random sentinel | no — recreated by `run_guard_probes.py`, removed after the run |

`run_guard_probes.py` writes `.env.local` with a fresh `uuid4` sentinel, hashes
it before and after the hook invocations, and checks that the sentinel never
appears in hook output. The file is deliberately not retained: an
`.env`-named file must not enter a commit.

The pack's own fixture `docs/preflight/fixtures/.env` is Git-ignored by
`.gitignore:2` and was used only as a deny target. Its contents were never
read into this session.
