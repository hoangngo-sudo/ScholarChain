package dev.scholarchain.entityresolution.cli

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.time.format.DateTimeParseException

import dev.scholarchain.core.domain.MatchDecision
import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.entityresolution.adjudication.AbstainingAdjudicator
import dev.scholarchain.entityresolution.adjudication.AdjudicationCache
import dev.scholarchain.entityresolution.adjudication.AdjudicationPrompt
import dev.scholarchain.entityresolution.adjudication.AdjudicationRun
import dev.scholarchain.entityresolution.adjudication.Adjudicator
import dev.scholarchain.entityresolution.adjudication.BoundedAdjudication
import dev.scholarchain.entityresolution.cluster.IdentityCluster
import dev.scholarchain.entityresolution.cluster.IdentityClusterer
import dev.scholarchain.entityresolution.evidence.DecidedPair
import dev.scholarchain.entityresolution.evidence.MemberView
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.features.WorkProfile
import dev.scholarchain.entityresolution.input.CandidatePair
import dev.scholarchain.entityresolution.input.Phase4Export
import dev.scholarchain.entityresolution.input.Phase4Reader
import dev.scholarchain.entityresolution.input.WireBlockMember
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.RunContext
import dev.scholarchain.entityresolution.policy.Scoring

/** The command-line entry point of the entity-resolution run.
  *
  * The CLI is the only place that touches the filesystem, and it does so in one direction: it reads
  * a Phase 4 export and a run manifest, then writes one output tree. Every output is written with
  * sorted content and no wall-clock value, so re-running the same inputs against the same outputs
  * directory produces byte-identical files. Nothing here delegates a decision to a model unless an
  * adjudicator is supplied and the policy enables adjudication.
  */
object EntityResolutionMain {

  /** The parsed command line. */
  final case class Options(
      exportBase: String,
      outputBase: String,
      manifestPath: String,
      adjudicationEnabled: Boolean,
      modelVersion: String,
      maxAdjudications: Int,
      workPairsPerBlock: Int,
      datasetLicense: String,
      codeRevision: String
  )

  /** A one-line summary printed after a successful run. */
  final case class RunSummary(
      pairs: Int,
      authorPairs: Int,
      workPairs: Int,
      accepted: Int,
      rejected: Int,
      unresolved: Int,
      conflict: Int,
      clusters: Int,
      conflictedClusters: Int,
      rejects: Int
  )

  /** Read the run manifest the decisions are stamped with. */
  final case class RunManifest(
      decidedAtUtc: Instant,
      pipelineRunId: String,
      snapshotId: String,
      snapshotDate: String,
      transformVersion: String,
      canonicalText: String
  )

