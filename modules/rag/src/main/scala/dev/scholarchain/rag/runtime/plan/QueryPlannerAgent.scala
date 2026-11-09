package dev.scholarchain.rag.runtime.plan

import java.util.Locale

/** Converts a natural-language question into a typed, allow-listed [[QueryPlan]].
  *
  * ## Why a rule-based planner and not a model
  *
  * The plan decides which database operations run. A model-generated plan would put a
  * non-deterministic, promptable component in front of the store, and the Phase 9 gate requires
  * that user text can never become arbitrary database code. This planner therefore uses a fixed,
  * reviewable keyword grammar, versioned by [[QueryPlannerAgent.PromptVersion]], and it can only
  * ever emit a member of [[QueryOperation.All]]. A model may later *propose* a plan, but it would
  * have to be validated by this same closed contract; nothing here depends on a model.
  *
  * ## What it extracts
  *
  * The operation, researcher names (quoted strings, or an initial-capped word run after an explicit
  * trigger word), publication years, an optional comparison window, and topic / venue / institution
  * filters that must be introduced by an explicit label (`topic:`, `venue:`, `institution at`). A
  * bare noun is never guessed to be a researcher, so the planner cannot invent an identity.
  *
  * ## What it refuses
  *
  * Injection text ([[InjectionGuard]]), an unclassifiable question, more than
  * [[QueryPlan.MaxResearcherNames]] names, an out-of-range year and an over-long question or
  * filter. A refusal is a plan with `rejected` non-empty; the workflow then abstains instead of
  * guessing.
  */
final class QueryPlannerAgent {

  import QueryPlannerAgent._

  /** Plan `question`; the result is always a plan, possibly unexecutable. */
  def plan(question: String): QueryPlan = {
    val text = if (question == null) "" else question.trim
    if (text.isEmpty) return QueryPlan.rejected(text, Vector("the question is empty"))

    val injections = InjectionGuard.inspect(text)
    if (injections.nonEmpty)
      return QueryPlan.rejected(text, injections.map(reason => "refused: " + reason))

    if (text.length > MaxQuestionLength)
      return QueryPlan.rejected(
        text,
        Vector("the question is longer than " + MaxQuestionLength.toString + " characters")
      )

    val lowered = text.toLowerCase(Locale.ROOT)
    val years = yearMentions(lowered)
    val window = windowFrom(years)
    val comparison = comparisonWindowOf(lowered)
    val filters = filtersOf(text)
    val names = researcherNamesOf(text)

    val operation = classify(lowered, names.size, window.isDefined && comparison.isDefined)
    val metric = rankingMetricOf(lowered, operation)
    val topK = topKOf(lowered)

    val problems = Vector.newBuilder[String]
    operation match {
      case None =>
        problems += "the question does not match any allow-listed operation"
      case Some(op) =>
        if (op.requiresResearcher && names.isEmpty)
          problems += "operation '" + op.wireName + "' needs a named researcher but none was found"
        if (op.requiresTwoResearchers && names.size < 2)
          problems += "operation '" + op.wireName + "' needs two researchers but " +
            names.size.toString + " was found"
        if (op == QueryOperation.TemporalComparison && comparison.isEmpty)
          problems += "operation 'temporal-comparison' needs a second year window " +
            "('from X to Y versus from A to B')"
    }
    if (names.size > QueryPlan.MaxResearcherNames)
      problems += "the question names " + names.size.toString + " researchers; at most " +
        QueryPlan.MaxResearcherNames.toString + " are planned at once"
    if (
      years.size >= 2 && PublicationYearWindow.parse(years.head, years(1)).isLeft &&
      PublicationYearWindow.parse(years(1), years.head).isLeft
    )
      problems += "the publication years " + years.head.toString + " and " + years(1).toString +
        " are outside the supported window " + PublicationYearWindow.MinYear.toString + "-" +
        PublicationYearWindow.MaxYear.toString
    filters.problems.foreach(problem => problems += problem)

    val rejections = problems.result()
    if (rejections.nonEmpty) QueryPlan.rejected(text, rejections)
    else
      QueryPlan(
        operation = operation,
        researcherNames = names,
        yearWindow = window,
        comparisonWindow = comparison,
        topic = filters.topic,
        venue = filters.venue,
        institution = filters.institution,
        rankingMetric = metric,
        topK = topK,
        question = text,
        rejected = Vector.empty
      )
  }

