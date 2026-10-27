package dev.scholarchain.hadoop.ids

class NameNormalizerSpec extends munit.FunSuite {

  // --- Unicode composition ------------------------------------------------

  test("NFKC and NFD spellings of the same name are equivalent") {
    val composed = "Jos\u00e9 \u00c1lvarez"
    val decomposed = "Jose\u0301 A\u0301lvarez"
    assertNotEquals(composed, decomposed)
    assertEquals(NameNormalizer.normalizeName(composed), "jose alvarez")
    assertEquals(NameNormalizer.normalizeName(decomposed), "jose alvarez")
    assertEquals(
      NameNormalizer.normalize(composed).normalized,
      NameNormalizer.normalize(decomposed).normalized
    )
  }

  test("NFKC folds compatibility forms such as full-width letters and ideographic space") {
    assertEquals(
      NameNormalizer.normalizeName(
        "\uff21\uff2c\uff29\uff23\uff25\u3000\uff33\uff2d\uff29\uff34\uff28"
      ),
      "alice smith"
    )
  }

  test("diacritics are folded, letters that do not decompose are preserved") {
    assertEquals(NameNormalizer.normalizeName("Jos\u00e9 \u00c1lvarez"), "jose alvarez")
    assertEquals(NameNormalizer.normalizeName("S\u00f8ren Kierkegaard"), "s\u00f8ren kierkegaard")
    assertEquals(NameNormalizer.normalizeName("Nguy\u1ec5n V\u0103n An"), "nguyen van an")
  }

  // --- Scripts and symbols ------------------------------------------------

  test("CJK text stays one token and its initial is its first character") {
    val normalized = NameNormalizer.normalize("\u738b\u5c0f\u660e")
    assertEquals(normalized.normalized, "\u738b\u5c0f\u660e")
    assertEquals(normalized.tokens, Vector("\u738b\u5c0f\u660e"))
    assertEquals(normalized.initials, "\u738b")
    assertEquals(NameNormalizer.initials("\u674e \u5c0f\u9f99"), "\u674e\u5c0f")
  }

  test("emoji and symbols disappear from the normalised form but stay in original") {
    val normalized = NameNormalizer.normalize("Alice \ud83d\ude00 Smith")
    assertEquals(normalized.normalized, "alice smith")
    assertEquals(normalized.original, "Alice \ud83d\ude00 Smith")
    assertEquals(NameNormalizer.normalizeName("Alice\u2605Smith"), "alice smith")
  }

  test("the zero-width joiner is a format character and is removed, not spaced") {
    assertEquals(NameNormalizer.normalizeName("Alice\u200dSmith"), "alicesmith")
    assertEquals(NameNormalizer.normalizeName("Alice\u200cSmith"), "alicesmith")
    assertEquals(NameNormalizer.normalizeName("Alice\u200eSmith"), "alicesmith")
  }

  // --- Case and locale independence ---------------------------------------

  test("upper case folds to lower case with Locale.ROOT") {
    assertEquals(NameNormalizer.normalizeName("ALICE SMITH"), "alice smith")
    assertEquals(NameNormalizer.normalizeName("Alice Smith"), "alice smith")
  }

  test("the dotted capital I folds to i under Locale.ROOT, not to a dotless i") {
    assertEquals(NameNormalizer.normalizeName("\u0130STANBUL"), "istanbul")
    assertEquals(NameNormalizer.normalizeName("TITLE I"), "title i")
    assertEquals(NameNormalizer.normalizeName("I"), "i")
  }

  // --- Punctuation, whitespace, initials ----------------------------------

  test("punctuation and whitespace runs collapse to single ASCII spaces") {
    assertEquals(NameNormalizer.normalizeName("  Alice   O'Smith--Jones  "), "alice o smith jones")
    assertEquals(NameNormalizer.normalizeName("Smith, Alice B."), "smith alice b")
    assertEquals(NameNormalizer.normalizeName("a  b"), "a b")
  }

  test("control characters are removed, not treated as separators") {
    assertEquals(NameNormalizer.normalizeName("a\tb"), "ab")
    assertEquals(NameNormalizer.normalizeName("Smith,\tAlice\nB."), "smith aliceb")
  }

  test("initials are the first code point of every token") {
    val normalized = NameNormalizer.normalize("Alice B. Smith")
    assertEquals(normalized.tokens, Vector("alice", "b", "smith"))
    assertEquals(normalized.initials, "abs")
    assertEquals(NameNormalizer.initials("Alan M. Turing 3rd"), "amt3")
  }

  test("digits are letters-or-digits and survive normalisation") {
    assertEquals(NameNormalizer.normalizeName("Alan M. Turing 3rd"), "alan m turing 3rd")
  }

  // --- Totality -----------------------------------------------------------

  test("null is the empty string and never throws") {
    val normalized = NameNormalizer.normalize(null.asInstanceOf[String])
    assertEquals(normalized.original, "")
    assertEquals(normalized.normalized, "")
    assertEquals(normalized.tokens, Vector.empty[String])
    assertEquals(normalized.initials, "")
    assertEquals(NameNormalizer.normalizeName(null.asInstanceOf[String]), "")
  }

  test("a name with no letters or digits normalises to the empty string") {
    assertEquals(NameNormalizer.normalizeName("!!!"), "")
    assertEquals(NameNormalizer.initials("!!!"), "")
  }

  // --- Titles -------------------------------------------------------------

  test("titles fold with the same rule and keep articles") {
    assertEquals(
      NameNormalizer.normalizeTitle("PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT"),
      "protein measurement with the folin phenol reagent"
    )
    assertEquals(
      NameNormalizer.normalizeTitle("Protein measurement with the Folin phenol reagent"),
      "protein measurement with the folin phenol reagent"
    )
    assertEquals(NameNormalizer.normalizeTitle("  A  Study, of Things  "), "a study of things")
    assertEquals(NameNormalizer.normalizeTitle(null.asInstanceOf[String]), "")
  }
}
