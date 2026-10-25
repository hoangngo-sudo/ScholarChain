# Identifier normalisation for linkage

- **Owner:** `dataset-engineer` (this note is a dataset-side policy statement)
- **Consumers:** `entity-resolution-engineer`, `hadoop-engineer`,
  `spark-engineer`; the executable validators belong to `domain-engineer` in
  `modules/core/**`
- **Access date:** 2026-10-24

This note fixes the *shape* each identifier must have before it may be used as a
linkage key. It does not define match thresholds; that is
`entity-resolution-engineer`'s artifact.

## Evidence hierarchy (from README "Entity linkage policy")

1. Exact identifiers: DOI, arXiv ID, ORCID, OpenAlex ID, Semantic Scholar ID,
   stable repository URL.
2. Exact normalised bibliographic fields: normalised title, year, compatible
   author sequence.
3. Blocked probabilistic matching.
4. LLM adjudication for bounded ambiguous cases only.
5. Human review for high-impact unresolved cases.

The normalisation rules below exist so that step 1 is a real equality test and
not an accidental near-match. **A normalised identifier is not a match
decision.**

## DOI

| Rule | Detail |
|---|---|
| Accepted inputs | `10.<registrant>/<suffix>`, `doi:10.<registrant>/<suffix>`, `https://doi.org/10...`, `http://dx.doi.org/10...` |
| Canonical form | `10.<registrant>/<suffix>` |
| Transform | strip a resolver prefix (`https://doi.org/`, `http://dx.doi.org/`, `doi:`), trim whitespace, decode percent-encoding once, then lowercase |
| Case policy | Treated as case-insensitive for ASCII. This is the published DOI Foundation rule; it was **not** re-fetched in this session and is recorded as policy. Validate in `core`. |
| Rejected | empty string, missing `/`, suffix containing whitespace, anything not starting `10.` |
| Preserved | the suffix verbatim apart from case — do **not** strip punctuation, because publishers mint DOIs containing parentheses, e.g. the observed `10.1016/s0021-9258(19)52451-6` |

Counter-example that must keep working: the committed Crossref and OpenCitations
samples both carry `10.1016/s0021-9258(19)52451-6`, whose suffix contains
parentheses. A naive URL or path canonicaliser destroys it.

## ORCID iD

| Rule | Detail |
|---|---|
| Accepted inputs | `0000-0002-6814-660X`, `https://orcid.org/0000-0002-6814-660X`, `http://orcid.org/...` |
| Canonical form | 16 characters, 4 groups of 4, hyphen-separated, final character uppercase `X` when it is a check character |
| Transform | strip scheme and host, uppercase the final character, reject any other letter |
| Check digit | The final character is an ISO 7064 MOD 11-2 check character. Phase 3 validates ORCID **shape only**; check-digit verification is a later-phase requirement and is **not implemented in `core`** as of Phase 3. |
| Rejected | any other length, any non-hyphen separator, a lowercase `x` |

## OMID (OpenCitations Meta identifier)

| Rule | Detail |
|---|---|
| Accepted inputs | `omid:br/062082992`, `omid:ra/0620184169` |
| Canonical form | keep the scheme prefix and the two-letter class plus slash and digits exactly as given |
| Transform | trim whitespace only; do **not** strip `omid:` — the prefix is part of the identifier and distinguishes Meta entities from DOIs on the same string |
| Class meanings | `br/` bibliographic resource, `ra/` responsible agent. Both were observed in one committed record. |
| Rejected | tokens without a recognised class prefix, or a value reused across classes |

Parsing note: a Meta `id` field is a **space-separated list of prefixed
identifiers**, so `doi:`, `openalex:` and `omid:` tokens must be split before
normalisation. Treating the whole string as one key silently breaks every join.

## DBLP key

| Rule | Detail |
|---|---|
| Accepted inputs | `journals/<venue>/<vol>/<id>`, `conf/<venue>/<year>/<id>`, `reference/<venue>/<id>`, `people/<pid>`, `synthetic/...` |
| Canonical form | verbatim, case-sensitive |
| Transform | trim whitespace only |
| Rejected | empty string, any key containing whitespace, any key whose first segment is not one of the known prefixes |
| Never | lowercase a DBLP key, and never reuse a `synthetic/` key as if it were real |

Why verbatim: DBLP keys are path-like and case-sensitive; lowercasing merges
distinct records. This is the opposite of the DOI rule and the pair is a
deliberate asymmetry.

## OpenAlex identifiers

| Rule | Detail |
|---|---|
| Accepted inputs | `https://openalex.org/W1775749144`, `W1775749144` |
| Canonical form | bare `W` + digits (works), bare `A` + digits (authors), bare `I` + digits (institutions) |
| Transform | strip `https://openalex.org/`, keep the leading letter |
| Rejected | a bare digit string without its class letter, because `W`/`A`/`I` namespaces can collide numerically |

## Cross-source precedence

1. DOI equality (after DOI normalisation) outranks every other signal.
2. ORCID equality on both sides outranks a name match.
3. DBLP key equality is authoritative *within* DBLP and meaningless outside it.
4. OMID equality is authoritative within a single OpenCitations dump release and
   must be re-checked across releases.
5. Title, year and author order are fallbacks and are recorded as features, not
   as identifiers.

## Provenance

Every derived key must carry the source dataset id, the source record id, the
normalisation rule version and the run id. A normalised identifier without that
provenance is not admissible evidence.
