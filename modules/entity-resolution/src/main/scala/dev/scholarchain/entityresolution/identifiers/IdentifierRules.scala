package dev.scholarchain.entityresolution.identifiers

import java.util.Locale
import java.util.regex.Pattern

/** A typed failure produced while canonicalising an external identifier.
  *
  * `IdentifierFailure` mirrors the typed-error style of
  * `dev.scholarchain.core.validation.ValidationError`: it is deliberately NOT an `Exception`, so no
  * caller can use exception handling as control flow, and it carries a stable, machine-readable
  * `code` alongside a human-readable `message`. The codes are part of the match-decision wire
  * contract; renaming one is a contract change.
  */
sealed abstract class IdentifierFailure(val code: String) extends Product with Serializable {

  /** A human-readable explanation suitable for a review report or a run log. */
  def message: String
}

/** The closed set of failure modes for identifier canonicalisation. */
object IdentifierFailure {

  /** The value itself was `null`: no identifier was supplied at all. */
  case object NoValue extends IdentifierFailure("no-value") {
    override val message: String = "identifier value is absent (null)"
  }

  /** The value was empty or whitespace only, including after a documented prefix was removed.
    *
    * This case exists separately from [[Malformed]] so a blank field never masquerades as evidence
    * of a bad identifier: an empty string and a corrupted string are different findings.
    */
  case object BlankValue extends IdentifierFailure("blank") {
    override val message: String = "identifier value is blank"
  }

  /** The value was non-blank but did not match the documented shape for its scheme. */
  case object Malformed extends IdentifierFailure("malformed") {
    override val message: String = "identifier value does not match the documented shape"
  }

  /** The scheme code is not supported by this build. */
  case object UnsupportedScheme extends IdentifierFailure("unsupported-scheme") {
    override val message: String = "identifier scheme is not supported by this build"
  }
}

/** The outcome of comparing one identifier scheme across the two sides of a candidate pair.
  *
  * [[IdentifierComparison.Absent]] is an evidence-absence result, not an error: a scheme that
  * cannot be compared on both sides carries no information, and the policy weights it as zero
  * rather than as disagreement.
  */
sealed abstract class IdentifierComparison(val code: String) extends Product with Serializable

/** The closed set of comparison outcomes. */
object IdentifierComparison {

  /** Both sides normalised successfully and produced the same canonical value. */
  case object Agree extends IdentifierComparison("agree")

  /** Both sides normalised successfully and produced different canonical values. */
  case object Disagree extends IdentifierComparison("disagree")

  /** At least one side was missing, blank, malformed, or carried an unsupported scheme. */
  case object Absent extends IdentifierComparison("absent")
}

/** The identifier part of the evidence for one candidate pair.
  *
  * `agreement` is true when at least one authority scheme carries the same canonical value on both
  * sides; `conflict` is true when at least one authority scheme carries two different present
  * values. The flags are independent, because a pair can agree on one scheme and conflict on
  * another, and a conflict is authoritative for the policy.
  *
  * Two different schemes holding different values are never a conflict: an ORCID and an OpenAlex id
  * are answers to different questions, so comparing them would manufacture disagreement.
  *
  * @param agreement
  *   whether any authority scheme agreed on both sides
  * @param conflict
  *   whether any authority scheme carried different present values on both sides
  */
final case class IdentifierEvidence(agreement: Boolean, conflict: Boolean)

/** Pure, total canonicalisation and comparison of external identifiers.
  *
  * Every function here is a total function of its inputs. There is no I/O, no clock, no random
  * source, no static mutable state and no locale-dependent case mapping: lowercasing always uses
  * [[java.util.Locale.ROOT]], so the same input yields the same output on every host. Failures are
  * returned as [[IdentifierFailure]] values, never thrown.
  *
  * Canonical forms are chosen so that two catalogues that spell the same identifier differently
  * compare equal, while a value that was not an identifier is never trimmed into one.
  */
object IdentifierRules {

