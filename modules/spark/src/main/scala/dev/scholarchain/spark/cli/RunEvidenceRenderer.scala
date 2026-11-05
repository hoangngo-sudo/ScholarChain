package dev.scholarchain.spark.cli

/** Renders the measured run evidence as the report sections S12 requires.
  *
  * Separate from the collector so the formatting is testable without a Spark session: the renderer
  * takes only the case classes.
  */
private[spark] object RunEvidenceRenderer {

  /** Render every evidence section, in the order the work order lists them. */
  def render(evidence: RunEvidence): String = {
    val sections = Vector(
      dagSection(evidence.dag),
      partitionSection(evidence.partitionCounts),
      shuffleSection(evidence.shuffle),
      graphSection(evidence.graph),
      structureSection(evidence.components, evidence.communities),
      distributionSection(evidence.metricDistribution),
      pathSection(evidence.paths),
      temporalSection(evidence.temporal),
      integritySection(evidence.integrity),
      m3Section(evidence.m3, evidence.m3Verdict),
      outputSection(evidence.outputs)
    )
    sections.mkString("\n")
  }

  private def dagSection(dag: Vector[(String, String)]): String = {
    val lines = dag.map { case (from, to) => from + " -> " + to }
    "\n## Stage DAG\n\n```text\n" + lines.mkString("\n") + "\n```\n"
  }

  private def partitionSection(counts: Vector[(String, Int, Int)]): String = {
    val header = Vector(
      "",
      "## Partition counts",
      "",
      "Measured with `DataFrame.rdd.getNumPartitions`. Tables the run writes are compared with the " +
        "configured width; tables read from disk have no configured target and show `n/a`.",
      "",
      "| Table | Measured | Configured | Agrees |",
      "|---|---|---|---|"
    )
    val rows = counts.map { case (name, measured, configured) =>
      val verdict =
        if (configured < 0) "n/a"
        else if (measured == configured) "yes"
        else "**no**"
      val target = if (configured < 0) "n/a" else configured.toString
      "| " + name + " | " + measured.toString + " | " + target + " | " + verdict + " |"
    }
    (header ++ rows).mkString("\n") + "\n"
  }

  private def shuffleSection(shuffle: ShuffleFacts): String =
    Vector(
      "",
      "## Shuffle metrics",
      "",
      "| Fact | Value |",
      "|---|---|",
      "| `spark.sql.shuffle.partitions` | " + shuffle.shufflePartitions.toString + " |",
      "| exchange stages observed | " + shuffle.exchangeCount.toString + " |",
      "| shuffle read bytes | " + shuffle.totalShuffleReadBytes.toString + " |",
      "| shuffle write bytes | " + shuffle.totalShuffleWriteBytes.toString + " |",
      "| source | " + shuffle.source + " |"
    ).mkString("\n") + "\n"

  private def graphSection(graph: GraphFacts): String =
    Vector(
      "",
      "## Graph counts",
      "",
      "| Fact | Value |",
      "|---|---|",
      "| coauthorship edges | " + graph.edges.toString + " |",
      "| pairs emitted | " + graph.pairsEmitted.toString + " |",
      "| pairs emitted (resolved-only) | " + graph.pairsEmittedResolvedOnly.toString + " |",
      "| identity-provenance conflicts | " + graph.identityProvenanceConflicts.toString + " |",
      "| conflicted clusters with no claim | " + graph.conflictedClusterNoClaim.toString + " |",
      "| dropped as out-of-window | " + graph.outOfWindowDropped.toString + " |",
      "| dropped for an unresolved endpoint | " + graph.unresolvedEndpointDropped.toString + " |"
    ).mkString("\n") + "\n"

  private def structureSection(
      components: StructureFacts,
      communities: StructureFacts
  ): String = {
    // A layer that publishes no iteration count is rendered as "not published", never as a bare
    // -1. A reader who sees -1 in a table of measurements will read it as a measurement.
    def rounds(value: Int): String =
      if (value < 0) "not published by S4" else value.toString

    Vector(
      "",
      "## Component and community counts",
      "",
      "| Fact | Resolved-only | Including-provisional |",
      "|---|---|---|",
      "| components | " + components.resolvedOnlyCount.toString + " | " +
        components.includingProvisionalCount.toString + " |",
      "| communities | " + communities.resolvedOnlyCount.toString + " | " +
        communities.includingProvisionalCount.toString + " |",
      "| nodes | " + components.resolvedOnlyNodes.toString + " | " +
        components.includingProvisionalNodes.toString + " |",
      "| convergence rounds (components) | " + rounds(components.iterations) + " | " +
        rounds(components.iterations) + " |",
      "| convergence rounds (communities) | " + rounds(communities.iterations) + " | " +
        rounds(communities.iterations) + " |",
      "",
      "The two scopes are reported side by side and never summed (identity rule 1a)."
    ).mkString("\n") + "\n"
  }

  private def distributionSection(facts: Vector[DistributionFacts]): String = {
    if (facts.isEmpty) "\n## Metric distributions\n\nNo numeric metric column was found.\n"
    else {
      val header = Vector(
        "",
        "## Metric distributions",
        "",
        "`percentile_approx` at 10000 accuracy, rounded to six places.",
        "",
        "| Column | n | min | p25 | median | p75 | max | mean |",
        "|---|---|---|---|---|---|---|---|"
      )
      val rows = facts.map { fact =>
        "| " + fact.column + " | " + fact.count.toString + " | " + f"${fact.min}%.6f" + " | " +
          f"${fact.p25}%.6f" + " | " + f"${fact.median}%.6f" + " | " + f"${fact.p75}%.6f" + " | " +
          f"${fact.max}%.6f" + " | " + f"${fact.mean}%.6f" + " |"
      }
      (header ++ rows).mkString("\n") + "\n"
    }
  }

  private def pathSection(paths: PathFacts): String =
    Vector(
      "",
      "## Path-test results",
      "",
      "**Status: " + paths.status + "**",
      "",
      paths.detail
    ).mkString("\n") + "\n"

  private def temporalSection(temporal: TemporalFacts): String = {
    val header = Vector(
      "",
      "## Temporal windows",
      "",
      "**Status: " + temporal.status + "**",
      "",
      temporal.detail,
      ""
    )
    if (temporal.windows.isEmpty) (header :+ "No window was analysed.").mkString("\n") + "\n"
    else {
      val table = Vector(
        "| Window | Nodes | Edges | Mean degree |",
        "|---|---|---|---|"
      ) ++ temporal.windows.map { case (label, nodes, edges, mean) =>
        "| " + label + " | " + nodes.toString + " | " + edges.toString + " | " + mean + " |"
      }
      val deltas =
        if (temporal.deltas.isEmpty) Vector.empty[String]
        else Vector("", "Deltas:") ++ temporal.deltas.map(delta => "- " + delta)
      (header ++ table ++ deltas).mkString("\n") + "\n"
    }
  }

  private def integritySection(integrity: IntegrityFacts): String = {
    val rejected =
      if (integrity.rejected.isEmpty) Vector("", "No integrity check rejected a row in this run.")
      else Vector("", "Rejected:") ++ integrity.rejected.map(entry => "- " + entry)
    (Vector(
      "",
      "## Rejected integrity violations",
      "",
      "| Fact | Value |",
      "|---|---|",
      "| invariant passes run | " + integrity.passesRun.toString + " |",
      "| checks run | " + integrity.checksRun.toString + " |",
      "| violations found | " + integrity.totalViolations.toString + " |"
    ) ++ rejected).mkString("\n") + "\n"
  }

  private def m3Section(m3: Vector[M3Facts], verdict: String): String = {
    val header = Vector(
      "",
      "## M3 re-verification",
      "",
      "Review round 1 raised M3: an unbounded `collect_set` and an undisclosed quadratic per-work " +
        "self-join. S11 implements bounded top-k and a giant-team cap; S12 verifies them here.",
      "",
      "| Obligation | Status | Measured |",
      "|---|---|---|"
    )
    val rows = m3.map { fact =>
      "| `" + fact.name + "` | **" + fact.status + "** | " + fact.measured + " |"
    }
    (header ++ rows ++ Vector("", verdict)).mkString("\n") + "\n"
  }

  private def outputSection(outputs: Vector[(String, Long, Long)]): String = {
    if (outputs.isEmpty) "\n## Output paths\n\nNo Parquet file was written.\n"
    else {
      val header = Vector(
        "",
        "## Output paths",
        "",
        outputs.size.toString + " Parquet file(s), by absolute path.",
        "",
        "| File | Bytes |",
        "|---|---|"
      )
      val rows = outputs.map { case (path, bytes, _) =>
        "| `" + path + "` | " + bytes.toString + " |"
      }
      (header ++ rows).mkString("\n") + "\n"
    }
  }
}
