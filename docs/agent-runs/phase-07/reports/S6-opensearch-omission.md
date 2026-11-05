# S6 — OpenSearch: reasoned non-implementation

Status: record of an intentional omission, prepared 2026-11-04. Owner: `storage-engineer`.

## Decision

OpenSearch is **not implemented** in Phase 7.

## Why (D3)

The assignment makes OpenSearch conditional:

> Only when the team implements hybrid lexical and vector retrieval or a measured hot tier.
> Do not make OpenSearch an undocumented second source of truth.

Neither condition holds:

- **No hybrid retrieval exists.** The RAG workflow (Phase 10+) has not been built, so there is no
  lexical+vector fusion to back with an OpenSearch cluster.
- **No measured hot tier exists.** Phase 6 produced 674 rows from a 41-file corpus (RR1). There is
  no query latency measurement that could justify a hot tier, and inventing one would be a
  fabricated performance claim.

The human's D3 instruction is: *"Record OpenSearch as intentionally omitted unless a concrete
requirement justifies implementing it."* No concrete requirement currently exists.

## What would reopen it

OpenSearch becomes in-scope only when **all** of these hold, and a work order records them:

1. A concrete, measured requirement — either hybrid lexical+vector retrieval in the RAG workflow, or
   a measured hot tier whose latency target ordinary S3 + S3 Vectors cannot meet.
2. A defined **synchronization** from durable S3 and S3 Vectors data, so OpenSearch is never a
   second source of truth.
3. An infrastructure decision (`infra-engineer`, Terraform), which Phase 7 cannot make and does not
   make.

## Consequence

- No `SearchStore` port is defined, because defining one would imply support that does not exist.
- No OpenSearch client dependency is added.
- The S9 report records this omission alongside the five adapters that *are* delivered, so "five
  adapters" in the assignment is read as "four implemented, one explicitly and defensibly omitted".
