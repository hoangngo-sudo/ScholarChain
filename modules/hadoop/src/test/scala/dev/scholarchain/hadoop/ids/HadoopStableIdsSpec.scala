package dev.scholarchain.hadoop.ids

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId

class HadoopStableIdsSpec extends munit.FunSuite {

  private val WorkA: String = StableId.of("work", Vector("doi:10.1000/xyz"))
  private val WorkB: String = StableId.of("work", Vector("doi:10.1000/abc"))
  private val MentionA: String = HadoopStableIds.authorMentionId(WorkA, 0, "alice smith")
  private val MentionB: String = HadoopStableIds.authorMentionId(WorkA, 1, "bob jones")
  private val MentionC: String = HadoopStableIds.authorMentionId(WorkA, 2, "carol white")

  test("author-mention id is a pure function of workId, position and normalised name") {
    val first = HadoopStableIds.authorMentionId(WorkA, 0, "alice smith")
    val second = HadoopStableIds.authorMentionId(WorkA, 0, "alice smith")
    assertEquals(first, second)
    assertEquals(first, MentionA)
    assertEquals(first, StableId.of("author-mention", Vector(WorkA, "0", "alice smith")))
    assert(StableId.isValid(first), first)
  }

  test("author-mention id changes with workId, position and name") {
    val positional = HadoopStableIds.authorMentionId(WorkA, 1, "alice smith")
    val renamed = HadoopStableIds.authorMentionId(WorkA, 0, "alice smyth")
    val otherWork = HadoopStableIds.authorMentionId(WorkB, 0, "alice smith")
    val produced = Vector(MentionA, positional, renamed, otherWork)
    assertEquals(produced.distinct.size, 4)
    produced.foreach(id => assert(StableId.isValid(id), id))
  }

  test("coauthor-pair-observation id is deterministic and work-scoped") {
    val pair = HadoopStableIds.coauthorPairObservationId(MentionA, MentionB, WorkA)
    assertEquals(pair, HadoopStableIds.coauthorPairObservationId(MentionA, MentionB, WorkA))
    assertEquals(
      pair,
      StableId.of("coauthor-pair-observation", Vector(MentionA, MentionB, WorkA))
    )
    assertNotEquals(pair, HadoopStableIds.coauthorPairObservationId(MentionA, MentionB, WorkB))
    assert(StableId.isValid(pair), pair)
  }

  test("coauthor-pair-observation id is order-sensitive, so callers must canonicalise first") {
    val forward = HadoopStableIds.coauthorPairObservationId(MentionA, MentionB, WorkA)
    val reversed = HadoopStableIds.coauthorPairObservationId(MentionB, MentionA, WorkA)
    assertNotEquals(forward, reversed)
    val fromA = HadoopStableIds.canonicalPair(MentionA, MentionB)
    val fromB = HadoopStableIds.canonicalPair(MentionB, MentionA)
    assertEquals(fromA, fromB)
    assertEquals(
      HadoopStableIds.coauthorPairObservationId(fromA._1, fromA._2, WorkA),
      HadoopStableIds.coauthorPairObservationId(fromB._1, fromB._2, WorkA)
    )
  }

  test("publication-team id is deterministic and changes with work and with order") {
    val ordered = Vector(MentionA, MentionB, MentionC)
    val team = HadoopStableIds.publicationTeamId(WorkA, ordered)
    assertEquals(team, HadoopStableIds.publicationTeamId(WorkA, ordered))
    assertEquals(
      team,
      StableId.of("publication-team", Vector(WorkA, ordered.mkString("\u001f")))
    )
    assertNotEquals(team, HadoopStableIds.publicationTeamId(WorkB, ordered))
    assertNotEquals(team, HadoopStableIds.publicationTeamId(WorkA, ordered.reverse))
    assert(StableId.isValid(team), team)
  }

  test("venue id includes the source code") {
    val dblp = HadoopStableIds.venueId(SourceType.Dblp, "journal of tests")
    val openAlex = HadoopStableIds.venueId(SourceType.OpenAlex, "journal of tests")
    assertNotEquals(dblp, openAlex)
    assertEquals(dblp, HadoopStableIds.venueId(SourceType.Dblp, "journal of tests"))
    assertEquals(dblp, StableId.of("venue", Vector("DBLP", "journal of tests")))
    assertEquals(openAlex, StableId.of("venue", Vector("OPENALEX", "journal of tests")))
    assert(StableId.isValid(dblp), dblp)
    assert(StableId.isValid(openAlex), openAlex)
  }

  test("canonicalPair returns the ids in ascending lexicographic order") {
    assertEquals(HadoopStableIds.canonicalPair("b", "a"), ("a", "b"))
    assertEquals(HadoopStableIds.canonicalPair("a", "b"), ("a", "b"))
    assertEquals(HadoopStableIds.canonicalPair("a", "a"), ("a", "a"))
    val expected =
      if (MentionA.compareTo(MentionC) <= 0) (MentionA, MentionC) else (MentionC, MentionA)
    assertEquals(HadoopStableIds.canonicalPair(MentionC, MentionA), expected)
    assertEquals(HadoopStableIds.canonicalPair(MentionA, MentionC), expected)
  }

  test("every produced id passes StableId.isValid") {
    val produced = Vector(
      MentionA,
      MentionB,
      MentionC,
      HadoopStableIds.coauthorPairObservationId(MentionA, MentionB, WorkA),
      HadoopStableIds.publicationTeamId(WorkA, Vector(MentionA, MentionB, MentionC)),
      HadoopStableIds.venueId(SourceType.Dblp, "journal of tests")
    )
    produced.foreach(id => assert(StableId.isValid(id), id))
  }
}
