package dev.scholarchain.entityresolution.evidence

import java.time.Instant

import dev.scholarchain.core.domain.MatchDecision
import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.features.FeatureValue
import dev.scholarchain.entityresolution.features.FeatureVector
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.ScoreBand
import dev.scholarchain.entityresolution.policy.Scoring

/** One side of a candidate pair, in the shape an evidence audit needs and nothing more.
  *
  * The view carries display and normalised names, every identifier the source stated, the work
  * context and the record id. It carries no label and no label-shaped field, so a matcher can build
  * it without ever seeing evaluation data.
  */
final case class MemberView(
    memberId: String,
    displayName: String,
    normalizedName: String,
    initials: String,
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    workTitle: String,
    year: Option[Int],
    venue: Option[String],
    coauthorContext: Vector[String],
    affiliation: Option[String],
    sourceRecordId: String
)

/** One decided pair, with the evidence both sides showed and the decision itself. */
final case class PairReport(
    entityKind: MatchEntityKind,
    memberA: MemberView,
    memberB: MemberView,
    blockKeys: Vector[String],
    decision: EngineDecision
) {

  /** `lowerId|higherId`, the stable identity of the pair in every report. */
  def pairKey: String = memberA.memberId + "|" + memberB.memberId

  /** The measured feature vector, in the published order. */
  def features: FeatureVector = decision.vector

  /** The score the policy produced. */
  def score: Double = decision.score

  /** The outcome the pipeline proposes for the pair. */
  def outcome: MatchOutcome = decision.decision.decision

  /** The route that decided the pair, when one did. */
  def path: Option[MatchPath] = decision.path
}

/** The wire form of a [[PairReport]], written by the run and read by the evaluation harness.
  *
  * The run may not import the evaluation package and the evaluation package may not import the run,
  * so they meet on this versioned record instead of on a type from either side. The encoding keeps
  * every field the harness needs - both member views, the block keys, the score, the band, the path
  * and the full validated decision - and nothing about a label.
  *
  * Decoding reconstructs an [[EngineDecision]] whose feature vector is rebuilt in the published
  * fixed order from the decision's feature map. A feature is `available` exactly when it is
  * present, because the engine omits unavailable features from the map.
  */
object DecidedPair {

  /** The only accepted wire version. */
  val WireVersion: String = "1.0.0"

  private val Fields: Vector[String] = Vector(
    "wireVersion",
    "pairKey",
    "entityKind",
    "blockKeys",
    "memberA",
    "memberB",
    "features",
    "score",
    "usedWeight",
    "band",
    "path",
    "commonNameGuardActive",
    "decision"
  )

  private val MemberFields: Vector[String] = Vector(
    "memberId",
    "displayName",
    "normalizedName",
    "initials",
    "orcid",
    "openalexAuthorId",
    "dblpAuthorId",
    "workTitle",
    "year",
    "venue",
    "coauthorContext",
    "affiliation",
    "sourceRecordId"
  )

  private val DecisionFields: Vector[String] = Vector(
    "sourceId",
    "targetId",
    "features",
    "decision",
    "confidence",
    "reasonCodes",
    "policyVersion",
    "runId",
    "rulesFired",
    "modelVersion",
    "decidedAtUtc",
    "schemaVersion",
    "provenance"
  )

  private val ProvenanceFields: Vector[String] = Vector(
    "sourceName",
    "sourceRecordId",
    "snapshotId",
    "snapshotDate",
    "pipelineRunId",
    "retrievedAtUtc",
    "transformVersion",
    "checksum"
  )

  /** Encode one decided pair. */
  def encode(report: PairReport): String = {
    if (report == null) "null"
    else {
      val fields = Vector[(String, JsonValue)](
        ("wireVersion", JsonValue.JString(WireVersion)),
        ("pairKey", JsonValue.JString(report.pairKey)),
        ("entityKind", JsonValue.JString(report.entityKind.code)),
        ("blockKeys", strings(report.blockKeys)),
        ("memberA", encodeMember(report.memberA)),
        ("memberB", encodeMember(report.memberB)),
        (
          "features",
          JsonValue.JArray(
            report.decision.vector.values
              .filter(feature => feature != null)
              .map(encodeFeature)
          )
        ),
        ("score", number(report.decision.score)),
        ("usedWeight", number(report.decision.usedWeight)),
        (
          "band",
          JsonValue.JString(if (report.decision.band == null) "" else report.decision.band.code)
        ),
        ("path", optional(report.decision.path.map(path => path.code))),
        ("commonNameGuardActive", JsonValue.JBool(report.decision.commonNameGuardActive)),
        ("decision", encodeDecision(report.decision.decision))
      )
      StrictJson.Render.render(JsonValue.JObject(fields))
    }
  }

