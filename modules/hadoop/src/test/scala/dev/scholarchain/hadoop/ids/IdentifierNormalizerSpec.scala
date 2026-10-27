package dev.scholarchain.hadoop.ids

import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason

class IdentifierNormalizerSpec extends munit.FunSuite {

  private type Normalized = IdentifierNormalizer.NormalizedIdentifier

  private def code(result: Either[RejectReason, Normalized]): String =
    result.left.toOption.map(_.code).getOrElse("ACCEPTED")

  private def key(result: Either[RejectReason, Normalized]): String =
    result.toOption.map(_.key).getOrElse("REJECTED")

  private def rejection(result: Either[RejectReason, Normalized]): RejectReason =
    result.left.toOption.getOrElse(fail("expected a reject, got " + result.toString))

  // --- DOI ----------------------------------------------------------------

  test("DOI strips every documented resolver prefix and folds case") {
    val expected = "doi:10.1016/s0021-9258(19)52451-6"
    val raw = "10.1016/S0021-9258(19)52451-6"
    val prefixed = Vector(
      raw,
      "https://doi.org/" + raw,
      "http://doi.org/" + raw,
      "https://dx.doi.org/" + raw,
      "http://dx.doi.org/" + raw,
      "doi:" + raw,
      "  HTTPS://DOI.ORG/" + raw + "  "
    )
    prefixed.foreach { value =>
      assertEquals(key(IdentifierNormalizer.doi(value)), expected, "input: " + value)
    }
    assertEquals(IdentifierNormalizer.doi(raw).toOption.get.scheme, IdentifierScheme.Doi)
  }

  test("DOI keeps the suffix verbatim apart from case") {
    assertEquals(
      key(IdentifierNormalizer.doi("https://doi.org/10.1016/S0021-9258(19)52451-6")),
      "doi:10.1016/s0021-9258(19)52451-6"
    )
    assertEquals(key(IdentifierNormalizer.doi("10.1000/a+b")), "doi:10.1000/a+b")
  }

  test("DOI percent-decodes exactly once") {
    assertEquals(key(IdentifierNormalizer.doi("10.1000%2FABC")), "doi:10.1000/abc")
    assertEquals(
      key(IdentifierNormalizer.doi("https://doi.org/10.1000%2FABC")),
      "doi:10.1000/abc"
    )
  }

  test("DOI rejects invalid shapes") {
    val invalid = Vector(
      "10.1000/",
      "10/abc",
      "not-a-doi",
      "https://doi.org/",
      "10.1000/abc def",
      "10.1000/abc%ZZ"
    )
    invalid.foreach { value =>
      assertEquals(code(IdentifierNormalizer.doi(value)), ReasonCodes.IdentifierInvalidDoi)
    }
  }

  // --- arXiv --------------------------------------------------------------

  test("arXiv drops the version suffix and every documented prefix") {
    assertEquals(key(IdentifierNormalizer.arxiv("arXiv:2101.00001v3")), "arxiv:2101.00001")
    assertEquals(key(IdentifierNormalizer.arxiv("arxiv:2101.00001")), "arxiv:2101.00001")
    assertEquals(
      key(IdentifierNormalizer.arxiv("https://arxiv.org/abs/2101.00001")),
      "arxiv:2101.00001"
    )
    assertEquals(
      key(IdentifierNormalizer.arxiv("http://arxiv.org/pdf/2101.00001v2.pdf")),
      "arxiv:2101.00001"
    )
    assertEquals(key(IdentifierNormalizer.arxiv("ARXIV:2101.00001V4")), "arxiv:2101.00001")
    assertEquals(
      IdentifierNormalizer.arxiv("2101.00001").toOption.get.scheme,
      IdentifierScheme.Arxiv
    )
  }

  test("arXiv accepts the old archive form") {
    assertEquals(key(IdentifierNormalizer.arxiv("hep-th/9901001v2")), "arxiv:hep-th/9901001")
    assertEquals(key(IdentifierNormalizer.arxiv("arxiv:0710.1234")), "arxiv:0710.1234")
  }

