# Phase 15 — researcher-profile vector ingestion

Prepared 2026-11-21. The real run is the human's: it makes paid Voyage calls and writes to S3, S3
Vectors and DynamoDB.

## What was built (uncommitted)

| Change | Why |
|---|---|
| `services/.../cli/IngestResearcherProfilesMain.scala` | `ResearcherProfileIngestionRunner` had no entry point (its scaladoc assigns one to the service side). This composes it from the same constructors and `ProductionStoragePolicy` as `AwsRuntime`. `--dry-run` reads and builds only |
| `scripts/reproduce/run-vector-ingestion.sh` | Reproducible wrapper. Settings come from `terraform output`; short-lived credentials go only into the JVM's environment; a real run is refused without `SCHOLARCHAIN_VOYAGE_API_KEY` |
| `rag/.../ResearcherProfileDocumentBuilder.scala`: relation names now carry the `-all` suffix | **Defect found by the first dry run.** The builder read bare names (`semantic-researcher-profile`, `researcher-nodes`, …) that no export contains, while Spark's load manifest and the live read stores use the scoped table names (`…-all`). Ingestion over any real upload failed with `relation 'semantic-researcher-profile' is missing`. Existing tests passed only because they also used the constants. New test `relation names are the exported table names the live read stores use` **failed before** (1 of 8) and **passes after**; all 77 semantic tests pass |

## Dry runs (agent; S3 read only, no embedding call, no write)

| # | Result |
|---|---|
| 1 (before the fix) | `INGEST status=FAILED mode=dry-run detail=relation 'semantic-researcher-profile' is missing: no ndjson sibling was exported for this run and version` |
| 2 (after the fix) | `INGEST status=OK mode=dry-run documents=3021 textChars=2013869 approxTokens=503467` |
| 3 (through the script) | same result, `VECTOR_INGEST_EXIT=0`, settings read from `terraform output` |

0 signing lines in any run's output: the service classpath now carries the INFO `logback.xml`.

**Cost estimate:** about 503,000 tokens × $0.02 per 1M tokens (`voyage-4-lite`) ≈ **$0.01**.

## Human steps

### 1 — one more statement on `ScholarChainDeploy`

The deploy role can manage indexes but cannot write vectors. Add this statement in IAM Identity
Center (us-east-1) → Permission sets → `ScholarChainDeploy` → Inline policy, then **Reprovision**
and log in again:

```json
,
{
  "Sid": "WriteResearcherVectors",
  "Effect": "Allow",
  "Action": ["s3vectors:PutVectors", "s3vectors:GetVectors", "s3vectors:QueryVectors", "s3vectors:ListVectors"],
  "Resource": "arn:aws:s3vectors:us-east-2:183691668206:bucket/scholarchain-dev-vectors-183691668206/index/researcher-profile-v1"
}
```

DynamoDB (`RunLedger`), S3 (`semantic-context/*`) and KMS are already covered by earlier statements.

### 2 — run it

```bash
read -s -p "Paste Voyage key, then Enter: " SCHOLARCHAIN_VOYAGE_API_KEY; echo; export SCHOLARCHAIN_VOYAGE_API_KEY
bash scripts/reproduce/run-vector-ingestion.sh --ingestion-run-id emb-p15-dblp10500-002-001
unset SCHOLARCHAIN_VOYAGE_API_KEY
```

Success: `INGEST status=OK run=emb-p15-dblp10500-002-001 attempted=… written=… vectorsByIndex=researcher-profile-v1:…`.
Re-running is safe: the content-hash ledger skips unchanged documents.

## Results

### Real run 1 — `emb-p15-dblp10500-002-001` (human, started about 2026-11-21T23:45Z) — rate-limited

Read-only observations by the agent:

- `RunLedger` holds `RUN#emb-p15-dblp10500-002-001 / META`: the run began, so credentials,
  permissions, configuration and the key's presence all passed.
- At 26 minutes elapsed: **0** new objects under `semantic-context/` and **0** vectors in
  `researcher-profile-v1`.
