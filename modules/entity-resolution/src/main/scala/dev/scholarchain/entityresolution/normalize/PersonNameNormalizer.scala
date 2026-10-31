package dev.scholarchain.entityresolution.normalize

import java.util.Locale

/** The decomposition of one person name into the parts entity matching compares.
  *
  * The fields are the evidence, not a formatting convenience: `givenTokens` drives initial
  * agreement, `family` plus `particles` drive the family key used for common-name counting, and
  * `suffix` is kept apart so `Smith Jr.` and `Smith` are the same family. Every string field is
  * lowercased and whitespace-normalised by [[PersonNameNormalizer.split]]; `displayName` is the
  * only field that preserves the source spelling, because a review report must show what the
  * catalogue actually said.
  *
  * @param displayName
  *   the source text exactly as observed, or `""` when the source value was `null`
  * @param family
  *   the final name token, lowercased, without particles and without the suffix
  * @param `given`
  *   the given-name tokens joined by single spaces; the name is backticked because `given` is a
  *   reserved word in Scala 3 and the module compiles under both Scala lines
  * @param givenTokens
  *   the individual given-name tokens, in source order
  * @param particles
  *   the recognised name particles immediately before the family token, in source order
  * @param suffix
  *   a recognised generational suffix such as `jr` or `iii`, when one was present
  */
final case class PersonNameParts(
    displayName: String,
    family: String,
    `given`: String,
    givenTokens: Vector[String],
    particles: Vector[String],
    suffix: Option[String]
) {

  /** The family token prefixed by its particles, e.g. `van beethoven`.
    *
    * When there are no particles this is just [[family]]. The joined value is the comparison key
    * for the family, so a Dutch or German particle is part of the family evidence but never part of
    * the given name.
    */
  def familyWithParticles: String =
    if (particles.isEmpty) family else particles.mkString(" ") + " " + family

  /** The name reduced to the given name followed by the family, used to count occurrences.
    *
    * The suffix and the particles are excluded: `Smith Jr.` and `Smith` must land in the same
    * bucket or the common-name guard would under-count the very names it is meant to protect. When
    * the given name is empty the value is the family alone, with no leading space.
    */
  def normalised: String =
    if (`given`.isEmpty) family else `given` + " " + family
}

/** Pure, total, deterministic parsing of person names for author matching.
  *
  * The parser is a documented heuristic, not a claim about naming law. It handles the two forms
  * that bibliographic exports actually emit - `Family, Given Middle` and `Given Middle Family` -
  * plus the particles and generational suffixes that otherwise split one author into two keys.
  * Because every rule is explicit and total, the same name always yields the same parts, and no
  * input raises: `null`, a blank string and a string with no letters all yield an empty
  * [[PersonNameParts]] that carries only the display text.
  *
  * Parsing never consults a clock, a file, a random source or a mutable global, and every case
  * mapping uses [[java.util.Locale.ROOT]].
  */
object PersonNameNormalizer {

  /** Name particles recognised before the family token, in their comparison spelling. */
  private val Particles: Vector[String] =
    Vector(
      "van",
      "von",
      "de",
      "der",
      "den",
      "da",
      "das",
      "di",
      "du",
      "la",
      "le",
      "del",
      "della",
      "dos",
      "ten",
      "ter",
      "af",
      "bin",
      "ibn",
      "al"
    )

  /** Generational suffixes recognised only as the final token of a multi-token name. */
  private val Suffixes: Vector[String] = Vector("jr", "sr", "ii", "iii", "iv")

  /** The separator between the initials and the family key in [[personKey]]. */
  private val KeySeparator: String = "|"