  test("arXiv rejects invalid shapes") {
    val invalid = Vector("arxiv:not-an-id", "arxiv:1234.567", "2101.00001x", "hep-th/99010")
    invalid.foreach { value =>
      assertEquals(code(IdentifierNormalizer.arxiv(value)), ReasonCodes.IdentifierInvalidArxiv)
    }
  }

  // --- ORCID --------------------------------------------------------------

  test("ORCID strips prefixes and preserves the canonical upper-case check digit") {
    val expected = "orcid:0000-0002-6814-660X"
    val prefixed = Vector(
      "0000-0002-6814-660X",
      "https://orcid.org/0000-0002-6814-660X",
      "http://orcid.org/0000-0002-6814-660X",
      "orcid.org/0000-0002-6814-660X",
      "orcid:0000-0002-6814-660X",
      "https://orcid.org/0000-0002-6814-660X/"
    )
    prefixed.foreach { value =>
      assertEquals(key(IdentifierNormalizer.orcid(value)), expected, "input: " + value)
    }
    assertEquals(
      IdentifierNormalizer.orcid(expected).toOption.get.scheme,
      IdentifierScheme.Orcid
    )
  }

  test("ORCID rejects a lower-case x and a short shape") {
    assertEquals(
      code(IdentifierNormalizer.orcid("0000-0002-6814-660x")),
      ReasonCodes.IdentifierInvalidOrcid
    )
    assertEquals(
      code(IdentifierNormalizer.orcid("0000-0002-6814-660")),
      ReasonCodes.IdentifierInvalidOrcid
    )
    assertEquals(code(IdentifierNormalizer.orcid("orcid:")), ReasonCodes.IdentifierInvalidOrcid)
  }

  // --- OpenAlex -----------------------------------------------------------

  test("OpenAlex strips prefixes and upper-cases only the class letter") {
    assertEquals(
      key(IdentifierNormalizer.openAlex("https://openalex.org/W1775749144")),
      "openalex:W1775749144"
    )
    assertEquals(
      key(IdentifierNormalizer.openAlex("http://openalex.org/W1775749144")),
      "openalex:W1775749144"
    )
    assertEquals(key(IdentifierNormalizer.openAlex("w1775749144")), "openalex:W1775749144")
    assertEquals(key(IdentifierNormalizer.openAlex("openalex:a5110258031")), "openalex:A5110258031")
    assertEquals(
      key(IdentifierNormalizer.openAlex("openalex.org/I204465549/")),
      "openalex:I204465549"
    )
  }

  test("OpenAlex rejects an unknown class letter") {
    assertEquals(
      code(IdentifierNormalizer.openAlex("openalex:X123")),
      ReasonCodes.IdentifierInvalidOpenAlex
    )
    assertEquals(
      code(IdentifierNormalizer.openAlex("openalex:W")),
      ReasonCodes.IdentifierInvalidOpenAlex
    )
  }

  // --- PMID ---------------------------------------------------------------

  test("PMID strips prefixes and keeps 1-9 digits") {
    assertEquals(key(IdentifierNormalizer.pmid("pmid:12345678")), "pmid:12345678")
    assertEquals(
      key(IdentifierNormalizer.pmid("https://pubmed.ncbi.nlm.nih.gov/26599228/")),
      "pmid:26599228"
    )
    assertEquals(key(IdentifierNormalizer.pmid("7")), "pmid:7")
    assertEquals(IdentifierNormalizer.pmid("7").toOption.get.scheme, IdentifierScheme.Pmid)
  }

  test("PMID rejects ten digits and non-digits") {
    assertEquals(
      code(IdentifierNormalizer.pmid("pmid:0123456789")),
      ReasonCodes.IdentifierInvalidPmid
    )
    assertEquals(code(IdentifierNormalizer.pmid("pmid:abc")), ReasonCodes.IdentifierInvalidPmid)
  }

  // --- OMID ---------------------------------------------------------------