  private val DoiPrefixes: Vector[String] =
    Vector(
      "https://doi.org/",
      "http://doi.org/",
      "https://dx.doi.org/",
      "http://dx.doi.org/",
      "doi:"
    )

  private val ArxivPrefixes: Vector[String] =
    Vector(
      "https://arxiv.org/abs/",
      "http://arxiv.org/abs/",
      "https://arxiv.org/pdf/",
      "http://arxiv.org/pdf/",
      "arxiv:"
    )

  private val OrcidPrefixes: Vector[String] =
    Vector("https://orcid.org/", "http://orcid.org/", "orcid:")

  private val OpenAlexPrefixes: Vector[String] =
    Vector(
      "https://api.openalex.org/works/",
      "https://api.openalex.org/authors/",
      "https://api.openalex.org/institutions/",
      "https://openalex.org/",
      "http://openalex.org/",
      "openalex:"
    )

  private val SemanticScholarPrefixes: Vector[String] =
    Vector(
      "https://www.semanticscholar.org/paper/",
      "https://api.semanticscholar.org/graph/v1/paper/",
      "s2:"
    )

  private val DoiShape: Pattern = Pattern.compile("^10\\.[0-9]+/\\S+$")

  private val ArxivNewShape: Pattern = Pattern.compile("^[0-9]{4,5}\\.[0-9]{4,5}$")

  private val ArxivOldShape: Pattern = Pattern.compile("^[a-z]+(-[a-z]+)*(\\.[a-z]+)?/[0-9]{7}$")

  private val ArxivVersionShape: Pattern = Pattern.compile("v[0-9]+$")

  private val OrcidHyphenatedShape: Pattern =
    Pattern.compile("^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$")

  private val OrcidCompactShape: Pattern = Pattern.compile("^[0-9]{15}[0-9X]$")

  private val OpenAlexShape: Pattern = Pattern.compile("^[A-Z][0-9]+$")

  private val SemanticScholarShape: Pattern = Pattern.compile("^[0-9a-f]{40}$")

  /** Canonicalise `raw` under `scheme`.
    *
    * The function is total: it never throws and never inspects anything outside its arguments. The
    * returned string is the canonical form used for equality, storage and evidence, so two
    * different spellings of one identifier compare equal after this call.
    *
    * Rules per scheme:
    *
    *   - `doi`: trim; drop a leading `doi:` or a `doi.org`/`dx.doi.org` URL prefix; lowercase; the
    *     remainder must be `10.<digits>/<non-empty suffix>`.
    *   - `arxiv`: trim; drop an `arXiv:` prefix or an `arxiv.org/abs`/`arxiv.org/pdf` URL prefix;
    *     lowercase; drop a trailing `.pdf` and a trailing `v<digits>` version; the remainder must
    *     be a new-style id (four or five digits, dot, four or five digits) or an old-style
    *     `archive/YYMMNNN` id.
    *   - `orcid`: trim; drop an `orcid:` prefix or an `orcid.org` URL prefix and a trailing slash;
    *     uppercase the check character; accept 16 raw digits or `dddd-dddd-dddd-dddX`; check the
    *     ISO 7064 MOD 11-2 check digit; return the hyphenated form.
    *   - `openalex`: trim; drop an `openalex:` prefix or an `openalex.org`/`api.openalex.org` URL
    *     prefix; uppercase the leading letter; the remainder must be a letter followed by digits.
    *   - `semantic-scholar`: trim; drop an `s2:` prefix or a Semantic Scholar paper URL prefix;
    *     take the last path segment; lowercase; it must be exactly 40 hex characters.
    *   - `repository-url`: trim; drop the query and the fragment; lowercase scheme and host; drop a
    *     leading `www.` and a default port; drop trailing slashes and a trailing `.git`; for
    *     `github.com` lowercase the owner and repository segments and preserve later segments.
    *   - `dblp`: trim only. A DBLP key is an opaque, case-sensitive path and this build defines no
    *     further shape for it, so the only canonicalisation applied is whitespace trimming.
    *
    * @param scheme
    *   one of [[IdentifierSchemeCodes.All]]
    * @param raw
    *   the value as observed in a source record
    * @return
    *   the canonical value, or the typed reason the value cannot be canonicalised
    */
  def normalise(scheme: String, raw: String): Either[IdentifierFailure, String] =
    if (raw == null) Left(IdentifierFailure.NoValue)
    else if (scheme == null) Left(IdentifierFailure.UnsupportedScheme)
    else
      scheme match {
        case IdentifierSchemeCodes.Doi => normaliseDoi(raw)
        case IdentifierSchemeCodes.Arxiv => normaliseArxiv(raw)
        case IdentifierSchemeCodes.Orcid => normaliseOrcid(raw)
        case IdentifierSchemeCodes.OpenAlex => normaliseOpenAlex(raw)
        case IdentifierSchemeCodes.SemanticScholar => normaliseSemanticScholar(raw)
        case IdentifierSchemeCodes.RepositoryUrl => normaliseRepositoryUrl(raw)
        case IdentifierSchemeCodes.Dblp => normaliseDblp(raw)
        case _ => Left(IdentifierFailure.UnsupportedScheme)
      }

