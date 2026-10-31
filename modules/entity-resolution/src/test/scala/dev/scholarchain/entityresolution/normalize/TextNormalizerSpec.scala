package dev.scholarchain.entityresolution.normalize

/** Behavioural specification for [[TextNormalizer]] and [[NormalizationNumbers]].
  *
  * Every expected value is a literal, so a change in a normalisation rule fails a test instead of
  * silently changing stored evidence. The Unicode cases use explicit escapes where a precomposed
  * and a decomposed spelling must be distinguished, because both look identical in an editor.
  */
class TextNormalizerSpec extends munit.FunSuite {

  private val NoBreakSpace = '\u00A0'

  test("normalise composes compatibility forms with NFKC and lowercases with Locale.ROOT") {
    assertEquals(TextNormalizer.normalise("Ｊｏｓé"), "josé")
    assertEquals(TextNormalizer.normalise("Mu\u0308ller"), "müller")
    assertEquals(TextNormalizer.normalise("TITLE I"), "title i")
  }

  test("normalise replaces every run of Unicode whitespace with one space") {
    assertEquals(TextNormalizer.normalise("Eve" + NoBreakSpace + "Jensen"), "eve jensen")
    assertEquals(TextNormalizer.normalise("a\u2007b\u202Fc\u200Bd"), "a b c d")
    assertEquals(
      TextNormalizer.normalise("  multiple   spaces \t and" + NoBreakSpace + "nbsp  "),
      "multiple spaces and nbsp"
    )
  }

  test("normalise strips ISO control characters") {
    assertEquals(TextNormalizer.normalise("a\u0007b\u0000c"), "abc")
    assertEquals(TextNormalizer.normalise(" \u0000 "), "")
  }

  test("normalise treats null and blank input as empty") {
    assertEquals(TextNormalizer.normalise(null), "")
    assertEquals(TextNormalizer.normalise(""), "")
    assertEquals(TextNormalizer.normalise("   "), "")
  }

  test("stripMarkup removes tags and keeps the text they wrapped") {
    assertEquals(
      TextNormalizer.stripMarkup("<i>Attention</i> Is All You Need"),
      "Attention Is All You Need"
    )
    assertEquals(TextNormalizer.stripMarkup("plain text"), "plain text")
    assertEquals(TextNormalizer.stripMarkup(null), "")
  }

  test("stripMarkup removes TeX braces and command prefixes but keeps argument text") {
    assertEquals(TextNormalizer.stripMarkup("\\emph{Foo}"), "Foo")
    assertEquals(TextNormalizer.stripMarkup("Ren\\'{e} Descartes"), "Rene Descartes")
    assertEquals(TextNormalizer.stripMarkup("\\textbf{The} {Origin}"), "The Origin")
  }

  test("stripMarkup decodes the five XML entities and numeric references exactly once") {
    assertEquals(
      TextNormalizer.stripMarkup("Science &amp; Society &lt;3&gt; &quot;Q&quot; &apos;A&apos;"),
      "Science & Society <3> \"Q\" 'A'"
    )
    assertEquals(TextNormalizer.stripMarkup("&#65;&#x42;&#67;"), "ABC")
    assertEquals(TextNormalizer.stripMarkup("&amp;lt;"), "&lt;")
    assertEquals(TextNormalizer.stripMarkup("&unknown; &#xZZ;"), "&unknown; &#xZZ;")
  }

  test("normaliseTitle folds markup, punctuation, whitespace and case") {
    assertEquals(
      TextNormalizer.normaliseTitle("<i>The Origin of Species</i>: A Facsimile!"),
      "the origin of species a facsimile"
    )
    assertEquals(
      TextNormalizer.normaliseTitle("  Multiple\tspaces" + NoBreakSpace + "here "),
      "multiple spaces here"
    )
    assertEquals(TextNormalizer.normaliseTitle(null), "")
  }

  test("tokens splits on non-word characters and preserves case") {
    assertEquals(TextNormalizer.tokens("Hello, world!"), Vector("Hello", "world"))
    assertEquals(TextNormalizer.tokens("a--b"), Vector("a", "b"))
    assertEquals(TextNormalizer.tokens(" ,; "), Vector.empty[String])
    assertEquals(TextNormalizer.tokens(""), Vector.empty[String])
    assertEquals(TextNormalizer.tokens(null), Vector.empty[String])
  }

