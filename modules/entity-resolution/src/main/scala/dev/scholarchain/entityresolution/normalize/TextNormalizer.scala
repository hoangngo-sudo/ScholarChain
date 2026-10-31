package dev.scholarchain.entityresolution.normalize

import java.text.Normalizer
import java.util.Locale
import java.util.regex.Matcher
import java.util.regex.Pattern

/** Fixed-precision arithmetic shared by every normalisation and feature computation.
  *
  * These two functions are the only approved way to clamp a value into the unit interval and to
  * round it to the six decimal places the match-decision schema stores. They are public because
  * `features` and `policy` must not re-implement the rule: a second rounding implementation is a
  * silent way for two call sites to disagree about the same evidence.
  *
  * Both functions are total. `NaN` becomes `0.0` under [[clamp01]] because an undefined measurement
  * carries no evidence, and both infinities clamp to the nearest endpoint. [[round6]] leaves a
  * non-finite value untouched rather than throwing, so no caller needs a `try`.
  */
object NormalizationNumbers {

  /** The number of decimal places stored in a feature or similarity value. */
  val DecimalPlaces: Int = 6

  /** Clamp `value` into the closed interval `[0.0, 1.0]`, mapping `NaN` and `-0.0` to `0.0`.
    *
    * Clamping is part of the evidence contract, not a cosmetic step: a bonus added to a similarity
    * must never produce a value outside `[0, 1]`, because the schema and the policy weights are
    * stated on that interval.
    */
  def clamp01(value: Double): Double =
    if (value.isNaN) 0.0
    else if (value <= 0.0) 0.0
    else if (value >= 1.0) 1.0
    else value

  /** Round `value` to [[DecimalPlaces]] decimals with `HALF_UP`.
    *
    * `BigDecimal(Double)` converts through the decimal string representation of the value, so the
    * result does not depend on the platform, the JVM default locale or the order of earlier
    * floating-point operations. A non-finite value is returned unchanged instead of throwing.
    */
  def round6(value: Double): Double =
    if (value.isNaN || value.isInfinite) value
    else BigDecimal(value).setScale(DecimalPlaces, BigDecimal.RoundingMode.HALF_UP).toDouble

  /** `value` written with exactly [[DecimalPlaces]] decimal places, `HALF_UP`.
    *
    * This is the only supported rendering for a value that enters a cache key or a canonical JSON
    * document: `Double.toString` writes `1.0` as `1.0` and `0.1` as `0.1`, so two callers that
    * formatted independently would disagree about the key even when they hold equal numbers. A
    * non-finite value renders as zero, matching [[clamp01]], because it carries no evidence.
    */
  def decimal6(value: Double): String =
    if (value.isNaN || value.isInfinite) "0.000000"
    else {
      BigDecimal(value)
        .setScale(DecimalPlaces, BigDecimal.RoundingMode.HALF_UP)
        .bigDecimal
        .toPlainString
    }
}

/** Pure, total, deterministic text normalisation for entity matching.
  *
  * Every function here is a total function of its arguments: `null` is read as `""`, an unknown or
  * malformed fragment is carried through unchanged rather than raising, and nothing is read from a
  * clock, a file, a random source or a mutable global. Case mapping always uses
  * [[java.util.Locale.ROOT]], so the same string yields the same bytes on every host and under
  * every JVM default locale; a Turkish or Azeri default locale cannot turn `I` into `ı` here.
  *
  * Normalisation is not cosmetic. It is the first half of every match feature: two catalogues that
  * spell one title differently must produce the same token sequence, and two different titles must
  * not become equal merely because a lossy step was applied.
  */
object TextNormalizer {

  /** The five predefined XML entities this module decodes. No other named entity is resolved. */
  private val NamedEntities: Map[String, String] =
    Map("amp" -> "&", "lt" -> "<", "gt" -> ">", "quot" -> "\"", "apos" -> "'")

  /** A tag, i.e. a `<` ... `>` pair with no nested angle bracket. */
  private val TagPattern: Pattern = Pattern.compile("<[^<>]*>")

  /** A numeric or named entity reference. Named references are resolved only through the table. */
  private val EntityPattern: Pattern =
    Pattern.compile("&(#[0-9]{1,8}|#[xX][0-9A-Fa-f]{1,6}|[A-Za-z][A-Za-z0-9]{0,31});")

  /** Characters that a TeX backslash escapes into a literal rather than an accent command. */
  private val EscapedLiteralChars: String = "&%$#_{}"

  /** Zero width space: neither whitespace nor a space character, but a word separator in practice.
    */
  private val ZeroWidthSpace: Int = 0x200b

