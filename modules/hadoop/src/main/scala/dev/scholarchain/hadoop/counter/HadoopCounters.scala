package dev.scholarchain.hadoop.counter

import org.apache.hadoop.mapreduce.Counters
import org.apache.hadoop.mapreduce.TaskInputOutputContext

/** The one counter group every Phase 4 MapReduce job writes.
  *
  * A counter is the only job-level evidence that survives a run without reading logs, so the group
  * name and the counter names are part of the on-disk contract: `reject` accounting, the run report
  * and the Phase 4 gate all read these exact strings from `Job.getCounters()`.
  *
  * Every job increments a counter through [[increment]], never by constructing a `Counter` by hand,
  * so a typo cannot create a second, near-identical group. Ordering in [[all]] is fixed and is the
  * order [[summary]] returns, which keeps a printed summary deterministic.
  *
  * Every counter counts RECORDS, not bytes and not calls: one mapper invocation on one input item
  * increments `INPUT_RECORDS` exactly once. A job may therefore assert
  * `ACCEPTED_RECORDS + REJECTED_RECORDS == INPUT_RECORDS` whenever one input item can produce at
  * most one output record, and must document any output that fans out (a Crossref envelope holding
  * several works, for example).
  */
object HadoopCounters {

  /** The single counter group for every Phase 4 job. */
  val Group: String = "scholarchain.hadoop"

  /** Input items handed to a mapper, including items that are rejected. */
  val InputRecords: String = "INPUT_RECORDS"

  /** Normalised records written to `work` (plus `researcher` for ORCID). */
  val AcceptedRecords: String = "ACCEPTED_RECORDS"

  /** Reject records written to the versioned reject tree. */
  val RejectedRecords: String = "REJECTED_RECORDS"

  /** Records whose stable identifier repeated inside the run. Set by the identifier join. */
  val DuplicateRecords: String = "DUPLICATE_RECORDS"

  /** Identifier claims that contradicted another claim for the same entity. */
  val ConflictRecords: String = "CONFLICT_RECORDS"

  /** Blocks larger than the configured cap; the block is not materialised for pairing. */
  val OversizeBlockRecords: String = "OVERSIZE_BLOCK_RECORDS"

  /** Accepted works whose author team exceeded `scholarchain.max.author.team.size`. */
  val OversizeAuthorTeamRecords: String = "OVERSIZE_AUTHOR_TEAM_RECORDS"

  /** Coauthor pair observations emitted (`n*(n-1)/2` per expandable in-cap team). */
  val EmittedPairRecords: String = "EMITTED_PAIR_RECORDS"

  /** Match candidates emitted by the blocking/matching stage. A candidate is a pre-resolution
    * identity hypothesis, not an observed coauthorship, so it has its own counter and is never
    * folded into [[EmittedPairRecords]].
    */
  val EmittedMatchCandidateRecords: String = "EMITTED_MATCH_CANDIDATE_RECORDS"

  /** Records that carry no usable identifier, per source-specific key rule. */
  val MissingKeyRecords: String = "MISSING_KEY_RECORDS"

  /** Records that were not well-formed in the source schema (XML/JSON/type failures). */
  val SchemaFailureRecords: String = "SCHEMA_FAILURE_RECORDS"

  /** Every counter name this phase defines, in a fixed order. */
  val all: Vector[String] = Vector(
    InputRecords,
    AcceptedRecords,
    RejectedRecords,
    DuplicateRecords,
    ConflictRecords,
    OversizeBlockRecords,
    OversizeAuthorTeamRecords,
    EmittedPairRecords,
    EmittedMatchCandidateRecords,
    MissingKeyRecords,
    SchemaFailureRecords
  )

  /** Increment a counter of the Phase 4 group by `by` (default one record). */
  def increment(context: TaskInputOutputContext[?, ?, ?, ?], name: String, by: Long = 1L): Unit =
    context.getCounter(Group, name).increment(by)

  /** Read one counter from a finished job, defaulting to `0` when the group or counter was never
    * created. A missing counter means "never incremented", never "unknown".
    */
  def read(counters: Counters, name: String): Long = {
    if (counters == null) 0L
    else {
      val group = counters.getGroup(Group)
      if (group == null) 0L else group.findCounter(name).getValue
    }
  }

  /** Read every Phase 4 counter back by name, in [[all]] order, so a report is deterministic. */
  def summary(counters: Counters): Vector[(String, Long)] =
    all.map(name => (name, read(counters, name)))

  /** Render a summary as `NAME=value` lines, one per counter, in [[all]] order. */
  def render(counters: Counters): String =
    summary(counters).map { case (name, value) => name + "=" + value }.mkString("\n")
}