  test("tokens keeps combining marks attached to their base character") {
    assertEquals(TextNormalizer.tokens("Mu\u0308ller"), Vector("Mu\u0308ller"))
    assertEquals(TextNormalizer.tokens("e\u0301lan"), Vector("e\u0301lan"))
  }

  test("tokens treats a CJK run as one token per run") {
    assertEquals(TextNormalizer.tokens("张伟 is 张伟"), Vector("张伟", "is", "张伟"))
  }

  test("titleTokens returns the tokens of the canonical title") {
    assertEquals(
      TextNormalizer.titleTokens("<i>The Origin</i> of Species"),
      Vector("the", "origin", "of", "species")
    )
  }

  test("jaccard returns 0.0 for two empty sets and 1.0 for equal sets") {
    assertEqualsDouble(TextNormalizer.jaccard(Set.empty[String], Set.empty[String]), 0.0, 0.0)
    assertEqualsDouble(TextNormalizer.jaccard(Set("a"), Set("a")), 1.0, 0.0)
    assertEqualsDouble(TextNormalizer.jaccard(null, Set("a")), 0.0, 0.0)
  }

  test("jaccard is the intersection over the union") {
    assertEqualsDouble(TextNormalizer.jaccard(Set("a", "b"), Set("b", "c")), 1.0 / 3.0, 0.0)
    assertEqualsDouble(TextNormalizer.jaccard(Set("a", "b"), Set.empty[String]), 0.0, 0.0)
  }

  test("tokenJaccardWithPrefixBonus adds the bonus when one side is a prefix") {
    assertEqualsDouble(
      TextNormalizer.tokenJaccardWithPrefixBonus(
        Vector("attention", "is", "all"),
        Vector("attention", "is", "all", "you", "need"),
        0.05
      ),
      0.65,
      0.0
    )
    assertEqualsDouble(
      TextNormalizer.tokenJaccardWithPrefixBonus(Vector("a", "b"), Vector("b", "c"), 0.05),
      0.333333,
      0.0
    )
  }

  test("tokenJaccardWithPrefixBonus clamps to the unit interval") {
    assertEqualsDouble(
      TextNormalizer.tokenJaccardWithPrefixBonus(Vector("a"), Vector("a"), 0.5),
      1.0,
      0.0
    )
  }

  test("tokenJaccardWithPrefixBonus never rewards an empty side") {
    assertEqualsDouble(
      TextNormalizer.tokenJaccardWithPrefixBonus(Vector.empty[String], Vector("a"), 0.05),
      0.0,
      0.0
    )
    assertEqualsDouble(
      TextNormalizer.tokenJaccardWithPrefixBonus(null, Vector("a"), 0.05),
      0.0,
      0.0
    )
  }

  test("round6 is deterministic and idempotent") {
    assertEqualsDouble(NormalizationNumbers.round6(2.0 / 3.0), 0.666667, 0.0)
    assertEqualsDouble(NormalizationNumbers.round6(1.0 / 7.0), 0.142857, 0.0)
    assertEqualsDouble(NormalizationNumbers.round6(1.0), 1.0, 0.0)
    assertEqualsDouble(
      NormalizationNumbers.round6(NormalizationNumbers.round6(1.0 / 7.0)),
      NormalizationNumbers.round6(1.0 / 7.0),
      0.0
    )
    assert(NormalizationNumbers.round6(Double.NaN).isNaN)
  }

  test("clamp01 clamps the interval and maps NaN to zero") {
    assertEqualsDouble(NormalizationNumbers.clamp01(-1.0), 0.0, 0.0)
    assertEqualsDouble(NormalizationNumbers.clamp01(0.25), 0.25, 0.0)
    assertEqualsDouble(NormalizationNumbers.clamp01(2.0), 1.0, 0.0)
    assertEqualsDouble(NormalizationNumbers.clamp01(Double.NaN), 0.0, 0.0)
    assertEqualsDouble(NormalizationNumbers.clamp01(Double.PositiveInfinity), 1.0, 0.0)
  }
}
