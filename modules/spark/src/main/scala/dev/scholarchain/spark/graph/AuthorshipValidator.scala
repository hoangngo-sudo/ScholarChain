package dev.scholarchain.spark.graph

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.explode
import org.apache.spark.sql.functions.trim

import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.EntityKind
import dev.scholarchain.spark.model.IdentityStatus

/** Referential-integrity and invariant checks over the canonical table layer.
  *
  * The validator reports, it does not enforce: every violation becomes a
  * [[ValidationResult.Failure]] entry with a count and a bounded sample, and the caller decides
  * whether to fail a run. A soft data failure therefore never throws, which is what lets a run
  * write its counters and its rejected violations before it stops.
  *
  * What is checked:
  *   - every `AUTHORED` author endpoint exists: a researcher endpoint in the researcher table, an
  *     unresolved endpoint in the mention table;
  *   - every `AUTHORED` mention reference resolves to a mention row;
  *   - every `AUTHORED` work endpoint exists in the work table;
  *   - no `AUTHORED` edge key `(mentionId, workId)` appears twice;
  *   - no stable id is null or blank in any node, mention or edge table;
  *   - counts by entity kind, plus the resolved/unresolved split of the `AUTHORED` edges.
  *
  * Samples are bounded by `sampleLimit` and are the only rows that leave the cluster; no node or
  * edge set is collected.
  */
object AuthorshipValidator {

  /** One reported violation. */
  final case class Failure(check: String, detail: String) {

    /** The one-line form written to a report. */
    def message: String = check + ": " + detail
  }

  /** The outcome of a validation pass.
    *
    * @param counters
    *   entity-kind counts in a fixed order, then the `AUTHORED` split and `failures`
    * @param failures
    *   one entry per violated check, in check order, each with a count and a bounded sample
    */
  final case class ValidationResult(counters: Vector[(String, Long)], failures: Vector[Failure]) {

    /** True when no check failed. */
    def ok: Boolean = failures.isEmpty

    /** The value of one counter by name. */
    def counter(name: String): Option[Long] = {
      var index = 0
      var found: Option[Long] = None
      while (index < counters.length && found.isEmpty) {
        if (counters(index)._1 == name) {
          found = Some(counters(index)._2)
        }
        index += 1
      }
      found
    }

    /** A deterministic, one-line summary of the counters. */
    def renderCounters: String =
      counters.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
  }

  /** The default sample size. Five rows is enough to identify a violation's shape, and small enough
    * that a report stays readable.
    */
  val DefaultSampleLimit: Int = 5

  /** The counter names this validator always reports, in order.
    *
    * `researcher` counts every researcher node row, and `researcher-resolved` /
    * `researcher-provisional` split it, because identity rule 1a forbids reporting a person count
    * that mixes the two silently.
    */
  val CounterNames: Vector[String] =
    Vector(
      EntityKind.Researcher,
      "researcher-resolved",
      "researcher-provisional",
      EntityKind.Work,
      EntityKind.Venue,
      EntityKind.Institution,
      EntityKind.Topic,
      EntityKind.AuthorMention,
      EntityKind.AuthoredEdge,
      "authored-edge-resolved-author",
      "authored-edge-unresolved-author",
      "failures"
    )

