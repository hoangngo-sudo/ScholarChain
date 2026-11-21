# Phase 13 P0-1 — `scripts/smoke/smoke-test.sh` HTTP checks: evidence

Recorded 2026-11-20. Base commit `fbe3b14` plus the uncommitted script change described here.

## What changed

- New `--with-query` mode with seven API checks. Routes and expected statuses come from
  `modules/services/.../http/Router.scala` and the service tests `QueryApiSpec`, `AuthApiSpec` and
  `IdempotencyApiSpec`:
  - `readyz`
  - `auth-required` (401)
  - `query-sync` (200 plus an `ev-*` id)
  - `idempotent` (`Idempotency-Replayed: true`)
  - `evidence` (200)
  - `query-async` (202 plus a `job-*` id)
  - `job-result` (200, bounded poll)
- The token is read from `SCHOLARCHAIN_API_TOKEN` and passed to curl through a mode-600 header
  file, so it is never in argv or output.
- **Defect fixed:** the default `--health-path` was `/health`. The service serves only `/healthz`,
  so the existing check could never pass without the flag. The default is now `/healthz`.
- **Defect fixed during this work:** on a connection failure, curl's `-w` already prints `000`, and the
  `|| echo "000"` fallback produced `000000`. This affected the original health check too. Fixed in
  both places.
- The header now states that `--with-query` is **not** read-only: each query writes an audit record
  and an idempotency entry. Markers were renamed `PHASE12_SMOKE_*` → `SMOKE_*`; nothing in the
  repository referenced the old names.

## Runs (local service, `SCHOLARCHAIN_RUNTIME=local`, throwaway token)

The service ran as `java -cp <services/Runtime/fullClasspath> dev.scholarchain.services.ServiceMain`,
the same entry point as the image. Under `sbt runMain`, sbt exits once `main` returns.

| # | Command | Result | Raw |
|---|---|---|---|
| 1 | `smoke-test.sh --base-url http://127.0.0.1:8080 --with-query` while no service was listening (pre-fix script) | 7/7 FAIL, `SMOKE_EXIT=1`; shows the `000000` defect | `raw/smoke-local-01-service-not-running.log` |
| 2 | Same command, service running, fixed script | **8/8 PASS**, `SMOKE_EXIT=0`; `ev-61370160b94c0cf9`, `job-9a78a75c14a246828763` (result on attempt 2) | `raw/smoke-local-02-pass.log` |
| 3 | Same, wrong token | healthz, readyz and auth-required PASS; 4 FAIL with HTTP 401; `SMOKE_EXIT=1` | session output |
| 4 | Same, `SCHOLARCHAIN_API_TOKEN` unset | refused before any request, `SMOKE_EXIT=2` | session output |
| 5 | No `--with-query` | healthz only, PASS, `SMOKE_EXIT=0` | session output |

In every saved log, a search for the token value finds no match.

## What this does not show

- **Not run against ECS.** The runner security group has no ingress rule, and the demo ingress is not
  applied. Running against the live service is a human step:
  `SCHOLARCHAIN_API_TOKEN=... scripts/smoke/smoke-test.sh --base-url http://<task-ip>:8080 --with-query`.
- **Not Graph-RAG.** Under `runtime=local` the answer comes from the service's built-in fixture data
  (the default question asks about "Ada Lovelace"). Phase 13 gate item 4 ("a real bounded collaboration
  query") is met only when this passes against `runtime=aws` after the Phase 15 data load, with
  `--question` naming a real DBLP author.