- Thread snapshot of the JVM: `main` was in `Thread.sleep` inside
  `SemanticIngestionPipeline.embedWithRetry (SemanticIngestionPipeline.scala:927)` in **10 of 10
  samples** taken 2 s apart.

**Diagnosis.** `embedWithRetry` embeds **one text per Voyage request** (3,021 sequential requests;
`batchSize` groups only the writes). It retries only `ModelUnavailable`, which
`VoyageEmbeddingModel` maps from HTTP **429 or 5xx**: up to 3 attempts, 200 ms then 400 ms backoff,
then the item is exhausted. Every sample sitting in that backoff means nearly every request was
refused, most likely Voyage rate limiting (429). Voyage's reduced limits for accounts without a
payment method are a few requests per minute and about 10K tokens per minute, so one request per
document at about 170 tokens each cannot complete 3,021 documents in any practical time. Refused
requests are not billed.

**Not verified:** the response status itself. The CLI prints no per-request status, and the JVM
was not instrumented. The HTTP-429 reading is inferred from the code path and the timing.

Options:

1. Raise the account's rate limit, for example by adding a payment method in the Voyage dashboard.
   The run's token cost is about $0.01. Then re-run; the content-hash ledger makes it idempotent.
2. A code change: batch up to 128 texts per Voyage request, honour `Retry-After`, and pace requests
   to the account's limit. This is a `rag-engineer` change. Under a 10K tokens-per-minute cap it
   would still take about 50 minutes for 503,000 tokens.

**Human decision (2026-11-21): option 2, batch the requests.** The user asked to skip a further dry
run and go straight to the real run.

### Batching change (uncommitted)

| Change | Detail |
|---|---|
| `EmbeddingModel.embedMany(texts)` | New. The default calls `embed` per text and stops at the first failure, so every existing model behaves as before |
| `VoyageEmbeddingModel.embedMany` | **One request** with `input` as an array (at most 128 texts). Vectors are returned in input order by `data[*].index`. The batch is refused if the count, indexes or any vector fail the same checks as `embed`. 429 and 5xx stay retryable |
| `SemanticIngestionConfig` | Three new fields whose defaults reproduce the old behaviour: `requestTexts = 1`, `requestTokenBudget = Int.MaxValue`, `minRequestIntervalMillis = 0`. All validated |
| `SemanticIngestionPipeline` | When `requestTexts > 1`, a batch is split into request groups by text count and by an approximate token budget (characters / 4). Each request is spaced by a fixed interval with no clock, across batch boundaries too. An exhausted group records one failure per item and the run continues. Retries are counted per item, as the run ledger requires |
| CLI and script flags | `--request-texts 128`, `--request-token-budget 9000`, `--min-request-interval-ms 61000`, `--max-attempts 6`, `--retry-base-delay-ms 30000` (free-tier-safe defaults) |
| `HttpResponse` carries no headers | so `Retry-After` is **not** honoured. Pacing and exponential backoff replace it (recorded limitation) |

Tests:

- 3 new Voyage tests: one request with an index-ordered result; count and index mismatches refused;
  429 retryable; more than 128 refused before the network.
- 5 new pipeline tests: multi-text path; default unchanged; a rate-limited group retried and then
  recorded per item; token-budget grouping; validation.
- 3 new CLI tests.
- Semantic suite **85/85**; services CLI and logging tests **6/6**.
- One defect was found by the new tests before commit: the first version counted a group's retries
  once, and the run ledger rejected it (`failures record 6 retried attempt(s) but only 2 retry was
  counted`). Retries are now counted per item.

**Expected duration at the defaults:** about 503,000 tokens ÷ about 9,000 per request ≈ 56 requests
× 61 s ≈ **one hour**.

### Real run 3 — `emb-p15-dblp10500-002-003` (human, 2026-11-21, about 2.4 h) — refused, stopped

Run with the batching flags `--min-request-interval-ms 1000 --request-token-budget 100000`
after a new key and a payment method were added in the Voyage dashboard.

Read-only observations by the agent:

