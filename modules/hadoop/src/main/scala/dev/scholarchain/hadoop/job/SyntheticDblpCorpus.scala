package dev.scholarchain.hadoop.job

/** A deterministic generator for a synthetic DBLP XML document.
  *
  * THIS CORPUS IS NOT OBSERVED DATA and must never be presented as data observed from DBLP or from
  * any other source. Every record carries a reserved `synthetic/` key and an `example.invalid` URL
  * precisely so that a downstream reader can tell it apart from a real dump without reading a
  * comment. It exists to exercise the local pipeline end to end in bounded time, never to support a
  * quality, runtime, scale or coverage claim about the real bibliographic sources.
  *
  * Determinism: the document is a pure function of `(records, seed, includeGiantTeam)` plus the
  * public constants of this object. The only pseudo-random source is one
  * `new java.util.Random(seed)` created inside [[generate]] and consumed in a fixed call order, so
  * the same arguments produce byte-identical output on every machine and every run. No clock, no
  * locale-sensitive formatting, no hash-order iteration and no static mutable state are involved.
  *
  * Shape of one ordinary record:
  *
  *   - `key` is `synthetic/<index>`, unique inside the document;
  *   - between [[MinAuthors]] and [[MaxAuthors]] `author` elements;
  *   - for a fixed share of records the first author is [[CommonName]], which gives the blocking
  *     and pairing jobs a repeated name to group on;
  *   - one `title`, one `year`, one `journal` and one `ee` link under `example.invalid`.
  *
  * When `includeGiantTeam` is true, one additional article with [[GiantTeamSize]] authors and the
  * fixed key [[GiantTeamKey]] is appended, so the total article count is
  * [[articleCount]]`(records, includeGiantTeam)`. An ordinary record that carries the common name
  * always has at least two authors, which guarantees that at least one coauthor pair exists for any
  * `records >= 1` and a non-zero common-name share.
  */
object SyntheticDblpCorpus {

  /** Reserved prefix of every synthetic record key. */
  val KeyPrefix: String = "synthetic/"

  /** Reserved prefix of every synthetic `ee` URL. The `example.invalid` TLD is never resolvable. */
  val UrlPrefix: String = "https://example.invalid/synthetic/"

  /** The repeated author name that exercises name blocking. */
  val CommonName: String = "J. Smith"

  /** Percentage of ordinary records whose first author is [[CommonName]]. */
  val CommonNamePercent: Int = 25

  /** Minimum author count of an ordinary record. */
  val MinAuthors: Int = 1

  /** Maximum author count of an ordinary record. */
  val MaxAuthors: Int = 5

  /** Author count of the optional oversized-team article. */
  val GiantTeamSize: Int = 150

  /** Key of the optional oversized-team article. */
  val GiantTeamKey: String = KeyPrefix + "giant-team"

  private val GiantTeamTitle: String = "Synthetic Oversized Team Study"

  private val VenueName: String = "Synthetic Journal"

  private val OrdinaryMdate: String = "2000-01-01"

  private val GiantTeamMdate: String = "2020-01-01"

  private val BaseYear: Int = 2000

  private val YearSpan: Int = 25

  private val GiantTeamYear: Int = 2020

  private val GiantTeamNamePrefix: String = "Synthetic Team Member "

  private val GivenNames: Vector[String] = Vector(
    "Alice",
    "Bob",
    "Carol",
    "Daniel",
    "Eve",
    "Farid",
    "Grace",
    "Hector",
    "Ines",
    "Jonas",
    "Kaori",
    "Lucia"
  )

  private val FamilyNames: Vector[String] = Vector(
    "Alpha",
    "Bravo",
    "Costa",
    "Dubois",
    "Egan",
    "Fischer",
    "Gupta",
    "Haddad",
    "Ito",
    "Jensen",
    "Klein",
    "Lopez"
  )

