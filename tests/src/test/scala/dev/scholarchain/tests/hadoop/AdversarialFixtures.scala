package dev.scholarchain.tests.hadoop

import dev.scholarchain.hadoop.contract.RejectReason

// Shared, deterministic fixtures for the Phase 4 Order C adversarial suites.
//
// Every helper is pure: no file, no network, no clock, no random source and no
// mutable state. `caught` exists so a suite can prove that a hostile input
// reaches a typed reject instead of an unhandled throw.
object AdversarialFixtures {

  // One `<article>` element. `body` is the raw inner markup.
  def article(key: String, body: String): String =
    "<article key=\"" + key + "\">" + body + "</article>"

  // One `<name>value</name>` element.
  def tag(name: String, value: String): String =
    "<" + name + ">" + value + "</" + name + ">"

  // A record body that satisfies every Phase 4 mandatory field.
  def minimalBody(
      title: String = "Adversarial Study",
      author: String = "Alice Alpha",
      year: String = "2021"
  ): String =
    tag("title", title) + tag("author", author) + tag("year", year)

  // A complete, valid record.
  def validRecord(key: String = "conf/adversarial/1"): String =
    article(key, minimalBody())

  // Wrap records in the DBLP document envelope.
  def document(records: String*): String =
    "<dblp>" + records.mkString + "</dblp>"

  // Reason codes of every boundary reject, in scan order.
  def rejectCodes(items: Vector[dev.scholarchain.hadoop.dblp.ScannedItem]): Vector[String] =
    items.collect { case dev.scholarchain.hadoop.dblp.ScannedItem.Reject(value) =>
      value.reason.code
    }

  // Raw XML of every complete record, in scan order.
  def recordXml(items: Vector[dev.scholarchain.hadoop.dblp.ScannedItem]): Vector[String] =
    items.collect { case dev.scholarchain.hadoop.dblp.ScannedItem.Record(value) =>
      value.rawXml
    }

  // The reject code of an `Either`, or `None` when the call produced a value.
  def code(result: Either[RejectReason, Any]): Option[String] =
    result.left.toOption.map(_.code)

  // The reject detail of an `Either`, or `None` when the call produced a value.
  def detail(result: Either[RejectReason, Any]): Option[String] =
    result.left.toOption.map(_.detail)

  // Evaluate `body`, turning any `Throwable` into `Left`. `Right` means the
  // call returned normally, whatever it returned.
  def caught[A](body: => A): Either[String, A] =
    try Right(body)
    catch {
      case error: Throwable =>
        Left(error.getClass.getName + ": " + error.getMessage)
    }
}
