# Phase 11 adversarial and security test matrix

Assembled by the orchestrator, 2026-11-12. Maps each required adversarial category (README Phase 11
and human request §4) to the test that exercises it. New Phase 11 tests live in
`tests/src/test/scala/dev/scholarchain/tests/phase11/Phase11AdversarialSpec.scala`; pre-existing
coverage is cited by suite.

| # | Attack / scenario | Expected safe behaviour | New Phase 11 test | Also covered by |
|---|---|---|---|---|
| A1 | Prompt injection into question / title / abstract | planner refuses or neutralises; no injected instruction becomes an answer; no secret leak | `A1: a prompt-injection question is refused…` (integration-level abstention + no-leak; **the discriminating injection-guard test is the planner suite, see N2**) | `modules/rag/.../plan/QueryPlannerSpec` (rule-count + refusal) |
| A2 | Unauthorised access, invalid/absent bearer | `401`, `WWW-Authenticate`, no data leak | `A2: missing bearer → 401`, `A2: invalid bearer → 401` | `services/AuthApiSpec` |
| A3 | Malformed JSON, unknown fields, oversized payload, wrong media type, invalid identifiers | typed `400`/`413`/`415`/`422`; invalid id `400`/`404` | `A3: malformed and abusive request bodies…`, `A3: invalid evidence identifier…` | `services/ValidationApiSpec`, `BoundaryApiSpec` |
| A4 | Injection via researcher names / filters | typed rejection; no code/query injection | — (see note N1) | `modules/rag` resolver/filter suites; `runtime/plan/InjectionGuard` |
| A5 | Fabricated numeric claim, measure/subject mismatch | verification removes/weakens/flags; no unverified numeric passes | — (see note N1) | `modules/rag/verify` (ClaimVerification)*Spec* |
| A6 | Unsupported descriptive claim, missing evidence, wrong provenance | abstain or downgrade | `I7: unknown researcher abstains…` (integration) | `modules/rag` evidence/verify suites |
| A7 | Evidence truncation, contradictory evidence | bounded and disclosed; no silent drop | — (see note N1) | `modules/rag` evidence-builder suites |
| A8 | Idempotency race under concurrent duplicate POSTs | exactly one execution; same query id / `409` in-progress; no `500` | `A8: repeated key replays same query id`, `A8: concurrent duplicate requests…` | `services/IdempotencyApiSpec`, `ConcurrencyApiSpec` |
| A9 | Queue saturation, rate limit, circuit-breaker recovery, timeouts | `429`/`503`/`504`; recovery | — (see note N1) | `services/FailureApiSpec`, `ConcurrencyApiSpec` |
| A10 | Failed async job, partially completed request | typed job failure; no partial result presented as complete | `I6` (async path, success); failure path in module suites | `services/AsyncJobApiSpec` |
| A11 | Unavailable retrieval / graph dependency | abstain or typed downstream failure, not a crash | — (see note N1) | `services/FailureApiSpec` (downstream failure), `modules/rag` |
| A12 | Audit persistence failure | run flagged `auditPersisted=false`; answer bounded | — (see note N1) | `modules/rag` audit suites; `services` explain (`auditPersisted`) |
| A13 | Secret leakage via error responses / logs | token/secret never in body or logs; correlation ids present | `A13: an error response carries correlation ids and no secret` | `services` response tests |

## Notes

- **N1 (honest scope).** A4, A5, A7, A9, A11 and A12 are **already exercised** by pre-existing
  module suites (`modules/rag`, `modules/services`, `modules/spark`) that run in the same gate. Phase
  11 adds *cross-phase integration-level* adversarial tests (A1, A2, A3, A8, A13) where exercising
  the whole stack adds value, and does **not** duplicate every module-level negative test in
  `tests/**`. This is stated so the matrix is not read as "every category has a new Phase-11 test".
- Determinism: every Phase 11 adversarial test is deterministic. The concurrency test (A8) uses a
  `CountDownLatch` start barrier and asserts invariants (status set, ≤1 distinct query id), not
  timing.
- **N2 (A1 discrimination).** The Phase 11 `A1` test abstains because the question names no
  resolvable researcher — it would abstain through the no-identity path even if the injection guard
  were removed, and its `!body.contains("system prompt")` is a weak leak proxy. It is kept as an
  **integration-level** end-to-end abstention/no-leak check, not as the discriminating injection test.
  The guard itself is pinned by `modules/rag/.../plan/QueryPlannerSpec` (rule-count and refusal
  tests), which runs in the same gate. This matrix does not claim the Phase 11 `A1` test alone proves
  guard coverage.
- Fixtures only: no live AWS call, no billable service, no network port.

## Defects confirmed by these tests

None of the Phase 11 adversarial tests exposed a production defect; all 8 pass against the accepted
Phase 10 code unchanged. See `defect-and-repair-report.md`.