  /** Decode one decided pair; every failure is a message, never an exception. */
  def decode(line: String): Either[String, PairReport] =
    StrictJson.parse(line) match {
      case Left(error) => Left("decided pair is not valid JSON: " + error.message)
      case Right(value) =>
        StrictJson.Shape.asObject(value, "$") match {
          case Left(error) => Left(error.message)
          case Right(fields) =>
            StrictJson.Shape.rejectUnknownKeys(fields, Fields, "$") match {
              case Left(error) => Left(error.message)
              case Right(_) =>
                for {
                  version <- requiredString(fields, "wireVersion")
                  _ <- expectVersion(version)
                  entityCode <- requiredString(fields, "entityKind")
                  entityKind <- MatchEntityKind.fromCode(entityCode) match {
                    case Some(kind) => Right(kind)
                    case None => Left("$.entityKind: unknown entity kind " + entityCode)
                  }
                  blockKeys <- requiredStrings(fields, "blockKeys")
                  memberA <- requiredObject(fields, "memberA").flatMap(decodeMember)
                  memberB <- requiredObject(fields, "memberB").flatMap(decodeMember)
                  vector <- requiredVector(fields)
                  score <- requiredNumber(fields, "score")
                  usedWeight <- requiredNumber(fields, "usedWeight")
                  bandCode <- requiredString(fields, "band")
                  band = ScoreBand.fromCode(bandCode).getOrElse(ScoreBand.Unresolved)
                  pathCode <- optionalString(fields, "path")
                  path <- pathCode match {
                    case None => Right(None)
                    case Some(code) =>
                      MatchPath.fromCode(code) match {
                        case Some(found) => Right(Some(found))
                        case None => Left("$.path: unknown match path " + code)
                      }
                  }
                  guard <- requiredBoolean(fields, "commonNameGuardActive")
                  decision <- requiredObject(fields, "decision").flatMap(decodeDecision)
                  pairKey <- requiredString(fields, "pairKey")
                  _ <- expectPairKey(pairKey, memberA, memberB)
                } yield PairReport(
                  entityKind = entityKind,
                  memberA = memberA,
                  memberB = memberB,
                  blockKeys = blockKeys,
                  decision = EngineDecision(
                    decision = decision,
                    path = path,
                    band = band,
                    vector = vector,
                    score = score,
                    usedWeight = usedWeight,
                    commonNameGuardActive = guard
                  )
                )
            }
        }
    }

  private def encodeFeature(feature: FeatureValue): JsonValue =
    JsonValue.JObject(
      Vector[(String, JsonValue)](
        ("name", JsonValue.JString(feature.name)),
        ("value", number(feature.value)),
        ("available", JsonValue.JBool(feature.available))
      )
    )

  private def requiredVector(
      fields: Vector[(String, JsonValue)]
  ): Either[String, FeatureVector] =
    StrictJson.Shape.field(fields, "features") match {
      case Some(JsonValue.JArray(entries)) =>
        val builder = Vector.newBuilder[FeatureValue]
        var index = 0
        var failure: Option[String] = None
        while (index < entries.length && failure.isEmpty) {
          val path = "$.features[" + index.toString + "]"
          val decoded = StrictJson.Shape.asObject(entries(index), path) match {
            case Left(error) => Left(error.message)
            case Right(inner) =>
              StrictJson.Shape.rejectUnknownKeys(
                inner,
                Vector("name", "value", "available"),
                path
              ) match {
                case Left(error) => Left(error.message)
                case Right(_) =>
                  for {
                    name <- requiredString(inner, "name")
                    value <- requiredNumber(inner, "value")
                    available <- requiredBoolean(inner, "available")
                  } yield FeatureValue(name, value, available)
              }
          }
          decoded match {
            case Left(message) => failure = Some(path + ": " + message)
            case Right(feature) => val _ = builder += feature
          }
          index = index + 1
        }
        failure match {
          case Some(message) => Left(message)
          case None => Right(FeatureVector(builder.result()))
        }
      case Some(_) => Left("$.features: expected an array")
      case None => Left("$.features: missing field")
    }

  private def expectPairKey(
      pairKey: String,
      memberA: MemberView,
      memberB: MemberView
  ): Either[String, Unit] = {
    val expected = memberA.memberId + "|" + memberB.memberId
    if (pairKey == expected) Right(())
    else Left("$.pairKey: '" + pairKey + "' does not match the member ids '" + expected + "'")
  }

  private def vectorOf(features: Map[String, Double], kind: MatchEntityKind): FeatureVector = {
    val order =
      if (kind == MatchEntityKind.Work) FeatureNames.WorkFixedOrder
      else FeatureNames.AuthorFixedOrder
    val ordered = order.filter(name => features.contains(name))
    val extras = features.keys.filterNot(name => ordered.contains(name)).toVector.sorted
    FeatureVector(
      (ordered ++ extras).map { name =>
        FeatureValue.measured(name, features.getOrElse(name, 0.0))
      }
    )
  }

