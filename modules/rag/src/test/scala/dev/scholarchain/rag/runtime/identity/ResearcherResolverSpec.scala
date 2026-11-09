package dev.scholarchain.rag.runtime.identity

import dev.scholarchain.rag.runtime.fixture.CollaborationFixture

/** Focused tests for name resolution: ambiguity, unknown names, confidence and abstention.
  *
  * The suite exists to prove the Phase 9 gate line "ambiguous researcher names do not silently
  * resolve to one identity".
  */
class ResearcherResolverSpec extends munit.FunSuite {

  private val resolver = new ResearcherResolverAgent(CollaborationFixture.directory)

  // ---------------------------------------------------------------- exact resolution

  test("an unambiguous exact name resolves to its canonical id") {
    val resolution = resolver.resolve("Ada Lovelace")
    assert(resolution.isResolved, resolution.reason.getOrElse(""))
    assertEquals(resolution.matched.map(_.canonicalId), Some(CollaborationFixture.AdaId))
    assert(resolution.confidence >= 0.8, resolution.confidence.toString)
  }

  test("an alias resolves to the same canonical id") {
    val resolution = resolver.resolve("A. Lovelace")
    assertEquals(resolution.matched.map(_.canonicalId), Some(CollaborationFixture.AdaId))
  }

  test("a reordered name resolves to the same canonical id") {
    val resolution = resolver.resolve("Lovelace, Ada")
    assertEquals(resolution.matched.map(_.canonicalId), Some(CollaborationFixture.AdaId))
  }

  test("a diacritic-insensitive spelling resolves to the same canonical id") {
    val directory = InMemoryResearcherDirectory(
      Vector(
        DirectoryResearcher(
          canonicalId = CollaborationFixture.AdaId,
          displayName = "José Álvarez",
          affiliations = Vector("Analytical Engine Institute")
        )
      )
    )
    val resolution = new ResearcherResolverAgent(directory).resolve("Jose Alvarez")
    assertEquals(resolution.matched.map(_.canonicalId), Some(CollaborationFixture.AdaId))
  }

  test("a name whose tokens are contained in the recorded name resolves") {
    val resolution = resolver.resolve("Lovelace")
    assertEquals(resolution.matched.map(_.canonicalId), Some(CollaborationFixture.AdaId))
  }

  // ---------------------------------------------------------------- ambiguity

  test("a duplicated name is reported as ambiguous, never silently resolved") {
    val resolution = resolver.resolve("J. Smith")
    assert(!resolution.isResolved)
    assert(resolution.isAmbiguous, "expected the two J. Smith identities to be candidates")
    assert(resolution.candidates.size >= 2, resolution.candidates.size.toString)
    assertEquals(resolution.matched, None)
    assert(
      resolution.candidates
        .map(_.researcher.canonicalId)
        .toSet
        .contains(CollaborationFixture.SmithOneId),
      resolution.candidates.mkString(", ")
    )
    assert(
      resolution.candidates
        .map(_.researcher.canonicalId)
        .toSet
        .contains(CollaborationFixture.SmithTwoId),
      resolution.candidates.mkString(", ")
    )
  }

  test("an ambiguous name carries the context needed to disambiguate") {
    val resolution = resolver.resolve("J. Smith")
    assert(
      resolution.candidates.forall(_.researcher.affiliations.nonEmpty),
      "each candidate must carry its affiliation for a human to choose"
    )
  }

  test("an ambiguous name preserves its source identifiers and confidence") {
    val resolution = resolver.resolve("J. Smith")
    resolution.candidates.foreach { candidate =>
      assert(
        candidate.researcher.sourceIdentifiers.nonEmpty,
        "a candidate must carry the source identifiers it was built from"
      )
      assert(
        candidate.confidence > 0.0 && candidate.confidence <= 1.0,
        candidate.confidence.toString
      )
    }
  }

  // ---------------------------------------------------------------- abstention