  /** Split `raw` into the parts that author matching compares.
    *
    * Rules, applied in this order:
    *
    *   - a comma means `Family, Given`: everything before the first comma is the family segment
    *     (family token plus any particles), everything after it is the given name;
    *   - without a comma the final token is the family and the preceding tokens are the given name;
    *   - a recognised suffix is removed only when it is the final token of a name with more than
    *     one token, so `John Smith Jr.` keeps `smith` as the family and stores `jr` separately;
    *   - consecutive recognised particles immediately before the family token move into
    *     [[PersonNameParts.particles]] and are removed from the given name.
    *
    * Word tokens are separated by whitespace after NFKC and whitespace normalisation, and leading
    * or trailing punctuation is trimmed from each token, so `Jr.` and `NiraJ.` behave like `Jr` and
    * `NiraJ`. Interior punctuation is preserved, so `O'Brien` stays one token.
    *
    * @param raw
    *   the author name as observed in a source record; `null` is treated as absent
    * @return
    *   the parsed parts, never `null`
    */
  def split(raw: String): PersonNameParts = {
    val display = if (raw == null) "" else raw
    val normalised = TextNormalizer.normalise(raw)
    if (normalised.isEmpty) emptyParts(display)
    else {
      val commaAt = normalised.indexOf(',')
      if (commaAt >= 0) splitCommaForm(display, normalised, commaAt)
      else splitPlainForm(display, normalised)
    }
  }

  /** Initials of `parts`: one letter per given token, then the family letter.
    *
    * The result is lowercased with `Locale.ROOT`. An empty given name and an empty family yield
    * `""` rather than a separator, so a name with no letters can never agree with another empty
    * name through this function.
    *
    * @param parts
    *   the parsed name; `null` is treated as an empty name
    * @return
    *   the initials, for example `ej` for `Eve Jensen` or `jrrt` for `John Ronald Reuel Tolkien`
    */
  def initials(parts: PersonNameParts): String = {
    if (parts == null) ""
    else {
      val givenInitials = parts.givenTokens.filter(token => token != null).map(firstLetter)
      val familyInitial = if (parts.family == null) "" else firstLetter(parts.family)
      (givenInitials :+ familyInitial).mkString.toLowerCase(Locale.ROOT)
    }
  }

  /** Parse `raw` and return its [[initials]]. */
  def initialsOf(raw: String): String = initials(split(raw))

  /** True when both names parse to the same non-empty initials, e.g. `Eve Jensen` and `E. Jensen`.
    *
    * A blank side is never agreement: two absences are not evidence that two people are the same.
    */
  def sameInitials(left: String, right: String): Boolean = {
    val leftInitials = initialsOf(left)
    val rightInitials = initialsOf(right)
    leftInitials.nonEmpty && rightInitials.nonEmpty && leftInitials == rightInitials
  }

  /** True when both names parse to initials that start with the same letter.
    *
    * This is the weaker test the `initial-agreement` feature uses for its `0.5` band: `John Smith`
    * and `James Doe` disagree on the full initials but agree on the first one. A blank side is
    * never agreement.
    */
  def firstInitialAgrees(left: String, right: String): Boolean = {
    val leftInitials = initialsOf(left)
    val rightInitials = initialsOf(right)
    leftInitials.nonEmpty && rightInitials.nonEmpty && leftInitials.charAt(0) == rightInitials
      .charAt(0)
  }

  /** The lowercased, single-spaced family key of `parts`, including its particles.
    *
    * This is the value the common-name guard counts and the value two candidates must share before
    * a family-name comparison means anything.
    */
  def familyKey(parts: PersonNameParts): String =
    if (parts == null) "" else TextNormalizer.normalise(parts.familyWithParticles)

  /** The stable key used to count how often a name occurs: `initials` + `|` + family key.
    *
    * For example `Eve Jensen` yields `ej|jensen`. The key is deterministic and idempotent with
    * respect to name normalisation: every spelling that normalises to the same name - different
    * case, padding, a `Family, Given` comma form - yields the same key. A name with neither given
    * nor family tokens yields the single separator, so nameless records share one bucket instead of
    * one bucket each.
    */
  def personKey(raw: String): String = {
    val parts = split(raw)
    initials(parts) + KeySeparator + familyKey(parts)
  }

