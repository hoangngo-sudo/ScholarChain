package dev.scholarchain.tests.hadoop

import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.DblpRecordScanner
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer
import dev.scholarchain.hadoop.pair.PairGenerator

// Adversarial duplicate identities.
//
// None of the pure layers de-duplicates. That is deliberate: a silent merge
// would destroy the evidence a counter needs. Each assertion below records which
// layer sees the duplicate, so the job layer can count it. `DBLP_DUPLICATE_KEY`
// is reserved for a later dedup stage and is NOT emitted in Phase 4: duplicate
// identifier claims are detected by `IdentifierJoinPrepJob` and duplicate work
// observations by `PublicationTeamJob`, both counted in `DUPLICATE_RECORDS`.
class AdversarialDuplicateIdSpec extends munit.FunSuite {

  import AdversarialFixtures.article
  import AdversarialFixtures.code
  import AdversarialFixtures.document
  import AdversarialFixtures.tag

  test("the same DBLP key twice in one document surfaces both records") {
    val duplicated = document(
      article("dup", tag("title", "One") + tag("author", "A") + tag("year", "2001")),
      article("dup", tag("title", "Two") + tag("author", "B") + tag("year", "2002"))
    )
    val records = AdversarialFixtures.recordXml(DblpRecordScanner.scan(duplicated).toVector)
    // Proves: the scanner keeps both boundaries, so nothing upstream of the job
    // layer can count the collision. Consolidation is a job-layer decision, not a
    // parser one: the parser must return two successes, not one success and one
    // reject. `DBLP_DUPLICATE_KEY` is reserved for a later dedup stage and is not
    // emitted in Phase 4; the observable counter is `DUPLICATE_RECORDS` in
    // `IdentifierJoinPrepJob`/`PublicationTeamJob`.
    assertEquals(records.size, 2)
    val parsed = records.map(DblpRecordParser.parse)
    assertEquals(parsed.map(code), Vector(None, None))
    assertEquals(parsed.map(_.toOption.map(_.key)), Vector(Some("dup"), Some("dup")))
    assertEquals(parsed.map(_.toOption.map(_.title)), Vector(Some("One"), Some("Two")))
    assertEquals(ReasonCodes.DblpDuplicateKey, "DBLP_DUPLICATE_KEY")
    assert(
      !parsed.flatMap(result => code(result)).contains(ReasonCodes.DblpDuplicateKey),
      "DBLP_DUPLICATE_KEY is reserved for a later dedup stage; no Phase 4 parse may emit it"
    )
  }

  test("the same DOI in three spellings normalises to one identifier key") {
    val spellings = Vector(
      "https://doi.org/10.1016/S0021-9258(19)52451-6",
      "doi:10.1016/s0021-9258(19)52451-6",
      "DOI:10.1016%2Fs0021-9258%2819%2952451-6"
    )
    val keys = spellings.map(spelling => IdentifierNormalizer.doi(spelling).toOption.map(_.key))
    assertEquals(keys.distinct.size, 1)
    assertEquals(keys.head, Some("doi:10.1016/s0021-9258(19)52451-6"))
    // Proves: the join key is identifier-driven, so two source rows for one
    // work collide on `key` and the identifier-join counter - not the parser -
    // must record the extra row.
    assertEquals(keys, Vector.fill(3)(keys.head))
  }

  test("one DOI yields one work id, so a duplicate row is detectable only by id") {
    val first = IdentifierNormalizer.doi("https://doi.org/10.1000/xyz").toOption.map(_.key)
    val second = IdentifierNormalizer.doi("doi:10.1000/XYZ").toOption.map(_.key)
    assertEquals(first, second)
    val firstWork = first.flatMap(key => StableIdentifiers.workId("doi", key).toOption)
    val secondWork = second.flatMap(key => StableIdentifiers.workId("doi", key).toOption)
    assertEquals(firstWork, secondWork)
    assert(firstWork.exists(_.startsWith("sch1:")), firstWork.toString)
    // Proves: two works carrying the same DOI cannot be told apart downstream
    // by id, so losing the second row would be silent without a counter.
  }

  test("one ORCID with two display names is one researcher but two mention ids") {
    val orcid = IdentifierNormalizer.orcid("https://orcid.org/0000-0002-1825-0097")
    val externalId = orcid.toOption.map(_.key)
    assertEquals(externalId, Some("orcid:0000-0002-1825-0097"))
    val researcher = externalId.flatMap(id => StableIdentifiers.researcherId(id).toOption)
    assert(researcher.exists(_.startsWith("sch1:")), researcher.toString)
    // Identity is identifier-driven: the display-name variant does not change it.
    assertEquals(researcher, externalId.flatMap(id => StableIdentifiers.researcherId(id).toOption))

    val alice = HadoopStableIds.authorMentionId(
      "work-1",
      0,
      NameNormalizer.normalizeName("Alice Smith")
    )
    val alicia = HadoopStableIds.authorMentionId(
      "work-1",
      0,
      NameNormalizer.normalizeName("Alicia Smith")
    )
    // Proves: the mention id is name-driven and position-driven, so two
    // spellings of the same ORCID-backed person stay two rows until entity
    // resolution merges them. The merge must be counted, never silent.
    assert(alice != alicia, "two display names must not collapse into one mention id")
    assertEquals(alice, HadoopStableIds.authorMentionId("work-1", 0, "alice smith"))
  }

  test("duplicate mention ids keep the self-pair and distinctPairs consolidates it") {
    val mentions = Vector("m0", "m1", "m1", "m2")
    val selfPair = ("m1", "m1")
    val pairs = PairGenerator.pairs(mentions)
    // Four mentions give n*(n-1)/2 = 6 pairs; the repeated id produces the
    // self-pair (m1, m1) exactly once and duplicates (m0, m1) and (m1, m2).
    assertEquals(pairs.size, 6)
    assertEquals(pairs.count(pair => pair == selfPair), 1)
    assertEquals(pairs.distinct.size, 4)
    val distinct = PairGenerator.distinctPairs(mentions)
    assertEquals(distinct.size, 4)
    assert(distinct.contains(selfPair), distinct.toString)
    // Proves: the raw pair stream keeps every observation, so the job layer can
    // count 6 observations against 4 distinct pairs instead of silently
    // reporting 4. A self-pair is preserved as evidence of a duplicated mention
    // id, not quietly flattened.
    assertEquals(PairGenerator.orderedPairs(mentions).size, 6)
    assertEquals(
      PairGenerator.orderedPairs(mentions).filter(_.firstIndex == 1).map(_.secondIndex),
      Vector(2, 3)
    )
  }
}