  test("OMID keeps its class prefix and never collides with a DOI or OpenAlex id") {
    val omid = IdentifierNormalizer.omid("omid:br/062082992").toOption.get
    assertEquals(omid.scheme, IdentifierScheme.Omid)
    assertEquals(omid.value, "br/062082992")
    assertEquals(omid.key, "omid:br/062082992")
    assertEquals(key(IdentifierNormalizer.omid("  omid:ra/0610116009  ")), "omid:ra/0610116009")
    assertNotEquals(omid.key, key(IdentifierNormalizer.openAlex("W62082992")))
  }

  test("OMID rejects an unknown class and a missing prefix") {
    assertEquals(code(IdentifierNormalizer.omid("omid:xx/1")), ReasonCodes.IdentifierInvalidOmid)
    assertEquals(code(IdentifierNormalizer.omid("br/062082992")), ReasonCodes.IdentifierInvalidOmid)
  }

  // --- Scheme detection ---------------------------------------------------

  test("any detects every supported scheme") {
    assertEquals(key(IdentifierNormalizer.any("doi:10.1000/xyz")), "doi:10.1000/xyz")
    assertEquals(key(IdentifierNormalizer.any("10.1000/xyz")), "doi:10.1000/xyz")
    assertEquals(
      key(IdentifierNormalizer.any("https://openalex.org/W42")),
      "openalex:W42"
    )
    assertEquals(key(IdentifierNormalizer.any("W42")), "openalex:W42")
    assertEquals(key(IdentifierNormalizer.any("0000-0002-6814-660X")), "orcid:0000-0002-6814-660X")
    assertEquals(key(IdentifierNormalizer.any("12345678")), "pmid:12345678")
    assertEquals(key(IdentifierNormalizer.any("arXiv:2101.00001")), "arxiv:2101.00001")
    assertEquals(key(IdentifierNormalizer.any("omid:br/1")), "omid:br/1")
  }

  test("any rejects an unknown scheme and a blank value") {
    val unknown = rejection(IdentifierNormalizer.any("nonsense string"))
    assertEquals(unknown.code, ReasonCodes.IdentifierUnknownScheme)
    assertEquals(unknown.detail, "nonsense string")
    assertEquals(code(IdentifierNormalizer.any("   ")), ReasonCodes.IdentifierEmpty)
    assertEquals(code(IdentifierNormalizer.any("")), ReasonCodes.IdentifierEmpty)
    assertEquals(
      code(IdentifierNormalizer.any(null.asInstanceOf[String])),
      ReasonCodes.IdentifierEmpty
    )
  }

  // --- Shared guards ------------------------------------------------------

  test("null and blank values are rejected with IDENTIFIER_EMPTY for every scheme") {
    val emptyInputs = Vector("", "   ", null.asInstanceOf[String])
    emptyInputs.foreach { value =>
      assertEquals(code(IdentifierNormalizer.doi(value)), ReasonCodes.IdentifierEmpty)
      assertEquals(code(IdentifierNormalizer.arxiv(value)), ReasonCodes.IdentifierEmpty)
      assertEquals(code(IdentifierNormalizer.orcid(value)), ReasonCodes.IdentifierEmpty)
      assertEquals(code(IdentifierNormalizer.openAlex(value)), ReasonCodes.IdentifierEmpty)
      assertEquals(code(IdentifierNormalizer.pmid(value)), ReasonCodes.IdentifierEmpty)
      assertEquals(code(IdentifierNormalizer.omid(value)), ReasonCodes.IdentifierEmpty)
    }
    assertEquals(
      rejection(IdentifierNormalizer.doi("")).detail,
      ""
    )
  }

  test("an over-long value is rejected with the scheme's invalid code") {
    val long = "10.1000/" + ("a" * 2100)
    assertEquals(code(IdentifierNormalizer.doi(long)), ReasonCodes.IdentifierInvalidDoi)
    assertEquals(
      rejection(IdentifierNormalizer.doi(long)).detail,
      "identifier longer than 2048 characters"
    )
  }
}