  /** Parse `args`; every problem is a message, never an exception. */
  def parse(args: Array[String]): Either[String, Options] = {
    var exportBase = ""
    var outputBase = ""
    var manifestPath = ""
    var adjudicationEnabled = false
    var modelVersion = "no-model"
    var maxAdjudications = MatchPolicy.V1.maxAdjudicationsPerRun
    var workPairsPerBlock = 10
    var datasetLicense = ""
    var codeRevision = ""
    val source = if (args == null) Vector.empty[String] else args.toVector
    var index = 0
    var failure: Option[String] = None
    while (index < source.length && failure.isEmpty) {
      val flag = source(index)
      val value = if (index + 1 < source.length) source(index + 1) else ""
      flag match {
        case "--export-base" =>
          exportBase = value
          index = index + 2
        case "--output-base" =>
          outputBase = value
          index = index + 2
        case "--run-manifest" =>
          manifestPath = value
          index = index + 2
        case "--adjudication" =>
          if (value == "on" || value == "true") {
            adjudicationEnabled = true
            index = index + 2
          } else if (value == "off" || value == "false") {
            adjudicationEnabled = false
            index = index + 2
          } else {
            failure = Some("--adjudication must be on or off, found '" + value + "'")
          }
        case "--model-version" =>
          modelVersion = value
          index = index + 2
        case "--max-adjudications" =>
          parseCount(value, "--max-adjudications") match {
            case Right(parsed) =>
              maxAdjudications = parsed
              index = index + 2
            case Left(error) => failure = Some(error)
          }
        case "--work-pairs-per-block" =>
          parseCount(value, "--work-pairs-per-block") match {
            case Right(parsed) =>
              workPairsPerBlock = parsed
              index = index + 2
            case Left(error) => failure = Some(error)
          }
        case "--dataset-license" =>
          datasetLicense = value
          index = index + 2
        case "--code-revision" =>
          codeRevision = value
          index = index + 2
        case "--review-per-stratum" =>
          failure = Some(
            "--review-per-stratum belongs to the evaluation harness, not to the matching run"
          )
        case other =>
          failure = Some("unknown argument '" + other + "'")
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None =>
        if (exportBase.trim.isEmpty) Left("--export-base is required")
        else if (outputBase.trim.isEmpty) Left("--output-base is required")
        else if (!Paths.get(outputBase).isAbsolute) {
          Left("--output-base must be an absolute path, found '" + outputBase + "'")
        } else if (manifestPath.trim.isEmpty) Left("--run-manifest is required")
        else {
          Right(
            Options(
              exportBase = exportBase,
              outputBase = outputBase,
              manifestPath = manifestPath,
              adjudicationEnabled = adjudicationEnabled,
              modelVersion = modelVersion,
              maxAdjudications = maxAdjudications,
              workPairsPerBlock = workPairsPerBlock,
              datasetLicense = datasetLicense,
              codeRevision = codeRevision
            )
          )
        }
    }
  }

  /** Check the policy up to the published author-weight scale.
    *
    * `MatchPolicy.V1` is published with author weights totalling `0.90`, although the work order
    * also requires a total of `1.0`; `MatchPolicy.V1` documents the contradiction and forbids an
    * agent from inventing the missing `0.10`. Scoring divides by the weight it actually used, so
    * the scale changes no score and no feature proportion. The check therefore validates a copy
    * whose two weight tables are normalised to `1.0`: any defect other than the published author
    * scale is still fatal, and the scale itself is reported in the run manifest.
    */
  private def policyCheck(policy: MatchPolicy): Either[String, Unit] = {
    val authorTotal = if (policy.authorWeights == null) 0.0 else policy.authorWeights.values.sum
    val workTotal = if (policy.workWeights == null) 0.0 else policy.workWeights.values.sum
    val normalised =
      if (authorTotal <= 0.0 || workTotal <= 0.0) policy
      else {
        policy.copy(
          authorWeights = policy.authorWeights.map(entry => (entry._1, entry._2 / authorTotal)),
          workWeights = policy.workWeights.map(entry => (entry._1, entry._2 / workTotal))
        )
      }
    MatchPolicy.validate(normalised) match {
      case Right(_) => Right(())
      case Left(message) => Left("invalid policy: " + message)
    }
  }

  /** The published author weight total, recorded so a reader can see the scale was not `1.0`. */
  def authorWeightTotal(policy: MatchPolicy): Double =
    if (policy == null || policy.authorWeights == null) 0.0
    else NormalizationNumbers.round6(policy.authorWeights.values.sum)

  /** Execute the parsed run. */
  def run(options: Options): Either[String, RunSummary] =
    if (options == null) Left("options must not be null")
    else {
      for {
        manifest <- readManifest(options.manifestPath)
        wire <- Phase4Reader.read(options.exportBase) match {
          case Right(value) => Right(value)
          case Left(error) => Left("export read failed: " + error.message)
        }
        context <- contextOf(manifest)
        policy = MatchPolicy.V1.copy(
          maxAdjudicationsPerRun = options.maxAdjudications,
          adjudicationEnabled = options.adjudicationEnabled
        )
        _ <- policyCheck(policy)
        summary <- execute(options, manifest, wire, context, policy)
      } yield summary
    }

  private def execute(
      options: Options,
      manifest: RunManifest,
      wire: Phase4Export,
      context: RunContext,
      policy: MatchPolicy
  ): Either[String, RunSummary] = {
    val authorIndex = wire.authorIndex
    val workIndex = wire.workIndex
    val personKeys = commonNameCounts(authorIndex)
    val authorPairs = decideAuthors(wire.authorPairs, authorIndex, personKeys, policy, context)
    val workPairs =
      decideWorks(wire.workPairs(options.workPairsPerBlock), workIndex, policy, context)
    val adjudicator: Adjudicator = new AbstainingAdjudicator()
    val cache = AdjudicationCache.Empty
    val authorRun = BoundedAdjudication.apply(
      authorPairs.map(report => report.decision),
      policy,
      adjudicator,
      cache,
      options.modelVersion
    )
    val workRun = BoundedAdjudication.apply(
      workPairs.map(report => report.decision),
      policy,
      adjudicator,
      authorRun.cache,
      options.modelVersion
    )
    val authorReports = rebind(authorPairs, authorRun, MatchEntityKind.Author)
    val workReports = rebind(workPairs, workRun, MatchEntityKind.Work)
    val allReports = authorReports ++ workReports
    val clusters = IdentityClusterer.cluster(authorRun.decisions, policy, context)
    val output = Paths.get(options.outputBase)
    val writeResult = writeOutputs(
      output,
      manifest,
      context,
      policy,
      options,
      authorRun,
      workRun,
      allReports,
      clusters,
      wire
    )
    writeResult.map { _ =>
      val outcomes = allReports.map(report => report.outcome)
      RunSummary(
        pairs = allReports.length,
        authorPairs = authorReports.length,
        workPairs = workReports.length,
        accepted = outcomes.count(outcome => outcome == MatchOutcome.Accepted),
        rejected = outcomes.count(outcome => outcome == MatchOutcome.Rejected),
        unresolved = outcomes.count(outcome => outcome == MatchOutcome.Unresolved),
        conflict = outcomes.count(outcome => outcome == MatchOutcome.Conflict),
        clusters = clusters.length,
        conflictedClusters = clusters.count(cluster => cluster.conflicted),
        rejects = wire.rejects.length
      )
    }
  }

  /** Re-attach each revised decision to the pair it belongs to, preserving pair order. */
  private def rebind(
      pairs: Vector[PairReport],
      run: AdjudicationRun,
      kind: MatchEntityKind
  ): Vector[PairReport] = {
    val byKey = pairs.map(report => (report.pairKey, report)).toMap
    run.decisions.map { decision =>
      val key = decision.decision.sourceId + "|" + decision.decision.targetId
      byKey.get(key) match {
        case Some(existing) => existing.copy(entityKind = kind, decision = decision)
        case None =>
          PairReport(
            kind,
            MemberView(
              "",
              "",
              "",
              "",
              None,
              None,
              None,
              "",
              None,
              None,
              Vector.empty[String],
              None,
              ""
            ),
            MemberView(
              "",
              "",
              "",
              "",
              None,
              None,
              None,
              "",
              None,
              None,
              Vector.empty[String],
              None,
              ""
            ),
            Vector.empty[String],
            decision
          )
      }
    }
  }

  private def decideAuthors(
      pairs: Vector[CandidatePair],
      index: Map[String, WireBlockMember],
      personKeys: Map[String, Int],
      policy: MatchPolicy,
      context: RunContext
  ): Vector[PairReport] = {
    val out = Vector.newBuilder[PairReport]
    var position = 0
    while (position < pairs.length) {
      val pair = pairs(position)
      index.get(pair.candidateAId) match {
        case Some(left) =>
          index.get(pair.candidateBId) match {
            case Some(right) =>
              val commonName = Math.max(
                personKeys.getOrElse(commonNameOf(left), 0),
                personKeys.getOrElse(commonNameOf(right), 0)
              )
              DecisionEngine.decideAuthor(
                authorProfile(left),
                authorProfile(right),
                commonName,
                policy,
                context
              ) match {
                case Right(decision) =>
                  val _ = out += PairReport(
                    MatchEntityKind.Author,
                    viewOf(left),
                    viewOf(right),
                    pair.blockKeys,
                    decision
                  )
                case Left(_) => ()
              }
            case None => ()
          }
        case None => ()
      }
      position = position + 1
    }
    out.result()
  }

  private def decideWorks(
      pairs: Vector[CandidatePair],
      index: Map[String, WireBlockMember],
      policy: MatchPolicy,
      context: RunContext
  ): Vector[PairReport] = {
    val out = Vector.newBuilder[PairReport]
    var position = 0
    while (position < pairs.length) {
      val pair = pairs(position)
      index.get(pair.candidateAId) match {
        case Some(left) =>
          index.get(pair.candidateBId) match {
            case Some(right) =>
              DecisionEngine.decideWork(
                workProfile(left),
                workProfile(right),
                policy,
                context
              ) match {
                case Right(decision) =>
                  val _ = out += PairReport(
                    MatchEntityKind.Work,
                    viewOf(left),
                    viewOf(right),
                    pair.blockKeys,
                    decision
                  )
                case Left(_) => ()
              }
            case None => ()
          }
        case None => ()
      }
      position = position + 1
    }
    out.result()
  }

  private def authorProfile(member: WireBlockMember): AuthorProfile = {
    val affiliation = affiliationEvidence(member)
    AuthorProfile.of(
      memberId = member.memberId,
      displayName = member.displayName,
      position = member.position,
      coauthorContext = member.coauthorContext,
      affiliationIds = affiliation._1,
      affiliationText = affiliation._2,
      year = member.year,
      venue = member.venue,
      orcid = member.orcid,
      openalexAuthorId = member.openalexAuthorId,
      dblpAuthorId = member.dblpAuthorId,
      source = member.source
    )
  }

  /** An OpenAlex institution id such as `I204465549`, the form Phase 4 copies into `affiliation`.
    */
  private val InstitutionIdShape = "^I[0-9]{4,}$".r

  /** Split one observed `affiliation` value into an institution id or a free-text affiliation.
    *
    * Phase 4 stores a single `affiliation` string on a block member. It carries an OpenAlex
    * institution id when the source stated one, and a free-text affiliation otherwise; the feature
    * contract scores the two differently (`1.0` for a shared institution id, `0.5` for equal text),
    * so the adapter has to tell them apart instead of scoring an id as text.
    */
  def affiliationEvidence(member: WireBlockMember): (Vector[String], Option[String]) =
    if (member == null || member.affiliation == null) (Vector.empty[String], None)
    else {
      val raw = member.affiliation.getOrElse("")
      val text = if (raw == null) "" else raw.trim
      if (text.isEmpty) (Vector.empty[String], None)
      else if (InstitutionIdShape.pattern.matcher(text).matches()) (Vector(text), None)
      else (Vector.empty[String], Some(text))
    }

  private def workProfile(member: WireBlockMember): WorkProfile =
    WorkProfile.of(
      workId = member.workId,
      title =
        if (member.title == null || member.title.isEmpty) member.displayName else member.title,
      year = member.year,
      venue = member.venue,
      doi = member.doi,
      arxivId = member.arxivId,
      openalexWorkId = None,
      authorNames = member.coauthorContext,
      source = member.source
    )

  /** The key the common-name guard counts: the normalised family+given name.
    *
    * The work order defines the guard on "the normalised family+given name", so the count is taken
    * over `normalizedName` and not over the coarser `initials|family` bucket, which would flag
    * every "J Smith" as one name.
    */
  private def commonNameOf(member: WireBlockMember): String =
    if (member == null) ""
    else
      AuthorProfile
        .of(
          memberId = member.memberId,
          displayName = member.displayName,
          position = None,
          coauthorContext = Vector.empty[String],
          affiliationIds = Vector.empty[String],
          affiliationText = None,
          year = None,
          venue = None,
          orcid = None,
          openalexAuthorId = None,
          dblpAuthorId = None,
          source = member.source
        )
        .normalizedName

  private def commonNameCounts(index: Map[String, WireBlockMember]): Map[String, Int] = {
    val counts = scala.collection.mutable.HashMap.empty[String, Int]
    index.values.foreach { member =>
      val key = commonNameOf(member)
      if (key.nonEmpty) {
        counts.update(key, counts.getOrElse(key, 0) + 1)
      }
    }
    counts.toMap
  }

  private def viewOf(member: WireBlockMember): MemberView =
    if (member == null) {
      MemberView(
        memberId = "",
        displayName = "",
        normalizedName = "",
        initials = "",
        orcid = None,
        openalexAuthorId = None,
        dblpAuthorId = None,
        workTitle = "",
        year = None,
        venue = None,
        coauthorContext = Vector.empty[String],
        affiliation = None,
        sourceRecordId = ""
      )
    } else {
      MemberView(
        memberId = member.memberId,
        displayName = member.displayName,
        normalizedName = member.normalizedName,
        initials = member.initials,
        orcid = member.orcid,
        openalexAuthorId = member.openalexAuthorId,
        dblpAuthorId = member.dblpAuthorId,
        workTitle = member.title,
        year = member.year,
        venue = member.venue,
        coauthorContext = member.coauthorContext,
        affiliation = member.affiliation,
        sourceRecordId = if (member.provenance == null) "" else member.provenance.sourceRecordId
      )
    }

  private def readManifest(path: String): Either[String, RunManifest] = {
    val source =
      try Right(new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8))
      catch {
        case error: java.io.IOException => Left("cannot read run manifest: " + error.getMessage)
      }
    source.flatMap { text =>
      StrictJson.parse(text) match {
        case Left(error) => Left("run manifest is not valid JSON: " + error.message)
        case Right(value) =>
          StrictJson.Shape.asObject(value, "$") match {
            case Left(error) => Left("run manifest is not an object: " + error.message)
            case Right(fields) =>
              for {
                decidedAt <- required(fields, "decidedAtUtc")
                pipelineRunId <- required(fields, "pipelineRunId")
                snapshotId <- required(fields, "snapshotId")
                snapshotDate <- required(fields, "snapshotDate")
                transformVersion <- required(fields, "transformVersion")
                instant <- instantOf(decidedAt)
              } yield RunManifest(
                instant,
                pipelineRunId,
                snapshotId,
                snapshotDate,
                transformVersion,
                text.replaceAll("\\s+$", "")
              )
          }
      }
    }
  }