- 61 thread samples, 2 minutes apart: `main` was always in `Thread.sleep` inside
  `SemanticIngestionPipeline.embedManyWithRetry` (line 876), the retry backoff.
- `RunLedger` held only `RUN#emb-p15-dblp10500-002-003 / META`; `researcher-profile-v1` held
  **0 vectors**. The run was stopped by the human.

**Cause, now verified.** A one-request probe (128 texts of about 170 tokens, `voyage-4-lite`)
returned **HTTP 429** with the body: *"You have not yet added your payment method in the billing
page and will have reduced rate limits of 3 RPM and 10K TPM."* The dashboard did show a card
added 2026-11-21, so the account the key belongs to had not received the higher limits. A
request of about 22K tokens can never fit a 10K tokens-per-minute limit, so every retry was
refused.

### Route change: the same model through OpenRouter (uncommitted)

OpenRouter lists `voyageai/voyage-4-lite` (provider: Voyage AI by MongoDB, $0.02 per 1M tokens).
A probe through it with `input_type` and `output_dimension` returned **HTTP 200**, two vectors of
**1024** dimensions with `index` 0 and 1, `model: voyage-4-lite`, in the same response shape the
Voyage parser reads.

| Change | Detail |
|---|---|
| `VoyageEmbeddingModel(wireModelId = …)` | The `model` sent on the wire can differ from `modelId`. The recorded version stays `voyage-4-lite-d1024`, so the vectors match what the live service (still calling Voyage directly for queries) expects |
| `SecretRef.OpenRouterApiKeyEnvironment` | `SCHOLARCHAIN_OPENROUTER_API_KEY` |
| CLI and script `--provider voyage\|openrouter` | Default `voyage`. The key check, endpoint and wire model follow the route; `INGEST plan` prints both |
| CLI output | `failures=<n>` replaces the full stage dump, plus up to five `INGEST failure count=… reason=…` lines, so a refused run shows its HTTP status |
| `EmbeddingRunLedger.MaxStoredFailures = 100` | The STAGE row stores at most 100 failures plus `failuresStored`; `failureCount` stays complete. Fixes the 400 KB `Item size has exceeded` loss of run -002 |

Tests: a routed wire-model test (Voyage), the failure cap (ledger, 3,021 failures), `--provider`
parsing and the failure summary (CLI). Each fails without its change.

**Not verified:** whether OpenRouter forwards `input_type` to Voyage. If it is dropped, documents
are embedded without the document prompt while live queries use the query prompt. The vectors are
the same model's and stay comparable, but retrieval could be slightly less precise. Recorded as a
limitation.

### Real run 4 — `emb-p15-dblp10500-002-004` (human, 2026-11-22) — embedded, write denied

`--provider openrouter`. Embedding succeeded; the first vector write failed:
`AccessDeniedException … ScholarChainDeploy … is not authorized to perform: s3vectors:PutVectors`.
STAGE row: `status=failed written=0 rejected=87`. Human step 1 (`WriteResearcherVectors`) had never
been added. The human added it to the `ScholarChainDeploy` inline policy (scoped to the
`researcher-profile-v1` index; the index uses `AES256`, so no KMS statement is needed) and
reprovisioned. Fingerprints are recorded only after a successful vector write, so nothing was
marked done.

### Real run 5 — `emb-p15-dblp10500-002-005` (human, 2026-11-22) — **OK**

Command:

```bash
bash scripts/reproduce/run-vector-ingestion.sh --ingestion-run-id emb-p15-dblp10500-002-005 \
  --provider openrouter --min-request-interval-ms 1000 --request-token-budget 100000 \
  --max-attempts 4 --retry-base-delay-ms 2000
```

Raw output (credential warning line kept verbatim):

