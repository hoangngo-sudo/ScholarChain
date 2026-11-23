# Phase 06 agent report (index)

> **Reconstructed index, 2026-11-22.** Written by the orchestrator so that this phase has a report in the
> assignment's 14-field format. It adds no new claims: every fact below comes from git or from the
> phase's own committed records, which remain the primary evidence: `agent-report.md`, `decisions.md`, `reports`, `review-findings-round-2.md`, `review-findings-round-3.md`, `review-findings-round-4.md`, `review-findings-round-5.md`, `review-findings-round-6.md`, `review-findings-round-6c.md`, `review-findings.md`, `reviews`, `reports/`.

STATUS: COMPLETE

OWNER: spark-engineer

WORK ORDER: `docs/agent-runs/phase-06/work-order.md`

Evidence files under `docs/agent-runs/phase-06/` are not listed below; they are the phase's records.

FILES CREATED:
- `datasets/samples/raw/crossref-worklist-widened-10.1002_widm.1333.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1007_978-3-540-77004-6_10.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1007_978-3-642-14577-3_10.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1007_bfb0034833.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1109_jiot.2022.3191951.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1371_journal.ppat.1008762.json`
- `datasets/samples/raw/crossref-worklist-widened-10.1529_biophysj.108.134601.json`
- `datasets/samples/raw/crossref-worklist-widened-10.3390_applmech1020007.json`
- `datasets/samples/raw/crossref-worklist-widened-10.3390_s21186285.json`
- `datasets/samples/raw/crossref-worklist-widened-10.3390_s21217172.json`
- `datasets/samples/raw/dblp-widened-2026-10-31.xml`
- `datasets/samples/raw/openalex-work-widened-W1527104720.json`
- `datasets/samples/raw/openalex-work-widened-W1556784394.json`
- `datasets/samples/raw/openalex-work-widened-W1566273181.json`
- `datasets/samples/raw/openalex-work-widened-W1758159151.json`
- `datasets/samples/raw/openalex-work-widened-W1970926764.json`
- `datasets/samples/raw/openalex-work-widened-W1999298106.json`
- `datasets/samples/raw/openalex-work-widened-W2021685712.json`
- `datasets/samples/raw/openalex-work-widened-W2050141867.json`
- `datasets/samples/raw/openalex-work-widened-W2058539995.json`
- `datasets/samples/raw/openalex-work-widened-W2113936660.json`
- `datasets/samples/raw/openalex-work-widened-W2124862004.json`
- `datasets/samples/raw/openalex-work-widened-W2165301438.json`
- `datasets/samples/raw/openalex-work-widened-W2178761808.json`
- `datasets/samples/raw/openalex-work-widened-W2761321544.json`
- `datasets/samples/raw/openalex-work-widened-W2762050160.json`
- `datasets/samples/raw/openalex-work-widened-W2771498260.json`
- `datasets/samples/raw/openalex-work-widened-W2945867520.json`
- `datasets/samples/raw/openalex-work-widened-W2951635356.json`
- `datasets/samples/raw/openalex-work-widened-W2970660110.json`
- `datasets/samples/raw/openalex-work-widened-W3015015751.json`
- `datasets/samples/raw/openalex-work-widened-W3024072922.json`
- `datasets/samples/raw/openalex-work-widened-W3192069909.json`
- `datasets/samples/raw/openalex-work-widened-W3206111957.json`
- `datasets/samples/raw/openalex-work-widened-W3211093741.json`
- `datasets/samples/raw/openalex-work-widened-W4304775299.json`
- `datasets/samples/raw/orcid-widened-0000-0001-9199-2110.xml`
- `datasets/samples/raw/orcid-widened-0000-0001-9649-1358.xml`
- `datasets/samples/raw/orcid-widened-0000-0002-7380-5876.xml`
- `datasets/samples/raw/orcid-widened-0000-0002-9669-5067.xml`
- `datasets/samples/raw/orcid-widened-0000-0003-2123-8221.xml`
- `datasets/scripts/fetch_parser_shape_corpus.py`
- `datasets/scripts/fetch_widened_corpus.py`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/BridgeConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/BridgeCounters.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/BridgeInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/BridgeSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/BridgeScores.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/CommunityScopeEdges.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/ParticipationCoefficient.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/ScopedBridges.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/cli/RunEvidence.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/cli/RunEvidenceRenderer.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/cli/SparkAnalyticsMain.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunitiesCoverage.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunityConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunityCounters.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunityInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunitySchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/CommunityScope.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/LabelPropagation.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/LabelPropagationBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/community/ScopedCommunities.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentCounters.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentsConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentsCoverage.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentsInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ComponentsSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ConnectedComponents.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/components/ConnectedComponentsBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/core/KCoreScopes.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/export/BoundedEvidence.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/export/ExportInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/export/GraphExporter.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/export/LoadManifest.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/AuthorshipValidator.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTables.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CanonicalTablesBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraph.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipGraphBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/graph/CoauthorshipSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/JsonFields.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/JsonLines.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/ParquetSink.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase4Decoders.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase4ExportReader.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase5DecisionReader.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/Phase5Decoders.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/ReadResult.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/io/Reject.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/IdentityCoverage.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/IdentityScope.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/MetricsCoverage.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/MetricsInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/MetricsSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/NodeWorkFacts.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/ResearcherMetrics.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/ResearcherMetricsBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/ResearcherMetricsCounters.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/Authorship.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/GraphWindow.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/IdentityStatus.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/ProvenanceRef.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/Publication.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/Researcher.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/RunManifest.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/model/Vocabulary.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/BoundedPathSearch.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/ComponentDiameterEstimate.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathCounters.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathCoverage.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathOutcome.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathQueryBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathQueryConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathQuerySet.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/PathScope.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/paths/ScopedPaths.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/semantic/SemanticBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/semantic/SemanticConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/semantic/SemanticInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/semantic/SemanticSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/TemporalBuilder.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/TemporalConfig.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/TemporalInvariants.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/TemporalSchemas.scala`
- `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/TemporalWindows.scala`
- `modules/spark/src/test/resources/logback-test.xml`
- `modules/spark/src/test/resources/phase-6-s1-wire/README.md`
- `modules/spark/src/test/resources/phase-6-s1-wire/author-mention.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/author-paper.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/decided-pair.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/identity-cluster.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/institution.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/venue.jsonl`
- `modules/spark/src/test/resources/phase-6-s1-wire/work.jsonl`
- `modules/spark/src/test/scala/dev/scholarchain/spark/AuthorshipValidatorSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/BoundedPathSearchSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/BridgeDetectionSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/CanonicalTablesBuilderSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/CoauthorshipFixture.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/CoauthorshipGraphBuilderSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/CommunityDetectionSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/ConnectedComponentsBuilderSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/ExportSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/KCoreSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/LabelPropagationTieBreak.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/Phase6Fixture.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/Phase6WireFixtureSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/ResearcherMetricsBuilderSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/SemanticSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/SparkSessionSmokeSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/TemporalSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/TemporalWindowsSpec.scala`
- `modules/spark/src/test/scala/dev/scholarchain/spark/support/SparkTestSession.scala`
- `tests/src/test/scala/dev/scholarchain/tests/phase06/ExportArtifactSpec.scala`

FILES MODIFIED:
- `build.sbt`
- `datasets/checksums/integrity-policy.md`
- `datasets/checksums/samples.sha256`
- `datasets/dataset-manifest.yaml`
- `datasets/samples/README.md`
- `src/test/scala/dev/scholarchain/build/BuildDefinitionSpec.scala`

COMMANDS RUN: recorded in the phase's own records listed above (for example `validation.txt`,
`status.md` or the review reports); not repeated here.

TEST RESULTS: as recorded in those records and accepted at the human gate. Accepted commit `137fd115da`
(feat(phase-06): temporal graph, Graph-RAG export, and run evidence, 2026-11-04).

VALIDATION RESULTS: the human gate (`human-gate.md`) accepts commit `137fd115da`; the same commit is in
`commit.txt`. Commits counted for this phase (subject starts with `phase-06`, or the accepted commit):
- `6885c8e4d1` phase-06 spark-engineer: take temporal windows from --temporal-windows and rerun every metric per window
- `a47e2aee4e` phase-06 orchestrator: add index agent report and commit record
- `137fd115da` feat(phase-06): temporal graph, Graph-RAG export, and run evidence
- `971be0e950` phase-06 evidence: record human gate commit hash
- `b92ec8e87a` phase-06 preconditions: widen corpus and re-run phases 4-5

ASSUMPTIONS: none beyond those recorded in the phase's work order and reports.

RISKS: as recorded and accepted at the human gate.

MANUAL ACTION REQUIRED: none outstanding for this phase.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 07 human gate.
