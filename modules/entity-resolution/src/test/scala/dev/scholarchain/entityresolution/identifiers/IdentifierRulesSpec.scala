package dev.scholarchain.entityresolution.identifiers

import java.util.Locale

/** Table rows for [[IdentifierRulesSpec]].
  *
  * They live in the companion object rather than the suite because a case class nested in a class
  * carries an outer reference that Scala 2.12 cannot type-test at run time.
  */
object IdentifierRulesSpec {

  /** An input that must normalise to `expected`. */
  final case class ValidCase(scheme: String, raw: String, expected: String)

  /** An input that must fail with exactly `expected`. */
  final case class InvalidCase(scheme: String, raw: String, expected: IdentifierFailure)
}

/** Behavioural specification for [[IdentifierRules]] and [[IdentifierSchemeCodes]].
  *
  * The tables below are the executable form of the canonicalisation contract: every scheme has
  * valid, URL, prefix, blank and malformed cases, and every expected value is a literal so a change
  * in canonical form fails a test rather than silently changing stored evidence.
  */
class IdentifierRulesSpec extends munit.FunSuite {

  import IdentifierRulesSpec.InvalidCase
  import IdentifierRulesSpec.ValidCase

  /** A 40-character lowercase hex Semantic Scholar paper id. */
  private val semanticScholarId = "0123456789abcdef0123456789abcdef01234567"