  /** Compare one scheme across the two sides of a candidate pair.
    *
    * A comparison is only made when both sides are present and both normalise under `scheme`. Any
    * other situation returns [[IdentifierComparison.Absent]]: missing, blank, malformed and
    * unsupported values are evidence absence, not disagreement, because treating them as
    * disagreement would veto pairs that simply lack the identifier.
    *
    * @param scheme
    *   the identifier scheme to compare
    * @param left
    *   the value observed on the first side, if any
    * @param right
    *   the value observed on the second side, if any
    */
  def compare(
      scheme: String,
      left: Option[String],
      right: Option[String]
  ): IdentifierComparison =
    (left, right) match {
      case (Some(leftValue), Some(rightValue)) =>
        (normalise(scheme, leftValue), normalise(scheme, rightValue)) match {
          case (Right(canonicalLeft), Right(canonicalRight)) =>
            if (canonicalLeft == canonicalRight) IdentifierComparison.Agree
            else IdentifierComparison.Disagree
          case _ => IdentifierComparison.Absent
        }
      case _ => IdentifierComparison.Absent
    }

  /** Build the author-identifier evidence for one candidate pair.
    *
    * The schemes are evaluated in [[IdentifierSchemeCodes.authorAuthority]] order, highest
    * authority first. Agreement on any scheme sets `agreement`; two different present values on the
    * same scheme set `conflict`. Values from different schemes are never compared with each other,
    * so an ORCID on one side and a DBLP key on the other is not a conflict.
    *
    * @param orcidA
    *   ORCID observed for the first side, if any
    * @param orcidB
    *   ORCID observed for the second side, if any
    * @param openAlexA
    *   OpenAlex author id observed for the first side, if any
    * @param openAlexB
    *   OpenAlex author id observed for the second side, if any
    * @param dblpA
    *   DBLP author key observed for the first side, if any
    * @param dblpB
    *   DBLP author key observed for the second side, if any
    */
  def authorIdentifierEvidence(
      orcidA: Option[String],
      orcidB: Option[String],
      openAlexA: Option[String],
      openAlexB: Option[String],
      dblpA: Option[String],
      dblpB: Option[String]
  ): IdentifierEvidence =
    evidenceFor(
      IdentifierSchemeCodes.authorAuthority,
      Map(
        IdentifierSchemeCodes.Orcid -> ((orcidA, orcidB)),
        IdentifierSchemeCodes.OpenAlex -> ((openAlexA, openAlexB)),
        IdentifierSchemeCodes.Dblp -> ((dblpA, dblpB))
      )
    )

