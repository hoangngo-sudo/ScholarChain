package dev.scholarchain.entityresolution.input

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.ids.StableId

/** One candidate pair with every block key that generated it.
  *
  * Phase 4 emits one candidate row per block, so the same pair can appear many times: in the
  * accepted run, 14,596 rows describe 11,103 distinct pairs. Matching is a question about the pair,
  * not about the block, so the reader de-duplicates and keeps the block keys as evidence.
  *
  * @param candidateAId
  *   the lower member id
  * @param candidateBId
  *   the higher member id
  * @param blockKeys
  *   the distinct block keys that proposed the pair, sorted
  * @param provenance
  *   the provenance of the lowest block key's row, so the pair has one stable origin
  */
final case class CandidatePair(
    candidateAId: String,
    candidateBId: String,
    blockKeys: Vector[String],
    provenance: Provenance
)

/** Everything Phase 5 reads from one Phase 4 export, plus the rejects observed while reading it.
  *
  * @param blockMembers
  *   every decoded block membership, in file order
  * @param matchCandidates
  *   every decoded candidate row, in file order, before de-duplication
  * @param identifierKeys
  *   every decoded identifier-key claim
  * @param identityLinks
  *   every decoded identity link
  * @param rejects
  *   one entry per refused line, addressed by entity, source, file and line
  * @param filesRead
  *   the file names read, in traversal order
  * @param ignoredEntities
  *   entity directories this adapter does not consume, sorted
  */
final case class Phase4Export(
    blockMembers: Vector[WireBlockMember],
    matchCandidates: Vector[WireMatchCandidate],
    identifierKeys: Vector[WireIdentifierKey],
    identityLinks: Vector[WireIdentityLink],
    rejects: Vector[WireError],
    filesRead: Vector[String],
    ignoredEntities: Vector[String],
    fileDigests: Vector[String] = Vector.empty[String]
) {

  /** SHA-256 over the sorted `path|file-digest` lines of every file read.
    *
    * This is the input snapshot's content address: two exports with the same digest carry the same
    * bytes in the same layout, and a re-run over a different export cannot claim the same digest.
    */
  def contentDigest: String =
    StableId.sha256Hex(fileDigests.sorted.mkString("\n"))

  /** Author members indexed by member id, chosen deterministically from the lowest block key. */
  def authorIndex: Map[String, WireBlockMember] =
    indexOf(member => member.isAuthor)

  /** Work members indexed by work id, chosen deterministically from the lowest block key. */
  def workIndex: Map[String, WireBlockMember] =
    indexOf(member => member.isWork)

  /** Distinct author candidate pairs, sorted by `(candidateAId, candidateBId)`. */
  def authorPairs: Vector[CandidatePair] = {
    val grouped = scala.collection.mutable.HashMap.empty[(String, String), Vector[CandidatePair]]
    var index = 0
    while (index < matchCandidates.length) {
      val row = matchCandidates(index)
      if (row != null) {
        val key = (row.candidateAId, row.candidateBId)
        val existing = grouped.getOrElse(key, Vector.empty[CandidatePair])
        val updated = existing :+ CandidatePair(
          row.candidateAId,
          row.candidateBId,
          Vector(row.blockKey),
          row.provenance
        )
        grouped.update(key, updated)
      }
      index += 1
    }
    grouped.toVector
      .map { entry =>
        val rows = entry._2
          .sortWith((left, right) => left.blockKeys.head.compareTo(right.blockKeys.head) < 0)
        val chosen = rows.head
        CandidatePair(
          chosen.candidateAId,
          chosen.candidateBId,
          rows.flatMap(pair => pair.blockKeys).distinct.sorted,
          chosen.provenance
        )
      }
      .sortWith(comparePairs)
  }

  /** Distinct work pairs proposed by the Phase 4 work blocks, capped per block.
    *
    * Phase 4 blocks works as well as authors, and this is the only work-pair evidence the accepted
    * export carries. Within one block the members are sorted by work id and only consecutive pairs
    * are produced, up to `maxPairsPerBlock`, so the expansion is deterministic and bounded - the
    * same shape as Phase 4's own `largestPairExpansion` guard. Pairs are de-duplicated across
    * blocks and returned in `(candidateAId, candidateBId)` order.
    *
    * @param maxPairsPerBlock
    *   the maximum number of pairs one block may contribute; a negative value contributes none
    */
  def workPairs(maxPairsPerBlock: Int): Vector[CandidatePair] = {
    val grouped = scala.collection.mutable.HashMap.empty[String, Vector[WireBlockMember]]
    var index = 0
    while (index < blockMembers.length) {
      val member = blockMembers(index)
      if (member != null && member.isWork) {
        val existing = grouped.getOrElse(member.blockKey, Vector.empty[WireBlockMember])
        grouped.update(member.blockKey, existing :+ member)
      }
      index += 1
    }
    val pairs = scala.collection.mutable.LinkedHashMap.empty[(String, String), CandidatePair]
    val blockKeys = grouped.keys.toVector.sorted
    var blockIndex = 0
    while (blockIndex < blockKeys.length) {
      val key = blockKeys(blockIndex)
      val members = grouped(key).sortWith((left, right) => left.memberId < right.memberId)
      val limit = if (maxPairsPerBlock < 0) 0 else maxPairsPerBlock
      var produced = 0
      var first = 0
      while (first < members.length && produced < limit) {
        var second = first + 1
        while (second < members.length && produced < limit) {
          val left = members(first)
          val right = members(second)
          if (left.memberId != right.memberId) {
            val pairKey = (left.memberId, right.memberId)
            if (!pairs.contains(pairKey)) {
              pairs.update(
                pairKey,
                CandidatePair(left.memberId, right.memberId, Vector(key), left.provenance)
              )
            }
            produced = produced + 1
          }
          second = second + 1
        }
        first = first + 1
      }
      blockIndex = blockIndex + 1
    }
    pairs.values.toVector.sortWith(comparePairs)
  }

  /** Identifier claims per entity id: `scheme:value`, distinct and sorted. */
  def linkedIdentifiers: Map[String, Vector[String]] = {
    val grouped = scala.collection.mutable.HashMap.empty[String, Vector[String]]
    var index = 0
    while (index < identityLinks.length) {
      val link = identityLinks(index)
      if (link != null) {
        val claim = link.scheme + ":" + link.normalizedKey
        val existing = grouped.getOrElse(link.entityId, Vector.empty[String])
        if (!existing.contains(claim)) {
          grouped.update(link.entityId, existing :+ claim)
        }
      }
      index += 1
    }
    grouped.toVector.map(entry => (entry._1, entry._2.sorted)).toMap
  }

  private def indexOf(keep: WireBlockMember => Boolean): Map[String, WireBlockMember] = {
    val chosen = scala.collection.mutable.HashMap.empty[String, WireBlockMember]
    val sorted = blockMembers.sortWith { (left, right) =>
      val byKey = left.blockKey.compareTo(right.blockKey)
      if (byKey != 0) byKey < 0 else left.memberId.compareTo(right.memberId) < 0
    }
    var index = 0
    while (index < sorted.length) {
      val member = sorted(index)
      if (member != null && keep(member) && !chosen.contains(member.memberId)) {
        chosen.update(member.memberId, member)
      }
      index = index + 1
    }
    chosen.toMap
  }

  private def comparePairs(left: CandidatePair, right: CandidatePair): Boolean = {
    val byFirst = left.candidateAId.compareTo(right.candidateAId)
    if (byFirst != 0) byFirst < 0 else left.candidateBId.compareTo(right.candidateBId) < 0
  }
}

