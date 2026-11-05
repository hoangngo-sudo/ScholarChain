# S10 — semantic summaries (spark-engineer)

Order: **S10**, `docs/agent-runs/phase-06/work-order.md` routing table
("`semantic/`: researcher, community, path and paper/topic summaries derived
from computed data and source records only"), depending on **S3–S9**.

**STATUS: implemented. 11/11 `SemanticSpec` tests pass on 2.12.21. Gate
`s11-gate-run-01` covers this order together with S9 and S11.**

> **Gate-citation correction (2026-11-04).** This report originally cited
> `s10-gate-run-01`. That run is **invalidated and must not be cited**: S11 source
> files were written while it was executing, so it compiled a tree that did not
> exist when it started, and it exited non-zero. See
> `reports/S11-spark-engineer.md` §10. The evidence below describes the same tree
> that `s11-gate-run-01` compiled; only the run id was wrong.

---

## 1. Files added

`modules/spark/src/main/scala/dev/scholarchain/spark/semantic/`:

| File | Responsibility |
|---|---|
| `SemanticConfig.scala` | Window, partition count, coverage. Publishes `PolicyVersion`, `ProvenanceRule`, `TitleRule`, `AbsenceRule`. |
| `SemanticSchemas.scala` | Four explicit schemas: researcher profile, work summary, community summary, coverage. |
| `SemanticBuilder.scala` | Three summary tables built in Spark, plus the coverage block. |
| `SemanticInvariants.scala` | Fourteen named checks, including a forbidden-vocabulary filter. |
| `SemanticSpec.scala` (test) | **11 tests** |

## 2. The rule this layer exists to obey

**Every sentence is a template over computed counts or a verbatim source
field.** There is no model in this build, no free-text generation and no
inference.

A profile says `"3 work(s) in 2001-2009 across 2 venue(s)"` because those counts
exist. It never says "a leading researcher in graph databases", because nothing
computes that. That distinction is the whole of the requirement, so it is
published as a constant, carried verbatim in the coverage block, and checked.

Three published rules:

| Constant | What it forbids |
|---|---|
| `ProvenanceRule` | Any sentence that is model-generated or asserts something the tables do not contain |
| `TitleRule` | Shortening, display-normalising, or topic-inferring from a title — titles are quoted verbatim |
| `AbsenceRule` | Writing `0` for a missing value: an unknown year is null, not year 0; an absent venue is null, not `""` |

## 3. What each table is built from

| Table | Source |
|---|---|
| researcher profile | `authoredEdges` ⋈ `works` ⋈ `venues`, keyed onto the **node table** so every node appears in both scopes |
| work summary | `works` ⋈ `authoredEdges` ⋈ `venues`, with `title` quoted verbatim |
| community summary | S6's `membership` and `crossEdges` |

Sentences are built **in Spark**, not on the driver from collected rows, so the
cost scales with the population rather than with driver memory.

## 4. The fourteen checks

The distinguishing property of this layer is that its output is **prose**, and
prose is the easiest place to state something the data does not support. So the
checks are about **fidelity of text to numbers**, not only about counts:

| Check | Class | What it compares |
|---|---|---|
| `semantic-profile-one-row-per-node-per-scope` | independent | Row count against the node table, in both scopes |
| `semantic-profile-scope-column-constant` | independent | `identityScope` is one of the two scopes |
| `semantic-profile-work-count-matches-authored-edges` | **independent** | Work count against a recount of `authoredEdges` ⋈ `works`; also carries the forbidden-vocabulary count |
| `semantic-profile-year-bounds-match-authored-years` | **independent** | `firstYear`/`lastYear` against `min`/`max` of the authored years |
| `semantic-profile-absence-is-null-not-zero` | b | Zero works ⇒ null bounds; no bound equals `0` |
| `semantic-profile-sentence-matches-numbers` | **a (tautology)** | The sentence is regenerated with the **same** `SemanticBuilder.profileSentence` expression the builder used, so it cannot disagree. **Corrected by S14 (MJ-2)**: previously labelled (b) definition. |
| `semantic-work-one-row-per-work` | independent | Row count against the work table |
| `semantic-work-title-verbatim` | **independent** | Each title byte-identical to the **work record**, not to a copy of the output |
| `semantic-work-author-count-matches-authored-edges` | independent | `authorCount` against a recount; carries the vocabulary count |
| `semantic-work-sentence-matches-numbers` | **b, and genuinely duplicated** | Sentence reproduced by a separately written expression in the invariant object |
| `semantic-community-member-count-matches-membership` | independent | Per-scope member count against that scope's membership; plus `memberCount = resolved + provisional` |
| `semantic-community-sentence-matches-numbers` | **b, and genuinely duplicated** | Sentence reproduced by a separately written expression |
| `semantic-coverage-counts-match-tables` | **b** | The coverage counts against the frames they were built from. **Corrected by S14 (MJ-2)**: recomputes the builder's own `count()`, not an independent population. |
| `semantic-coverage-states-rules` | b | All three rule constants verbatim |

**The two sentence checks differ, and the earlier text conflated them.**
`semantic-work-sentence-matches-numbers` and
`semantic-community-sentence-matches-numbers` reproduce their template with a
**separately written** expression, so two expressions must agree and the checks
are falsifiable. `semantic-profile-sentence-matches-numbers` does **not**: it calls
the builder's own `profileSentence`, so one expression is used twice and the check
cannot fail. The first version of this table labelled all three (b) and then
generalised — *"the expected expression is written a second time"* — which was true
of two of them and false of the third. That is the mislabelling S14 MJ-2 required
correcting, and the classes now travel with the check names in
`SemanticInvariants.CheckClasses`.

## 5. The forbidden-vocabulary filter

`SemanticInvariants.ForbiddenWords` lists words that assert more than a count:
`leading`, `prominent`, `influential`, `expert`, `best`, `top researcher`,
`world-class`, `renowned`. A case-insensitive Spark filter runs over all three
text columns.

**This is a denylist, and a denylist is a weaker guarantee than a whitelist.** It
is documented as one rather than presented as completeness, because the real
guarantee is structural: the templates only ever interpolate counts and source
fields. The denylist is the belt beside those braces.

`the sentence template itself is checked, not only its output` synthesises a row
containing "leading" and requires the filter to fire on it. Without that test,
the vocabulary check would pass on a table that merely happened not to contain
the word — a test that cannot fail.

## 6. Defects found while building

All three were real, and all three were caught by the invariant pass rather than
by inspection:

1. **A join on an unrenamed key.** `perResearcher` and `topVenue` both carry
   `authorKey`; the venue join then re-bound `venueId` that `topVenue` already
   used. Fixed by renaming every right-hand key.
2. **Row multiplication from an ungrouped cross-edge join.** Joining raw
   `crossEdges` to the member frame multiplied each community's rows by its
   bridging-edge count. Fixed by aggregating to one row per community *before*
   the join.
3. **A wrong expectation, not a wrong output.** `expectedCommunityRows` used
   `membership.count()` — one row per **node** — against a summary that has one
   row per **community**. That made the expectation 24 against 8 real summaries
   and reported the difference as a member-count failure: the wrong check *and*
   the wrong diagnosis.

The third is the instructive one. An invariant that reports a plausible-looking
number for the wrong reason is worse than no invariant, because it sends the next
reader to fix a component that was already correct.

A related mechanical note: in this build a forked test JVM's stdout and stderr
are **not** captured, so `println` diagnostics never reached the log. The
diagnostic that finally located the defect had to travel inside the exception
message.

## 7. Requirements, and where each is met

**Both scopes.** Every node of the node table appears in `resolved-only` when it
is resolved and in `including-provisional` always. A test asserts that the
resolved-only slice contains no provisional node.

**Absence is null.** A profile with zero works carries null `firstYear` and
`lastYear` and the sentence `"0 works in this window"` — never a span of
`0-0`.

**Titles are verbatim.** Asserted against the work record itself, byte for byte.

**Configuration is validated before any job runs.** A non-positive partition
count is rejected; a window that disagrees with the canonical tables or the
community result is rejected.

## 8. RR compliance

| Risk | How S10 is affected |
|---|---|
| **RR1** | No scale claim; the real run is S12. |
| **RR9** | The fixture is the synthetic community fixture; it is not data and is never counted. |
| **RR3/RR5/RR6/RR8** | No coverage, matcher-quality or gold-set figure is computed. The summaries quote counts and titles, never identity quality. |
| **RR4** | Work summaries are **per source record**, and the report says so. No work deduplication, precision or recall is implied. |
| **M2** | No `1.0/1.0` appears anywhere in the S10 artefacts. |

## 9. What a passing run does not establish

It does not establish that the summaries are *useful*, and it is not meant to. It
establishes that every sentence is traceable to a count or a source field, that
no sentence contains a word asserting more than a count, and that the templates
and their numbers agree.

The "path and paper/topic summaries" named in the routing table are **not**
built as separate tables in this order: paths are S5's and topics have no
canonical table in S1. The work summary is the paper summary; a path summary
would restate S5's output and belongs with S11's export if it is needed at all.
That gap is recorded here rather than silently left as "done".

**Not cross-model validation.** Implementer and reviewer are the same
`deepseek-flash` family.
