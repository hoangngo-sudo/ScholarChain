package dev.scholarchain.hadoop.ids

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason

/** Deterministic identifier normalisation for linkage.
  *
  * The rules follow `datasets/schemas/identifier-normalisation.md`. A normalised identifier is an
  * equality key, never a match decision.
  *
  * Schemas and rules:
  *
  *   - '''DOI''': strip `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`,
  *     `http://dx.doi.org/` and `doi:`, percent-decode once, lower-case with `Locale.ROOT`, then
  *     require `10.<registrant>/<suffix>` with a non-blank suffix and no whitespace. The suffix is
  *     preserved verbatim apart from case, so a DOI such as `10.1016/s0021-9258(19)52451-6` keeps
  *     its parentheses.
  *   - '''arXiv''': strip `arXiv:`, `arxiv:` and the `arxiv.org/abs/` / `arxiv.org/pdf/` URL
  *     prefixes, drop a trailing `.pdf`, drop a trailing version suffix `vN` (documented: Phase 4
  *     does not retain the version in the key), lower-case, then require either the new
  *     `YYMM.NNNN[N]` form or the old `<archive>/YYMMNNN` form.
  *   - '''ORCID''': strip `https://orcid.org/`, `http://orcid.org/`, `orcid.org/` and `orcid:`,
  *     then require exactly `dddd-dddd-dddd-ddd[0-9X]`. A lower-case `x` is rejected, matching the
  *     dataset policy. '''ORCID check-digit (ISO 7064 MOD 11-2) validation is explicitly out of
  *     scope for Phase 4''': only the shape is checked, because Phase 3 recorded check-digit
  *     verification as a later requirement.
  *   - '''OpenAlex''': strip `https://openalex.org/`, `http://openalex.org/`, `openalex.org/` and
  *     `openalex:`, upper-case the single class letter, then require `[WAI]<digits>`. The class
  *     letter is kept because `W`, `A` and `I` namespaces collide numerically.
  *   - '''PMID''': strip `pmid:`, `https://pubmed.ncbi.nlm.nih.gov/`,
  *     `http://pubmed.ncbi.nlm.nih.gov/` and `pubmed.ncbi.nlm.nih.gov/`, then require 1-9 digits.
  *   - '''OMID''': trim only and require `omid:(br|ra)/<digits>`. The `omid:` prefix is part of the
  *     identifier and is never stripped, so an OMID can never collide with a DOI or an OpenAlex id
  *     on the same digit string.
  *
  * No function reads a clock, a locale other than `Locale.ROOT`, or a random source.
  */
object IdentifierNormalizer {

  /** A normalised identifier. `key` is `"<scheme>:<value>"`, the canonical join key. */
  final case class NormalizedIdentifier(scheme: String, value: String) {

    /** Canonical join key, e.g. `doi:10.1016/s0021-9258(19)52451-6`. */
    def key: String = scheme + ":" + value
  }

  private val DoiPrefixes =
    Vector(
      "https://doi.org/",
      "http://doi.org/",
      "https://dx.doi.org/",
      "http://dx.doi.org/",
      "doi:"
    )

  private val ArxivPrefixes = Vector(
    "https://arxiv.org/abs/",
    "http://arxiv.org/abs/",
    "https://www.arxiv.org/abs/",
    "http://www.arxiv.org/abs/",
    "arxiv.org/abs/",
    "https://arxiv.org/pdf/",
    "http://arxiv.org/pdf/",
    "arxiv.org/pdf/",
    "arxiv:"
  )

  private val OrcidPrefixes =
    Vector("https://orcid.org/", "http://orcid.org/", "orcid.org/", "orcid:")

  private val OpenAlexPrefixes =
    Vector("https://openalex.org/", "http://openalex.org/", "openalex.org/", "openalex:")

  private val PmidPrefixes = Vector(
    "https://pubmed.ncbi.nlm.nih.gov/",
    "http://pubmed.ncbi.nlm.nih.gov/",
    "pubmed.ncbi.nlm.nih.gov/",
    "pmid:"
  )

  private val DoiPattern = "^10\\.[0-9]{1,9}/\\S+$".r
  private val ArxivNewPattern = "^[0-9]{4}\\.[0-9]{4,5}$".r
  private val ArxivOldPattern = "^[a-z]+(-[a-z]+)?(\\.[a-z]{2})?/[0-9]{7}$".r
  private val ArxivVersionPattern = "v[0-9]+$".r
  private val OrcidPattern = "^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$".r
  private val OpenAlexPattern = "^[WAI][0-9]+$".r
  private val PmidPattern = "^[0-9]{1,9}$".r
  private val OmidPattern = "^omid:(br|ra)/[0-9]+$".r

