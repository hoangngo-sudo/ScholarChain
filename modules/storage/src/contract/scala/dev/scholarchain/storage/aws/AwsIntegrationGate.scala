package dev.scholarchain.storage.aws

/** The explicit gate in front of every live-AWS integration test (D2).
  *
  * Nothing in this package runs unless `SCHOLARCHAIN_AWS_INTEGRATION` is set to `1`/`true`/`yes`
  * **and** the resource names are supplied. This is the "separately enabled" the gate requires.
  *
  * ### Exact command a human would run to enable it
  *
  * {{{
  * export SCHOLARCHAIN_AWS_INTEGRATION=1
  * export SCHOLARCHAIN_AWS_REGION=eu-west-1
  * export SCHOLARCHAIN_AWS_BUCKET=<an existing bucket>
  * export SCHOLARCHAIN_AWS_RUNLEDGER_TABLE=<an existing RunLedger table>
  * sbt "storage/Contract/testOnly dev.scholarchain.storage.aws.*"
  * }}}
  *
  * Phase 7 never runs this. No resource is created by these tests; the bucket and table must
  * already exist, supplied by a human after an explicit infrastructure decision.
  */
object AwsIntegrationGate {

  val EnableEnv: String = "SCHOLARCHAIN_AWS_INTEGRATION"
  val RegionEnv: String = "SCHOLARCHAIN_AWS_REGION"
  val BucketEnv: String = "SCHOLARCHAIN_AWS_BUCKET"
  val RunLedgerEnv: String = "SCHOLARCHAIN_AWS_RUNLEDGER_TABLE"

  /** The resources a bounded run needs. */
  final case class Resources(region: String, bucket: String, runLedgerTable: String)

  /** True only when the gate is explicitly enabled. */
  def enabled: Boolean =
    sys.env.get(EnableEnv).exists(value => Set("1", "true", "yes").contains(value.trim.toLowerCase))

  /** The configured resources, when every required name is present. */
  def resources: Option[Resources] =
    for {
      region <- nonBlank(RegionEnv)
      bucket <- nonBlank(BucketEnv)
      table <- nonBlank(RunLedgerEnv)
    } yield Resources(region, bucket, table)

  /** The reason a test is being skipped, for a clear munit skip message. */
  def skipReason: String =
    "live AWS integration is disabled; set " + EnableEnv + "=1 and provide " + RegionEnv + ", " +
      BucketEnv + ", " + RunLedgerEnv

  private def nonBlank(name: String): Option[String] =
    sys.env.get(name).map(_.trim).filter(_.nonEmpty)
}