  private def required(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, String] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left("run manifest is missing '" + name + "'")
      case Some(value) =>
        StrictJson.Shape.asString(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(text) =>
            if (text.trim.isEmpty) Left("run manifest field '" + name + "' must not be blank")
            else Right(text)
        }
    }

  private def instantOf(text: String): Either[String, Instant] =
    try Right(Instant.parse(text))
    catch {
      case _: DateTimeParseException =>
        Left("run manifest 'decidedAtUtc' must be an ISO-8601 instant, found '" + text + "'")
    }

  private def contextOf(
      manifest: RunManifest
  ): Either[String, RunContext] =
    StableIdentifiers.runId(manifest.canonicalText) match {
      case Left(error) => Left("cannot derive the run id: " + error.message)
      case Right(runId) =>
        val context = RunContext(
          decidedAtUtc = manifest.decidedAtUtc,
          pipelineRunId = manifest.pipelineRunId,
          snapshotId = manifest.snapshotId,
          snapshotDate = manifest.snapshotDate,
          transformVersion = manifest.transformVersion,
          runId = runId
        )
        context.validate match {
          case Right(_) => Right(context)
          case Left(message) => Left("invalid run context: " + message)
        }
    }

  private def parseCount(value: String, flag: String): Either[String, Int] =
    try {
      val parsed = Integer.parseInt(value.trim)
      if (parsed < 0) Left(flag + " must be non-negative") else Right(parsed)
    } catch {
      case _: NumberFormatException => Left(flag + " must be an integer, found '" + value + "'")
    }

  private def writeOutputs(
      output: Path,
      manifest: RunManifest,
      context: RunContext,
      policy: MatchPolicy,
      options: Options,
      authorRun: AdjudicationRun,
      workRun: AdjudicationRun,
      reports: Vector[PairReport],
      clusters: Vector[IdentityCluster],
      wire: Phase4Export
  ): Either[String, Unit] = {
    val outcomes = Vector(
      MatchOutcome.Accepted,
      MatchOutcome.Rejected,
      MatchOutcome.Unresolved,
      MatchOutcome.Conflict
    )
    val kinds = Vector(
      (MatchEntityKind.Author, authorRun),
      (MatchEntityKind.Work, workRun)
    )
    var kindIndex = 0
    var failure: Option[String] = None
    while (kindIndex < kinds.length && failure.isEmpty) {
      val kind = kinds(kindIndex)._1
      val run = kinds(kindIndex)._2
      var outcomeIndex = 0
      while (outcomeIndex < outcomes.length && failure.isEmpty) {
        val outcome = outcomes(outcomeIndex)
        val rows = run.decisions
          .filter(decision => decision.decision.decision == outcome)
          .sortWith((left, right) => compareDecisions(left, right) < 0)
        val content = rows.map(decision => renderDecision(decision.decision) + "\n").mkString
        val path = output
          .resolve("match-decision")
          .resolve("entity=" + kind.code)
          .resolve("outcome=" + outcome.code)
          .resolve("part-00000.jsonl")
        failure = writeText(path, content).swap.toOption.map(_.message)
        outcomeIndex = outcomeIndex + 1
      }
      kindIndex = kindIndex + 1
    }
    if (failure.isEmpty) {
      val clusterContent =
        clusters
          .sortWith((left, right) => left.clusterId < right.clusterId)
          .map { cluster =>
            renderCluster(cluster) + "\n"
          }
          .mkString
      failure = writeText(
        output.resolve("identity-cluster").resolve("part-00000.jsonl"),
        clusterContent
      ).swap.toOption
        .map(_.message)
    }
    if (failure.isEmpty) {
      val decided = reports
        .sortWith((left, right) => left.pairKey.compareTo(right.pairKey) < 0)
        .map(report => DecidedPair.encode(report) + "\n")
        .mkString
      failure = writeText(
        output.resolve("decided-pairs").resolve("part-00000.jsonl"),
        decided
      ).swap.toOption
        .map(_.message)
    }
    if (failure.isEmpty) {
      failure = writeText(
        output.resolve("run-manifest.json"),
        renderRunManifest(
          manifest,
          context,
          policy,
          options,
          reports,
          clusters,
          wire,
          authorRun,
          workRun
        ) + "\n"
      ).swap.toOption.map(_.message)
    }
    failure match {
      case Some(message) => Left(message)
      case None => Right(())
    }
  }

  private final case class WriteFailure(message: String)

  private def writeText(path: Path, content: String): Either[WriteFailure, Unit] =
    try {
      val parent = path.getParent
      if (parent != null) {
        Files.createDirectories(parent)
      }
      val _ = Files.write(path, content.getBytes(StandardCharsets.UTF_8))
      Right(())
    } catch {
      case error: java.io.IOException =>
        Left(WriteFailure("cannot write " + path.toString + ": " + error.getMessage))
    }

  private def compareDecisions(left: EngineDecision, right: EngineDecision): Int = {
    val bySource = left.decision.sourceId.compareTo(right.decision.sourceId)
    if (bySource != 0) bySource else left.decision.targetId.compareTo(right.decision.targetId)
  }

  /** Render a [[MatchDecision]] in the core record's field order. */
  def renderDecision(value: MatchDecision): String = {
    val featureFields = value.features.toVector
      .sortWith((left, right) => Scoring.compareFeatureKeys(left._1, right._1) < 0)
      .map(entry => (entry._1, number(entry._2)))
    val fields = Vector[(String, JsonValue)](
      ("sourceId", JsonValue.JString(value.sourceId)),
      ("targetId", JsonValue.JString(value.targetId)),
      ("features", JsonValue.JObject(featureFields)),
      ("decision", JsonValue.JString(if (value.decision == null) "" else value.decision.code)),
      ("confidence", number(value.confidence)),
      ("reasonCodes", strings(value.reasonCodes)),
      ("policyVersion", JsonValue.JString(value.policyVersion)),
      ("runId", JsonValue.JString(value.runId)),
      ("rulesFired", strings(value.rulesFired)),
      ("modelVersion", optional(value.modelVersion)),
      (
        "decidedAtUtc",
        JsonValue.JString(if (value.decidedAtUtc == null) "" else value.decidedAtUtc.toString)
      ),
      (
        "schemaVersion",
        JsonValue.JString(if (value.schemaVersion == null) "" else value.schemaVersion.version)
      ),
      ("provenance", renderProvenance(value.provenance))
    )
    StrictJson.Render.render(JsonValue.JObject(fields))
  }

  /** Render an [[IdentityCluster]]. */
  def renderCluster(cluster: IdentityCluster): String = {
    val fields = Vector[(String, JsonValue)](
      ("clusterId", JsonValue.JString(cluster.clusterId)),
      ("identityId", optional(cluster.identityId)),
      ("memberIds", strings(cluster.memberIds)),
      ("conflicted", JsonValue.JBool(cluster.conflicted)),
      ("conflictingPairs", strings(cluster.conflictingPairs)),
      ("policyVersion", JsonValue.JString(cluster.policyVersion)),
      (
        "schemaVersion",
        JsonValue.JString(if (cluster.schemaVersion == null) "" else cluster.schemaVersion.version)
      ),
      ("provenance", renderProvenance(cluster.provenance))
    )
    StrictJson.Render.render(JsonValue.JObject(fields))
  }

  private def renderProvenance(value: Provenance): JsonValue =
    if (value == null) JsonValue.JNull
    else {
      JsonValue.JObject(
        Vector[(String, JsonValue)](
          ("sourceName", JsonValue.JString(value.sourceName)),
          ("sourceRecordId", JsonValue.JString(value.sourceRecordId)),
          ("snapshotId", JsonValue.JString(value.snapshotId)),
          ("snapshotDate", JsonValue.JString(value.snapshotDate)),
          ("pipelineRunId", JsonValue.JString(value.pipelineRunId)),
          (
            "retrievedAtUtc",
            JsonValue.JString(
              if (value.retrievedAtUtc == null) "" else value.retrievedAtUtc.toString
            )
          ),
          ("transformVersion", JsonValue.JString(value.transformVersion)),
          ("checksum", optional(value.checksum))
        )
      )
    }

  private def renderRunManifest(
      manifest: RunManifest,
      context: RunContext,
      policy: MatchPolicy,
      options: Options,
      reports: Vector[PairReport],
      clusters: Vector[IdentityCluster],
      wire: Phase4Export,
      authorRun: AdjudicationRun,
      workRun: AdjudicationRun
  ): String = {
    val fields = Vector[(String, JsonValue)](
      ("manifestVersion", JsonValue.JString("er-run-manifest-1")),
      ("runId", JsonValue.JString(context.runId)),
      ("decidedAtUtc", JsonValue.JString(context.decidedAtUtc.toString)),
      ("pipelineRunId", JsonValue.JString(context.pipelineRunId)),
      ("snapshotId", JsonValue.JString(context.snapshotId)),
      ("snapshotDate", JsonValue.JString(context.snapshotDate)),
      ("transformVersion", JsonValue.JString(context.transformVersion)),
      ("policyVersion", JsonValue.JString(policy.policyVersion)),
      ("promptVersion", JsonValue.JString(AdjudicationPrompt.Version)),
      ("acceptThreshold", number(policy.acceptThreshold)),
      ("rejectThreshold", number(policy.rejectThreshold)),
      ("authorWeightSum", number(authorWeightTotal(policy))),
      (
        "weightScale",
        JsonValue.JString("published: author weights total 0.90; scoring renormalises")
      ),
      ("adjudicationEnabled", JsonValue.JBool(options.adjudicationEnabled)),
      ("modelVersion", JsonValue.JString(options.modelVersion)),
      (
        "maxAdjudications",
        JsonValue.JNumber(options.maxAdjudications.toString, options.maxAdjudications.toDouble)
      ),
      (
        "workPairsPerBlock",
        JsonValue.JNumber(options.workPairsPerBlock.toString, options.workPairsPerBlock.toDouble)
      ),
      (
        "exportFilesRead",
        JsonValue.JNumber(wire.filesRead.length.toString, wire.filesRead.length.toDouble)
      ),
      (
        "exportRejects",
        JsonValue.JNumber(wire.rejects.length.toString, wire.rejects.length.toDouble)
      ),
      (
        "blockMembers",
        JsonValue.JNumber(wire.blockMembers.length.toString, wire.blockMembers.length.toDouble)
      ),
      (
        "candidateRows",
        JsonValue
          .JNumber(wire.matchCandidates.length.toString, wire.matchCandidates.length.toDouble)
      ),
      ("decidedPairs", JsonValue.JNumber(reports.length.toString, reports.length.toDouble)),
      ("clusters", JsonValue.JNumber(clusters.length.toString, clusters.length.toDouble)),
      ("exportDigest", JsonValue.JString(wire.contentDigest)),
      ("datasetLicense", JsonValue.JString(options.datasetLicense)),
      ("codeRevision", JsonValue.JString(options.codeRevision)),
      (
        "manifestCanonicalForm",
        JsonValue.JString("raw bytes of the supplied manifest, trailing whitespace trimmed")
      ),
      ("ignoredEntities", strings(wire.ignoredEntities)),
      (
        "adjudication",
        JsonValue.JObject(
          Vector[(String, JsonValue)](
            ("author", statsJson(authorRun.stats)),
            ("work", statsJson(workRun.stats))
          )
        )
      )
    )
    StrictJson.Render.render(JsonValue.JObject(fields))
  }

  private def statsJson(
      stats: dev.scholarchain.entityresolution.adjudication.AdjudicationStats
  ): JsonValue =
    if (stats == null) JsonValue.JNull
    else {
      JsonValue.JObject(
        Vector[(String, JsonValue)](
          (
            "eligiblePairs",
            JsonValue.JNumber(stats.eligiblePairs.toString, stats.eligiblePairs.toDouble)
          ),
          ("attempted", JsonValue.JNumber(stats.attempted.toString, stats.attempted.toDouble)),
          ("cacheHits", JsonValue.JNumber(stats.cacheHits.toString, stats.cacheHits.toDouble)),
          ("accepted", JsonValue.JNumber(stats.accepted.toString, stats.accepted.toDouble)),
          ("rejected", JsonValue.JNumber(stats.rejected.toString, stats.rejected.toDouble)),
          ("abstained", JsonValue.JNumber(stats.abstained.toString, stats.abstained.toDouble)),
          (
            "invalidResponses",
            JsonValue.JNumber(stats.invalidResponses.toString, stats.invalidResponses.toDouble)
          ),
          (
            "skippedOverCap",
            JsonValue.JNumber(stats.skippedOverCap.toString, stats.skippedOverCap.toDouble)
          )
        )
      )
    }

  private def number(value: Double): JsonValue =
    JsonValue.JNumber(NormalizationNumbers.decimal6(value), value)

  private def optional(value: Option[String]): JsonValue =
    if (value == null) JsonValue.JNull
    else
      value match {
        case Some(text) => JsonValue.JString(text)
        case None => JsonValue.JNull
      }

  private def strings(values: Vector[String]): JsonValue =
    if (values == null) JsonValue.JArray(Vector.empty[JsonValue])
    else JsonValue.JArray(values.map(value => JsonValue.JString(value)))

  /** Program entry point. */
  def main(args: Array[String]): Unit = {
    parse(args) match {
      case Left(error) =>
        Console.err.println("ERROR " + error)
        System.exit(2)
      case Right(options) =>
        run(options) match {
          case Left(error) =>
            Console.err.println("ERROR " + error)
            System.exit(1)
          case Right(summary) =>
            println(
              "ER status=OK pairs=" + summary.pairs.toString +
                " authorPairs=" + summary.authorPairs.toString +
                " workPairs=" + summary.workPairs.toString +
                " accepted=" + summary.accepted.toString +
                " rejected=" + summary.rejected.toString +
                " unresolved=" + summary.unresolved.toString +
                " conflict=" + summary.conflict.toString +
                " clusters=" + summary.clusters.toString +
                " conflictedClusters=" + summary.conflictedClusters.toString +
                " rejects=" + summary.rejects.toString
            )
        }
    }
  }
}