  /** Normalise a DOI. */
  def doi(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidDoi) { value =>
      val stripped =
        stripPrefixes(percentDecode(value, ReasonCodes.IdentifierInvalidDoi), DoiPrefixes)
      val canonical = stripped.toLowerCase(Locale.ROOT)
      if (DoiPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.Doi, canonical))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidDoi, bounded(canonical)))
      }
    }

  /** Normalise an arXiv id. The version suffix is dropped, as documented on this object. */
  def arxiv(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidArxiv) { value =>
      val strippedPdf = {
        val trimmed = stripPrefixes(value, ArxivPrefixes).trim
        if (trimmed.toLowerCase(Locale.ROOT).endsWith(".pdf")) trimmed.dropRight(4) else trimmed
      }
      val withoutVersion =
        ArxivVersionPattern.replaceFirstIn(strippedPdf.toLowerCase(Locale.ROOT), "")
      val canonical = withoutVersion.stripSuffix("/")
      if (ArxivNewPattern.matches(canonical) || ArxivOldPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.Arxiv, canonical))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidArxiv, bounded(canonical)))
      }
    }

  /** Normalise an ORCID iD. Shape only: the ISO 7064 check digit is not verified in Phase 4. */
  def orcid(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidOrcid) { value =>
      val canonical = stripPrefixes(value, OrcidPrefixes).stripSuffix("/").trim
      if (OrcidPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.Orcid, canonical))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidOrcid, bounded(canonical)))
      }
    }

  /** Normalise an OpenAlex id (`W...`, `A...` or `I...`). */
  def openAlex(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidOpenAlex) { value =>
      val stripped = stripPrefixes(value, OpenAlexPrefixes).stripSuffix("/").trim
      val canonical =
        if (stripped.isEmpty) stripped
        else stripped.head.toUpper.toString + stripped.substring(1)
      if (OpenAlexPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.OpenAlex, canonical))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidOpenAlex, bounded(canonical)))
      }
    }

  /** Normalise a PubMed id. */
  def pmid(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidPmid) { value =>
      val canonical = stripPrefixes(value, PmidPrefixes).stripSuffix("/").trim
      if (PmidPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.Pmid, canonical))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidPmid, bounded(canonical)))
      }
    }

  /** Normalise an OpenCitations Meta identifier. The `omid:` prefix is retained in `key` only. */
  def omid(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierInvalidOmid) { value =>
      val canonical = value.trim
      if (OmidPattern.matches(canonical)) {
        Right(NormalizedIdentifier(IdentifierScheme.Omid, canonical.stripPrefix("omid:")))
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierInvalidOmid, bounded(canonical)))
      }
    }

  /** Detect the scheme from the value and normalise it.
    *
    * Detection order is fixed: OMID, DOI, OpenAlex, ORCID, PMID, arXiv. OMID is first because its
    * prefix is the only scheme marker that must not be stripped; a DOI is detected before OpenAlex
    * and ORCID because a DOI string never carries those prefixes.
    */
  def any(raw: String): Either[RejectReason, NormalizedIdentifier] =
    withValue(raw, ReasonCodes.IdentifierUnknownScheme) { value =>
      val trimmed = value.trim
      val lower = trimmed.toLowerCase(Locale.ROOT)
      if (lower.startsWith("omid:")) {
        omid(trimmed)
      } else if (
        lower.startsWith("doi:") || lower.contains("doi.org/") || lower.startsWith("10.")
      ) {
        doi(trimmed)
      } else if (
        lower.startsWith("openalex:") || lower.contains("openalex.org/") ||
        lower.matches("^[wai][0-9]+$")
      ) {
        openAlex(trimmed)
      } else if (
        lower.startsWith("orcid:") || lower.contains("orcid.org/") ||
        OrcidPattern.matches(trimmed)
      ) {
        orcid(trimmed)
      } else if (
        lower.startsWith("pmid:") || lower.contains("pubmed.ncbi.nlm.nih.gov/") ||
        lower.matches("^[0-9]+$")
      ) {
        pmid(trimmed)
      } else if (lower.contains("arxiv") || ArxivNewPattern.matches(lower)) {
        arxiv(trimmed)
      } else {
        Left(RejectReason.of(ReasonCodes.IdentifierUnknownScheme, bounded(trimmed)))
      }
    }

  private def withValue(
      raw: String,
      invalidCode: String
  )(
      f: String => Either[RejectReason, NormalizedIdentifier]
  ): Either[RejectReason, NormalizedIdentifier] =
    if (raw == null || raw.trim.isEmpty) {
      Left(RejectReason.of(ReasonCodes.IdentifierEmpty, ""))
    } else if (raw.length > 2048) {
      Left(RejectReason.of(invalidCode, "identifier longer than 2048 characters"))
    } else {
      f(raw)
    }

  private def stripPrefixes(value: String, prefixes: Vector[String]): String = {
    var current = value.trim
    var changed = true
    while (changed) {
      changed = false
      val lower = current.toLowerCase(Locale.ROOT)
      var index = 0
      while (!changed && index < prefixes.length) {
        val prefix = prefixes(index)
        if (lower.startsWith(prefix)) {
          current = current.substring(prefix.length).trim
          changed = true
        }
        index += 1
      }
    }
    current
  }

  /** Decode `%XX` escapes exactly once. `+` is preserved: it is a legal DOI suffix character and
    * must not become a space.
    */
  private def percentDecode(value: String, invalidCode: String): String = {
    if (value.indexOf('%') < 0) {
      value
    } else {
      val bytes = new ByteArrayOutputStream(value.length)
      var index = 0
      var failed = false
      while (index < value.length && !failed) {
        val character = value.charAt(index)
        if (character == '%') {
          if (index + 2 < value.length) {
            val high = Character.digit(value.charAt(index + 1), 16)
            val low = Character.digit(value.charAt(index + 2), 16)
            if (high >= 0 && low >= 0) {
              bytes.write((high << 4) + low)
              index += 3
            } else {
              failed = true
            }
          } else {
            failed = true
          }
        } else {
          val codePoint = value.codePointAt(index)
          val encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8)
          bytes.write(encoded, 0, encoded.length)
          index += Character.charCount(codePoint)
        }
      }
      if (failed) "" else new String(bytes.toByteArray, StandardCharsets.UTF_8)
    }
  }

  private def bounded(value: String): String =
    if (value.length <= 120) value else value.substring(0, 120) + "..."
}