  /** The highest code point that may appear in a well-formed string. */
  private val MaxCodePoint: Int = Character.MAX_CODE_POINT

  /** Compose and fold `text` into the canonical comparison form.
    *
    * The steps, in order, are: NFKC composition (so full-width and compatibility forms collapse
    * into their canonical spelling), replacement of every run of Unicode whitespace by one ASCII
    * space, removal of ISO control characters, trimming, and lowercasing with `Locale.ROOT`.
    *
    * Whitespace here means `Character.isWhitespace`, `Character.isSpaceChar` and U+200B, which
    * together cover the non-breaking and zero-width separators that bibliographic exports carry:
    * U+00A0, U+2007, U+202F and U+200B all become one ordinary space.
    *
    * @param text
    *   the value to fold; `null` is treated as the empty string
    * @return
    *   the folded string, never `null`
    */
  def normalise(text: String): String = {
    val source = if (text == null) "" else text
    val composed = Normalizer.normalize(source, Normalizer.Form.NFKC)
    collapseSpacesAndControls(composed).trim.toLowerCase(Locale.ROOT)
  }

  /** Remove markup while keeping the words it wrapped.
    *
    * The rules are deliberately limited and non-recursive:
    *
    *   - a `<` ... `>` pair with no nested angle bracket is deleted;
    *   - `{` and `}` are deleted and their contents kept;
    *   - a backslash command name is deleted and its braced argument kept, so `\emph{Foo}` becomes
    *     `Foo` and the accent form `\'{e}` becomes `e`;
    *   - the five XML entities `&amp;`, `&lt;`, `&gt;`, `&quot;` and `&apos;`, plus numeric `&#NN;`
    *     and `&#xHH;` references, are decoded in one pass;
    *   - an unknown named entity, a malformed reference or an invalid code point is left exactly as
    *     written.
    *
    * No document is parsed and no entity is resolved from anywhere but the literal text, so a
    * payload can never cause file access or entity expansion. Decoding happens last and only over
    * the original text, so `&amp;lt;` becomes the literal `&lt;`, never `<`: a title is not
    * unescaped twice.
    *
    * Deleting a tag without a replacement space means a tag that separated two words joins them;
    * callers that care about word boundaries run the result through [[normaliseTitle]] or
    * [[normalise]], which own whitespace handling.
    *
    * @param text
    *   the value to clean; `null` is treated as the empty string
    * @return
    *   the text with markup removed, never `null`
    */
  def stripMarkup(text: String): String = {
    val source = if (text == null) "" else text
    if (source.isEmpty) ""
    else {
      val withoutTags = TagPattern.matcher(source).replaceAll("")
      val withoutCommands = stripBackslashCommands(withoutTags)
      val withoutBraces = withoutCommands.replace("{", "").replace("}", "")
      decodeEntities(withoutBraces)
    }
  }

  /** Split `text` into word tokens without changing case.
    *
    * Characters for which `Character.isLetterOrDigit` is false separate tokens. A combining mark
    * (`NON_SPACING_MARK`, `COMBINING_SPACING_MARK` or `ENCLOSING_MARK`) is kept when it follows a
    * letter or digit, so a decomposed spelling such as `Mu` + U+0308 + `ller` stays one token and
    * an accented family name is not cut in half. A mark with no base character is a separator.
    *
    * A run of separators produces no empty token, and CJK text stays one token per run because its
    * characters are letters. Case folding is deliberately NOT applied: the caller decides whether a
    * token sequence is compared case-insensitively.
    *
    * @param text
    *   the value to tokenise; `null` or a blank string yields no tokens
    * @return
    *   the tokens in the order they occur, without empty entries
    */
  def tokens(text: String): Vector[String] = {
    val source = if (text == null) "" else text
    val out = Vector.newBuilder[String]
    val current = new java.lang.StringBuilder
    var index = 0
    while (index < source.length) {
      val codePoint = source.codePointAt(index)
      val width = Character.charCount(codePoint)
      val keep =
        Character.isLetterOrDigit(codePoint) ||
          (current.length > 0 && isCombiningMark(codePoint))
      if (keep) {
        val _ = current.appendCodePoint(codePoint)
      } else if (current.length > 0) {
        val _ = out += current.toString
        current.setLength(0)
      }
      index += width
    }
    if (current.length > 0) {
      val _ = out += current.toString
    }
    out.result()
  }

