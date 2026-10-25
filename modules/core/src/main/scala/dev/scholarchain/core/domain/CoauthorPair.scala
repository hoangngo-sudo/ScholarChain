package dev.scholarchain.core.domain

import upickle.default.ReadWriter
import upickle.default.readwriter

import dev.scholarchain.core.validation.ValidationError

/** A logically undirected researcher pair in canonical order.
  *
  * `researcherA` is strictly less than `researcherB` under Java `String.compareTo` (UTF-16 code
  * unit order), which makes the ordering independent of locale, hash seed, and insertion order. The
  * constructor is private: [[CoauthorPair.canonical]] is the only way to build one, so an unordered
  * pair cannot be stored.
  */
final case class CoauthorPair private (researcherA: String, researcherB: String)

object CoauthorPair {

  /** Order two researcher ids lexicographically.
    *
    * The input order is irrelevant: `canonical(a, b)` and `canonical(b, a)` are equal. A blank id
    * is rejected, and so is a self-pair, because a researcher does not coauthor with themself.
    */
  def canonical(a: String, b: String): Either[ValidationError, CoauthorPair] = {
    if (a == null || a.trim.isEmpty) {
      Left(ValidationError.BlankField("researcherA"))
    } else if (b == null || b.trim.isEmpty) {
      Left(ValidationError.BlankField("researcherB"))
    } else if (a == b) {
      Left(ValidationError.IdenticalPair(a))
    } else if (a.compareTo(b) < 0) {
      Right(new CoauthorPair(a, b))
    } else {
      Right(new CoauthorPair(b, a))
    }
  }

  /** Reject a pair that is not already in canonical order. */
  def requireCanonical(a: String, b: String): Either[ValidationError, Unit] = {
    if (a == null || b == null || a.trim.isEmpty || b.trim.isEmpty) {
      Left(ValidationError.BlankField("coauthorPair"))
    } else if (a.compareTo(b) >= 0) {
      Left(ValidationError.NonCanonicalPairOrdering(a, b))
    } else {
      Right(())
    }
  }

  /** Consolidate duplicate observations of the same undirected pair.
    *
    * The result is fully deterministic. Output is sorted by `(researcherA, researcherB)`, and each
    * merged field uses a documented tie-break:
    *
    *   - `jointPublicationCount`: sum over the group. Source partitions are assumed disjoint; a
    *     candidate set that double-counts the same work is a data-quality bug, not something this
    *     function can detect without a second source of truth.
    *   - `firstCollaborationYear`: minimum; `lastCollaborationYear`: maximum.
    *   - `representativeWorkIds`: distinct union, sorted ascending.
    *   - `graphWindow`: minimum start year, maximum end year.
    *   - `policyVersion`: lexicographically greatest (the newest policy string wins).
    *   - `provenance`: the candidate whose
    *     `(snapshotId, pipelineRunId, sourceRecordId, sourceName, transformVersion, checksum)`
    *     tuple is lexicographically smallest. This is stable regardless of input order.
    *   - `schemaVersion`: every candidate in a group must agree; a mixed group is rejected with
    *     [[ValidationError.MixedSchemaVersion]] instead of silently choosing one.
    */
  def consolidate(
      candidates: Vector[CoauthorPairCandidate]
  ): Either[ValidationError, Vector[CoauthorPairCandidate]] = {
    if (candidates == null) {
      Left(ValidationError.MissingField("candidates"))
    } else if (candidates.isEmpty) {
      Right(Vector.empty[CoauthorPairCandidate])
    } else {
      validateAll(candidates) match {
        case Left(error) => Left(error)
        case Right(_) =>
          val grouped = candidates.groupBy(c => (c.researcherA, c.researcherB))
          val keys = grouped.keys.toVector.sortBy(key => (key._1, key._2))
          var result: Either[ValidationError, Vector[CoauthorPairCandidate]] =
            Right(Vector.empty[CoauthorPairCandidate])
          keys.foreach { key =>
            if (result.isRight) {
              merge(key._1, key._2, grouped(key)) match {
                case Left(error) => result = Left(error)
                case Right(value) => result = result.map(existing => existing :+ value)
              }
            }
          }
          result match {
            case Left(error) => Left(error)
            case Right(merged) =>
              if (isSorted(merged)) {
                Right(merged)
              } else {
                Left(
                  ValidationError.DuplicateConsolidationConflict(
                    "coauthorPairs",
                    "merged output was not in canonical pair order"
                  )
                )
              }
          }
      }
    }
  }