  /** Parse the `Family, Given` form. */
  private def splitCommaForm(
      display: String,
      normalised: String,
      commaAt: Int
  ): PersonNameParts = {
    val familySegment = words(normalised.substring(0, commaAt))
    val givenSegmentRaw = words(normalised.substring(commaAt + 1).replace(',', ' '))
    val total = familySegment.length + givenSegmentRaw.length
    var familyTokens = familySegment
    var givenTokens = givenSegmentRaw
    var suffix: Option[String] = None
    if (total > 1 && givenTokens.nonEmpty && isSuffix(givenTokens.last)) {
      suffix = Some(givenTokens.last)
      givenTokens = givenTokens.init
    } else if (
      total > 1 && givenTokens.isEmpty && familyTokens.length > 1 && isSuffix(familyTokens.last)
    ) {
      suffix = Some(familyTokens.last)
      familyTokens = familyTokens.init
    }
    if (familyTokens.isEmpty)
      PersonNameParts(
        display,
        "",
        givenTokens.mkString(" "),
        givenTokens,
        Vector.empty[String],
        suffix
      )
    else
      PersonNameParts(
        display,
        familyTokens.last,
        givenTokens.mkString(" "),
        givenTokens,
        trailingParticles(familyTokens.init),
        suffix
      )
  }

  /** Parse the `Given Middle Family` form. */
  private def splitPlainForm(display: String, normalised: String): PersonNameParts = {
    val all = words(normalised)
    if (all.isEmpty) emptyParts(display)
    else {
      val (beforeSuffix, suffix) =
        if (all.length > 1 && isSuffix(all.last)) (all.init, Some(all.last)) else (all, None)
      if (beforeSuffix.isEmpty) emptyParts(display)
      else {
        val family = beforeSuffix.last
        val (givenTokens, particles) = takeTrailingParticles(beforeSuffix.init)
        PersonNameParts(display, family, givenTokens.mkString(" "), givenTokens, particles, suffix)
      }
    }
  }

  /** Split `text` on whitespace and trim non-word characters from each token's ends. */
  private def words(text: String): Vector[String] = {
    if (text == null || text.isEmpty) Vector.empty[String]
    else {
      val raw = text.split(' ')
      val out = Vector.newBuilder[String]
      var index = 0
      while (index < raw.length) {
        val word = trimToWord(raw(index))
        if (word.nonEmpty) {
          val _ = out += word
        }
        index += 1
      }
      out.result()
    }
  }

  /** Drop leading and trailing characters that cannot start or end a name token. */
  private def trimToWord(text: String): String = {
    var start = 0
    var end = text.length
    while (start < end && !Character.isLetterOrDigit(text.codePointAt(start)))
      start += Character.charCount(text.codePointAt(start))
    while (end > start && !Character.isLetterOrDigit(text.codePointBefore(end)))
      end -= Character.charCount(text.codePointBefore(end))
    if (start >= end) "" else text.substring(start, end)
  }

  /** The trailing run of recognised particles in `tokens`. */
  private def trailingParticles(tokens: Vector[String]): Vector[String] =
    takeTrailingParticles(tokens)._2

  /** Split `tokens` into the leading part and its trailing run of recognised particles. */
  private def takeTrailingParticles(tokens: Vector[String]): (Vector[String], Vector[String]) = {
    var split = tokens.length
    while (split > 0 && isParticle(tokens(split - 1))) split -= 1
    (tokens.take(split), tokens.drop(split))
  }

  /** True when `token` is a recognised particle, compared case-insensitively. */
  private def isParticle(token: String): Boolean =
    token != null && Particles.contains(token.toLowerCase(Locale.ROOT))

  /** True when `token` is a recognised generational suffix, compared case-insensitively. */
  private def isSuffix(token: String): Boolean =
    token != null && Suffixes.contains(token.toLowerCase(Locale.ROOT))

  /** The first letter or digit of `text`, as a one-character string, or `""`. */
  private def firstLetter(text: String): String = {
    var index = 0
    var found = ""
    while (index < text.length && found.isEmpty) {
      val codePoint = text.codePointAt(index)
      if (Character.isLetterOrDigit(codePoint)) found = new String(Character.toChars(codePoint))
      else index += Character.charCount(codePoint)
    }
    found
  }

  /** The parts of an absent name, carrying only its display text. */
  private def emptyParts(display: String): PersonNameParts =
    PersonNameParts(display, "", "", Vector.empty[String], Vector.empty[String], None)
}
