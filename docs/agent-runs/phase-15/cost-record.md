# Phase 15 cost record (supervisor ruling 2)

Recorded 2026-11-23 from screenshots the human took of each provider's console the same day. Ruling 2:
the $25 ceiling is measured **gross of credits**, and every provider's spend counts.

| Provider | Figure as shown | Period | Source (human screenshot) |
|---|---|---|---|
| AWS | **$5.27** month-to-date | November 2026 | Billing and Cost Management home, "Month-to-date cost" |
| DeepSeek (synthesis and verification) | **¥5.36 CNY** (about **$0.75** at roughly 7.2 CNY/USD, approximate), 1,582 requests, 2,449,059 tokens | this month, API key "ScholarChain" | DeepSeek platform usage page |
| Voyage `voyage-4-lite` embeddings, used through OpenRouter (the human's confirmation) | **$0.021** | lifetime of OpenRouter key "ScholarChain (5b7)" | OpenRouter API keys page |
| Voyage account direct | no paid usage expected | | every direct request was refused (HTTP 429, `vector-ingestion.md`) |
| **Total** | **about $6.04** | | well under the $25 ceiling |

AWS breakdown shown (Cost breakdown by service, November 2026): Elastic Container Service $3.85,
Virtual Private Cloud $0.79 (public IPv4 addresses), EC2 Compute $0.33, Key Management Service $0.11,
EC2 Other $0.07, Others $0.12.

## Open points (stated, not guessed)

- **Neptune does not appear in the breakdown**, although the cluster has run since 2026-11-21. Possible
  reasons are billing-data lag or the charge sitting in "Others"; the page does not say. Check: Bills →
  November → Amazon Neptune.
- **Credits:** the home page does not state whether the month-to-date figure is before or after credits,
  and the forecast showed "Data unavailable". Check: Bills → "Total pre-tax" and "Credits" lines.
- The elasticity runs (01-04) and the failure step are inside the ECS and DeepSeek figures; they are not
  billed separately. The run findings' estimate (well under $1 of Fargate) is consistent with $3.85 of ECS
  for the whole deployment since 2026-11-19.

## Limits stated

- One Fargate service, 1 vCPU / 2 GiB per task, at most 3 tasks; one Neptune instance; one load host.
- Two DBLP sizes completed locally (2,000 and 10,500 works); 50,000 failed in entity resolution.
- EMR (Experiments A and B), OpenSearch and an SQS-driven embedding backlog (Experiment C) were not run.