  /** Build the work-identifier evidence for one candidate pair.
    *
    * Identical semantics to [[authorIdentifierEvidence]], over
    * [[IdentifierSchemeCodes.workAuthority]].
    *
    * @param doiA
    *   DOI observed for the first side, if any
    * @param doiB
    *   DOI observed for the second side, if any
    * @param arxivA
    *   arXiv id observed for the first side, if any
    * @param arxivB
    *   arXiv id observed for the second side, if any
    * @param openAlexA
    *   OpenAlex work id observed for the first side, if any
    * @param openAlexB
    *   OpenAlex work id observed for the second side, if any
    */
  def workIdentifierEvidence(
      doiA: Option[String],
      doiB: Option[String],
      arxivA: Option[String],
      arxivB: Option[String],
      openAlexA: Option[String],
      openAlexB: Option[String]
  ): IdentifierEvidence =
    evidenceFor(
      IdentifierSchemeCodes.workAuthority,
      Map(
        IdentifierSchemeCodes.Doi -> ((doiA, doiB)),
        IdentifierSchemeCodes.Arxiv -> ((arxivA, arxivB)),
        IdentifierSchemeCodes.OpenAlex -> ((openAlexA, openAlexB))
      )
    )

  private def evidenceFor(
      authority: Vector[String],
      values: Map[String, (Option[String], Option[String])]
  ): IdentifierEvidence = {
    var agreement = false
    var conflict = false
    var index = 0
    while (index < authority.length) {
      val scheme = authority(index)
      values.get(scheme) match {
        case Some(pair) =>
          compare(scheme, pair._1, pair._2) match {
            case IdentifierComparison.Agree => agreement = true
            case IdentifierComparison.Disagree => conflict = true
            case IdentifierComparison.Absent => ()
          }
        case None => ()
      }
      index += 1
    }
    IdentifierEvidence(agreement, conflict)
  }

  private def normaliseDoi(raw: String): Either[IdentifierFailure, String] = {
    val stripped = stripKnownPrefixes(raw.trim, DoiPrefixes).trim
    val lowered = stripped.toLowerCase(Locale.ROOT)
    if (isBlank(lowered)) Left(IdentifierFailure.BlankValue)
    else if (!matches(DoiShape, lowered)) Left(IdentifierFailure.Malformed)
    else Right(lowered)
  }

  private def normaliseArxiv(raw: String): Either[IdentifierFailure, String] = {
    val stripped = stripKnownPrefixes(raw.trim, ArxivPrefixes).trim
    val lowered = stripped.toLowerCase(Locale.ROOT)
    if (isBlank(lowered)) Left(IdentifierFailure.BlankValue)
    else {
      val withoutPdf = stripTrailingIgnoreCase(lowered, ".pdf")
      val withoutVersion = stripArxivVersion(withoutPdf)
      if (matches(ArxivNewShape, withoutVersion) || matches(ArxivOldShape, withoutVersion))
        Right(withoutVersion)
      else Left(IdentifierFailure.Malformed)
    }
  }

  /** Canonicalise an ORCID.
    *
    * Unlike the Phase 4 shape-only external-id check, this rule verifies the ISO 7064 MOD 11-2
    * check digit, so a well-formed but mistyped ORCID is rejected as
    * [[IdentifierFailure.Malformed]] instead of being accepted as identity evidence. The check is
    * the ORCID definition: starting from zero, each of the first fifteen digits is added and the
    * running total is doubled; the check value is `(12 - total mod 11) mod 11`, with 10 written as
    * `X`.
    *
    * The work order described the same check as a digit weighted by its 1-based position. That
    * variant rejects the real ORCID `0000-0002-1825-0097` (position weighting yields 329, which is
    * 10 mod 11), so the published ISO 7064 MOD 11-2 recursion is used and the real identifier is
    * accepted.
    */
  private def normaliseOrcid(raw: String): Either[IdentifierFailure, String] = {
    val stripped = stripTrailingSlashes(stripKnownPrefixes(raw.trim, OrcidPrefixes).trim)
    val cased = uppercaseLastChar(stripped)
    if (isBlank(cased)) Left(IdentifierFailure.BlankValue)
    else {
      val compact =
        if (matches(OrcidHyphenatedShape, cased)) cased.replace("-", "")
        else cased
      if (!matches(OrcidCompactShape, compact)) Left(IdentifierFailure.Malformed)
      else if (orcidCheckCharacter(compact.substring(0, 15)) != compact.charAt(15))
        Left(IdentifierFailure.Malformed)
      else Right(formatOrcid(compact))
    }
  }