  /** Number of `article` elements [[generate]] writes for the given arguments. */
  def articleCount(records: Int, includeGiantTeam: Boolean): Int =
    records + (if (includeGiantTeam) 1 else 0)

  /** Generate a document with the default common name and common-name share. */
  def generate(records: Int, seed: Long, includeGiantTeam: Boolean): String =
    generate(records, seed, includeGiantTeam, CommonName, CommonNamePercent)

  /** Generate a document, overriding the common name and the share that carries it.
    *
    * `commonNamePercent` is applied as `(index * share) mod 100 < share`, which is exact when the
    * share divides 100 (the default 25 therefore hits every fourth record) and remains a fixed,
    * documented fraction for any other value.
    */
  def generate(
      records: Int,
      seed: Long,
      includeGiantTeam: Boolean,
      commonName: String,
      commonNamePercent: Int
  ): String = {
    if (records < 0) {
      throw new IllegalArgumentException("records must not be negative: " + records)
    }
    if (commonNamePercent < 0 || commonNamePercent > 100) {
      throw new IllegalArgumentException(
        "commonNamePercent must be between 0 and 100: " + commonNamePercent
      )
    }
    val sharedName = if (commonName == null) "" else commonName.trim
    val random = new java.util.Random(seed)
    val builder = new StringBuilder(records * 320 + 512)
    builder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>").append('\n'): Unit
    builder.append("<dblp>").append('\n'): Unit

    var index = 0
    while (index < records) {
      val carriesCommonName = sharedName.nonEmpty && commonNamePercent > 0 &&
        ((index.toLong * commonNamePercent.toLong) % 100L < commonNamePercent.toLong)
      val authorCount =
        if (carriesCommonName) 2 + random.nextInt(MaxAuthors - 1)
        else MinAuthors + random.nextInt(MaxAuthors - MinAuthors + 1)
      val names = scala.collection.mutable.ArrayBuffer.empty[String]
      if (carriesCommonName) {
        names += sharedName
      }
      while (names.size < authorCount) {
        names += givenName(random) + " " + familyName(random)
      }
      val year = BaseYear + random.nextInt(YearSpan)
      appendArticle(
        builder = builder,
        ordinal = index,
        key = KeyPrefix + index,
        mdate = OrdinaryMdate,
        title = "Synthetic Study " + index,
        year = year,
        authors = names.toVector
      )
      index += 1
    }

    if (includeGiantTeam) {
      val names = (0 until GiantTeamSize).map(position => GiantTeamNamePrefix + position).toVector
      appendArticle(
        builder = builder,
        ordinal = records,
        key = GiantTeamKey,
        mdate = GiantTeamMdate,
        title = GiantTeamTitle,
        year = GiantTeamYear,
        authors = names
      )
    }

    builder.append("</dblp>").append('\n'): Unit
    builder.toString
  }

  private def givenName(random: java.util.Random): String =
    GivenNames(random.nextInt(GivenNames.size))

  private def familyName(random: java.util.Random): String =
    FamilyNames(random.nextInt(FamilyNames.size))

  private def appendArticle(
      builder: StringBuilder,
      ordinal: Int,
      key: String,
      mdate: String,
      title: String,
      year: Int,
      authors: Vector[String]
  ): Unit = {
    builder.append("<article key=\"").append(key).append("\" mdate=\"").append(mdate): Unit
    builder.append("\">").append('\n'): Unit
    authors.foreach { name =>
      builder.append("  <author>").append(name).append("</author>").append('\n'): Unit
    }
    builder.append("  <title>").append(title).append("</title>").append('\n'): Unit
    builder.append("  <year>").append(year).append("</year>").append('\n'): Unit
    builder.append("  <journal>").append(VenueName).append("</journal>").append('\n'): Unit
    builder.append("  <ee>").append(UrlPrefix).append(ordinal).append("</ee>").append('\n'): Unit
    builder.append("</article>").append('\n'): Unit
  }
}
