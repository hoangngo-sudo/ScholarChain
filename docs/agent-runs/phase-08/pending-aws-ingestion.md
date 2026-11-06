# Phase 8 — pending AWS ingestion requirement

Status: **PENDING — NOT SATISFIED**. Recorded by the orchestrator, 2026-11-05.

## What the assignment requires

`README.md` Phase 8 (line 1483) says:

> Run the local contract tests and a bounded AWS ingestion of at least 10,000 vectors or
> an instructor-approved smaller corpus when the selected dataset subset does not produce
> 10,000 meaningful units.

and (line 1484) requires reporting throughput, rejected records, duplicate handling,
query latency samples, index counts, metadata schema and embedding model version.

## What this phase actually does

- Local, deterministic, contract-only verification.
- No S3 Vectors index exists; no vector is written to AWS.
- No Bedrock embedding is invoked; the declared Bedrock descriptor is disabled and
  returns a typed error without a network call.
- No S3 object, DynamoDB item or RunLedger row is written to AWS.
- No throughput, latency or cost figure is measured **or modeled**. Local vector counts and
  relative object counts are reported by the phase reports; an absolute ordinary-S3 object
  count and any cost figure remain PENDING with the live run.

## Why

Phase 7 human condition 2: "Live AWS conformance remains out of scope until
infrastructure is separately authorised." No infrastructure authorization exists for
Phase 8, and `infra/terraform/**` was not changed.

## What must be true before this can be marked satisfied

1. Explicit human authorization for live AWS ingestion.
2. Infrastructure created through Terraform (vector buckets, indexes, S3 prefixes,
   DynamoDB RunLedger table) and a reviewed `terraform plan`.
3. Bedrock model access approved for the chosen embedding model, and its version
   recorded in the run ledger.
4. A live run of at least 10,000 vectors (or the approved smaller corpus) with raw
   command, environment, timestamps, throughput, rejected records, duplicate handling,
   query latency samples, index counts and cost recorded verbatim.

Until then every Phase 8 report must repeat the words "PENDING — NOT SATISFIED" for the
AWS ingestion requirement.