  private def normaliseOpenAlex(raw: String): Either[IdentifierFailure, String] = {
    val stripped = stripKnownPrefixes(raw.trim, OpenAlexPrefixes).trim
    if (isBlank(stripped)) Left(IdentifierFailure.BlankValue)
    else {
      val cased =
        String.valueOf(Character.toUpperCase(stripped.charAt(0))) + stripped.substring(1)
      if (!matches(OpenAlexShape, cased)) Left(IdentifierFailure.Malformed) else Right(cased)
    }
  }

  private def normaliseSemanticScholar(raw: String): Either[IdentifierFailure, String] = {
    val stripped = stripKnownPrefixes(raw.trim, SemanticScholarPrefixes).trim
    if (isBlank(stripped)) Left(IdentifierFailure.BlankValue)
    else {
      val lastSegment = stripped.substring(stripped.lastIndexOf('/') + 1).trim
      val lowered = lastSegment.toLowerCase(Locale.ROOT)
      if (isBlank(lowered)) Left(IdentifierFailure.BlankValue)
      else if (!matches(SemanticScholarShape, lowered)) Left(IdentifierFailure.Malformed)
      else Right(lowered)
    }
  }

  /** Canonicalise a repository URL.
    *
    * The canonical form keeps the information that identifies the repository while removing the
    * spellings that only reflect how a catalogue recorded it: the query, the fragment, the case of
    * the scheme and host, a `www.` prefix, a default port, trailing slashes and a `.git` suffix.
    *
    * For `github.com` the owner and repository segments are lowercased because GitHub itself treats
    * them case-insensitively. Later segments (for example `tree/Main`) are preserved verbatim
    * because a branch name is case-sensitive and rewriting it would change the meaning of the URL.
    *
    * The URL is parsed by hand rather than with `java.net.URI` so the function stays total: a
    * malformed value yields [[IdentifierFailure.Malformed]] instead of a thrown exception.
    */
  private def normaliseRepositoryUrl(raw: String): Either[IdentifierFailure, String] = {
    val trimmed = raw.trim
    if (isBlank(trimmed)) Left(IdentifierFailure.BlankValue)
    else {
      val withoutFragment = cutAt(trimmed, '#')
      val withoutQuery = cutAt(withoutFragment, '?')
      val schemeEnd = withoutQuery.indexOf("://")
      if (schemeEnd <= 0) Left(IdentifierFailure.Malformed)
      else {
        val scheme = withoutQuery.substring(0, schemeEnd).toLowerCase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") Left(IdentifierFailure.Malformed)
        else {
          val rest = withoutQuery.substring(schemeEnd + 3)
          val slashIndex = rest.indexOf('/')
          val authorityRaw = if (slashIndex < 0) rest else rest.substring(0, slashIndex)
          val pathRaw = if (slashIndex < 0) "" else rest.substring(slashIndex)
          val authority = stripDefaultPort(scheme, authorityRaw.trim.toLowerCase(Locale.ROOT))
          val host = if (authority.startsWith("www.")) authority.substring(4) else authority
          if (isBlank(host) || host.exists(character => character.isWhitespace))
            Left(IdentifierFailure.Malformed)
          else {
            val withoutGit = stripTrailingIgnoreCase(stripTrailingSlashes(pathRaw), ".git")
            val path =
              if (host == "github.com") lowercaseFirstTwoSegments(withoutGit) else withoutGit
            Right(scheme + "://" + host + path)
          }
        }
      }
    }
  }

  /** Canonicalise a DBLP key.
    *
    * A DBLP key is an opaque path such as `home/k/Knuth:2000`. This build defines no shape for it,
    * so only surrounding whitespace is removed; case is preserved because DBLP keys are
    * case-sensitive. Blank input is still reported as [[IdentifierFailure.BlankValue]] so an empty
    * field is never mistaken for a key.
    */
  private def normaliseDblp(raw: String): Either[IdentifierFailure, String] = {
    val trimmed = raw.trim
    if (isBlank(trimmed)) Left(IdentifierFailure.BlankValue) else Right(trimmed)
  }