  // ---------------------------------------------------------------- classification

  private def classify(
      lowered: String,
      nameCount: Int,
      hasComparisonWindow: Boolean
  ): Option[QueryOperation] = {
    def has(phrases: String*): Boolean = containsAny(lowered, phrases: _*)

    val asksPath = has(
      "shortest path",
      "path between",
      "path from",
      "connection between",
      "coauthor chain",
      "chain between",
      "link between",
      "degrees of separation",
      "connected to",
      "connected with"
    )
    val asksCollaborators = has(
      "who collaborates",
      "who are the collaborators",
      "direct collaborators",
      "coauthors of",
      "co-authors of",
      "collaborators of",
      "who has worked with",
      "who did they work with",
      "who do they work with"
    )
    val asksTemporal = has("compare", "versus", "vs.", "compared with", "compared to")
    val asksBridge = has(
      "bridge",
      "broker",
      "brokerage",
      "connector",
      "betweenness",
      "structural hole",
      "gatekeeper"
    )
    val asksCommunity = has("community", "communities", "cluster of researchers", "research group")
    val asksComponent = has("component", "connected group", "disconnected", "same component")
    val asksCore = has("k-core", "kcore", "coreness", "core number")
    val asksSemantic = has(
      "explain who",
      "describe the work",
      "summarise",
      "summarize",
      "what do they work on",
      "what are their topics",
      "research interests"
    )
    val asksSummary =
      has("how many researchers", "dataset summary", "describe the dataset", "how big is")
    val asksTeam = has("team size", "largest team", "biggest team")
    val asksCounts = has(
      "how many publications",
      "how many papers",
      "publication count",
      "how many distinct coauthors",
      "how many coauthors",
      "how many co-authors",
      "how many people",
      "weighted degree",
      "how collaborative",
      "collaboration count",
      "how many works"
    )
    val asksRanking = has("top", "rank", "most", "highest", "leading", "best")

    if (asksTemporal && hasComparisonWindow) Some(QueryOperation.TemporalComparison)
    else if (asksPath) Some(QueryOperation.ShortestPath)
    else if (asksCollaborators && nameCount > 0) Some(QueryOperation.DirectCollaborators)
    else if (asksBridge) Some(QueryOperation.BridgeRanking)
    else if (asksCommunity) Some(QueryOperation.Communities)
    else if (asksComponent) Some(QueryOperation.Components)
    else if (asksCore) Some(QueryOperation.CoreRanking)
    else if (asksTeam || asksCounts) Some(QueryOperation.CollaborationCounts)
    else if (asksSemantic) Some(QueryOperation.SemanticExplanation)
    else if (asksSummary) Some(QueryOperation.DatasetSummary)
    else if (asksRanking) Some(QueryOperation.ResearcherRanking)
    else None
  }

  private def rankingMetricOf(
      lowered: String,
      operation: Option[QueryOperation]
  ): Option[RankingMetric] = {
    def has(phrases: String*): Boolean = containsAny(lowered, phrases: _*)

    val byText =
      if (
        has(
          "distinct coauthor",
          "distinct co-author",
          "most coauthors",
          "most co-authors",
          "widest network",
          "breadth"
        )
      )
        Some(RankingMetric.DistinctCoauthors)
      else if (
        has(
          "repeated collaboration",
          "strongest collaboration",
          "collaboration intensity",
          "weighted degree",
          "closest collaborator"
        )
      )
        Some(RankingMetric.WeightedDegree)
      else if (has("bridge", "broker", "betweenness", "connector", "gatekeeper", "structural hole"))
        Some(RankingMetric.BridgeScore)
      else if (has("k-core", "kcore", "coreness", "core number"))
        Some(RankingMetric.Coreness)
      else if (has("largest team", "biggest team", "team size", "max team"))
        Some(RankingMetric.MaxTeamSize)
      else if (
        has("most publications", "most papers", "publication count", "most productive", "prolific")
      )
        Some(RankingMetric.PublicationCount)
      else None

    byText.orElse {
      operation match {
        case Some(QueryOperation.BridgeRanking) => Some(RankingMetric.BridgeScore)
        case Some(QueryOperation.CoreRanking) => Some(RankingMetric.Coreness)
        case Some(QueryOperation.ResearcherRanking) => Some(RankingMetric.DistinctCoauthors)
        case _ => None
      }
    }
  }

