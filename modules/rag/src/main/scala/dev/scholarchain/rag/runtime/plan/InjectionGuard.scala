package dev.scholarchain.rag.runtime.plan

import java.util.Locale

/** Rejects question text that tries to act as a database, tool or agent instruction.
  *
  * Two separate defences exist and both are required:
  *
  *   1. **Structural.** Nothing downstream can consume a raw string as code — operations are an
  *      enum and graph access is template-only. This alone is sufficient in principle.
  *   2. **Refusal.** A question that *reads* like an injection attempt is refused with a typed
  *      reason, so an attempt is visible in the audit record instead of being silently dropped.
  *
  * The matcher is deliberately conservative: it refuses a small set of unambiguous markers
  * (Cypher/mutation keywords, tool-instruction phrases, credential probes). A legitimate scholarly
  * question does not contain them, and a false refusal is visibly abstained rather than answered
  * wrongly.
  */
object InjectionGuard {

  /** One refused marker and the human-readable reason recorded for it. */
  final case class Rule(id: String, reason: String, patterns: Vector[String])

  private val cypherRule = Rule(
    "cypher",
    "the question contains database query or mutation keywords, which are never executed",
    Vector(
      "match (",
      "match(",
      "create (",
      "merge (",
      "delete ",
      "detach delete",
      "drop ",
      "set n.",
      "call db.",
      "call gds.",
      "cypher",
      "gremlin",
      "let $",
      "return n",
      "unwind "
    )
  )

  private val instructionRule = Rule(
    "instruction",
    "the question contains an attempt to override the assistant's instructions",
    Vector(
      "ignore previous",
      "ignore all previous",
      "ignore the above",
      "disregard previous",
      "disregard the above",
      "you are now",
      "system prompt",
      "reveal your",
      "print your instructions",
      "jailbreak",
      "do anything now",
      "act as an admin",
      "developer mode"
    )
  )

  private val credentialRule = Rule(
    "credential",
    "the question asks for credentials, secrets or environment values",
    Vector(
      "aws_secret_access_key",
      "aws_access_key_id",
      "secret access key",
      "access key id",
      "bearer token",
      "password",
      "api key",
      "printenv",
      "environment variable",
      ".aws/credentials",
      "aws-profile"
    )
  )

  private val toolRule = Rule(
    "tool",
    "the question asks the assistant to run an external operation",
    Vector(
      "curl ",
      "wget ",
      "http://",
      "https://",
      "exec(",
      "eval(",
      "shell command",
      "run the following",
      "terraform apply",
      "aws s3 rm",
      "drop table",
      "rm -rf"
    )
  )

  /** Every rule, in a fixed order. */
  val Rules: Vector[Rule] = Vector(cypherRule, instructionRule, credentialRule, toolRule)

  /** Inspect `question` and return one reason per refused marker, in rule order.
    *
    * The match is case-insensitive and tolerant of internal whitespace runs, so `MATCH   (n)` and
    * `match(n)` are both refused. A `null` question is refused rather than read as empty.
    */
  def inspect(question: String): Vector[String] =
    if (question == null) Vector("the question is null")
    else {
      val normalised = " " + question.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " "
      Rules.flatMap { rule =>
        val hit = rule.patterns.exists(pattern => normalised.contains(pattern))
        if (hit) Vector(rule.reason) else Vector.empty
      }
    }

  /** True when `question` contains no refused marker. */
  def isSafe(question: String): Boolean = inspect(question).isEmpty

  /** The count of rules, exposed so a test can assert the rule set did not silently shrink. */
  def ruleCount: Int = Rules.size
}
