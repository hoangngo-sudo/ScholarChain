package dev.scholarchain.services.runtime

/** The single approved production [[StoragePolicy]] the `aws` runtime composes with.
  *
  * [[StoragePolicy]] deliberately carries no defaults: its own documentation says a default would
  * be "a guessed deployment decision dressed as configuration". This object is the opposite of a
  * default. It is one named, explicit production constant whose every field is backed by evidence
  * recorded beside it, so a reviewer can check the value without reconstructing the deployment. A
  * per-field default would hide the decision in the type; this object states it once, in the open.
  *
  * The refusal path is unchanged. [[StorageConfigMapping.map]] still returns
  * [[StorageConfigMapping.unsourcedWhenAbsent]] for a caller that passes `None`, naming all five
  * settings and their owners, so an absent policy is still refused rather than filled in. Supplying
  * this object is a positive statement about *this* deployment, not a relaxation of that rule.
  *
  * ## Known follow-up
  *
  * These are deployment values expressed in code. They should be promoted to `AppConfig`
  * configuration keys so a deployment can state them without a rebuild; the contract owner is
  * `domain-engineer` and `storage-engineer` consumes it. That promotion is deliberately not done
  * here: `AppConfig` lives in `modules/core`, which this module does not own, and inventing keys in
  * the service layer would move the gap rather than close it.
  */
object ProductionStoragePolicy {

  /** The production adapter storage policy.
    *
    * Each field records why that value and what evidence backs it.
    */
  val value: StoragePolicy =
    StoragePolicy(
      // `BucketRole.Rag` because `AwsRuntime` builds
      // `ReadPortLocation(bucket = retrievalSettings.ragBucket, ...)` for the three NDJSON-backed
      // relation ports, and the `SemanticDocumentStore` reads `storage.ragBucket` too. The adapter's
      // single bucket must name the bucket those ports actually read; naming any other role would
      // make the adapter configuration describe a bucket the ports do not use.
      primaryBucket = BucketRole.Rag,
      // `scholarchain` is an INERT value today, and saying so is the point.
      //
      // Correction, 2026-11-18: an earlier comment here claimed the adapter builds
      // `<prefix>-researcher-profile-v1`, so a non-empty prefix would not match the Terraform index
      // names. That was wrong. `vectorIndexPrefix` is read by nothing in `modules/storage`: the
      // field is declared in `StorageConfig`, validated, and set to `"local"` in the test fixture,
      // and no adapter concatenates it — `S3VectorsSdkRuntime` passes index names verbatim from
      // configuration. So this value has no effect on addressing today, and the empty string would
      // have been equally correct on the evidence — except that
      // `StorageConfig.problems` rejects a blank value outright.
      //
      // Between a truthful `""` that fails validation and a non-blank value that promises a
      // namespacing the code does not perform, this takes the second: it satisfies the contract
      // without changing it. The underlying defect is a REQUIRED BUT UNUSED field, and the honest
      // fix is either to allow blank ("no prefix") or to drop the field — owner `storage-engineer`,
      // deliberately not done here because `modules/storage` is not this module's to change.
      vectorIndexPrefix = "scholarchain",
      // A CHOSEN value inside a documented bound, not a derived one. AWS documents "Vectors per
      // `PutVectors` API call: Up to 500" (S3 Vectors limitations). 100 sits inside that bound with
      // headroom for request payload size and for the per-index request-rate limits AWS publishes
      // (1,000 `PutVectors`/`DeleteVectors` requests per second per index, 20 MiB payload).
      batchSize = 100,
      // The bounded-retry convention the storage adapters share in `SdkCall`: at most 3 total
      // attempts, retried only on throttling, 408, 429, 5xx and transport/client failures, never on
      // validation, permission, conflict or not-found responses.
      maxAttempts = 3,
      // Confirmed by the human architect on 2026-11-18.
      //
      // Note the trap: `StorageConfig.localPlaceholder` carries `50L`, but that object is
      // explicitly "a valid configuration for local tests and fakes". Its numbers are fixtures and
      // must NOT be cited as production guidance.
      baseDelayMillis = 200L
    )
}