/** Reader for the Phase 4 JSON Lines export tree.
  *
  * The traversal is fully sorted - entity, then source, then file name, then line - so two runs
  * over the same bytes read the records in the same order and the derived pairs, clusters and
  * reports are reproducible. Only `part-*` files are read; `_SUCCESS`, hidden files and the
  * checksum sidecars are ignored.
  *
  * A refused line becomes a [[WireError]] in [[Phase4Export.rejects]] and does not stop the read:
  * the assignment requires failed records to be preserved rather than swallowed, and a report that
  * can state "1,207 records read, 0 rejected" is only honest if a rejected record is visible.
  */
object Phase4Reader {

  /** Read the export rooted at `base`.
    *
    * `base` may be the run directory (the one holding `export/`) or the export directory itself.
    */
  def read(base: String): Either[WireError, Phase4Export] =
    if (base == null || base.trim.isEmpty) {
      Left(WireError("$", "export base must not be blank"))
    } else read(Paths.get(base))

  /** Read the export rooted at `base`. */
  def read(base: Path): Either[WireError, Phase4Export] =
    if (base == null) Left(WireError("$", "export base must not be null"))
    else {
      val root = exportRoot(base)
      if (!Files.isDirectory(root)) {
        Left(WireError(root.toString, "export directory does not exist"))
      } else {
        val state = new ReadState
        val entityDirectories = listDirectories(root)
        var entityIndex = 0
        while (entityIndex < entityDirectories.length) {
          val entityDirectory = entityDirectories(entityIndex)
          val entityName = entityDirectory.getFileName.toString
          val entity = if (entityName.startsWith("entity=")) {
            entityName.substring("entity=".length)
          } else ""
          if (!isConsumed(entity)) {
            state.ignoredEntities.append(entityName)
          } else {
            readEntity(entity, entityDirectory, state)
          }
          entityIndex = entityIndex + 1
        }
        Right(
          Phase4Export(
            blockMembers = state.blockMembers.toVector,
            matchCandidates = state.matchCandidates.toVector,
            identifierKeys = state.identifierKeys.toVector,
            identityLinks = state.identityLinks.toVector,
            rejects = state.rejects.toVector,
            filesRead = state.filesRead.toVector,
            ignoredEntities = state.ignoredEntities.toVector.distinct.sorted,
            fileDigests = state.fileDigests.toVector
          )
        )
      }
    }

  private def isConsumed(entity: String): Boolean =
    entity == Phase4Wire.EntityBlockMember ||
      entity == Phase4Wire.EntityMatchCandidate ||
      entity == Phase4Wire.EntityIdentifierKey ||
      entity == Phase4Wire.EntityIdentityLink

