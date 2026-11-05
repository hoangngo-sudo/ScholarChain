package dev.scholarchain.spark.io

import dev.scholarchain.entityresolution.input.Phase4Wire
import dev.scholarchain.entityresolution.input.WireBlockMember
import dev.scholarchain.entityresolution.input.WireError
import dev.scholarchain.entityresolution.input.WireIdentifierKey
import dev.scholarchain.entityresolution.input.WireIdentityLink
import dev.scholarchain.entityresolution.input.WireMatchCandidate
import org.apache.spark.sql.SparkSession

/** Typed readers for the accepted Phase 4 widened export.
  *
  * The export layout is `entity=<type>/source=<CODE>/part-*` under one root. Each reader takes the
  * root and derives the glob, so no call site spells a path fragment by hand.
  *
  * Four entities are decoded by the already-public `entityResolution` adapters (`block-member`,
  * `match-candidate`, `identifier-key`, `identity-link`); the rest are decoded by
  * [[Phase4Decoders]]. Nothing in `modules/entity-resolution` is modified or shadowed.
  */
final class Phase4ExportReader(session: SparkSession, exportRoot: String) {

  /** The glob for one entity tree, across every source partition. */
  def entityGlob(entity: String): String =
    exportRoot + "/entity=" + entity + "/source=*/part-*"

  /** Every `author-mention` record. */
  def authorMentions: ReadResult[Phase4AuthorMention] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityAuthorMention,
      entityGlob(Phase4ExportReader.EntityAuthorMention),
      Phase4Decoders.authorMention
    )

  /** Every `author-paper` record: the authorship facts behind `AUTHORED`. */
  def authorPapers: ReadResult[Phase4AuthorPaper] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityAuthorPaper,
      entityGlob(Phase4ExportReader.EntityAuthorPaper),
      Phase4Decoders.authorPaper
    )

  /** Every `team` record. */
  def teams: ReadResult[Phase4Team] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityTeam,
      entityGlob(Phase4ExportReader.EntityTeam),
      Phase4Decoders.team
    )

  /** Every `work` record, one per source record. */
  def works: ReadResult[Phase4Work] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityWork,
      entityGlob(Phase4ExportReader.EntityWork),
      Phase4Decoders.work
    )

  /** Every `venue` record. */
  def venues: ReadResult[Phase4Venue] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityVenue,
      entityGlob(Phase4ExportReader.EntityVenue),
      Phase4Decoders.venue
    )

  /** Every `institution` record. */
  def institutions: ReadResult[Phase4Institution] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityInstitution,
      entityGlob(Phase4ExportReader.EntityInstitution),
      Phase4Decoders.institution
    )

  /** Every `source-author` record. */
  def sourceAuthors: ReadResult[Phase4SourceAuthor] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntitySourceAuthor,
      entityGlob(Phase4ExportReader.EntitySourceAuthor),
      Phase4Decoders.sourceAuthor
    )

  /** Every Phase 4 `researcher` record. Not an identity source; read for the export contract. */
  def researchers: ReadResult[Phase4Researcher] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityResearcher,
      entityGlob(Phase4ExportReader.EntityResearcher),
      Phase4Decoders.researcher
    )

  /** Every `pair-observation` record. */
  def pairObservations: ReadResult[Phase4PairObservation] =
    JsonLines.readDecoded(
      session,
      Phase4ExportReader.EntityPairObservation,
      entityGlob(Phase4ExportReader.EntityPairObservation),
      Phase4Decoders.pairObservation
    )

  /** Every `identifier-key` record, decoded by `Phase4Wire`. */
  def identifierKeys: ReadResult[WireIdentifierKey] =
    JsonLines.readDecoded(
      session,
      Phase4Wire.EntityIdentifierKey,
      entityGlob(Phase4Wire.EntityIdentifierKey),
      (line, path) => Phase4ExportReader.adapt(Phase4Wire.decodeIdentifierKey(line, path))
    )

  /** Every `identity-link` record, decoded by `Phase4Wire`. */
  def identityLinks: ReadResult[WireIdentityLink] =
    JsonLines.readDecoded(
      session,
      Phase4Wire.EntityIdentityLink,
      entityGlob(Phase4Wire.EntityIdentityLink),
      (line, path) => Phase4ExportReader.adapt(Phase4Wire.decodeIdentityLink(line, path))
    )

  /** Every `block-member` record, decoded by `Phase4Wire`. */
  def blockMembers: ReadResult[WireBlockMember] =
    JsonLines.readDecoded(
      session,
      Phase4Wire.EntityBlockMember,
      entityGlob(Phase4Wire.EntityBlockMember),
      (line, path) => Phase4ExportReader.adapt(Phase4Wire.decodeBlockMember(line, path))
    )

  /** Every `match-candidate` record, decoded by `Phase4Wire`. */
  def matchCandidates: ReadResult[WireMatchCandidate] =
    JsonLines.readDecoded(
      session,
      Phase4Wire.EntityMatchCandidate,
      entityGlob(Phase4Wire.EntityMatchCandidate),
      (line, path) => Phase4ExportReader.adapt(Phase4Wire.decodeMatchCandidate(line, path))
    )
}

object Phase4ExportReader {

  val EntityAuthorMention: String = "author-mention"

  val EntityAuthorPaper: String = "author-paper"

  val EntityTeam: String = "team"

  val EntityWork: String = "work"

  val EntityVenue: String = "venue"

  val EntityInstitution: String = "institution"

  val EntitySourceAuthor: String = "source-author"

  val EntityResearcher: String = "researcher"

  val EntityPairObservation: String = "pair-observation"

  /** Build a reader over one export root. */
  def apply(session: SparkSession, exportRoot: String): Phase4ExportReader =
    new Phase4ExportReader(session, exportRoot)

  /** Narrow a `Phase4Wire` error to the message the line reader stores. */
  private def adapt[A](result: Either[WireError, A]): Either[String, A] =
    result match {
      case Left(error) => Left(error.message)
      case Right(value) => Right(value)
    }
}