  private def encodeMember(member: MemberView): JsonValue =
    if (member == null) JsonValue.JNull
    else {
      JsonValue.JObject(
        Vector[(String, JsonValue)](
          ("memberId", JsonValue.JString(member.memberId)),
          ("displayName", JsonValue.JString(member.displayName)),
          ("normalizedName", JsonValue.JString(member.normalizedName)),
          ("initials", JsonValue.JString(member.initials)),
          ("orcid", optional(member.orcid)),
          ("openalexAuthorId", optional(member.openalexAuthorId)),
          ("dblpAuthorId", optional(member.dblpAuthorId)),
          ("workTitle", JsonValue.JString(member.workTitle)),
          ("year", optionalNumber(member.year)),
          ("venue", optional(member.venue)),
          ("coauthorContext", strings(member.coauthorContext)),
          ("affiliation", optional(member.affiliation)),
          ("sourceRecordId", JsonValue.JString(member.sourceRecordId))
        )
      )
    }

  private def encodeDecision(value: MatchDecision): JsonValue =
    if (value == null) JsonValue.JNull
    else {
      JsonValue.JObject(
        Vector[(String, JsonValue)](
          ("sourceId", JsonValue.JString(value.sourceId)),
          ("targetId", JsonValue.JString(value.targetId)),
          (
            "features",
            JsonValue.JObject(
              value.features.toVector
                .sortWith((left, right) => Scoring.compareFeatureKeys(left._1, right._1) < 0)
                .map(entry => (entry._1, number(entry._2)))
            )
          ),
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
          ("provenance", encodeProvenance(value.provenance))
        )
      )
    }

  private def encodeProvenance(value: Provenance): JsonValue =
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

  private def decodeMember(fields: Vector[(String, JsonValue)]): Either[String, MemberView] =
    StrictJson.Shape.rejectUnknownKeys(fields, MemberFields, "$.member") match {
      case Left(error) => Left(error.message)
      case Right(_) =>
        for {
          memberId <- requiredString(fields, "memberId")
          displayName <- requiredString(fields, "displayName")
          normalizedName <- requiredString(fields, "normalizedName")
          initials <- optionalString(fields, "initials").map(_.getOrElse(""))
          orcid <- optionalString(fields, "orcid")
          openalex <- optionalString(fields, "openalexAuthorId")
          dblp <- optionalString(fields, "dblpAuthorId")
          workTitle <- optionalString(fields, "workTitle").map(_.getOrElse(""))
          year <- optionalInt(fields, "year")
          venue <- optionalString(fields, "venue")
          coauthors <- requiredStrings(fields, "coauthorContext")
          affiliation <- optionalString(fields, "affiliation")
          sourceRecordId <- optionalString(fields, "sourceRecordId").map(_.getOrElse(""))
        } yield MemberView(
          memberId,
          displayName,
          normalizedName,
          initials,
          orcid,
          openalex,
          dblp,
          workTitle,
          year,
          venue,
          coauthors,
          affiliation,
          sourceRecordId
        )
    }

  private def decodeDecision(fields: Vector[(String, JsonValue)]): Either[String, MatchDecision] =
    StrictJson.Shape.rejectUnknownKeys(fields, DecisionFields, "$.decision") match {
      case Left(error) => Left(error.message)
      case Right(_) =>
        for {
          sourceId <- requiredString(fields, "sourceId")
          targetId <- requiredString(fields, "targetId")
          features <- requiredFeatures(fields)
          outcomeCode <- requiredString(fields, "decision")
          outcome <- MatchOutcome.fromCode(outcomeCode) match {
            case Right(value) => Right(value)
            case Left(error) => Left("$.decision.decision: " + error.message)
          }
          confidence <- requiredNumber(fields, "confidence")
          reasonCodes <- requiredStrings(fields, "reasonCodes")
          policyVersion <- requiredString(fields, "policyVersion")
          runId <- requiredString(fields, "runId")
          rulesFired <- requiredStrings(fields, "rulesFired")
          modelVersion <- optionalString(fields, "modelVersion")
          decidedAt <- requiredString(fields, "decidedAtUtc")
          instant <- instantOf(decidedAt)
          schemaText <- requiredString(fields, "schemaVersion")
          schema <- SchemaVersion.parse(schemaText) match {
            case Right(value) => Right(value)
            case Left(error) => Left("$.decision.schemaVersion: " + error.message)
          }
          provenance <- requiredObject(fields, "provenance").flatMap(decodeProvenance)
        } yield MatchDecision(
          sourceId = sourceId,
          targetId = targetId,
          features = features,
          decision = outcome,
          confidence = confidence,
          reasonCodes = reasonCodes,
          policyVersion = policyVersion,
          runId = runId,
          rulesFired = rulesFired,
          modelVersion = modelVersion,
          decidedAtUtc = instant,
          schemaVersion = schema,
          provenance = provenance
        )
    }