  private val validCases: Vector[ValidCase] =
    Vector(
      // DOI: bare, trimmed, prefixed, and every documented URL form.
      ValidCase(IdentifierSchemeCodes.Doi, "10.1000/ABC", "10.1000/abc"),
      ValidCase(IdentifierSchemeCodes.Doi, "  10.1000/xyz  ", "10.1000/xyz"),
      ValidCase(IdentifierSchemeCodes.Doi, "doi:10.1000/ABC", "10.1000/abc"),
      ValidCase(IdentifierSchemeCodes.Doi, "DOI:10.1000/ABC", "10.1000/abc"),
      ValidCase(IdentifierSchemeCodes.Doi, "https://doi.org/10.1000/ABC", "10.1000/abc"),
      ValidCase(IdentifierSchemeCodes.Doi, "http://doi.org/10.1000/ABC", "10.1000/abc"),
      ValidCase(IdentifierSchemeCodes.Doi, "https://dx.doi.org/10.5555/ABC.DEF", "10.5555/abc.def"),
      ValidCase(IdentifierSchemeCodes.Doi, "http://dx.doi.org/10.5555/ABC.DEF", "10.5555/abc.def"),
      ValidCase(IdentifierSchemeCodes.Doi, "https://doi.org/doi:10.1000/ABC", "10.1000/abc"),
      // arXiv: bare, versioned, PDF URL, and the old-style archive form.
      ValidCase(IdentifierSchemeCodes.Arxiv, "1234.5678", "1234.5678"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "arXiv:1234.5678", "1234.5678"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "1234.5678v3", "1234.5678"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "https://arxiv.org/abs/1234.5678v2", "1234.5678"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "http://arxiv.org/abs/1234.5678", "1234.5678"),
      ValidCase(
        IdentifierSchemeCodes.Arxiv,
        "https://arxiv.org/pdf/1234.5678v2.pdf",
        "1234.5678"
      ),
      ValidCase(IdentifierSchemeCodes.Arxiv, "http://arxiv.org/pdf/1234.5678.pdf", "1234.5678"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "12345.67890", "12345.67890"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "hep-th/9901001", "hep-th/9901001"),
      ValidCase(IdentifierSchemeCodes.Arxiv, "math.GT/0309136v1", "math.gt/0309136"),
      // ORCID: the real, checksum-valid identifier 0000-0002-1825-0097 in every documented spelling.
      ValidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-0097", "0000-0002-1825-0097"),
      ValidCase(IdentifierSchemeCodes.Orcid, "0000000218250097", "0000-0002-1825-0097"),
      ValidCase(IdentifierSchemeCodes.Orcid, "orcid:0000-0002-1825-0097", "0000-0002-1825-0097"),
      ValidCase(IdentifierSchemeCodes.Orcid, "ORCID:0000-0002-1825-0097", "0000-0002-1825-0097"),
      ValidCase(
        IdentifierSchemeCodes.Orcid,
        "https://orcid.org/0000-0002-1825-0097",
        "0000-0002-1825-0097"
      ),
      ValidCase(
        IdentifierSchemeCodes.Orcid,
        "http://orcid.org/0000-0002-1825-0097/",
        "0000-0002-1825-0097"
      ),
      ValidCase(IdentifierSchemeCodes.Orcid, " 0000-0002-1825-0097 ", "0000-0002-1825-0097"),
      // 0000-0002-1825-002X is checksum-valid with an X check character; the lowercase body is
      // preserved and only the check character is uppercased.
      ValidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-002x", "0000-0002-1825-002X"),
      // OpenAlex: bare, lowercase, prefixed, and every documented URL form.
      ValidCase(IdentifierSchemeCodes.OpenAlex, "W2741809807", "W2741809807"),
      ValidCase(IdentifierSchemeCodes.OpenAlex, "w2741809807", "W2741809807"),
      ValidCase(IdentifierSchemeCodes.OpenAlex, "openalex:w2741809807", "W2741809807"),
      ValidCase(IdentifierSchemeCodes.OpenAlex, "https://openalex.org/W2741809807", "W2741809807"),
      ValidCase(IdentifierSchemeCodes.OpenAlex, "http://openalex.org/W2741809807", "W2741809807"),
      ValidCase(
        IdentifierSchemeCodes.OpenAlex,
        "https://api.openalex.org/works/W2741809807",
        "W2741809807"
      ),
      ValidCase(
        IdentifierSchemeCodes.OpenAlex,
        "https://api.openalex.org/authors/A123456789",
        "A123456789"
      ),
      ValidCase(
        IdentifierSchemeCodes.OpenAlex,
        "https://api.openalex.org/institutions/I123456789",
        "I123456789"
      ),
      // Semantic Scholar: bare, prefixed, API URL, and the www paper URL whose last segment is
      // the corpus id rather than the slug.
      ValidCase(
        IdentifierSchemeCodes.SemanticScholar,
        semanticScholarId,
        semanticScholarId
      ),
      ValidCase(
        IdentifierSchemeCodes.SemanticScholar,
        "s2:" + semanticScholarId,
        semanticScholarId
      ),
      ValidCase(
        IdentifierSchemeCodes.SemanticScholar,
        "https://api.semanticscholar.org/graph/v1/paper/" + semanticScholarId,
        semanticScholarId
      ),
      ValidCase(
        IdentifierSchemeCodes.SemanticScholar,
        "https://www.semanticscholar.org/paper/Attention-Is-All-You-Need/" + semanticScholarId,
        semanticScholarId
      ),
      ValidCase(
        IdentifierSchemeCodes.SemanticScholar,
        semanticScholarId.toUpperCase(Locale.ROOT),
        semanticScholarId
      ),
      // Repository URL: case folding, default ports, query and fragment removal, `.git`, and the
      // GitHub owner/repository rule.
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://github.com/Owner/Repo",
        "https://github.com/owner/repo"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://github.com/Owner/Repo.git",
        "https://github.com/owner/repo"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "HTTP://WWW.GitHub.com/Owner/Repo.Git",
        "http://github.com/owner/repo"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://github.com/Owner/Repo/tree/Main",
        "https://github.com/owner/repo/tree/Main"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "  https://github.com/Owner/Repo  ",
        "https://github.com/owner/repo"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://example.org/Path/",
        "https://example.org/Path"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://WWW.Example.org/Path",
        "https://example.org/Path"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://example.org:443/a",
        "https://example.org/a"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "http://example.org:80/a/",
        "http://example.org/a"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://example.org:8443/a",
        "https://example.org:8443/a"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://example.org/a?revision=1#readme",
        "https://example.org/a"
      ),
      ValidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "https://example.org",
        "https://example.org"
      ),
      // DBLP: an opaque case-sensitive key; only surrounding whitespace is removed.
      ValidCase(IdentifierSchemeCodes.Dblp, " home/k/Knuth:2000 ", "home/k/Knuth:2000")
    )

  private val invalidCases: Vector[InvalidCase] =
    Vector(
      // DOI
      InvalidCase(IdentifierSchemeCodes.Doi, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Doi, "   ", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Doi, "doi:", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Doi, "https://doi.org/", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Doi, "doi:  ", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Doi, "10.1000", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Doi, "10.1000/", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Doi, "10./x", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Doi, "11.1000/x", IdentifierFailure.Malformed),
      InvalidCase(
        IdentifierSchemeCodes.Doi,
        "https://doi.org/11.1000/x",
        IdentifierFailure.Malformed
      ),
      // arXiv
      InvalidCase(IdentifierSchemeCodes.Arxiv, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "arxiv:", IdentifierFailure.BlankValue),
      InvalidCase(
        IdentifierSchemeCodes.Arxiv,
        "https://arxiv.org/abs/",
        IdentifierFailure.BlankValue
      ),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "1234", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "1234.567", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "1234.5678.9", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "hep-th/99010", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "v2", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, ".pdf", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Arxiv, "not-an-arxiv-id", IdentifierFailure.Malformed),
      // ORCID: the shapes are right but the ISO 7064 MOD 11-2 check digit is wrong.
      InvalidCase(IdentifierSchemeCodes.Orcid, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Orcid, "orcid:", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Orcid, "https://orcid.org/", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-0098", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-009X", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-009", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-00977", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Orcid, "0000-0002-1825-00A7", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.Orcid, "000000021825009A", IdentifierFailure.Malformed),
      // OpenAlex
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "openalex:", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "2741809807", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "W", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "WA123", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.OpenAlex, "W-123", IdentifierFailure.Malformed),
      // Semantic Scholar
      InvalidCase(IdentifierSchemeCodes.SemanticScholar, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.SemanticScholar, "s2:", IdentifierFailure.BlankValue),
      InvalidCase(
        IdentifierSchemeCodes.SemanticScholar,
        semanticScholarId.substring(0, 39),
        IdentifierFailure.Malformed
      ),
      InvalidCase(
        IdentifierSchemeCodes.SemanticScholar,
        semanticScholarId + "0",
        IdentifierFailure.Malformed
      ),
      InvalidCase(
        IdentifierSchemeCodes.SemanticScholar,
        "0123456789abcdef0123456789abcdef0123456",
        IdentifierFailure.Malformed
      ),
      InvalidCase(IdentifierSchemeCodes.SemanticScholar, "g" * 40, IdentifierFailure.Malformed),
      // Repository URL
      InvalidCase(IdentifierSchemeCodes.RepositoryUrl, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.RepositoryUrl, "   ", IdentifierFailure.BlankValue),
      InvalidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "ftp://example.org/a",
        IdentifierFailure.Malformed
      ),
      InvalidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "example.org/a",
        IdentifierFailure.Malformed
      ),
      InvalidCase(
        IdentifierSchemeCodes.RepositoryUrl,
        "//example.org/a",
        IdentifierFailure.Malformed
      ),
      InvalidCase(IdentifierSchemeCodes.RepositoryUrl, "https:///a", IdentifierFailure.Malformed),
      InvalidCase(IdentifierSchemeCodes.RepositoryUrl, "https://", IdentifierFailure.Malformed),
      // DBLP
      InvalidCase(IdentifierSchemeCodes.Dblp, "", IdentifierFailure.BlankValue),
      InvalidCase(IdentifierSchemeCodes.Dblp, "   ", IdentifierFailure.BlankValue)
    )

  private def normalised(caseValue: ValidCase): String =
    IdentifierRules.normalise(caseValue.scheme, caseValue.raw) match {
      case Right(value) => value
      case Left(error) =>
        fail(
          "expected '" + caseValue.scheme + "' value '" + caseValue.raw + "' to normalise, got " +
            error.code + " (" + error.message + ")"
        )
    }

  private def assertInvalid(caseValue: InvalidCase): Unit =
    IdentifierRules.normalise(caseValue.scheme, caseValue.raw) match {
      case Left(error) => assertEquals(error, caseValue.expected)
      case Right(value) =>
        fail(
          "expected '" + caseValue.scheme + "' value '" + caseValue.raw + "' to fail with " +
            caseValue.expected.code + ", got '" + value + "'"
        )
    }

  validCases.foreach { caseValue =>
    test("normalise accepts " + caseValue.scheme + ": " + caseValue.raw) {
      assertEquals(normalised(caseValue), caseValue.expected)
    }
  }

  invalidCases.foreach { caseValue =>
    test("normalise rejects " + caseValue.scheme + ": " + caseValue.raw) {
      assertInvalid(caseValue)
    }
  }

  test("normalise is deterministic and idempotent over every accepted case") {
    validCases.foreach { caseValue =>
      val first = IdentifierRules.normalise(caseValue.scheme, caseValue.raw)
      val second = IdentifierRules.normalise(caseValue.scheme, caseValue.raw)
      assertEquals(first, second)
      first match {
        case Right(value) =>
          assertEquals(IdentifierRules.normalise(caseValue.scheme, value), Right(value))
        case Left(error) => fail("expected a canonical value, got " + error.code)
      }
    }
  }

  test("normalise returns NoValue for null and UnsupportedScheme for an unknown scheme") {
    assert(
      IdentifierRules.normalise(IdentifierSchemeCodes.Doi, null) == Left(IdentifierFailure.NoValue)
    )
    assert(
      IdentifierRules.normalise(null, "10.1000/x") == Left(IdentifierFailure.UnsupportedScheme)
    )
    assert(IdentifierRules.normalise(null, null) == Left(IdentifierFailure.NoValue))
    assert(IdentifierRules.normalise("", "x") == Left(IdentifierFailure.UnsupportedScheme))
    assert(
      IdentifierRules.normalise("DOI", "10.1000/x") == Left(IdentifierFailure.UnsupportedScheme)
    )
    assert(IdentifierRules.normalise("crossref", "x") == Left(IdentifierFailure.UnsupportedScheme))
    assert(IdentifierRules.normalise("crossref", "") == Left(IdentifierFailure.UnsupportedScheme))
  }

  test("failure and comparison codes are stable wire values") {
    assertEquals(IdentifierFailure.NoValue.code, "no-value")
    assertEquals(IdentifierFailure.BlankValue.code, "blank")
    assertEquals(IdentifierFailure.Malformed.code, "malformed")
    assertEquals(IdentifierFailure.UnsupportedScheme.code, "unsupported-scheme")
    assertEquals(IdentifierComparison.Agree.code, "agree")
    assertEquals(IdentifierComparison.Disagree.code, "disagree")
    assertEquals(IdentifierComparison.Absent.code, "absent")
    assert(IdentifierFailure.NoValue.message.nonEmpty)
    assert(IdentifierFailure.BlankValue.message.nonEmpty)
    assert(IdentifierFailure.Malformed.message.nonEmpty)
    assert(IdentifierFailure.UnsupportedScheme.message.nonEmpty)
  }

  test("scheme codes are the fixed wire values in the fixed order") {
    assertEquals(IdentifierSchemeCodes.Doi, "doi")
    assertEquals(IdentifierSchemeCodes.Arxiv, "arxiv")
    assertEquals(IdentifierSchemeCodes.Orcid, "orcid")
    assertEquals(IdentifierSchemeCodes.OpenAlex, "openalex")
    assertEquals(IdentifierSchemeCodes.SemanticScholar, "semantic-scholar")
    assertEquals(IdentifierSchemeCodes.RepositoryUrl, "repository-url")
    assertEquals(IdentifierSchemeCodes.Dblp, "dblp")
    assertEquals(
      IdentifierSchemeCodes.All,
      Vector("doi", "arxiv", "orcid", "openalex", "semantic-scholar", "repository-url", "dblp")
    )
    assertEquals(IdentifierSchemeCodes.authorAuthority, Vector("orcid", "openalex", "dblp"))
    assertEquals(IdentifierSchemeCodes.workAuthority, Vector("doi", "arxiv", "openalex"))
  }

  test("authority predicates are total, including for null and unknown schemes") {
    assert(IdentifierSchemeCodes.isAuthorAuthority(IdentifierSchemeCodes.Orcid))
    assert(IdentifierSchemeCodes.isAuthorAuthority(IdentifierSchemeCodes.OpenAlex))
    assert(IdentifierSchemeCodes.isAuthorAuthority(IdentifierSchemeCodes.Dblp))
    assert(!IdentifierSchemeCodes.isAuthorAuthority(IdentifierSchemeCodes.Doi))
    assert(!IdentifierSchemeCodes.isAuthorAuthority(null))
    assert(IdentifierSchemeCodes.isWorkAuthority(IdentifierSchemeCodes.Doi))
    assert(IdentifierSchemeCodes.isWorkAuthority(IdentifierSchemeCodes.Arxiv))
    assert(IdentifierSchemeCodes.isWorkAuthority(IdentifierSchemeCodes.OpenAlex))
    assert(!IdentifierSchemeCodes.isWorkAuthority(IdentifierSchemeCodes.Dblp))
    assert(!IdentifierSchemeCodes.isWorkAuthority(null))
    assert(IdentifierSchemeCodes.isKnown(IdentifierSchemeCodes.RepositoryUrl))
    assert(!IdentifierSchemeCodes.isKnown("crossref"))
    assert(!IdentifierSchemeCodes.isKnown(null))
  }

  test("compare agrees across spellings of the same identifier") {
    assertEquals(
      IdentifierRules.compare(
        IdentifierSchemeCodes.Doi,
        Some("10.1000/ABC"),
        Some("https://doi.org/10.1000/abc")
      ),
      IdentifierComparison.Agree
    )
    assertEquals(
      IdentifierRules.compare(
        IdentifierSchemeCodes.Orcid,
        Some("0000000218250097"),
        Some("https://orcid.org/0000-0002-1825-0097")
      ),
      IdentifierComparison.Agree
    )
    assertEquals(
      IdentifierRules.compare(
        IdentifierSchemeCodes.RepositoryUrl,
        Some("http://github.com/Owner/Repo"),
        Some("HTTP://WWW.GitHub.com/owner/repo.git/")
      ),
      IdentifierComparison.Agree
    )
  }

  test("compare disagrees only when both sides carry different present values") {
    assertEquals(
      IdentifierRules.compare(
        IdentifierSchemeCodes.Doi,
        Some("10.1000/a"),
        Some("10.1000/b")
      ),
      IdentifierComparison.Disagree
    )
    assertEquals(
      IdentifierRules.compare(
        IdentifierSchemeCodes.Orcid,
        Some("0000-0002-1825-0097"),
        Some("0000-0002-1825-002X")
      ),
      IdentifierComparison.Disagree
    )
  }

  test("compare is absent when a side is missing, blank, malformed or unsupported") {
    assertEquals(
      IdentifierRules.compare(IdentifierSchemeCodes.Doi, Some("10.1000/a"), None),
      IdentifierComparison.Absent
    )
    assertEquals(
      IdentifierRules.compare(IdentifierSchemeCodes.Doi, None, Some("10.1000/a")),
      IdentifierComparison.Absent
    )
    assertEquals(
      IdentifierRules.compare(IdentifierSchemeCodes.Doi, None, None),
      IdentifierComparison.Absent
    )
    assertEquals(
      IdentifierRules.compare(IdentifierSchemeCodes.Doi, Some("10.1000/a"), Some("   ")),
      IdentifierComparison.Absent
    )
    assertEquals(
      IdentifierRules.compare(IdentifierSchemeCodes.Doi, Some("nonsense"), Some("nonsense")),
      IdentifierComparison.Absent
    )
    assertEquals(
      IdentifierRules.compare("crossref", Some("x"), Some("x")),
      IdentifierComparison.Absent
    )
  }

  test("author evidence: agreement on any authority scheme sets agreement only") {
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("0000-0002-1825-0097"),
        Some("orcid:0000-0002-1825-0097"),
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        None,
        None,
        Some("W2741809807"),
        Some("https://openalex.org/w2741809807"),
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        None,
        None,
        None,
        None,
        Some("home/k/Knuth:2000"),
        Some("home/k/Knuth:2000")
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
  }

  test("author evidence: two different present values on one scheme are a conflict") {
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("0000-0002-1825-0097"),
        Some("0000-0002-1825-002X"),
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = true)
    )
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        None,
        None,
        None,
        None,
        Some("home/k/Knuth:2000"),
        Some("home/k/Knuth:2001")
      ),
      IdentifierEvidence(agreement = false, conflict = true)
    )
  }

  test("author evidence: a value present on one side only is absence, not a conflict") {
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("0000-0002-1825-0097"),
        None,
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = false)
    )
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("not-an-orcid"),
        Some("not-an-orcid"),
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = false)
    )
  }

  test("author evidence: different schemes never conflict with each other") {
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("0000-0002-1825-0097"),
        None,
        None,
        Some("W2741809807"),
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = false)
    )
  }

  test("author evidence: agreement and conflict on different schemes are both reported") {
    assertEquals(
      IdentifierRules.authorIdentifierEvidence(
        Some("0000-0002-1825-0097"),
        Some("0000-0002-1825-0097"),
        Some("A123456789"),
        Some("A987654321"),
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = true)
    )
  }

  test("work evidence: agreement on any work authority scheme sets agreement only") {
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        Some("10.1000/ABC"),
        Some("doi:10.1000/abc"),
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        None,
        None,
        Some("arXiv:1234.5678v2"),
        Some("1234.5678"),
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        None,
        None,
        None,
        None,
        Some("W2741809807"),
        Some("w2741809807")
      ),
      IdentifierEvidence(agreement = true, conflict = false)
    )
  }

  test("work evidence: two different present values on one scheme are a conflict") {
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        Some("10.1000/a"),
        Some("10.1000/b"),
        None,
        None,
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = true)
    )
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        None,
        None,
        Some("1234.5678"),
        Some("1234.5679"),
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = true)
    )
  }

  test("work evidence: a value present on one side only is absence, not a conflict") {
    assertEquals(
      IdentifierRules.workIdentifierEvidence(Some("10.1000/a"), None, None, None, None, None),
      IdentifierEvidence(agreement = false, conflict = false)
    )
  }

  test("work evidence: different schemes never conflict with each other") {
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        Some("10.1000/a"),
        None,
        None,
        Some("1234.5678"),
        None,
        None
      ),
      IdentifierEvidence(agreement = false, conflict = false)
    )
  }

  test("work evidence: agreement and conflict on different schemes are both reported") {
    assertEquals(
      IdentifierRules.workIdentifierEvidence(
        Some("10.1000/a"),
        Some("10.1000/a"),
        Some("1234.5678"),
        Some("1234.5679"),
        None,
        None
      ),
      IdentifierEvidence(agreement = true, conflict = true)
    )
  }
}
