# Phase 6 decisions

Human decisions for Phase 6 that are not part of the signed precondition gate
(`preconditions/human-gate.md`) or of a phase gate. Each entry records the human's
statement verbatim and the consequences the orchestrator derived from it. An agent may
record a decision the human has stated; no agent may author one.

## D1 — Conflicted-cluster identity (2026-11-01)

- Human of record: Minh Ngo
- Raised by: `code-reviewer`, review round 1, finding **M2** (`review-findings.md`)
- Question: work-order identity rule 1 says a `conflicted = true` cluster's members "stay
  distinct researcher nodes", but S1 created no node for such a cluster, so S2 emitted no
  coauthorship edge for those pairs (598 conflicted author pairs, 40.7% per RR3).
- Decision: **option (b)**, with explicit unresolved-identity safeguards.

### Human statement (verbatim)

> Choose Option (b), with explicit unresolved-identity safeguards.
>
> Preserve the original Identity Rule 1 rather than weakening it to accommodate S2's
> current implementation.
>
> Update S1 to represent conflicted-cluster members as distinct provisional nodes without
> claiming they represent distinct real-world researchers.
>
> Update S2 to retain coauthorship edges supported by actual publication authorship
> evidence, while marking unresolved identity provenance.
>
> Do not create edges solely from entity-resolution candidate pairs.
>
> Keep resolved and provisional identities distinguishable in graph outputs and metrics.
> Report how unresolved identities affect researcher counts, connectivity, and
> collaboration rankings.
>
> Rerun the affected S1/S2 tests, document the change, and obtain the necessary human
> review and approval without rewriting previously signed Phase 5 records.
>
> Do not present provisional identity relationships as verified researcher-level matches.

### Consequences recorded by the orchestrator

1. Identity rule 1 is **preserved**, not weakened. It is now implemented rather than
   contradicted: conflicted-cluster members exist as nodes.
2. S1 (`R1a`) creates one **provisional** node per conflicted-cluster member. Provisional
   nodes are distinct from each other, are never merged with each other, and carry an
   identity status of `provisional`. Their ids derive from the mention they represent, so
   no new identity claim is invented.
3. S2 (`R1b`) may emit a coauthorship edge between provisional endpoints when a real work
   supports that authorship pair, and must mark the edge's identity provenance
   (`resolved` / `provisional` / `mixed`). No edge may be created from an entity-resolution
   candidate pair alone.
4. Resolved and provisional identities stay distinguishable in every node table, edge row,
   metric and ranking. Metrics report resolved-only and resolved+provisional values
   separately, and the report states how inclusion changes researcher counts, connectivity
   and collaboration rankings.
5. Affected S1/S2 tests are re-run, the change is documented, and a second review round
   plus human approval precede S3.
6. **No previously signed Phase 4 or Phase 5 record is rewritten.** This decision changes
   Phase 6 representation only; it does not reopen the Phase 5 match decisions, their
   thresholds, or their evidence.
7. No provisional relationship may be described as a verified researcher-level match, and
   no report may imply that provisional nodes are distinct real people.

### What this decision does not do

- It does not merge any conflicted pair. Equal-do-not-merge still holds; a conflicted pair
  remains two nodes.
- It does not authorise a new identity claim, a threshold change, or a string-equality
  match.
- It does not change RR3's coverage figures, RR5's recall interval, or RR6's label status.
