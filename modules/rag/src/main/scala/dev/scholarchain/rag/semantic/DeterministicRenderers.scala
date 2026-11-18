package dev.scholarchain.rag.semantic

import scala.collection.mutable

/** Deterministic text helpers shared by every renderer.
  *
  * The helpers are intentionally narrow: normalize line endings, trim, collapse a run of blank
  * lines to one, sort and de-duplicate collections, and join sections with exactly one blank line.
  * Nothing here reads a clock, a locale, a random source or an environment value, so the same
  * inputs always produce the same bytes.
  */
object DeterministicText {

  /** The exact header a quoted metric block is rendered under. */
  val StoredMetricsHeader: String = "Stored metrics (quoted from the metric store, not recomputed):"

  /** The exact line rendered when no permitted abstract text exists. */
  val MissingAbstract: String = "Abstract: not available (no permitted abstract text)."

  /** The placeholder used for an empty name list. */
  val NoValues: String = "none recorded"

  /** Non-blank, trimmed, de-duplicated and sorted strings. */
  def sortedStrings(values: Vector[String]): Vector[String] =
    if (values == null) Vector.empty
    else values.filter(value => value != null).map(_.trim).filter(_.nonEmpty).distinct.sorted

  /** De-duplicated and ascending integers. */
  def sortedInts(values: Vector[Int]): Vector[Int] =
    if (values == null) Vector.empty else values.distinct.sorted

  /** A sorted name list, or [[NoValues]] when it is empty. */
  def list(values: Vector[String]): String = {
    val kept = sortedStrings(values)
    if (kept.isEmpty) NoValues else kept.mkString(", ")
  }

  /** A sorted name list with no filler, used where an empty field is required. */
  def rawList(values: Vector[String]): String = sortedStrings(values).mkString(", ")

  /** The deterministic year-window line, or `None` when the window is unknown. */
  def yearWindow(start: Option[Int], end: Option[Int]): Option[String] =
    (start, end) match {
      case (Some(first), Some(last)) => Some("Year window: " + first.toString + "-" + last.toString)
      case (Some(first), None) => Some("Year window: from " + first.toString)
      case (None, Some(last)) => Some("Year window: through " + last.toString)
      case (None, None) => None
    }

  /** A locale-independent decimal rendering without an exponent. */
  def decimal(value: Double): String = java.math.BigDecimal.valueOf(value).toPlainString

  /** A single-line value: line endings folded, whitespace collapsed, trimmed. */
  def singleLine(value: String): String =
    if (value == null) ""
    else value.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim

  /** A block value: line endings normalized, trailing spaces trimmed, blank runs collapsed. */
  def normalizeBlock(value: String): String = {
    if (value == null) ""
    else {
      val normalized = value.replace("\r\n", "\n").replace('\r', '\n')
      val lines = normalized.split("\n", -1).toVector
      val out = Vector.newBuilder[String]
      var previousBlank = false
      lines.foreach { line =>
        val trimmed = line.replaceAll("[ \t]+$", "")
        if (trimmed.trim.isEmpty) {
          if (!previousBlank) {
            out.addOne("")
            ()
          }
          previousBlank = true
        } else {
          out.addOne(trimmed)
          previousBlank = false
        }
      }
      out.result().mkString("\n").trim
    }
  }

  /** Assemble sections with exactly one blank line between them and one trailing newline.
    *
    * Empty sections are dropped, so an omitted metric group leaves no stray separator behind.
    */
  def assemble(sections: Vector[String]): String = {
    val kept = sections.map(normalizeBlock).filter(_.nonEmpty)
    if (kept.isEmpty) "" else kept.mkString("\n\n") + "\n"
  }

  /** The quoted metric block, or `None` when no metric was supplied. */
  def metricSection(lines: Vector[String]): Option[String] = {
    val kept = lines.filter(line => line != null).map(_.trim).filter(_.nonEmpty)
    if (kept.isEmpty) None
    else Some((Vector(StoredMetricsHeader) ++ kept).mkString("\n"))
  }