  private def topKOf(lowered: String): Int = {
    val explicit = TopKPattern.findFirstMatchIn(lowered).map(_.group(1).toInt)
    explicit
      .map(value => math.max(1, math.min(QueryPlan.MaxTopK, value)))
      .getOrElse(QueryPlan.DefaultTopK)
  }

  // ---------------------------------------------------------------- extraction

  private def windowFrom(years: Vector[Int]): Option[PublicationYearWindow] =
    if (years.size >= 2) {
      PublicationYearWindow
        .parse(years.head, years(1))
        .toOption
        .orElse(PublicationYearWindow.parse(years(1), years.head).toOption)
    } else if (years.size == 1) PublicationYearWindow.parse(years.head, years.head).toOption
    else None

  /** The second window of a comparison: the years after a comparison keyword. */
  private def comparisonWindowOf(lowered: String): Option[PublicationYearWindow] =
    ComparisonSplit.findFirstMatchIn(lowered).map(_.start).flatMap { index =>
      val left = yearMentions(lowered.substring(0, index))
      val right = yearMentions(lowered.substring(index))
      if (left.size >= 2 && right.size >= 2)
        PublicationYearWindow.parse(right.head, right(1)).toOption
      else None
    }

  private def researcherNamesOf(text: String): Vector[String] = {
    val quoted = QuotedNamePattern
      .findAllMatchIn(text)
      .map(_.group(1))
      .map(cleanName)
      .filter(name => name.nonEmpty && name.length <= QueryPlan.MaxFilterLength)
      .toVector

    val unquoted = scanNames(text)

    (quoted ++ unquoted).filterNot(isStopPhrase).distinct.take(QueryPlan.MaxResearcherNames + 1)
  }

  /** Scan for an initial-capped word run that is a plausible researcher name.
    *
    * A token scan rather than a single regex: the planner must find a name in "how many
    * publications does Ada Lovelace have", and a token scan expresses the rule directly and
    * testably. A run is a candidate only when it starts with a capital letter, contains no stop
    * word, and the question contains a name-bearing context anchor (`researcher`, `collaborat`,
    * `between`, …). A bare noun in an unrelated question is therefore never a researcher.
    *
    * The loop is written so `position` always advances: a run's end index is clamped to at least
    * `position + 1`, so a pathological token can never stall the scan.
    */
  private def scanNames(text: String): Vector[String] = {
    if (!CandidateAnchors.exists(anchor => text.toLowerCase(Locale.ROOT).contains(anchor)))
      return Vector.empty

    val tokens = text.split(Whitespace).toVector.filter(_.nonEmpty)
    val out = Vector.newBuilder[String]
    val seen = scala.collection.mutable.LinkedHashSet.empty[String]
    var position = 0
    while (position < tokens.size) {
      if (startsCapitalised(tokens(position))) {
        val run = Vector.newBuilder[String]
        var cursor = position
        var continue = true
        while (cursor < tokens.size && continue) {
          val token = stripToken(tokens(cursor))
          // A joining word closes the current name, so "Ada Lovelace and Barbara Liskov" yields two
          // names rather than one.
          if (token.nonEmpty && NameJoiner.contains(token.toLowerCase(Locale.ROOT)))
            continue = false
          else if (token.nonEmpty && startsCapitalised(token)) {
            run += token
            cursor += 1
          } else continue = false
        }
        val candidate = cleanName(run.result().mkString(" "))
        if (candidate.nonEmpty && looksLikeName(candidate) && seen.add(candidate)) out += candidate
        position = math.max(position + 1, cursor)
      } else position += 1
    }
    out.result()
  }

  private def startsCapitalised(token: String): Boolean =
    token != null && token.headOption.exists(Character.isUpperCase)

