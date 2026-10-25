# Order D — `domain-engineer`

```text
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDERS: Phase 3 Order D1 (records + identifiers + validation + wire contract),
             Order D2 (configuration contracts), D1/D2 review repair
SCOPE: modules/core/** only
```

## Records and vocabularies

20 records, each ≤ 22 fields, immutable `final case class`:

`WorkRecord` 13, `AuthorMention` 11, `CanonicalResearcher` 13,
`AuthorshipRecord` 9, `PublicationTeam` 7, `CoauthorPairCandidate` 10,
`CoauthorEdge` 11, `ResearcherMetrics` 15, `Venue` 8, `Institution` 7,
`Topic` 7, `Provenance` 8, `MatchDecision` 13, `GraphNode` 6, `GraphEdge` 8,
`EvidenceItem` 10, `EvidenceBundle` 6, `QueryPlan` 12, `AnswerClaim` 8,
`AnswerResponse` 10.

Every data record carries `schemaVersion` and `provenance`. `Provenance` itself
carries source name, source record id, snapshot id/date, pipeline run id,
retrieval instant, transform version and optional checksum.

Closed vocabularies (`sealed abstract class` + `case object`, stable `code`,
total `fromCode` that rejects unknown codes): `SourceType` 6, `MatchOutcome` 4,
`EvidenceType` 5, `CollaborationMetric` 8, `QueryOperation` 11,
`VerificationStatus` 4, `GraphNodeType` 8, `GraphEdgeType` 8.

Schema versions: `1.0.0` supported; malformed shape and well-formed-but-unsupported
values are distinct typed errors; no defaulting or coercion.

## Stable identifiers

Uniform encoding: `"sch1:" + lowercaseHex(SHA-256(payload))`, with
`field(f) = decimalAscii(utf8ByteLength(f)) + ":" + utf8(f)` and payload fields
separated by U+001F. The length prefix prevents concatenation collisions; `sch1`
is the algorithm version.

| Id | Formula fields |
|---|---|
| work | authoritative source id, or content SHA-256 fallback |
| researcher | canonical external id when validated, else namespace + identity id + identity version |
| coauthor edge | canonical ordered researchers + window start/end + policy version |
| graph edge | edge type + canonical endpoints (undirected) or preserved order (directed) + policy version + evidence ids |
| evidence | entity id + source version + evidence type + ordinal + text SHA-256 |
| chunk / profile | entity id + source version + ordinal / doc type + profile version |
| run | SHA-256 of the immutable run manifest; no clock input |

Pair rule: `CoauthorPair.canonical` is the only constructor; it rejects blank and
identical endpoints and orders by locale-independent `String.compareTo`.
`requireCanonical` rejects an inverted pair. `consolidate` sorts by pair key and
merges with fixed tie-breaks (count sum, min/max years, distinct sorted work ids,
min/max window, lexicographic max policy, lexicographic min provenance), and
rejects mixed schema versions.

## Validation

Typed `ValidationError` / `ConfigError`; no exceptions as control flow across
module boundaries. Rejects: missing/blank provenance, confidence outside [0,1]
including NaN/Infinity, unsupported schema version, malformed stable id,
non-canonical pair ordering, start year greater than end year, duplicate
consolidation conflicts. Multiple errors are returned in a documented
deterministic order (config: sorted key paths; features: null keys first, then
ascending `String.compareTo`).

## Configuration

- Resource: `modules/core/src/main/resources/scholarchain-config.conf`, schema
  version `1.0.0`.
- Precedence: explicit environment map → resolved HOCON `${?VAR}` → documented
  non-environment policy defaults that live **only** in the resource (no code
  literals).
- Required environment keys (11): `SCHOLARCHAIN_AWS_REGION`, `_RAW_BUCKET`,
  `_CURATED_BUCKET`, `_GRAPH_BUCKET`, `_RAG_BUCKET`, `_NEPTUNE_ENDPOINT`,
  `_NEPTUNE_PORT`, `_VECTOR_BUCKET`, `_EMBEDDING_MODEL_ID`,
  `_SYNTHESIS_MODEL_ID`, `_VERIFICATION_MODEL_ID`.
- Missing required key example:

```text
CODE=CONFIG_MISSING_ENV
KEYPATH=storage.curatedBucket
ENVVAR=Some(SCHOLARCHAIN_CURATED_BUCKET)
MESSAGE=required configuration key 'storage.curatedBucket' has no value: environment variable 'SCHOLARCHAIN_CURATED_BUCKET' is not set or is blank
```

No value is present in the type or the message. Load validates ranges,
threshold ordering (`reject < llmBandMin <= llmBandMax < accept`), distinct index
names, and returns all errors deterministically.

## Tests

| Suite | Tests |
|---|---|
| `core.validation.ValidationSpec` | 20 |
| `core.version.SchemaVersionSpec` | 7 |
| `core.ids.StableIdSpec` | 9 |
| `core.ids.StableIdentifiersSpec` | 14 |
| `core.domain.CoauthorPairSpec` | 10 |
| `core.config.ConfigLoaderSpec` | 28 |
| `core.contract.RecordRoundTripContractSpec` | 24 |
| `core.contract.JsonWireContractSpec` | 10 |
| `core.contract.ConfigPrecedenceContractSpec` | 6 |
| `core.contract.ConfigResourceContractSpec` | 12 |

Totals: **88 unit + 52 contract = 140**, 0 failed, under Scala 2.12.21 **and**
Scala 3.3.9.

## Review-driven repairs applied

F-02 duplicated policy literals removed from `ConfigKeys`; defaults now resolve
only from the resource and a test binds every defaulted field to the resource.
F-08 public throwing JSON decode removed; malformed detail is the exception class
name only, with a sentinel-payload regression test. F-09 deterministic feature
error ordering with a 50-run stability test.