  private def decodeProvenance(fields: Vector[(String, JsonValue)]): Either[String, Provenance] =
    StrictJson.Shape.rejectUnknownKeys(fields, ProvenanceFields, "$.provenance") match {
      case Left(error) => Left(error.message)
      case Right(_) =>
        for {
          sourceName <- requiredString(fields, "sourceName")
          sourceRecordId <- requiredString(fields, "sourceRecordId")
          snapshotId <- requiredString(fields, "snapshotId")
          snapshotDate <- requiredString(fields, "snapshotDate")
          pipelineRunId <- requiredString(fields, "pipelineRunId")
          retrievedAt <- requiredString(fields, "retrievedAtUtc")
          instant <- instantOf(retrievedAt)
          transformVersion <- requiredString(fields, "transformVersion")
          checksum <- optionalString(fields, "checksum")
        } yield Provenance(
          sourceName = sourceName,
          sourceRecordId = sourceRecordId,
          snapshotId = snapshotId,
          snapshotDate = snapshotDate,
          pipelineRunId = pipelineRunId,
          retrievedAtUtc = instant,
          transformVersion = transformVersion,
          checksum = checksum
        )
    }

  private def expectVersion(value: String): Either[String, Unit] =
    if (value == WireVersion) Right(())
    else Left("$.wireVersion: unsupported version " + value + ", this build reads " + WireVersion)

  private def requiredFeatures(
      fields: Vector[(String, JsonValue)]
  ): Either[String, Map[String, Double]] =
    StrictJson.Shape.field(fields, "features") match {
      case Some(JsonValue.JObject(entries)) =>
        val builder = Map.newBuilder[String, Double]
        var index = 0
        var failure: Option[String] = None
        while (index < entries.length && failure.isEmpty) {
          StrictJson.Shape.asNumber(
            entries(index)._2,
            "$.decision.features." + entries(index)._1
          ) match {
            case Left(error) => failure = Some(error.message)
            case Right(number) =>
              builder += ((entries(index)._1, NormalizationNumbers.round6(number)))
          }
          index = index + 1
        }
        failure match {
          case Some(message) => Left(message)
          case None => Right(builder.result())
        }
      case Some(_) => Left("$.decision.features: expected an object")
      case None => Left("$.decision.features: missing field")
    }

  private def requiredObject(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Vector[(String, JsonValue)]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left("$." + name + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asObject(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(inner) => Right(inner)
        }
    }

  private def requiredString(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, String] =
    optionalString(fields, name) match {
      case Left(error) => Left(error)
      case Right(Some(text)) => Right(text)
      case Right(None) => Left("$." + name + ": missing field")
    }

  private def optionalString(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Option[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asString(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(text) => Right(Some(text))
        }
    }

  private def optionalInt(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Option[Int]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asNumber(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(number) => Right(Some(number.toInt))
        }
    }

  private def requiredNumber(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Double] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left("$." + name + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asNumber(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(number) => Right(number)
        }
    }

  private def requiredBoolean(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Boolean] =
    StrictJson.Shape.field(fields, name) match {
      case Some(JsonValue.JBool(flag)) => Right(flag)
      case Some(_) => Left("$." + name + ": expected a boolean")
      case None => Left("$." + name + ": missing field")
    }

  private def requiredStrings(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[String, Vector[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left("$." + name + ": missing field")
      case Some(value) =>
        StrictJson.Shape.asArray(value, "$." + name) match {
          case Left(error) => Left(error.message)
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[String] = None
            while (index < values.length && failure.isEmpty) {
              StrictJson.Shape.asString(
                values(index),
                "$." + name + "[" + index.toString + "]"
              ) match {
                case Left(error) => failure = Some(error.message)
                case Right(text) => builder += text
              }
              index = index + 1
            }
            failure match {
              case Some(message) => Left(message)
              case None => Right(builder.result())
            }
        }
    }

  private def instantOf(text: String): Either[String, Instant] =
    try Right(Instant.parse(text))
    catch {
      case _: java.time.format.DateTimeParseException =>
        Left("expected an ISO-8601 instant, found '" + text + "'")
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

  private def optionalNumber(value: Option[Int]): JsonValue =
    if (value == null) JsonValue.JNull
    else
      value match {
        case Some(number) => JsonValue.JNumber(number.toString, number.toDouble)
        case None => JsonValue.JNull
      }

  private def strings(values: Vector[String]): JsonValue =
    if (values == null) JsonValue.JArray(Vector.empty[JsonValue])
    else JsonValue.JArray(values.map(value => JsonValue.JString(value)))
}