  private def exportRoot(base: Path): Path = {
    val nested = base.resolve("export")
    if (Files.isDirectory(nested)) nested else base
  }

  private def readEntity(entity: String, directory: Path, state: ReadState): Unit = {
    val sources = listDirectories(directory)
    var sourceIndex = 0
    while (sourceIndex < sources.length) {
      val sourceDirectory = sources(sourceIndex)
      val sourceName = sourceDirectory.getFileName.toString
      val parts = listPartFiles(sourceDirectory)
      var partIndex = 0
      while (partIndex < parts.length) {
        val part = parts(partIndex)
        val filePath = sourceName + "/" + part.getFileName.toString
        val bytes =
          try {
            Files.readAllBytes(part)
          } catch {
            case error: java.io.IOException =>
              state.rejects.append(WireError(filePath, "unreadable file: " + error.getMessage))
              null
          }
        if (bytes != null) {
          // The digest of the exact bytes read is what makes the input snapshot verifiable later;
          // it is computed here, once, from the same array the records are decoded from.
          val _ = state.fileDigests.append(
            "entity=" + entity + "/" + filePath + "|" + StableId.sha256Hex(bytes)
          )
          state.filesRead.append("entity=" + entity + "/" + filePath)
          val decoded = new String(bytes, StandardCharsets.UTF_8)
          val lines = decoded.split("\n", -1).toVector
          var lineIndex = 0
          while (lineIndex < lines.length) {
            val line = lines(lineIndex)
            val path = filePath + ":" + (lineIndex + 1).toString
            if (line != null && line.trim.nonEmpty) {
              decodeInto(entity, line, path, state)
            }
            lineIndex = lineIndex + 1
          }
        }
        partIndex = partIndex + 1
      }
      sourceIndex = sourceIndex + 1
    }
  }

  private def decodeInto(entity: String, line: String, path: String, state: ReadState): Unit =
    if (entity == Phase4Wire.EntityBlockMember) {
      Phase4Wire.decodeBlockMember(line, path) match {
        case Right(value) => state.blockMembers.append(value)
        case Left(error) => state.rejects.append(error)
      }
    } else if (entity == Phase4Wire.EntityMatchCandidate) {
      Phase4Wire.decodeMatchCandidate(line, path) match {
        case Right(value) => state.matchCandidates.append(value)
        case Left(error) => state.rejects.append(error)
      }
    } else if (entity == Phase4Wire.EntityIdentifierKey) {
      Phase4Wire.decodeIdentifierKey(line, path) match {
        case Right(value) => state.identifierKeys.append(value)
        case Left(error) => state.rejects.append(error)
      }
    } else {
      Phase4Wire.decodeIdentityLink(line, path) match {
        case Right(value) => state.identityLinks.append(value)
        case Left(error) => state.rejects.append(error)
      }
    }

  private def listDirectories(directory: Path): Vector[Path] = {
    val stream = Files.list(directory)
    try {
      val builder = Vector.newBuilder[Path]
      val iterator = stream.iterator()
      while (iterator.hasNext) {
        val candidate = iterator.next()
        if (Files.isDirectory(candidate)) {
          val _ = builder += candidate
        }
      }
      builder.result().sortWith { (left, right) =>
        left.getFileName.toString.compareTo(right.getFileName.toString) < 0
      }
    } finally {
      stream.close()
    }
  }

  private def listPartFiles(directory: Path): Vector[Path] = {
    val stream = Files.list(directory)
    try {
      val builder = Vector.newBuilder[Path]
      val iterator = stream.iterator()
      while (iterator.hasNext) {
        val candidate = iterator.next()
        val name = candidate.getFileName.toString
        if (Files.isRegularFile(candidate) && name.startsWith("part-")) {
          val _ = builder += candidate
        }
      }
      builder.result().sortWith { (left, right) =>
        left.getFileName.toString.compareTo(right.getFileName.toString) < 0
      }
    } finally {
      stream.close()
    }
  }

  /** Mutable accumulator confined to one `read` call. */
  private final class ReadState {
    val blockMembers: scala.collection.mutable.ArrayBuffer[WireBlockMember] =
      scala.collection.mutable.ArrayBuffer.empty[WireBlockMember]
    val matchCandidates: scala.collection.mutable.ArrayBuffer[WireMatchCandidate] =
      scala.collection.mutable.ArrayBuffer.empty[WireMatchCandidate]
    val identifierKeys: scala.collection.mutable.ArrayBuffer[WireIdentifierKey] =
      scala.collection.mutable.ArrayBuffer.empty[WireIdentifierKey]
    val identityLinks: scala.collection.mutable.ArrayBuffer[WireIdentityLink] =
      scala.collection.mutable.ArrayBuffer.empty[WireIdentityLink]
    val rejects: scala.collection.mutable.ArrayBuffer[WireError] =
      scala.collection.mutable.ArrayBuffer.empty[WireError]
    val filesRead: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty[String]
    val ignoredEntities: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty[String]
    val fileDigests: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty[String]
  }
}
