package dev.scholarchain.services.runtime

import dev.scholarchain.core.config.AppConfig
import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue

/** The [[dev.scholarchain.rag.runtime.metrics.DatasetCatalogue]] the AWS root supplies to the
  * `metrics` and `communities` ports.
  *
  * ## Why this is mostly "not recorded"
  *
  * `DatasetCatalogue` is recorded run metadata: the producing run writes the coverage counts, the
  * metric version, the policy version and the observation window. **No reader in this repository
  * can supply them today.** `storage.manifest.LoadManifest` reads the Phase 6 export manifests and
  * carries per-table row counts, which are export artefact counts rather than coverage figures and
  * are read from a local `Path`; `storage.s3.S3RunManifest` records uploaded object keys, hashes
  * and source references and no counts at all. Coverage counts are therefore **not computed from
  * the export rows** here, because a row count of a truncated or filtered export is not the
  * population the run measured.
  *
  * ## The "not recorded" representation
  *
  * `DatasetCatalogue` declares its counts as primitive `Long`/`Int`, so it cannot hold `null`; only
  * its four `String` fields can. This wiring therefore follows the convention the repository
  * already documents for exactly this situation: `spark.cli.RunEvidence` writes `-1` for a figure
  * it could not measure and states *"-1 means 'not measured', never zero"*. Every count and every
  * window bound below is `-1` for "the run did not record this in the form this deployment can
  * read", and the four text fields are `null` except `runId`.
  *
  * `runId` is the one genuinely recorded value: it is `dataset.runId` from the deployment
  * configuration, which names the immutable export run this process is serving
  * (`<prefix>/<dataset>/run=<runId>/v=<version>/...`). It is not derived from any row.
  *
  * ## What an answer may and may not say
  *
  * Answers must **not** quote coverage counts until a reader of the run manifest supplies them.
  * `caveat` states that in the record itself, so the text travels with the evidence.
  *
  * Known gap, reported to the orchestrator and owned by `rag-engineer`:
  * `rag.runtime.evidence.EvidenceBuilderAgent.catalogueItem` renders every count unconditionally
  * and declares each one as numeric evidence, so a dataset-summary answer will surface the `-1`
  * sentinel rather than omitting the figure. A `-1` is self-evidently not a count, but "answers
  * will not quote coverage counts" is only fully true once the catalogue exposes the counts as
  * `Option[Long]` (or the builder skips a negative sentinel). Until then this wiring supplies no
  * measured count, which is the property that matters: nothing here is invented.
  */
object DatasetCatalogueWiring {

  /** The "not recorded" value for a count the run did not record. Never zero: zero is a count. */
  val NotRecordedCount: Long = -1L

  /** The "not recorded" value for a window bound the run did not record. */
  val NotRecordedYear: Int = -1

  /** The caveat carried beside the unwired figures. */
  val NotRecordedCaveat: String =
    "Coverage counts, metric version and observation window are NOT recorded by this deployment: " +
      "no reader of the run manifest supplies them yet, and they are never computed from export " +
      "rows. Counts rendered as -1 mean 'not recorded', never zero. Do not quote coverage figures."

  /** The catalogue this deployment can honestly state.
    *
    * @param appConfig
    *   the validated configuration; only `dataset.runId` is read, and a `null` configuration or
    *   dataset section yields a `null` run id rather than a guess
    */
  def notRecorded(appConfig: AppConfig): DatasetCatalogue = {
    val runId =
      if (appConfig == null || appConfig.dataset == null) null else appConfig.dataset.runId
    DatasetCatalogue(
      runId = runId,
      metricVersion = null,
      policyVersion = null,
      windowStartYear = NotRecordedYear,
      windowEndYear = NotRecordedYear,
      resolvedResearcherCount = NotRecordedCount,
      provisionalResearcherCount = NotRecordedCount,
      researcherNodeCount = NotRecordedCount,
      workCount = NotRecordedCount,
      coauthorshipEdgeCount = NotRecordedCount,
      communityCount = NotRecordedCount,
      componentCount = NotRecordedCount,
      caveat = NotRecordedCaveat
    )
  }
}