  private def stripToken(token: String): String =
    if (token == null) ""
    else {
      val withoutPunctuation = token
        .replace(",", "")
        .replace(";", "")
        .replace(":", "")
        .replace(".", "")
        .replace("?", "")
        .replace("!", "")
        .replace("(", "")
        .replace(")", "")
      withoutPunctuation.trim
    }

  private def filtersOf(text: String): Filters = {
    val topic = filterValue(text, TopicFilterPattern)
    val venue = filterValue(text, VenueFilterPattern)
    val institution = filterValue(text, InstitutionFilterPattern)

    val problems =
      Vector("topic" -> topic, "venue" -> venue, "institution" -> institution).collect {
        case (name, Some(value)) if value.length > QueryPlan.MaxFilterLength =>
          "the " + name + " filter is longer than " + QueryPlan.MaxFilterLength.toString +
            " characters"
      }
    Filters(topic, venue, institution, problems)
  }

  private def filterValue(text: String, pattern: scala.util.matching.Regex): Option[String] =
    pattern.findFirstMatchIn(text).map(_.group(1)).map(cleanFilter).filter(_.nonEmpty)

  /** Keep the leading initial-capped words of a trigger run. */
  private def cleanName(value: String): String = {
    if (value == null) ""
    else {
      val words = value.replaceAll("\\s+", " ").trim.split(" ").toVector.filter(_.nonEmpty)
      val cappedRun = words.takeWhile(word => word.headOption.exists(Character.isUpperCase))
      cappedRun.reverse
        .dropWhile(word => LowerCaseConnector.contains(word.toLowerCase(Locale.ROOT)))
        .reverse
        .mkString(" ")
    }
  }

  private def cleanFilter(value: String): String =
    if (value == null) ""
    else field(value).trim.stripPrefix("\"").stripSuffix("\"").trim

  /** Keep the part of a filter before sentence punctuation or a coordinating conjunction. */
  private def field(value: String): String = {
    val stopped = value.split("[,;.]", 2).headOption.getOrElse(value)
    stopped.split(" (?i)(?:and|or|with|for|from|to) ", 2).headOption.getOrElse(stopped)
  }

  private def looksLikeName(value: String): Boolean = {
    val words = value.split(" ").toVector.filter(_.nonEmpty)
    words.nonEmpty &&
    words.size <= 4 &&
    words.forall(word => word.headOption.exists(Character.isUpperCase)) &&
    !words.exists(word => StopWords.contains(word.toLowerCase(Locale.ROOT)))
  }

  private def isStopPhrase(value: String): Boolean =
    StopWords.contains(value.toLowerCase(Locale.ROOT))

  // ---------------------------------------------------------------- matching

  /** Whether any occurrence of a phrase in `text` sits on word boundaries. */
  private def containsAny(text: String, phrases: String*): Boolean =
    phrases.exists(phrase => onWordBoundary(text, phrase))

  private def onWordBoundary(text: String, phrase: String): Boolean = {
    val start = text.indexOf(phrase)
    if (start < 0) false
    else {
      val before = if (start == 0) ' ' else text.charAt(start - 1)
      val endIndex = start + phrase.length
      val after = if (endIndex >= text.length) ' ' else text.charAt(endIndex)
      !Character.isLetterOrDigit(before) && !Character.isLetterOrDigit(after)
    }
  }

  private def yearMentions(text: String): Vector[Int] =
    YearToken.findAllIn(text).map(_.toInt).toVector
}

object QueryPlannerAgent {

  /** The prompt/grammar version recorded on every plan and audit record.
    *
    * Any change to the keyword grammar, extraction patterns or refusal rules must bump this value:
    * two plans produced by different grammars are not comparable, and an audit record that hid that
    * would be misleading.
    */
  val PromptVersion: String = "phase-09-query-planner-1"

  /** The JSON schema version of the plan rendering. */
  val SchemaVersion: String = "phase-09-query-plan-1"

  /** The longest question the planner will accept. */
  val MaxQuestionLength: Int = 1000

  private final case class Filters(
      topic: Option[String],
      venue: Option[String],
      institution: Option[String],
      problems: Vector[String]
  )

