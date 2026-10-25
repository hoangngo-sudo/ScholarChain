package dev.scholarchain.core.ids

import dev.scholarchain.core.validation.ValidationError

class StableIdSpec extends munit.FunSuite {

  test("sha256Hex matches a known vector") {
    assertEquals(
      StableId.sha256Hex("abc"),
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    )
  }

  test("the same kind and fields always produce the same id") {
    val first = StableId.of("work", Vector("authoritative", "doi", "10.1000/x"))
    val second = StableId.of("work", Vector("authoritative", "doi", "10.1000/x"))
    assertEquals(first, second)
    assert(StableId.isValid(first))
    assertEquals(first.length, "sch1:".length + 64)
  }

  test("different kinds never collide on identical fields") {
    val work = StableId.of("work", Vector("same", "fields"))
    val researcher = StableId.of("researcher", Vector("same", "fields"))
    assertNotEquals(work, researcher)
  }

  test("length-prefixed fields cannot be re-split to the same payload") {
    val split = StableId.of("work", Vector("ab", "c"))
    val other = StableId.of("work", Vector("a", "bc"))
    assertNotEquals(split, other)
  }

  test("the field separator inside a value cannot impersonate a separator") {
    val embedded = StableId.of("work", Vector("a\u001fb", "c"))
    val structural = StableId.of("work", Vector("a", "b", "c"))
    assertNotEquals(embedded, structural)
    assertNotEquals(embedded, StableId.of("work", Vector("a", "b\u001fc")))
  }

  test("validate accepts only the documented shape") {
    assertEquals(StableId.validate("id", "sch1:" + ("0" * 64)), Right(()))
    assert(StableId.isValid("sch1:" + ("a" * 64)))
  }

  test("validate rejects null, blank, wrong prefix, wrong length and non-hex") {
    val cases = Vector(
      null,
      "",
      "   ",
      "sch2:" + ("a" * 64),
      "sch1:" + ("a" * 63),
      "sch1:" + ("a" * 65),
      "sch1:" + ("A" * 64),
      "sch1:" + ("g" * 64)
    )
    cases.foreach { value =>
      assert(StableId.validate("id", value).isLeft, "expected rejection for " + value)
      assert(!StableId.isValid(value))
    }
  }

  test("validate rejects a non-hex digit with a typed error") {
    StableId.validate("id", "sch1:" + ("a" * 63) + "z") match {
      case Left(error: ValidationError.MalformedStableId) =>
        assertEquals(error.code, "MALFORMED_STABLE_ID")
      case other => fail("expected MalformedStableId, got " + other)
    }
  }

  test("validateSha256Hex accepts only 64 lowercase hex characters") {
    assertEquals(StableId.validateSha256Hex("digest", "0" * 64), Right(()))
    assert(StableId.validateSha256Hex("digest", "0" * 63).isLeft)
    assert(StableId.validateSha256Hex("digest", "F" * 64).isLeft)
    assert(StableId.validateSha256Hex("digest", null).isLeft)
  }
}
