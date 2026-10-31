package dev.scholarchain.entityresolution.identifiers

/** The closed set of external identifier schemes this module understands.
  *
  * The codes are stable wire values: they appear in identifier-key records and in
  * `identifier-agreement` evidence, so renaming one is a contract change, not a refactor. The set
  * is expressed as `String` constants plus `Vector`s rather than a Scala 3 `enum` because
  * `entityResolution` is cross-built for Scala 3.3.x and Scala 2.12.x and must satisfy the
  * source-compatibility law.
  *
  * `orcid`, `openalex` and `dblp` identify authors; `doi`, `arxiv` and `openalex` identify works.
  * `openalex` appears in both authority lists because the scheme has an author namespace and a work
  * namespace. A single `kindOf` classifier would therefore have to guess which namespace a bare
  * value belongs to, so this object exposes the two authority lists instead and keeps the predicate
  * API total and unambiguous.
  */
object IdentifierSchemeCodes {

  /** Digital Object Identifier: the primary identity of a published work. */
  val Doi: String = "doi"

  /** arXiv identifier: work identity that exists before (or without) a DOI. */
  val Arxiv: String = "arxiv"

  /** ORCID researcher identifier: the primary identity of an author. */
  val Orcid: String = "orcid"

  /** OpenAlex identifier, used for both author and work namespaces. */
  val OpenAlex: String = "openalex"

  /** Semantic Scholar paper identifier, a 40-character lowercase hex corpus id. */
  val SemanticScholar: String = "semantic-scholar"

  /** Code repository URL (for example a GitHub repository) treated as a work identifier. */
  val RepositoryUrl: String = "repository-url"

  /** DBLP author record key, an opaque case-sensitive path such as `home/k/Knuth:2000`. */
  val Dblp: String = "dblp"

  /** Every supported scheme, in the fixed order used by reports, fixtures and tests. */
  val All: Vector[String] =
    Vector(Doi, Arxiv, Orcid, OpenAlex, SemanticScholar, RepositoryUrl, Dblp)

  /** Author-identity schemes ordered by authority, highest first.
    *
    * The order is evidence-bearing data, not a formatting choice: the match policy evaluates these
    * schemes in this order, so an ORCID disagreement outranks an OpenAlex disagreement when both
    * are present. Keeping it next to the codes prevents a policy from inventing a different
    * precedence.
    */
  val authorAuthority: Vector[String] = Vector(Orcid, OpenAlex, Dblp)

  /** Work-identity schemes ordered by authority, highest first. */
  val workAuthority: Vector[String] = Vector(Doi, Arxiv, OpenAlex)

  /** True when `scheme` is one of the author-identity schemes. Null-safe. */
  def isAuthorAuthority(scheme: String): Boolean = authorAuthority.contains(scheme)

  /** True when `scheme` is one of the work-identity schemes. Null-safe. */
  def isWorkAuthority(scheme: String): Boolean = workAuthority.contains(scheme)

  /** True when `scheme` is a member of [[All]]. Null-safe. */
  def isKnown(scheme: String): Boolean = All.contains(scheme)
}
