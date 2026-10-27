package dev.scholarchain.hadoop.ids

import java.text.Normalizer
import java.util.Locale

/** Deterministic, locale-independent name and title normalisation.
  *
  * The pipeline is, in this exact order:
  *
  *   1. Unicode NFKC compatibility composition;
  *   2. lower-casing with `Locale.ROOT` (never the host default locale);
  *   3. removal of format and control code points (this removes the zero-width joiner U+200D, the
  *      zero-width non-joiner U+200C and the bidi control characters LRM/RLM/ALM);
  *   4. canonical decomposition (NFD) and removal of every non-spacing mark, which folds Latin
  *      diacritics (`José` -> `jose`);
  *   5. canonical composition (NFC);
  *   6. every code point that is not a letter or a digit becomes one ASCII space;
  *   7. runs of spaces are collapsed and the result is trimmed.
  *
  * Consequences that are deliberate and must not surprise a caller:
  *
  *   - Emoji and other symbols are not letters, so they become spaces and disappear from the
  *     normalised form. They remain untouched in `original`.
  *   - Step 4 removes every combining mark, not only Latin ones. Indic vowel signs are therefore
  *     lost in the normalised form. That is acceptable for blocking and matching, never for
  *     display: always keep and show `original`.
  *   - CJK text has no inter-word spaces, so a CJK name is one token and its initial is its first
  *     character.
  *
  * The functions are total: `null` is treated as the empty string and never throws.
  */
object NameNormalizer {

  /** A name and its deterministic normalised projection.
    *
    * @param original
    *   the input exactly as supplied (`""` for a null input)
    * @param normalized
    *   lower-case, diacritic-folded, space-separated token string
    * @param tokens
    *   the whitespace-separated tokens of `normalized`
    * @param initials
    *   the first code point of every token, concatenated in token order
    */
  final case class NormalizedName(
      original: String,
      normalized: String,
      tokens: Vector[String],
      initials: String
  )

  /** Normalise a personal or corporate name. */
  def normalize(raw: String): NormalizedName = {
    val original = if (raw == null) "" else raw
    val normalized = collapse(original)
    val tokens =
      if (normalized.isEmpty) Vector.empty[String] else normalized.split(' ').toVector
    val initials = tokens.map(token => new String(Character.toChars(token.codePointAt(0)))).mkString
    NormalizedName(original, normalized, tokens, initials)
  }

  /** The normalised name string alone. */
  def normalizeName(raw: String): String = normalize(raw).normalized

  /** The initial string alone. */
  def initials(raw: String): String = normalize(raw).initials

  /** Normalise a bibliographic title with the same pipeline.
    *
    * Titles use the identical fold-and-collapse rule, so `"PROTEIN MEASUREMENT WITH THE FOLIN
    * PHENOL REAGENT"` and `"Protein measurement with the Folin phenol reagent"` both normalise to
    * `"protein measurement with the folin phenol reagent"`. Articles such as `the` are kept: an
    * article-stripping rule is a matching policy, not a normalisation rule, and belongs to the
    * entity-resolution owner.
    */
  def normalizeTitle(raw: String): String = collapse(raw)

  private def collapse(raw: String): String = {
    val base = if (raw == null) "" else raw
    val composed = Normalizer.normalize(base, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
    val withoutFormat = new java.lang.StringBuilder(composed.length)
    var index = 0
    while (index < composed.length) {
      val codePoint = composed.codePointAt(index)
      val category = Character.getType(codePoint)
      if (category != Character.FORMAT && category != Character.CONTROL) {
        withoutFormat.appendCodePoint(codePoint): Unit
      }
      index += Character.charCount(codePoint)
    }
    val decomposed = Normalizer.normalize(withoutFormat.toString, Normalizer.Form.NFD)
    val withoutMarks = new java.lang.StringBuilder(decomposed.length)
    var markIndex = 0
    while (markIndex < decomposed.length) {
      val codePoint = decomposed.codePointAt(markIndex)
      if (Character.getType(codePoint) != Character.NON_SPACING_MARK) {
        withoutMarks.appendCodePoint(codePoint): Unit
      }
      markIndex += Character.charCount(codePoint)
    }
    val recomposed = Normalizer.normalize(withoutMarks.toString, Normalizer.Form.NFC)
    val spaced = new java.lang.StringBuilder(recomposed.length)
    var spacedIndex = 0
    while (spacedIndex < recomposed.length) {
      val codePoint = recomposed.codePointAt(spacedIndex)
      if (Character.isLetter(codePoint) || Character.isDigit(codePoint)) {
        spaced.appendCodePoint(codePoint): Unit
      } else {
        spaced.append(' '): Unit
      }
      spacedIndex += Character.charCount(codePoint)
    }
    spaced.toString.trim.split(' ').filter(_.nonEmpty).mkString(" ")
  }
}