  /** Validate the tables. */
  def validate(
      tables: CanonicalTables,
      sampleLimit: Int = DefaultSampleLimit
  ): ValidationResult = {
    val limit = if (sampleLimit < 1) 1 else sampleLimit
    val researchers = tables.researcherNodes
    val provisionalNodes = tables.provisionalResearchers
    val works = tables.works
    val mentions = tables.mentions
    val edges = tables.authoredEdges

    val builder = Vector.newBuilder[Failure]

    // 1. A researcher endpoint must exist in the researcher node table, resolved or provisional.
    val missingResearcherEndpoint = edges
      .filter(col("authorKind") === AuthorKind.Researcher)
      .join(
        researchers.select(col("identityId").as("knownResearcherId")),
        col("authorId") === col("knownResearcherId"),
        "left_anti"
      )
      .select(col("edgeId"), col("authorId"), col("mentionId"), col("workId"))
    append(
      builder,
      "authored-edge-researcher-endpoint-missing",
      missingResearcherEndpoint,
      limit,
      row =>
        "edge=" + row.getString(0) + " author=" + row.getString(1) + " is not a researcher node"
    )

    // 2. An unresolved endpoint must exist in the mention table.
    val missingMentionEndpoint = edges
      .filter(col("authorKind") === AuthorKind.UnresolvedMention)
      .join(
        mentions.select(col("authorMentionId").as("knownMentionId")),
        col("authorId") === col("knownMentionId"),
        "left_anti"
      )
      .select(col("edgeId"), col("authorId"), col("mentionId"), col("workId"))
    append(
      builder,
      "authored-edge-mention-endpoint-missing",
      missingMentionEndpoint,
      limit,
      row => "edge=" + row.getString(0) + " author=" + row.getString(1) + " is not a mention row"
    )

    // 3. Every AUTHORED edge must reference a mention row, whatever its endpoint kind is.
    val missingMentionReference = edges
      .join(
        mentions.select(col("authorMentionId").as("knownMentionId")),
        col("mentionId") === col("knownMentionId"),
        "left_anti"
      )
      .select(col("edgeId"), col("mentionId"), col("workId"))
    append(
      builder,
      "authored-edge-mention-reference-missing",
      missingMentionReference,
      limit,
      row => "edge=" + row.getString(0) + " mention=" + row.getString(1) + " is not a mention row"
    )

    // 4. Every AUTHORED edge must reference a work node.
    val missingWorkEndpoint = edges
      .join(
        works.select(col("workId").as("knownWorkId")),
        col("workId") === col("knownWorkId"),
        "left_anti"
      )
      .select(col("edgeId"), col("workId"))
    append(
      builder,
      "authored-edge-work-endpoint-missing",
      missingWorkEndpoint,
      limit,
      row => "edge=" + row.getString(0) + " work=" + row.getString(1) + " is not a work node"
    )

    // 5. Each logical authorship fact has exactly one edge.
    val duplicateEdgeKeys = edges
      .groupBy(col("mentionId"), col("workId"))
      .count()
      .filter(col("count") > 1L)
      .select(col("mentionId"), col("workId"), col("count"))
    append(
      builder,
      "authored-edge-duplicate-key",
      duplicateEdgeKeys,
      limit,
      row =>
        "mention=" + row.getString(0) + " work=" + row.getString(1) + " occurrences=" +
          row.getLong(2).toString
    )

    // 6. No stable id may be null or blank.
    val tablesById = Vector(
      ("researchers", researchers, "identityId"),
      ("provisionalResearchers", provisionalNodes, "identityId"),
      ("works", works, "workId"),
      ("venues", tables.venues, "venueId"),
      ("institutions", tables.institutions, "institutionId"),
      ("topics", tables.topics, "topicId"),
      ("mentions", mentions, "authorMentionId"),
      ("authoredEdges", edges, "edgeId")
    )
    var blankIndex = 0
    while (blankIndex < tablesById.length) {
      val entry = tablesById(blankIndex)
      val blank = blankIds(entry._2, entry._3)
      val total = blank.count()
      if (total > 0L) {
        val _ = builder += Failure(
          "blank-stable-id",
          entry._1 + "." + entry._3 + ": " + total.toString + " null or blank id(s)"
        )
      }
      blankIndex += 1
    }

    // 7. Every researcher node must carry a status from the closed set. A null, blank or unknown
    // value is reported: the status is the only thing that tells a claimed person from a disputed
    // mention, so it is never inferred and never defaulted.
    val invalidIdentityStatus = researchers
      .filter(
        col("identityStatus").isNull ||
          !col("identityStatus").isin(IdentityStatus.values: _*)
      )
      .select(col("identityId"), col("identityStatus"))
    append(
      builder,
      "researcher-identity-status-invalid",
      invalidIdentityStatus,
      limit,
      row =>
        "identity=" + row.getString(0) + " identityStatus=" + row.getString(1) +
          " is not one of " + IdentityStatus.values.mkString(" | ")
    )

    // 8. A provisional node represents a mention, so that mention must exist. This is the check that
    // keeps a provisional node from becoming an identity claim about nothing.
    val provisionalMembers = provisionalNodes
      .select(col("identityId"), explode(col("memberMentionIds")).as("memberMentionId"))
    val missingProvisionalMention = provisionalMembers
      .join(
        mentions.select(col("authorMentionId").as("knownMentionId")),
        col("memberMentionId") === col("knownMentionId"),
        "left_anti"
      )
      .select(col("identityId"), col("memberMentionId"))
    append(
      builder,
      "provisional-node-mention-missing",
      missingProvisionalMention,
      limit,
      row =>
        "provisional=" + row.getString(0) + " mention=" + row.getString(1) +
          " is not a mention row"
    )

    // 9. Two provisional nodes must never derive from one mention: the id is derived from the
    // mention, so a duplicate would silently assert that one disputed mention is two entities.
    val duplicateProvisionalMentions = provisionalMembers
      .groupBy(col("memberMentionId"))
      .agg(countDistinct(col("identityId")).as("nodeCount"))
      .filter(col("nodeCount") > 1L)
      .select(col("memberMentionId"), col("nodeCount"))
    append(
      builder,
      "provisional-node-duplicate-mention",
      duplicateProvisionalMentions,
      limit,
      row => "mention=" + row.getString(0) + " provisional nodes=" + row.getLong(1).toString
    )

    // Counts by entity kind, plus the AUTHORED split. Each side of the split is measured by its own
    // predicate, never as `allEdges - resolvedEdges`: a remainder would absorb an edge whose author
    // kind is neither value (review finding MINOR-3).
    val resolvedEdges = edges.filter(col("authorKind") === AuthorKind.Researcher).count()
    val unresolvedEdges = edges
      .filter(col("authorKind") === AuthorKind.UnresolvedMention)
      .count()
    val allEdges = edges.count()
    val failures = builder.result().sortBy(failure => (failure.check, failure.detail))
    val counters = Vector(
      EntityKind.Researcher -> researchers.count(),
      "researcher-resolved" -> researchers
        .filter(col("identityStatus") === IdentityStatus.Resolved)
        .count(),
      "researcher-provisional" -> provisionalNodes.count(),
      EntityKind.Work -> works.count(),
      EntityKind.Venue -> tables.venues.count(),
      EntityKind.Institution -> tables.institutions.count(),
      EntityKind.Topic -> tables.topics.count(),
      EntityKind.AuthorMention -> mentions.count(),
      EntityKind.AuthoredEdge -> allEdges,
      "authored-edge-resolved-author" -> resolvedEdges,
      "authored-edge-unresolved-author" -> unresolvedEdges,
      "failures" -> failures.length.toLong
    )
    ValidationResult(counters, failures)
  }

  private def blankIds(frame: DataFrame, column: String): DataFrame =
    frame.filter(col(column).isNull || trim(col(column)) === "")

  private def append(
      builder: scala.collection.mutable.Builder[Failure, Vector[Failure]],
      check: String,
      frame: DataFrame,
      limit: Int,
      describe: Row => String
  ): Unit = {
    val total = frame.count()
    if (total > 0L) {
      val samples = frame.take(limit).toVector.map(describe).sorted
      val detail =
        total.toString + " row(s)" + (if (samples.isEmpty) ""
                                      else "; sample: " + samples.mkString(" | "))
      val _ = builder += Failure(check, detail)
    }
  }
}