  private def matches(pattern: Pattern, value: String): Boolean =
    pattern.matcher(value).matches()

  private def isBlank(value: String): Boolean =
    value == null || value.forall(character => character.isWhitespace)

  private def startsWithIgnoreCase(value: String, prefix: String): Boolean =
    value.length >= prefix.length && value.regionMatches(true, 0, prefix, 0, prefix.length)

  private def endsWithIgnoreCase(value: String, suffix: String): Boolean =
    value.length >= suffix.length &&
      value.regionMatches(true, value.length - suffix.length, suffix, 0, suffix.length)

  /** Remove every recognised prefix, repeating until none matches.
    *
    * Repetition matters because a value can carry more than one spelling layer, for example
    * `https://doi.org/doi:10.1000/x`. Each removal shortens the string, so the loop terminates.
    */
  private def stripKnownPrefixes(value: String, prefixes: Vector[String]): String = {
    var current = value
    var continue = true
    while (continue) {
      continue = false
      var index = 0
      while (index < prefixes.length) {
        val prefix = prefixes(index)
        if (startsWithIgnoreCase(current, prefix)) {
          current = current.substring(prefix.length)
          continue = true
        }
        index += 1
      }
    }
    current
  }

  private def stripTrailingIgnoreCase(value: String, suffix: String): String =
    if (endsWithIgnoreCase(value, suffix)) value.substring(0, value.length - suffix.length)
    else value

  private def stripTrailingSlashes(value: String): String = {
    var end = value.length
    while (end > 0 && value.charAt(end - 1) == '/') end -= 1
    value.substring(0, end)
  }

  private def stripArxivVersion(value: String): String = {
    val matcher = ArxivVersionShape.matcher(value)
    if (matcher.find()) value.substring(0, matcher.start) else value
  }

  private def cutAt(value: String, delimiter: Char): String = {
    val index = value.indexOf(delimiter.toInt)
    if (index < 0) value else value.substring(0, index)
  }

  private def stripDefaultPort(scheme: String, authority: String): String = {
    val defaultPort = if (scheme == "http") ":80" else ":443"
    if (authority.endsWith(defaultPort))
      authority.substring(0, authority.length - defaultPort.length)
    else authority
  }

  private def lowercaseFirstTwoSegments(path: String): String = {
    if (path.isEmpty) path
    else {
      val hasLeadingSlash = path.charAt(0) == '/'
      val body = if (hasLeadingSlash) path.substring(1) else path
      if (body.isEmpty) path
      else {
        val segments = body.split("/", -1)
        var index = 0
        while (index < segments.length && index < 2) {
          segments(index) = segments(index).toLowerCase(Locale.ROOT)
          index += 1
        }
        (if (hasLeadingSlash) "/" else "") + segments.mkString("/")
      }
    }
  }

  /** Uppercase only the final character, leaving every other character untouched.
    *
    * This is how the ORCID check character is normalised: a lowercase `x` is the same check value
    * as `X`, but the identifier body must not be case-folded.
    */
  private def uppercaseLastChar(value: String): String =
    if (value.isEmpty) value
    else
      value.substring(0, value.length - 1) +
        String.valueOf(Character.toUpperCase(value.charAt(value.length - 1)))

  /** Compute the ORCID check character for the first fifteen digits, per ISO 7064 MOD 11-2. */
  private def orcidCheckCharacter(firstFifteenDigits: String): Char = {
    var total = 0
    var index = 0
    while (index < 15) {
      total = (total + (firstFifteenDigits.charAt(index) - '0')) * 2
      index += 1
    }
    val check = (12 - (total % 11)) % 11
    if (check == 10) 'X' else ('0' + check).toChar
  }

  private def formatOrcid(compact: String): String =
    compact.substring(0, 4) + "-" +
      compact.substring(4, 8) + "-" +
      compact.substring(8, 12) + "-" +
      compact.substring(12, 16)
}