  private def isSorted(values: Vector[CoauthorPairCandidate]): Boolean = {
    var index = 1
    var sorted = true
    while (index < values.size && sorted) {
      val previous = values(index - 1)
      val current = values(index)
      val previousKey = (previous.researcherA, previous.researcherB)
      val currentKey = (current.researcherA, current.researcherB)
      if (previousKey._1.compareTo(currentKey._1) > 0) sorted = false
      else if (previousKey._1 == currentKey._1 && previousKey._2.compareTo(currentKey._2) >= 0) {
        sorted = false
      }
      index += 1
    }
    sorted
  }

  private def validateAll(
      candidates: Vector[CoauthorPairCandidate]
  ): Either[ValidationError, Unit] = {
    var error: Option[ValidationError] = None
    var index = 0
    while (index < candidates.size && error.isEmpty) {
      checkCandidate(candidates(index)) match {
        case Left(value) => error = Some(value)
        case Right(_) => ()
      }
      index += 1
    }
    error match {
      case Some(value) => Left(value)
      case None => Right(())
    }
  }

  private def checkCandidate(candidate: CoauthorPairCandidate): Either[ValidationError, Unit] = {
    if (candidate == null) {
      Left(ValidationError.MissingField("candidate"))
    } else if (candidate.provenance == null) {
      Left(ValidationError.MissingField("candidate.provenance"))
    } else if (candidate.schemaVersion == null) {
      Left(ValidationError.MissingField("candidate.schemaVersion"))
    } else if (candidate.graphWindow == null) {
      Left(ValidationError.MissingField("candidate.graphWindow"))
    } else if (candidate.policyVersion == null || candidate.policyVersion.trim.isEmpty) {
      Left(ValidationError.BlankField("candidate.policyVersion"))
    } else if (candidate.jointPublicationCount < 0L) {
      Left(ValidationError.NegativeValue("jointPublicationCount", candidate.jointPublicationCount))
    } else if (candidate.firstCollaborationYear > candidate.lastCollaborationYear) {
      Left(
        ValidationError.InvalidTimeWindow(
          candidate.firstCollaborationYear,
          candidate.lastCollaborationYear
        )
      )
    } else if (candidate.graphWindow.startYear > candidate.graphWindow.endYear) {
      Left(
        ValidationError.InvalidTimeWindow(
          candidate.graphWindow.startYear,
          candidate.graphWindow.endYear
        )
      )
    } else {
      requireCanonical(candidate.researcherA, candidate.researcherB)
    }
  }

  private def merge(
      researcherA: String,
      researcherB: String,
      group: Vector[CoauthorPairCandidate]
  ): Either[ValidationError, CoauthorPairCandidate] = {
    val versions = group.map(candidate => candidate.schemaVersion.version).distinct.sorted
    if (versions.size != 1) {
      Left(ValidationError.MixedSchemaVersion(researcherA + "|" + researcherB, versions))
    } else {
      val reference = group.head
      val workIds = group
        .flatMap(candidate => candidate.representativeWorkIds)
        .distinct
        .sorted
      val firstYear = group.map(_.firstCollaborationYear).min
      val lastYear = group.map(_.lastCollaborationYear).max
      val startYear = group.map(_.graphWindow.startYear).min
      val endYear = group.map(_.graphWindow.endYear).max
      val policyVersion = group.map(_.policyVersion).max
      val provenance = group
        .map(_.provenance)
        .sortBy(provenanceTieBreak)
        .head
      Right(
        CoauthorPairCandidate(
          researcherA,
          researcherB,
          group.map(_.jointPublicationCount).sum,
          firstYear,
          lastYear,
          workIds,
          TimeWindow(startYear, endYear),
          policyVersion,
          reference.schemaVersion,
          provenance
        )
      )
    }
  }

  private def text(value: String): String =
    if (value == null) "" else value

  private def provenanceTieBreak(
      provenance: Provenance
  ): (String, String, String, String, String, String) =
    (
      text(provenance.snapshotId),
      text(provenance.pipelineRunId),
      text(provenance.sourceRecordId),
      text(provenance.sourceName),
      text(provenance.transformVersion),
      if (provenance.checksum == null) ""
      else {
        provenance.checksum match {
          case Some(value) => text(value)
          case None => ""
        }
      }
    )

  /** uPickle codec. Decoding goes through [[canonical]], so a non-canonical wire pair is rejected.
    */
  implicit val rw: ReadWriter[CoauthorPair] =
    readwriter[(String, String)].bimap[CoauthorPair](
      pair => (pair.researcherA, pair.researcherB),
      raw =>
        canonical(raw._1, raw._2) match {
          case Right(value) => value
          case Left(error) => throw new IllegalArgumentException(error.message)
        }
    )
}