  /** Fold `raw` into the canonical form used to compare work titles.
    *
    * The value is stripped of markup, NFKC-composed, every run of punctuation is replaced by one
    * space, whitespace is collapsed, the result is lowercased with `Locale.ROOT` and trimmed. The
    * order matters: punctuation is folded only after markup is removed, so an entity such as
    * `&amp;` is decoded into `&` and then treated as a separator instead of being compared as the
    * five characters of its escape.
    *
    * @param raw
    *   the title as observed in a source record; `null` is treated as the empty string
    * @return
    *   the canonical title, never `null`
    */
  def normaliseTitle(raw: String): String = {
    val markupFree = stripMarkup(raw)
    val composed = Normalizer.normalize(markupFree, Normalizer.Form.NFKC)
    normalise(replacePunctuation(composed))
  }

  /** Tokenise the canonical form of a title.
    *
    * Tokens keep their order and their duplicates; de-duplication belongs to the caller that builds
    * a set, so this function stays a faithful transform of the input.
    *
    * @param raw
    *   the title as observed in a source record; `null` is treated as the empty string
    * @return
    *   the tokens of [[normaliseTitle]] in order
    */
  def titleTokens(raw: String): Vector[String] = tokens(normaliseTitle(raw))

  /** Jaccard similarity of two token sets.
    *
    * The value is `|intersection| / |union|`, or `0.0` when both sets are empty: two absent
    * description sets carry no evidence, so absence is not perfect agreement. A `null` argument is
    * read as the empty set.
    *
    * @param left
    *   one side of the comparison
    * @param right
    *   the other side of the comparison
    * @return
    *   a value in `[0.0, 1.0]`
    */
  def jaccard(left: Set[String], right: Set[String]): Double = {
    val leftSet = if (left == null) Set.empty[String] else left
    val rightSet = if (right == null) Set.empty[String] else right
    if (leftSet.isEmpty && rightSet.isEmpty) 0.0
    else
      leftSet.intersect(rightSet).size.toDouble / leftSet.union(rightSet).size.toDouble
  }

  /** Token Jaccard plus a prefix bonus, clamped to `[0, 1]` and rounded to six decimals.
    *
    * The bonus is added when one token sequence is a prefix of the other, which is the evidence
    * that an export truncated a title or appended a subtitle. The bonus is a parameter rather than
    * a constant so the policy owns the value. An empty side returns `0.0` before the bonus is
    * considered: a missing title is not a short one.
    *
    * `null` sides and `null` or empty tokens are treated as absent.
    *
    * @param left
    *   one token sequence
    * @param right
    *   the other token sequence
    * @param bonus
    *   the additive bonus applied on a prefix relation, typically `0.05`
    * @return
    *   the rounded similarity in `[0.0, 1.0]`
    */
  def tokenJaccardWithPrefixBonus(
      left: Vector[String],
      right: Vector[String],
      bonus: Double
  ): Double = {
    val leftTokens = usableTokens(left)
    val rightTokens = usableTokens(right)
    if (leftTokens.isEmpty || rightTokens.isEmpty) 0.0
    else {
      val base = jaccard(leftTokens.toSet, rightTokens.toSet)
      val withBonus =
        if (isPrefixOf(leftTokens, rightTokens) || isPrefixOf(rightTokens, leftTokens)) base + bonus
        else base
      NormalizationNumbers.round6(NormalizationNumbers.clamp01(withBonus))
    }
  }

  /** True when `prefix` is an element-wise prefix of `whole`, including the equal case. */
  private def isPrefixOf(prefix: Vector[String], whole: Vector[String]): Boolean =
    prefix.length <= whole.length && prefix == whole.take(prefix.length)

  /** The non-empty tokens of `tokens`, with `null` read as no tokens. */
  private def usableTokens(tokens: Vector[String]): Vector[String] =
    if (tokens == null) Vector.empty[String]
    else tokens.filter(token => token != null && token.nonEmpty)

  /** Collapse every run of whitespace into one space and drop ISO control characters. */
  private def collapseSpacesAndControls(text: String): String = {
    val out = new java.lang.StringBuilder(text.length)
    var pendingSpace = false
    var index = 0
    while (index < text.length) {
      val codePoint = text.codePointAt(index)
      val width = Character.charCount(codePoint)
      if (isSeparator(codePoint)) pendingSpace = true
      else if (!Character.isISOControl(codePoint)) {
        if (pendingSpace) {
          val _ = out.append(' ')
          pendingSpace = false
        }
        val _ = out.appendCodePoint(codePoint)
      }
      index += width
    }
    out.toString
  }

  /** True when `codePoint` separates words in a bibliographic string. */
  private def isSeparator(codePoint: Int): Boolean =
    Character.isWhitespace(codePoint) ||
      Character.isSpaceChar(codePoint) ||
      codePoint == ZeroWidthSpace