  /** A quoted metric line, or `None` when the metric is unknown. */
  def metricLine(label: String, value: Option[String]): Option[String] =
    value.map(text => label + ": " + text)
}

/** Renders a researcher profile deterministically.
  *
  * Metrics are quoted from the supplied rows under [[DeterministicText.StoredMetricsHeader]] and
  * never recomputed here. An unknown metric is omitted, not rendered as `0` or `null`.
  */
object ResearcherProfileRenderer {

  def render(input: ResearcherProfileInput): SemanticDocument = {
    val kind = SemanticEntityKind.Researcher
    val researcherId = DeterministicText.singleLine(input.researcherId)
    val name = DeterministicText.singleLine(input.displayName)
    // A profile whose exported `displayName` is `null` has no derivable name. The name line is
    // therefore omitted entirely: it is never filled with the identity id or another placeholder,
    // because the id is a provenance value and would read as a claimed name.
    val nameSection: Vector[String] =
      if (name.isEmpty) Vector.empty else Vector("Name: " + name)
    val sections = Vector(
      "Researcher profile",
      "Researcher id: " + researcherId
    ) ++ nameSection ++ Vector(
      "Identity scope: " + DeterministicText.singleLine(input.identityScope),
      "Source dataset: " + DeterministicText.singleLine(input.sourceDataset),
      "Topics: " + DeterministicText.list(input.topics),
      "Institutions: " + DeterministicText.list(input.institutions),
      "Coauthors: " + DeterministicText.list(input.coauthorNames),
      "Evidence works: " + DeterministicText.list(input.evidenceWorkIds)
    ) ++ DeterministicText.yearWindow(input.yearStart, input.yearEnd).toVector ++
      DeterministicText
        .metricSection(
          Vector(
            DeterministicText.metricLine("Publications", input.publicationCount.map(_.toString)),
            DeterministicText.metricLine(
              "Distinct coauthors",
              input.distinctCoauthorCount.map(_.toString)
            ),
            DeterministicText.metricLine("Max team size", input.maxTeamSize.map(_.toString)),
            DeterministicText.metricLine("Weighted degree", input.weightedDegree.map(decimalValue)),
            DeterministicText.metricLine(
              "Component",
              input.componentId.map(DeterministicText.singleLine)
            )
          ).flatten
        )
        .toVector

    SemanticDocument(
      kind = kind,
      entityId = researcherId,
      documentType = SemanticEntityKind.documentTypeOf(kind),
      index = kind.index,
      // The title is a short label, never the identity id: an unnamed profile is labelled with the
      // document kind so the id cannot be mistaken for a claimed name here either.
      title = if (name.isEmpty) "Researcher profile" else name,
      body = DeterministicText.assemble(sections),
      chunks = Vector.empty,
      sourceDataset = DeterministicText.singleLine(input.sourceDataset),
      yearStart = input.yearStart,
      yearEnd = input.yearEnd,
      topicId = None,
      institutionId = None
    )
  }

  private def decimalValue(value: Double): String = DeterministicText.decimal(value)
}

/** Renders a collaboration community profile deterministically. */
object CommunityProfileRenderer {

  def render(input: CommunityProfileInput): SemanticDocument = {
    val kind = SemanticEntityKind.Community
    val communityId = DeterministicText.singleLine(input.communityId)
    val sections = Vector(
      "Collaboration community",
      "Community id: " + communityId,
      "Identity scope: " + DeterministicText.singleLine(input.identityScope),
      "Source dataset: " + DeterministicText.singleLine(input.sourceDataset),
      "Top members: " + DeterministicText.list(input.topMemberNames),
      "Shared topics: " + DeterministicText.list(input.sharedTopics),
      "Institutions: " + DeterministicText.list(input.institutions)
    ) ++ DeterministicText.yearWindow(input.yearStart, input.yearEnd).toVector ++
      DeterministicText
        .metricSection(
          Vector(DeterministicText.metricLine("Members", Some(input.memberCount.toString))).flatten
        )
        .toVector

    SemanticDocument(
      kind = kind,
      entityId = communityId,
      documentType = SemanticEntityKind.documentTypeOf(kind),
      index = kind.index,
      title = "Collaboration community " + communityId,
      body = DeterministicText.assemble(sections),
      chunks = Vector.empty,
      sourceDataset = DeterministicText.singleLine(input.sourceDataset),
      yearStart = input.yearStart,
      yearEnd = input.yearEnd,
      topicId = None,
      institutionId = None
    )
  }
}