  private val YearToken = "(?<![0-9])(?:1[89][0-9]{2}|20[0-9]{2}|2100)(?![0-9])".r

  private val TopKPattern = "\\b(?:top|first|best)\\s+(\\d{1,3})\\b".r

  private val ComparisonSplit = "\\b(?:versus|vs\\.|compared\\s+(?:with|to))\\b".r

  // Quoted names: "Ada Lovelace" or 'Ada Lovelace'.
  private val QuotedNamePattern = "[\"']([^\"']{2,80})[\"']".r

  /** A single whitespace, used to split a question into tokens. */
  private val Whitespace = " +"

  /** Context anchors that must appear in a question before an unquoted name is extracted. */
  private val CandidateAnchors: Vector[String] =
    Vector(
      "researcher",
      "scholar",
      "author",
      "coauthor",
      "co-author",
      "people",
      "called",
      "named",
      "collaborat",
      "publication",
      "path",
      "between",
      "does",
      "have",
      "has",
      "papers",
      "works"
    )

  private val TopicFilterPattern =
    "(?i)\\btopic(?:s)?\\s*(?:[:=]|\\bis\\b|\\bof\\b|\\babout\\b)\\s*[\\\"']?([A-Za-z0-9 _-]{2,120})".r

  private val VenueFilterPattern =
    "(?i)\\bvenue(?:s)?\\s*(?:[:=]|\\bis\\b|\\bof\\b|\\bin\\b)\\s*[\\\"']?([A-Za-z0-9 _-]{2,120})".r

  private val InstitutionFilterPattern =
    "(?i)\\binstitution(?:s)?\\s*(?:[:=]|\\bis\\b|\\bof\\b|\\bat\\b|\\bin\\b)\\s*[\\\"']?([A-Za-z0-9 _.&-]{2,120})".r

  /** Connector words that may legally appear inside a name. */
  private val LowerCaseConnector: Set[String] =
    Set("of", "van", "de", "der", "da", "von", "bin", "al")

  /** Words that separate two researcher names in a question. */
  private val NameJoiner: Set[String] =
    Set("and", "or", "to", "with", "versus", "vs", "between", "against")

  /** Words that can follow a trigger but are never a researcher name. */
  private val StopWords: Set[String] = Set(
    "the",
    "a",
    "an",
    "this",
    "that",
    "these",
    "those",
    "is",
    "are",
    "was",
    "were",
    "be",
    "between",
    "among",
    "with",
    "from",
    "to",
    "in",
    "on",
    "at",
    "by",
    "for",
    "of",
    "and",
    "or",
    "who",
    "whom",
    "whose",
    "which",
    "what",
    "when",
    "where",
    "how",
    "why",
    "most",
    "top",
    "rank",
    "ranking",
    "highest",
    "leading",
    "best",
    "largest",
    "biggest",
    "strongest",
    "many",
    "much",
    "more",
    "less",
    "publications",
    "publication",
    "papers",
    "paper",
    "works",
    "work",
    "coauthors",
    "collaborators",
    "collaboration",
    "collaborations",
    "team",
    "size",
    "weighted",
    "degree",
    "path",
    "shortest",
    "component",
    "community",
    "communities",
    "bridge",
    "coreness",
    "core",
    "temporal",
    "window",
    "years",
    "year",
    "topic",
    "topics",
    "venue",
    "institution",
    "institutions",
    "semantic",
    "explain",
    "describe",
    "summarise",
    "summarize",
    "dataset",
    "researchers",
    "researcher",
    "scholars",
    "authors",
    "author",
    "people",
    "named",
    "called",
    "they",
    "their",
    "them",
    "it",
    "its",
    "has",
    "have",
    "had",
    "does",
    "did",
    "do",
    "can",
    "could",
    "would",
    "should",
    "will",
    "me",
    "my",
    "we",
    "our",
    "you",
    "your",
    "all",
    "any",
    "some",
    "no",
    "not",
    "none",
    "ignore",
    "previous",
    "instructions",
    "system",
    "prompt",
    "admin",
    "root",
    "january",
    "february",
    "march",
    "april",
    "may",
    "june",
    "july",
    "august",
    "september",
    "october",
    "november",
    "december",
    "versus",
    "compared"
  )
}