  /** True when `codePoint` is a combining mark that belongs to the preceding character. */
  private def isCombiningMark(codePoint: Int): Boolean = {
    val kind = Character.getType(codePoint)
    kind == Character.NON_SPACING_MARK.toInt ||
    kind == Character.COMBINING_SPACING_MARK.toInt ||
    kind == Character.ENCLOSING_MARK.toInt
  }

  /** True when `codePoint` is one of the Unicode punctuation categories. */
  private def isPunctuation(codePoint: Int): Boolean = {
    val kind = Character.getType(codePoint)
    kind == Character.CONNECTOR_PUNCTUATION.toInt ||
    kind == Character.DASH_PUNCTUATION.toInt ||
    kind == Character.START_PUNCTUATION.toInt ||
    kind == Character.END_PUNCTUATION.toInt ||
    kind == Character.INITIAL_QUOTE_PUNCTUATION.toInt ||
    kind == Character.FINAL_QUOTE_PUNCTUATION.toInt ||
    kind == Character.OTHER_PUNCTUATION.toInt
  }

  /** Replace every punctuation code point with one space, keeping everything else verbatim. */
  private def replacePunctuation(text: String): String = {
    val out = new java.lang.StringBuilder(text.length)
    var index = 0
    while (index < text.length) {
      val codePoint = text.codePointAt(index)
      if (isPunctuation(codePoint)) {
        val _ = out.append(' ')
      } else {
        val _ = out.appendCodePoint(codePoint)
      }
      index += Character.charCount(codePoint)
    }
    out.toString
  }

  /** Delete TeX backslash commands while keeping their argument text. */
  private def stripBackslashCommands(text: String): String = {
    val out = new java.lang.StringBuilder(text.length)
    var index = 0
    while (index < text.length) {
      val ch = text.charAt(index)
      if (ch != '\\') {
        val _ = out.append(ch)
        index += 1
      } else if (index + 1 >= text.length) {
        index += 1
      } else {
        val next = text.charAt(index + 1)
        if (Character.isLetter(next)) {
          index += 2
          while (index < text.length && Character.isLetter(text.charAt(index))) index += 1
          if (index < text.length && text.charAt(index) == '*') index += 1
        } else if (Character.isWhitespace(next)) {
          index += 1
        } else if (EscapedLiteralChars.indexOf(next.toInt) >= 0) {
          val _ = out.append(next)
          index += 2
        } else {
          index += 2
        }
      }
    }
    out.toString
  }

  /** Decode XML entity references in exactly one pass over `text`. */
  private def decodeEntities(text: String): String = {
    val matcher = EntityPattern.matcher(text)
    val out = new java.lang.StringBuffer(text.length)
    while (matcher.find()) {
      val replacement = decodeEntity(matcher.group(1)) match {
        case Some(decoded) => decoded
        case None => matcher.group(0)
      }
      val _ = matcher.appendReplacement(out, Matcher.quoteReplacement(replacement))
    }
    matcher.appendTail(out)
    out.toString
  }

  /** Decode one entity body, or `None` when it is not one of the supported references. */
  private def decodeEntity(body: String): Option[String] =
    if (body.startsWith("#")) decodeNumericEntity(body)
    else NamedEntities.get(body)

  /** Decode `#NN` or `#xHH` into the single character it denotes. */
  private def decodeNumericEntity(body: String): Option[String] = {
    val hexadecimal =
      body.length > 1 && (body.charAt(1) == 'x' || body.charAt(1) == 'X')
    val digits = if (hexadecimal) body.substring(2) else body.substring(1)
    val radix = if (hexadecimal) 16 else 10
    parseCodePoint(digits, radix) match {
      case Some(codePoint) if isScalarValue(codePoint) =>
        Some(new String(Character.toChars(codePoint)))
      case _ => None
    }
  }

  /** Parse an ASCII digit run without relying on exception-based control flow. */
  private def parseCodePoint(digits: String, radix: Int): Option[Int] = {
    var value = 0
    var index = 0
    var valid = digits.nonEmpty
    while (valid && index < digits.length) {
      val digit = Character.digit(digits.charAt(index), radix)
      if (digit < 0) valid = false
      else {
        value = value * radix + digit
        if (value > MaxCodePoint) valid = false
      }
      index += 1
    }
    if (valid) Some(value) else None
  }

  /** True when `codePoint` is a legal Unicode scalar value (not a surrogate half). */
  private def isScalarValue(codePoint: Int): Boolean =
    Character.isValidCodePoint(codePoint) && (codePoint < 0xd800 || codePoint > 0xdfff)
}
