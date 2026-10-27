package dev.scholarchain.hadoop

import java.time.Instant

import dev.scholarchain.core.domain.Provenance

/** Deterministic fixtures shared by the Phase 4 unit suites.
  *
  * Every value is a fixed literal. No test reads the clock, the network, the `datasets` tree or the
  * file system, so the suites are hermetic and reproducible.
  */
object TestFixtures {

  /** A fixed retrieval instant, never `Instant.now()`. */
  val RetrievedAt: Instant = Instant.parse("2026-10-24T00:00:00Z")

  /** A run-level provenance template. Normalizers rewrite `sourceRecordId`. */
  def provenance(
      sourceRecordId: String = "",
      runId: String = "run-b1-test",
      transformVersion: String = "test-1"
  ): Provenance =
    Provenance(
      sourceName = "TEST",
      sourceRecordId = sourceRecordId,
      snapshotId = "snapshot-b1-test",
      snapshotDate = "2026-10-24",
      pipelineRunId = runId,
      retrievedAtUtc = RetrievedAt,
      transformVersion = transformVersion,
      checksum = None
    )

  /** The committed synthetic DBLP fixture shape, inline so no test reads the datasets tree. */
  val DblpArticle: String =
    """<?xml version="1.0" encoding="ISO-8859-1"?>
      |<dblp mdate="2026-10-24">
      |  <article key="synthetic/ScholarChain/2026/schema-conformance" mdate="2026-10-24" publtype="informal">
      |    <author>Example, Alice</author>
      |    <author>Example, Bob</author>
      |    <title>Synthetic Example Record for DBLP Schema Conformance</title>
      |    <year>2026</year>
      |    <journal>ScholarChain Synthetic Venue</journal>
      |    <volume>1</volume>
      |    <number>1</number>
      |    <pages>1-2</pages>
      |    <ee>https://example.invalid/synthetic/dblp-record</ee>
      |  </article>
      |</dblp>
      |""".stripMargin

  /** The committed Crossref sample shape, inline. */
  val CrossrefEnvelope: String =
    """{"status":"ok","message-type":"work-list","message-version":"1.0.0","message":{
      |"total-results":187997881,"items":[
      |{"DOI":"10.1016\/s0021-9258(19)52451-6","title":["PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT"],
      |"type":"journal-article","issued":{"date-parts":[[1951,11]]},
      |"author":[
      |{"given":"OliverH.","family":"Lowry","sequence":"first","affiliation":[]},
      |{"given":"NiraJ.","family":"Rosebrough","sequence":"additional","affiliation":[]},
      |{"given":"A. Lewis","family":"Farr","sequence":"additional","affiliation":[]},
      |{"given":"RoseJ.","family":"Randall","sequence":"additional","affiliation":[]}],
      |"container-title":["Journal of Biological Chemistry"]}],
      |"items-per-page":1}}""".stripMargin

  /** The committed OpenCitations Meta sample shape, inline. */
  val OpenCitationsMeta: String =
    """[
      |    {
      |        "id": "doi:10.1016/s0021-9258(19)52451-6 openalex:W1775749144 omid:br/062082992",
      |        "title": "Protein Measurement With The Folin Phenol Reagent",
      |        "author": "Lowry, OliverH. [omid:ra/0620184169]; Rosebrough, NiraJ. [omid:ra/0620184170]; Farr, A. Lewis [omid:ra/0620184171]; Randall, RoseJ. [omid:ra/0620184172]",
      |        "pub_date": "1951-11",
      |        "issue": "1",
      |        "volume": "193",
      |        "venue": "Journal Of Biological Chemistry [doi:10.1074/jbc issn:0021-9258 issn:1083-351X openalex:S140251998 omid:br/06903738]",
      |        "page": "265-275",
      |        "type": "journal article",
      |        "publisher": "Elsevier Bv [crossref:78 omid:ra/0610116009]",
      |        "editor": ""
      |    }
      |]""".stripMargin

  /** The committed OpenAlex work sample, projected to the fields Phase 4 reads. */
  val OpenAlexWork: String =
    """{"id":"https://openalex.org/W1775749144",
      |"doi":"https://doi.org/10.1016/s0021-9258(19)52451-6",
      |"title":"PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT",
      |"publication_year":1951,
      |"type":"article",
      |"authorships":[
      |{"author_position":"first","author":{"id":"https://openalex.org/A5110258031","display_name":"Oliver H. Lowry","orcid":null},
      | "institutions":[{"id":"https://openalex.org/I204465549","display_name":"Washington University in St. Louis","ror":"https://ror.org/01yc7t268"}],
      | "raw_author_name":"OliverH. Lowry"},
      |{"author_position":"middle","author":{"id":"https://openalex.org/A5032482932","display_name":"NiraJ. Rosebrough","orcid":null},
      | "institutions":[{"id":"https://openalex.org/I204465549"}],"raw_author_name":"NiraJ. Rosebrough"},
      |{"author_position":"middle","author":{"id":"https://openalex.org/A5004071084","display_name":"A. Lewis Farr","orcid":null},
      | "institutions":[],"raw_author_name":"A. Lewis Farr"},
      |{"author_position":"last","author":{"id":"https://openalex.org/A5109894513","display_name":"RoseJ. Randall","orcid":null},
      | "institutions":[],"raw_author_name":"RoseJ. Randall"}],
      |"primary_location":{"source":{"display_name":"Journal of Biological Chemistry"}}}""".stripMargin

  /** A minimal namespace-correct ORCID person record, shaped like the committed sample. */
  val OrcidPerson: String =
    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      |<person:person path="/0000-0002-6814-660X/person"
      |  xmlns:person="http://www.orcid.org/ns/person"
      |  xmlns:personal-details="http://www.orcid.org/ns/personal-details"
      |  xmlns:other-name="http://www.orcid.org/ns/other-name"
      |  xmlns:common="http://www.orcid.org/ns/common">
      |    <person:name visibility="public" path="0000-0002-6814-660X">
      |        <personal-details:given-names>Andy</personal-details:given-names>
      |        <personal-details:family-name>Smith</personal-details:family-name>
      |    </person:name>
      |    <other-name:other-names path="/0000-0002-6814-660X/other-names">
      |        <other-name:other-name put-code="1" visibility="public" path="/0000-0002-6814-660X/other-names/1">
      |            <other-name:content>Andrew Smith</other-name:content>
      |        </other-name:other-name>
      |    </other-name:other-names>
      |</person:person>
      |""".stripMargin

  /** A DBLP `article` element with every field Phase 4 reads. */
  def dblpArticle(
      key: String = "journals/synthetic/2021/one",
      title: String = "A Title About Things",
      authors: Vector[String] = Vector("Alice Smith", "Bob Jones"),
      year: String = "2021",
      extra: String = ""
  ): String = {
    val authorXml = authors.map(name => "<author>" + name + "</author>").mkString
    "<article key=\"" + key + "\" mdate=\"2021-01-01\">" + authorXml +
      "<title>" + title + "</title><year>" + year +
      "</year><journal>Journal of Tests</journal><ee>https://doi.org/10.1016/S0021-9258(19)52451-6</ee>" +
      extra + "</article>"
  }
}