/** Renders one paper summary deterministically.
  *
  * A paper with no permitted abstract text renders the fixed line
  * [[DeterministicText.MissingAbstract]]; the renderer never invents or truncates an abstract.
  */
object PaperSummaryRenderer {

  def render(input: PaperSummaryInput): SemanticDocument = {
    val kind = SemanticEntityKind.Paper
    val workId = DeterministicText.singleLine(input.workId)
    val sections = Vector(
      "Paper summary",
      "Work id: " + workId,
      "Title: " + DeterministicText.singleLine(input.title)
    ) ++ input.year.map(year => "Year: " + year.toString).toVector ++
      input.venue.map(value => "Venue: " + DeterministicText.singleLine(value)).toVector ++
      Vector(
        "Authors: " + DeterministicText.list(input.authorNames),
        "Topics: " + DeterministicText.list(input.topics),
        "Source dataset: " + DeterministicText.singleLine(input.sourceDataset),
        abstractSection(input.abstractText)
      )

    SemanticDocument(
      kind = kind,
      entityId = workId,
      documentType = SemanticEntityKind.documentTypeOf(kind),
      index = kind.index,
      title = DeterministicText.singleLine(input.title),
      body = DeterministicText.assemble(sections),
      chunks = Vector.empty,
      sourceDataset = DeterministicText.singleLine(input.sourceDataset),
      yearStart = input.year,
      yearEnd = input.year,
      topicId = None,
      institutionId = None
    )
  }

  private def abstractSection(value: Option[String]): String =
    value.map(DeterministicText.normalizeBlock).filter(_.nonEmpty) match {
      case Some(text) => "Abstract: " + text
      case None => DeterministicText.MissingAbstract
    }
}

/** Renders a collaboration path deterministically.
  *
  * Hops keep the order the metric store returned, because a path is a sequence. Within a hop the
  * years and the supporting work ids are sorted, so a re-ordered input set renders identically.
  */
object CollaborationPathRenderer {

  def render(input: CollaborationPathInput): SemanticDocument = {
    val kind = SemanticEntityKind.CollaborationPath
    val pathId = DeterministicText.singleLine(input.pathId)
    val sections = Vector(
      "Collaboration path",
      "Path id: " + pathId,
      "Researcher id: " + DeterministicText.singleLine(input.researcherId),
      "Source dataset: " + DeterministicText.singleLine(input.sourceDataset)
    ) ++ DeterministicText.yearWindow(input.yearStart, input.yearEnd).toVector ++
      Vector(hopsSection(input.hops))

    SemanticDocument(
      kind = kind,
      entityId = pathId,
      documentType = SemanticEntityKind.documentTypeOf(kind),
      index = kind.index,
      title = "Collaboration path " + pathId,
      body = DeterministicText.assemble(sections),
      chunks = Vector.empty,
      sourceDataset = DeterministicText.singleLine(input.sourceDataset),
      yearStart = input.yearStart,
      yearEnd = input.yearEnd,
      topicId = None,
      institutionId = None
    )
  }

  /** The exact hop line format, with years and work ids sorted inside the hop. */
  def hopLine(position: Int, hop: PathHop): String =
    "hop " + position.toString + ": " + DeterministicText.singleLine(hop.fromName) + " -> " +
      DeterministicText.singleLine(hop.toName) + " (weight=" + hop.weight.toString +
      ", years=" + DeterministicText.sortedInts(hop.years).mkString(", ") +
      ", works=" + DeterministicText.rawList(hop.supportingWorkIds) + ")"

