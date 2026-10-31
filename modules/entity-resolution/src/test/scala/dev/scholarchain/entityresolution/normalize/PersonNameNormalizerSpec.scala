package dev.scholarchain.entityresolution.normalize

/** Behavioural specification for [[PersonNameNormalizer]] and [[PersonNameParts]].
  *
  * The cases are the two source forms that bibliographic exports emit, the particle and suffix
  * rules that otherwise split one author into two keys, and the blank inputs a partial export
  * produces. Expected values are literals so a change in the parsing rules fails a test.
  */
class PersonNameNormalizerSpec extends munit.FunSuite {

  test("comma form reads the family first") {
    val parts = PersonNameNormalizer.split("Jensen, Eve")
    assertEquals(parts.displayName, "Jensen, Eve")
    assertEquals(parts.family, "jensen")
    assertEquals(parts.`given`, "eve")
    assertEquals(parts.givenTokens, Vector("eve"))
    assertEquals(parts.particles, Vector.empty[String])
    assertEquals(parts.suffix, None)
    assertEquals(parts.normalised, "eve jensen")
    assertEquals(parts.familyWithParticles, "jensen")
  }

  test("comma form keeps a middle name in the given name") {
    val parts = PersonNameNormalizer.split("Tolkien, John Ronald Reuel")
    assertEquals(parts.family, "tolkien")
    assertEquals(parts.givenTokens, Vector("john", "ronald", "reuel"))
    assertEquals(parts.normalised, "john ronald reuel tolkien")
  }

  test("given-family form puts the final token in the family") {
    val parts = PersonNameNormalizer.split("Eve Jensen")
    assertEquals(parts.family, "jensen")
    assertEquals(parts.`given`, "eve")
    assertEquals(parts.givenTokens, Vector("eve"))
    assertEquals(parts.particles, Vector.empty[String])
  }

  test("multi-token given names are all kept") {
    val parts = PersonNameNormalizer.split("John Ronald Reuel Tolkien")
    assertEquals(parts.givenTokens, Vector("john", "ronald", "reuel"))
    assertEquals(parts.family, "tolkien")
  }

  test("a recognised particle joins the family and leaves the given name") {
    val parts = PersonNameNormalizer.split("Ludwig van Beethoven")
    assertEquals(parts.family, "beethoven")
    assertEquals(parts.particles, Vector("van"))
    assertEquals(parts.`given`, "ludwig")
    assertEquals(parts.givenTokens, Vector("ludwig"))
    assertEquals(parts.familyWithParticles, "van beethoven")
    assertEquals(PersonNameNormalizer.familyKey(parts), "van beethoven")
  }

  test("consecutive particles are all captured") {
    val parts = PersonNameNormalizer.split("Maria de la Cruz")
    assertEquals(parts.family, "cruz")
    assertEquals(parts.particles, Vector("de", "la"))
    assertEquals(parts.`given`, "maria")
  }

  test("the comma form keeps particles on the family side") {
    val parts = PersonNameNormalizer.split("van Beethoven, Ludwig")
    assertEquals(parts.family, "beethoven")
    assertEquals(parts.particles, Vector("van"))
    assertEquals(parts.`given`, "ludwig")
  }

  test("the display name preserves the source spelling while the parts are folded") {
    val parts = PersonNameNormalizer.split("VAN BEETHOVEN")
    assertEquals(parts.displayName, "VAN BEETHOVEN")
    assertEquals(parts.family, "beethoven")
    assertEquals(parts.particles, Vector("van"))
  }

  test("a generational suffix is stored separately") {
    val parts = PersonNameNormalizer.split("John Smith Jr.")
    assertEquals(parts.family, "smith")
    assertEquals(parts.`given`, "john")
    assertEquals(parts.suffix, Some("jr"))
    assertEquals(parts.normalised, "john smith")
    assertEquals(PersonNameNormalizer.initials(parts), "js")
  }

  test("suffix recognition is case-insensitive and limited to the final token") {
    assertEquals(PersonNameNormalizer.split("John Smith III").suffix, Some("iii"))
    assertEquals(PersonNameNormalizer.split("Jr. Smith").suffix, None)
    assertEquals(PersonNameNormalizer.split("Plato").suffix, None)
  }

  test("initials use every given token then the family") {
    assertEquals(PersonNameNormalizer.initialsOf("Eve Jensen"), "ej")
    assertEquals(PersonNameNormalizer.initialsOf("J. Smith"), "js")
    assertEquals(PersonNameNormalizer.initialsOf("NiraJ. Rosebrough"), "nr")
    assertEquals(PersonNameNormalizer.initialsOf("John Ronald Reuel Tolkien"), "jrrt")
  }

  test("blank and null names produce empty parts") {
    val blank = PersonNameNormalizer.split("   ")
    assertEquals(blank.displayName, "   ")
    assertEquals(blank.family, "")
    assertEquals(blank.`given`, "")
    assertEquals(blank.givenTokens, Vector.empty[String])
    assertEquals(blank.particles, Vector.empty[String])
    assertEquals(blank.suffix, None)
    assertEquals(blank.normalised, "")
    assertEquals(blank.familyWithParticles, "")

    val absent = PersonNameNormalizer.split(null)
    assertEquals(absent.displayName, "")
    assertEquals(absent.family, "")
    assertEquals(PersonNameNormalizer.initialsOf(null), "")
  }

  test("initials helpers treat a blank side as disagreement") {
    assert(PersonNameNormalizer.sameInitials("Eve Jensen", "E. Jensen"))
    assert(!PersonNameNormalizer.sameInitials("Eve Jensen", "Adam Jensen"))
    assert(!PersonNameNormalizer.sameInitials("", "E. Jensen"))
    assert(!PersonNameNormalizer.sameInitials(null, null))

    assert(PersonNameNormalizer.firstInitialAgrees("John Smith", "James Doe"))
    assert(!PersonNameNormalizer.firstInitialAgrees("John Smith", "Alice Doe"))
    assert(!PersonNameNormalizer.firstInitialAgrees("", "John Smith"))
    assert(!PersonNameNormalizer.firstInitialAgrees(null, "John Smith"))
  }

  test("personKey combines initials and the family key") {
    assertEquals(PersonNameNormalizer.personKey("Eve Jensen"), "ej|jensen")
    assertEquals(PersonNameNormalizer.personKey("Jensen, Eve"), "ej|jensen")
    assertEquals(PersonNameNormalizer.personKey("Ludwig van Beethoven"), "lb|van beethoven")
  }

  test("personKey is deterministic and idempotent for already-normalised input") {
    val once = PersonNameNormalizer.personKey("Eve Jensen")
    assertEquals(PersonNameNormalizer.personKey("eve jensen"), once)
    assertEquals(PersonNameNormalizer.personKey("  EVE   JENSEN "), once)
    assertEquals(PersonNameNormalizer.personKey(TextNormalizer.normalise("Eve Jensen")), once)
    assertEquals(PersonNameNormalizer.personKey("Eve Jensen"), once)
  }
}
