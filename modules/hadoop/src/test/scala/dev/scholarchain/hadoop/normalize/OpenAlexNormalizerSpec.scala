package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes

class OpenAlexNormalizerSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance()

  private def code(json: String): String =
    OpenAlexNormalizer.normalize(json, provenance).left.toOption.map(_.code).getOrElse("NO-REJECT")

  test("normalises the committed sample shape") {
    val result = OpenAlexNormalizer.normalize(TestFixtures.OpenAlexWork, provenance)
    assert(result.isRight, result.toString)
    val normalized = result.toOption.get
    assertEquals(normalized.work.source, SourceType.OpenAlex)
    assertEquals(normalized.work.sourceRecordId, "W1775749144")
    assertEquals(normalized.work.doi, Some("10.1016/s0021-9258(19)52451-6"))
    assertEquals(normalized.work.year, Some(1951))
    assertEquals(normalized.authorMentions.size, 4)
    assertEquals(normalized.authorMentions.map(_.position), Vector(0, 1, 2, 3))
    assertEquals(normalized.authorMentions.head.openalexAuthorId, Some("A5110258031"))
    assertEquals(
      normalized.authorMentions.head.affiliationInstitutionIds,
      Vector("I204465549")
    )
    assert(StableId.isValid(normalized.work.workId))
    assert(normalized.work.venueId.isDefined)
  }

  test("uses the DOI as the work-id authority and keeps the OpenAlex record id") {
    val normalized =
      OpenAlexNormalizer.normalize(TestFixtures.OpenAlexWork, provenance).toOption.get
    val expected = dev.scholarchain.core.ids.StableIdentifiers
      .workId("doi", "10.1016/s0021-9258(19)52451-6")
      .toOption
      .get
    assertEquals(normalized.work.workId, expected)
    assertEquals(normalized.work.provenance.sourceRecordId, "W1775749144")
  }

  test("accepts a null doi and falls back to the OpenAlex work id") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"doi\":\"https://doi.org/10.1016/s0021-9258(19)52451-6\",",
      "\"doi\":null,"
    )
    val normalized = OpenAlexNormalizer.normalize(json, provenance).toOption.get
    assertEquals(normalized.work.doi, None)
    val expected = dev.scholarchain.core.ids.StableIdentifiers
      .workId("openalex", "W1775749144")
      .toOption
      .get
    assertEquals(normalized.work.workId, expected)
  }

  test("preserves an author ORCID") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"display_name\":\"NiraJ. Rosebrough\",\"orcid\":null",
      "\"display_name\":\"NiraJ. Rosebrough\",\"orcid\":\"https://orcid.org/0000-0002-6814-660X\""
    )
    val normalized = OpenAlexNormalizer.normalize(json, provenance).toOption.get
    assertEquals(normalized.authorMentions(1).orcid, Some("0000-0002-6814-660X"))
  }

  test("rejects a missing id") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"id\":\"https://openalex.org/W1775749144\",",
      ""
    )
    assertEquals(code(json), ReasonCodes.OpenAlexMissingId)
  }

  test("rejects a missing title") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"title\":\"PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT\",",
      ""
    )
    assertEquals(code(json), ReasonCodes.OpenAlexMissingTitle)
  }

  test("rejects an empty authorship list") {
    val json =
      """{"id":"https://openalex.org/W1","title":"T","type":"article","authorships":[]}"""
    assertEquals(code(json), ReasonCodes.OpenAlexNoAuthors)
  }

  test("rejects a malformed publication year") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"publication_year\":1951",
      "\"publication_year\":\"abcd\""
    )
    assertEquals(code(json), ReasonCodes.OpenAlexMalformedYear)
  }

  test("rejects an unsupported work type") {
    val json = TestFixtures.OpenAlexWork.replace("\"type\":\"article\"", "\"type\":\"grant\"")
    assertEquals(code(json), ReasonCodes.OpenAlexUnsupportedType)
  }

  test("rejects a malformed author ORCID") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"display_name\":\"NiraJ. Rosebrough\",\"orcid\":null",
      "\"display_name\":\"NiraJ. Rosebrough\",\"orcid\":\"0000-0002-6814-660x\""
    )
    assertEquals(code(json), ReasonCodes.OpenAlexMalformedOrcid)
  }

  test("rejects malformed JSON") {
    assertEquals(code("{not json"), ReasonCodes.OpenAlexMalformedJson)
  }

  test("normalises Unicode display names deterministically") {
    val json = TestFixtures.OpenAlexWork.replace(
      "\"display_name\":\"A. Lewis Farr\"",
      "\"display_name\":\"José Álvarez\""
    )
    val normalized = OpenAlexNormalizer.normalize(json, provenance).toOption.get
    assertEquals(normalized.authorMentions(2).displayName, "José Álvarez")
    assertEquals(normalized.authorMentions(2).normalizedName, "jose alvarez")
  }

  /** One work that names institutions, topics and an abstract inverted index. */
  private val RichWork: String =
    """{"id":"https://openalex.org/W42",
      |"title":"Institutions Topics And Abstracts",
      |"publication_year":2020,
      |"type":"article",
      |"abstract_inverted_index":{"We":[0],"measure":[1],"proteins":[2]},
      |"topics":[
      |{"id":"https://openalex.org/T10102","display_name":"Protein Measurement",
      | "subfield":{"id":"https://openalex.org/subfields/1303","display_name":"Biochemistry"}},
      |{"id":"https://openalex.org/T10102","display_name":"Protein Measurement",
      | "subfield":{"id":"https://openalex.org/subfields/1303","display_name":"Biochemistry"}},
      |{"id":"https://openalex.org/T10555","display_name":"Analytical Chemistry",
      | "subfield":{"id":"https://openalex.org/subfields/1607","display_name":"Spectroscopy"}}],
      |"concepts":[{"id":"https://openalex.org/C41008148","display_name":"Computer science"}],
      |"authorships":[
      |{"author":{"id":"https://openalex.org/A1","display_name":"Alice Smith"},
      | "institutions":[
      |  {"id":"https://openalex.org/I1","display_name":"Example University",
      |   "country_code":"US","ror":"https://ror.org/01yc7t268"},
      |  {"id":"https://openalex.org/I2"}]},
      |{"author":{"id":"https://openalex.org/A2","display_name":"Bob Jones"},
      | "institutions":[
      |  {"id":"https://openalex.org/I1","display_name":"Example University",
      |   "country_code":"US","ror":"https://ror.org/01yc7t268"}]}]
      |}""".stripMargin.replace("\n", "")

  test("maps OpenAlex institutions to core records with their own ids and ROR") {
    val normalized = OpenAlexNormalizer.normalize(RichWork, provenance).toOption.get
    val institutions = normalized.institutions

    // One institution, deduplicated by id across both authorships, in first-appearance order.
    assertEquals(institutions.size, 1)
    val institution = institutions.head
    assertEquals(
      institution.institutionId,
      StableId.of("institution", Vector("openalex", "I1"))
    )
    assert(StableId.isValid(institution.institutionId), institution.institutionId)
    assertEquals(institution.name, "Example University")
    assertEquals(institution.normalizedName, "example university")
    assertEquals(institution.countryCode, Some("US"))
    assertEquals(institution.rorId, Some("01yc7t268"))
    assertEquals(institution.provenance.sourceRecordId, "W42")

    // The mention keeps every affiliation id the authorship named, including the id-only entry
    // that produced no Institution record because it had no display name.
    assertEquals(normalized.authorMentions.head.affiliationInstitutionIds, Vector("I1", "I2"))
    assertEquals(normalized.authorMentions(1).affiliationInstitutionIds, Vector("I1"))
    assertEquals(normalized.sourceAuthors.head.affiliationInstitutionIds, Vector("I1", "I2"))
  }

  test("maps OpenAlex topics with subfield parents, topics before concepts") {
    val normalized = OpenAlexNormalizer.normalize(RichWork, provenance).toOption.get
    val topics = normalized.topics

    // Two distinct topic ids; the repeated topic is collapsed, and `concepts` is ignored because
    // `topics` yielded records.
    assertEquals(topics.size, 2)
    assertEquals(
      topics.map(_.topicId),
      Vector(
        StableId.of("topic", Vector("openalex", "T10102")),
        StableId.of("topic", Vector("openalex", "T10555"))
      )
    )
    topics.foreach(topic => assert(StableId.isValid(topic.topicId), topic.topicId))
    assertEquals(topics.map(_.openalexTopicId), Vector(Some("T10102"), Some("T10555")))
    assertEquals(topics.map(_.name), Vector("Protein Measurement", "Analytical Chemistry"))
    assertEquals(
      topics.map(_.normalizedName),
      Vector("protein measurement", "analytical chemistry")
    )
    assertEquals(
      topics.map(_.parentTopicId),
      Vector(Some("subfields/1303"), Some("subfields/1607"))
    )
  }

  test("falls back to concepts when topics are absent, with no invented parent") {
    val json = RichWork.replace("\"topics\":[", "\"unused_topics\":[")
    val normalized = OpenAlexNormalizer.normalize(json, provenance).toOption.get
    assertEquals(normalized.topics.size, 1)
    val topic = normalized.topics.head
    assertEquals(topic.topicId, StableId.of("topic", Vector("openalex", "C41008148")))
    assertEquals(topic.name, "Computer science")
    assertEquals(topic.normalizedName, "computer science")
    assertEquals(topic.openalexTopicId, Some("C41008148"))
    assertEquals(topic.parentTopicId, None)
  }

  test("keeps only a reference to the snapshot for an abstract, never the text") {
    val withAbstract = OpenAlexNormalizer.normalize(RichWork, provenance).toOption.get
    assertEquals(withAbstract.work.abstractTextRef, Some("W42#abstract"))

    // The committed sample shape carries no abstract_inverted_index, so the reference stays None
    // rather than pointing at a record that holds nothing. It does name one institution and no
    // topics.
    val withoutAbstract = OpenAlexNormalizer
      .normalize(TestFixtures.OpenAlexWork, provenance)
      .toOption
      .get
    assertEquals(withoutAbstract.work.abstractTextRef, None)
    assertEquals(withoutAbstract.institutions.size, 1)
    assertEquals(withoutAbstract.institutions.head.name, "Washington University in St. Louis")
    assertEquals(withoutAbstract.topics, Vector.empty[dev.scholarchain.core.domain.Topic])
  }

  test("reads an OpenAlex institution id that carries no display name without inventing a name") {
    val json = RichWork.replace("\"display_name\":\"Example University\"", "\"display_name\":null")
    val normalized = OpenAlexNormalizer.normalize(json, provenance).toOption.get
    assertEquals(normalized.institutions, Vector.empty[dev.scholarchain.core.domain.Institution])
    assertEquals(normalized.authorMentions.head.affiliationInstitutionIds, Vector("I1", "I2"))
  }
}