```
VECTOR_INGEST_START run=emb-p15-dblp10500-002-005 mode=real provider=openrouter dataset=dblp-2026-11-19-slice10500 datasetRun=p15-dblp10500-002 version=1 region=us-east-2
INGEST plan provider=openrouter wireModel=voyageai/voyage-4-lite requestTexts=128 requestTokenBudget=100000 minRequestIntervalMs=1000 maxAttempts=4 retryBaseDelayMs=2000
01:18:01.789 [main] WARN  s.a.a.utils.cache.CachedSupplier -- (ProfileFileSupplier()) Retrieved value expiration is in the past (2026-11-22T07:17:59.770440026Z). Using expiration of 2026-11-22T07:18:02.787338470Z
INGEST status=OK run=emb-p15-dblp10500-002-005 attempted=3161 written=3074 skippedUnchanged=0 rejected=87 retries=0 batches=31 vectorsByIndex=researcher-profile-v1:3074 failures=0 startedAt=2026-11-22T07:12:30.714383567Z endedAt=2026-11-22T07:32:16.893747598Z
INGEST_EXIT=0
VECTOR_INGEST_EXIT=0
```

Wall time about 20 minutes, 0 retries, 0 embedding failures.

Read-only verification by the agent:

| Check | Result |
|---|---|
| `RunLedger` `RUN#…-005 / STAGE#embedding` | `status=finished attempted=3161 written=3074 rejected=87 failureCount=0 retries=0 modelVersion=voyage-4-lite-d1024` |
| `list-vectors` on `researcher-profile-v1` (all pages) | **3,074** vectors (500 × 6 + 74), equal to `written` |
| Distinct `researcherId` in vector metadata | **2,934**; 81 of them have more than one chunk |
| Export `semantic-researcher-profile-all` (`run=p15-dblp10500-002/v=1`) | 5,955 rows, **3,021** distinct researchers |
| Researchers with no vector | **87**, equal to `rejected` |

**The 87 rejected items.** All 87 are `identityStatus=provisional` profiles with one row,
`workCount=0`, `firstYear=null`, `lastYear=null` (summary "0 works in this window"). Every one of
the 2,934 embedded researchers is `resolved` with a year range. They were refused at planning,
before any embedding call, by `EmbeddingWorkQueue`'s per-item checks. **Not verified:** the exact
reason string, because plan rejects are counted on the stage row but their reasons are not
stored or printed. That empty provisional identities carry no vector is acceptable: there is
nothing to retrieve.

Known issues seen in this run:
- `endedAt` on the STAGE row is the run's start time, because the CLI passes `Instant.now` when it
  calls `ingest`. The CLI's printed `endedAt` is correct.
- The SDK warned once that cached profile credentials had expired; the run continued and every
  write succeeded.

### Smoke test after ingestion (human, 2026-11-22T07:49:37Z) — PASS 8/8

Live service: task `159b5a932c4b45208ebe772d250d50c4` (task definition `:5`, image `0229f9e`,
`runtime=aws`), `3.142.194.179`. Token loaded from Terraform state per
`runtime-aws-runbook.md`, never printed.

```
SMOKE_TIMESTAMP_UTC=2026-11-22T07:49:37Z
CHECK PASS: GET http://3.142.194.179:8080/healthz -> HTTP 200
CHECK PASS: readyz GET /readyz -> HTTP 200
CHECK PASS: auth-required POST /v1/query without token -> HTTP 401
CHECK PASS: query-sync POST /v1/query -> HTTP 200, evidence id ev-16f7785fafe85a49
CHECK PASS: idempotent replay with the same key -> HTTP 200, Idempotency-Replayed: true
CHECK PASS: evidence GET /v1/evidence/ev-16f7785fafe85a49 -> HTTP 200
CHECK PASS: query-async POST /v1/query mode=async -> HTTP 202, job job-b0d9c8a9ffa74a6e857e
CHECK PASS: job-result GET /v1/jobs/job-b0d9c8a9ffa74a6e857e/result -> HTTP 200 (attempt 4)
SMOKE_CHECKS=8
SMOKE_FAILURES=0
SMOKE_STATUS=PASS
SMOKE_EXIT=0
```

**Not established by this test:** that the answer used the new vectors. The question is a
graph (coauthor) question, and per the 2026-11-16 ruling a passing smoke test does not establish
end-to-end function. Semantic retrieval quality belongs to Phase 16's evaluation.