  private def hopsSection(hops: Vector[PathHop]): String = {
    val kept = if (hops == null) Vector.empty else hops.filter(hop => hop != null)
    if (kept.isEmpty) "Hops: " + DeterministicText.NoValues
    else
      (Vector("Hops:") ++ kept.zipWithIndex.map { case (hop, offset) =>
        hopLine(offset + 1, hop)
      }).mkString("\n")
  }
}

/** Renders a topic/institution summary deterministically. */
object TopicInstitutionSummaryRenderer {

  def render(input: TopicInstitutionSummaryInput): SemanticDocument = {
    val kind = SemanticEntityKind.TopicInstitutionSummary
    val topicId = DeterministicText.singleLine(input.topicId)
    val institutionId = DeterministicText.singleLine(input.institutionId)
    val sections = Vector(
      "Topic and institution summary",
      "Topic: " + DeterministicText.singleLine(input.topicLabel),
      "Topic id: " + topicId,
      "Institution: " + DeterministicText.singleLine(input.institutionLabel),
      "Institution id: " + institutionId,
      "Source dataset: " + DeterministicText.singleLine(input.sourceDataset),
      "Representative researchers: " + DeterministicText.list(input.representativeResearcherNames)
    ) ++ DeterministicText.yearWindow(input.yearStart, input.yearEnd).toVector ++
      DeterministicText
        .metricSection(
          Vector(
            DeterministicText.metricLine("Researchers", Some(input.researcherCount.toString))
          ).flatten
        )
        .toVector

    SemanticDocument(
      kind = kind,
      entityId = topicId + "@" + institutionId,
      documentType = SemanticEntityKind.documentTypeOf(kind),
      index = kind.index,
      title = DeterministicText.singleLine(input.topicLabel) + " / " +
        DeterministicText.singleLine(input.institutionLabel),
      body = DeterministicText.assemble(sections),
      chunks = Vector.empty,
      sourceDataset = DeterministicText.singleLine(input.sourceDataset),
      yearStart = input.yearStart,
      yearEnd = input.yearEnd,
      topicId = Some(topicId),
      institutionId = Some(institutionId)
    )
  }
}

/** Chooses the representative papers rendered for a researcher.
  *
  * Selection is deterministic: papers are ordered newest year first, then title, then work id; a
  * paper without a year sorts after every paper with one. Each author takes the first
  * `perResearcher` papers of that order, and the union is returned in the same order.
  */
object RepresentativePaperSummaries {

  /** Newest year first, then title ascending, then work id ascending. */
  val PaperOrdering: Ordering[PaperSummaryInput] =
    Ordering.by[PaperSummaryInput, (Int, String, String)](paper =>
      (yearRank(paper.year), safe(paper.title), safe(paper.workId))
    )

  /** Select the representative papers of every author named in `papers`. */
  def select(papers: Vector[PaperSummaryInput], perResearcher: Int): Vector[PaperSummaryInput] =
    if (papers == null || perResearcher <= 0) Vector.empty
    else {
      val ordered = papers.filter(paper => paper != null).sortWith(PaperOrdering.lt)
      val unique = mutable.LinkedHashMap.empty[String, PaperSummaryInput]
      ordered.foreach { paper =>
        if (!unique.contains(paper.workId)) unique.update(paper.workId, paper)
      }
      val ranked = unique.values.toVector
      val authors = ranked.flatMap(paper => authorNamesOf(paper)).distinct.sorted
      val selected = mutable.LinkedHashMap.empty[String, PaperSummaryInput]
      authors.foreach { author =>
        ranked
          .filter(paper => authorNamesOf(paper).contains(author))
          .take(perResearcher)
          .foreach { paper =>
            if (!selected.contains(paper.workId)) selected.update(paper.workId, paper)
          }
      }
      selected.values.toVector.sortWith(PaperOrdering.lt)
    }

  private def authorNamesOf(paper: PaperSummaryInput): Vector[String] =
    DeterministicText.sortedStrings(paper.authorNames)

  private def yearRank(year: Option[Int]): Int = year match {
    case Some(value) => -value
    case None => Int.MaxValue
  }

  private def safe(value: String): String = DeterministicText.singleLine(value)
}
