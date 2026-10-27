package dev.scholarchain.tests.hadoop

import java.util.Locale

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer

// Adversarial Unicode for names and identifiers.
//
// The law under test is that normalisation is deterministic and independent of
// the host default locale: the same code points always produce the same
// normalised form, on every machine. `original` is always preserved verbatim so
// display never loses information.
class AdversarialUnicodeSpec extends munit.FunSuite {

  test("NFC and NFD spellings of one name normalise identically") {
    val composed = "Jos\u00e9 N\u00fa\u00f1ez"
    val decomposed = "Jose\u0301 Nu\u0301n\u0303ez"
    assert(composed != decomposed, "the two fixtures must differ as code points")
    val nfc = NameNormalizer.normalize(composed)
    val nfd = NameNormalizer.normalize(decomposed)
    assertEquals(nfc.normalized, "jose nunez")
    assertEquals(nfd.normalized, "jose nunez")
    assertEquals(nfc.tokens, nfd.tokens)
    assertEquals(nfc.initials, nfd.initials)
    assertEquals(nfc.original, composed)
    assertEquals(nfd.original, decomposed)
  }

  test("combining diacritics are folded away and the original keeps them") {
    val raw = "Jose\u0301 Nu\u0301n\u0303ez"
    val normalised = NameNormalizer.normalize(raw)
    assertEquals(normalised.normalized, "jose nunez")
    assert(normalised.original.contains("\u0301"), normalised.original)
    assertEquals(normalised.tokens, Vector("jose", "nunez"))
    assertEquals(normalised.initials, "jn")
  }

  test("CJK text stays one token and keeps its first code point as the initial") {
    val normalised = NameNormalizer.normalize("\u738b\u5c0f\u660e")
    assertEquals(normalised.normalized, "\u738b\u5c0f\u660e")
    assertEquals(normalised.tokens, Vector("\u738b\u5c0f\u660e"))
    assertEquals(normalised.initials, "\u738b")
    assertEquals(normalised.original, "\u738b\u5c0f\u660e")
  }

  test("emoji are removed from the normalised form but kept in the original") {
    val raw = "Ada \ud83d\udc69\u200d\ud83d\udcbb Lovelace"
    val normalised = NameNormalizer.normalize(raw)
    assertEquals(normalised.normalized, "ada lovelace")
    assertEquals(normalised.tokens, Vector("ada", "lovelace"))
    assertEquals(normalised.initials, "al")
    assert(normalised.original.contains("\ud83d\udc69"), normalised.original)
  }

  test("zero-width joiner and zero-width non-joiner do not split or merge tokens") {
    // U+200D joins and U+200C prevents a join; both are format code points and
    // are dropped, so the three letters become one token.
    val normalised = NameNormalizer.normalize("A\u200dB\u200cC")
    assertEquals(normalised.normalized, "abc")
    assertEquals(normalised.tokens, Vector("abc"))
    assertEquals(normalised.initials, "a")
  }

  test("right-to-left text keeps its letters and its token order") {
    val raw = "\u0645\u062d\u0645\u062f \u0639\u0628\u062f \u0627\u0644\u0644\u0647"
    val normalised = NameNormalizer.normalize(raw)
    assertEquals(normalised.normalized, raw)
    assertEquals(normalised.tokens.size, 3)
    assertEquals(normalised.initials, "\u0645\u0639\u0627")
    // Determinism: a second call yields the identical record.
    assertEquals(NameNormalizer.normalize(raw), normalised)
  }

  test("all-uppercase and all-lowercase spellings agree") {
    val upper = NameNormalizer.normalize("ALICE SMITH")
    val lower = NameNormalizer.normalize("alice smith")
    assertEquals(upper.normalized, lower.normalized)
    assertEquals(upper.initials, lower.initials)
    assertEquals(upper.normalized, "alice smith")
    assertEquals(upper.initials, "as")
  }

  test("a punctuation-only name normalises to the empty string, not to a token") {
    val normalised = NameNormalizer.normalize("!!! ??? ---")
    assertEquals(normalised.normalized, "")
    assertEquals(normalised.tokens, Vector.empty)
    assertEquals(normalised.initials, "")
    assertEquals(normalised.original, "!!! ??? ---")
    assertEquals(NameNormalizer.normalizeName("!!! ??? ---"), "")
  }

  test("a null name is treated as the empty string and never throws") {
    val normalised = NameNormalizer.normalize(null)
    assertEquals(normalised.original, "")
    assertEquals(normalised.normalized, "")
    assertEquals(normalised.tokens, Vector.empty)
    assertEquals(normalised.initials, "")
  }

  test("normalisation is independent of the host default locale") {
    val inputs = Vector("\u0130STANBUL", "I", "ALICE SMITH", "Jos\u00e9")
    val baseline = inputs.map(NameNormalizer.normalizeName)
    val previous = Locale.getDefault
    try {
      // Turkish is the classic trap: its default-locale lower-casing maps "I"
      // to a dotless "\u0131" and "\u0130" to "i". Locale.ROOT must be used.
      Locale.setDefault(Locale.forLanguageTag("tr-TR"))
      val turkish = inputs.map(NameNormalizer.normalizeName)
      assertEquals(turkish, baseline)
      assertEquals(turkish.head, "istanbul")
      assertEquals(turkish(1), "i")
    } finally {
      Locale.setDefault(previous)
    }
    assertEquals(inputs.map(NameNormalizer.normalizeName), baseline)
  }

  test("identifier normalisation rejects non-ASCII where the shape is ASCII-only") {
    assertEquals(
      AdversarialFixtures.code(IdentifierNormalizer.orcid("0000-0002-1825-00\u00e97")),
      Some(ReasonCodes.IdentifierInvalidOrcid)
    )
    assertEquals(
      AdversarialFixtures.code(IdentifierNormalizer.orcid("0000-0002-1825-009x")),
      Some(ReasonCodes.IdentifierInvalidOrcid)
    )
    // Full-width digits are not ASCII digits, so an OpenAlex id may not carry
    // them: a lookalike must not silently become a valid identifier.
    assertEquals(
      AdversarialFixtures.code(IdentifierNormalizer.openAlex("openalex:W\uff11\uff12\uff13")),
      Some(ReasonCodes.IdentifierInvalidOpenAlex)
    )
  }

  test("a non-ASCII DOI suffix is preserved and lower-cased, not stripped") {
    val normalised = IdentifierNormalizer.doi("10.1000/\u00dcber")
    assertEquals(AdversarialFixtures.code(normalised), None)
    assertEquals(normalised.toOption.map(_.scheme), Some("doi"))
    assertEquals(normalised.toOption.map(_.value), Some("10.1000/\u00fcber"))
    assertEquals(normalised.toOption.map(_.key), Some("doi:10.1000/\u00fcber"))
  }
}