  test("an unknown name abstains with a reason") {
    val resolution = resolver.resolve("Nobody In Particular")
    assert(!resolution.isResolved)
    assertEquals(resolution.matched, None)
    assertEquals(resolution.candidates, Vector.empty)
    assert(resolution.reason.exists(_.contains("no researcher")), resolution.reason.getOrElse(""))
  }

  test("a blank name abstains") {
    assert(!resolver.resolve("   ").isResolved)
  }

  test("resolveAll preserves request order and reports completeness") {
    val set = resolver.resolveAll(Vector("Ada Lovelace", "Grace Hopper"))
    assert(set.isComplete)
    assertEquals(
      set.resolved.map(_.canonicalId),
      Vector(CollaborationFixture.AdaId, CollaborationFixture.GraceId)
    )
  }

  test("resolveAll with an ambiguous member is not complete") {
    val set = resolver.resolveAll(Vector("Ada Lovelace", "J. Smith"))
    assert(!set.isComplete)
    assertEquals(set.ambiguous.size, 1)
    assert(set.resolved.exists(_.canonicalId == CollaborationFixture.AdaId))
    assert(!set.resolved.exists(_.canonicalId == CollaborationFixture.SmithOneId))
  }

  test("resolveAll with an unknown member is not complete") {
    val set = resolver.resolveAll(Vector("Ghost Writer"))
    assert(!set.isComplete)
    assertEquals(set.unresolved.size, 1)
  }

  // ---------------------------------------------------------------- policy

  test("the resolution policy is valid and versioned") {
    assert(ResolutionPolicy.Default.isValid)
    assertEquals(ResolutionPolicy.Version, "phase-09-resolver-1")
  }

  test("a context bonus alone cannot reach the resolution threshold") {
    // A shared affiliation can only add a capped bonus, so a name that does not match cannot be
    // resolved purely because the question mentioned the right institution.
    val resolution = resolver.resolve("Analytical Engine Institute")
    assert(!resolution.isResolved)
  }

  test("resolution is deterministic across repeated calls") {
    val first = resolver.resolve("J. Smith")
    val second = resolver.resolve("J. Smith")
    assertEquals(
      first.candidates.map(_.researcher.canonicalId),
      second.candidates.map(_.researcher.canonicalId)
    )
  }

  test("the resolution renders every candidate for the audit record") {
    val rendered = resolver.resolveAll(Vector("J. Smith")).render
    assert(rendered.contains("ambiguous"), rendered)
    assert(rendered.contains("resolutionPolicyVersion"), rendered)
  }

  test("M4: resolveAll passes its context to the scoring stage") {
    // Discriminating case for the workflow's `resolveAll(names, context)` plumbing. The single-token
    // context "compilers" is the normalised form `NameNormaliser` produces for a shared affiliation,
    // so the phrase match in `shared` works, and SmithOne's recorded affiliation is split into
    // tokens that include "compilers" here. Without any context both Smiths tie at 0.90; with the
    // context one candidate receives the capped affiliation bonus. Pre-fix the workflow passed no
    // context at all, so no context could ever reach this branch through it.
    val directory = InMemoryResearcherDirectory(
      Vector(
        CollaborationFixture.SmithOne.copy(affiliations = Vector("Compilers")),
        CollaborationFixture.SmithTwo
      )
    )
    val scoped = new ResearcherResolverAgent(directory)
    val q = "Which community does J. Smith in compilers belong to?"
    val withContext = scoped.resolveAll(Vector("J. Smith"), q).resolutions.head
    assert(
      withContext.candidates.head.confidence > withContext.candidates(1).confidence,
      withContext.candidates.map(c => c.researcher.canonicalId -> c.confidence).mkString(", ")
    )
    assertEquals(
      withContext.candidates.head.researcher.canonicalId,
      CollaborationFixture.SmithOneId
    )

    // The same name and directory with no context ties: it is the context that separates them.
    val withoutContext = scoped.resolveAll(Vector("J. Smith")).resolutions.head
    assertEquals(
      withoutContext.candidates.head.confidence,
      withoutContext.candidates(1).confidence
    )
  }
}
