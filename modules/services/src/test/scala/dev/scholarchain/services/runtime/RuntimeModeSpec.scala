package dev.scholarchain.services.runtime

class RuntimeModeSpec extends munit.FunSuite {

  private val variable = RuntimeMode.EnvironmentVariable

  test("the default runtime mode is local when the variable is absent") {
    assertEquals(
      RuntimeMode.fromEnvironment(Map.empty),
      Right[String, RuntimeMode](RuntimeMode.Local)
    )
    assertEquals(
      RuntimeMode.fromEnvironment(Map("SCHOLARCHAIN_API_TOKEN" -> "unrelated")),
      Right[String, RuntimeMode](RuntimeMode.Local)
    )
  }

  test("a blank value is treated as absent, so the default stays local") {
    assertEquals(
      RuntimeMode.fromEnvironment(Map(variable -> "   ")),
      Right[String, RuntimeMode](RuntimeMode.Local)
    )
  }

  test("an explicit local value selects local") {
    assertEquals(
      RuntimeMode.fromEnvironment(Map(variable -> "local")),
      Right[String, RuntimeMode](RuntimeMode.Local)
    )
  }

  test("an explicit aws value selects aws") {
    assertEquals(
      RuntimeMode.fromEnvironment(Map(variable -> "aws")),
      Right[String, RuntimeMode](RuntimeMode.Aws)
    )
  }

  test("the value is trimmed and matched case-insensitively") {
    assertEquals(
      RuntimeMode.fromEnvironment(Map(variable -> "  AWS ")),
      Right[String, RuntimeMode](RuntimeMode.Aws)
    )
  }

  test("an unrecognised value is rejected and names every accepted value") {
    val rejected = RuntimeMode.fromEnvironment(Map(variable -> "staging"))
    assert(rejected.isLeft)
    val message = rejected.left.getOrElse("")
    assert(message.contains(variable), message)
    assert(message.contains("local"), message)
    assert(message.contains("aws"), message)
    assert(!message.contains("staging"), "the rejected value must not be echoed")
  }
}
