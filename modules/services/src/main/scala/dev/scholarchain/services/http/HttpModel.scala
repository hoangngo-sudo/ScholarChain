package dev.scholarchain.services.http

/** A transport-neutral request.
  *
  * Header names are stored lower case and looked up case-insensitively. `query` keeps every value
  * for a repeated parameter so a caller cannot smuggle a second value past validation.
  */
final case class HttpRequest(
    method: String,
    path: String,
    query: Map[String, Vector[String]] = Map.empty,
    headers: Map[String, String] = Map.empty,
    body: String = ""
) {

  def header(name: String): Option[String] =
    headers.get(name.toLowerCase(java.util.Locale.ROOT))

  def queryOne(name: String): Option[String] =
    query.get(name).flatMap(_.headOption)

  def queryAll(name: String): Vector[String] =
    query.getOrElse(name, Vector.empty)

  /** The path split into non-empty segments. */
  def segments: Vector[String] =
    path.split("/").toVector.filter(_.nonEmpty)
}

/** A transport-neutral response. */
final case class HttpResponse(
    status: Int,
    headers: Vector[(String, String)] = Vector.empty,
    body: String = ""
) {

  def header(name: String): Option[String] =
    headers.find(_._1.equalsIgnoreCase(name)).map(_._2)

  def withHeader(name: String, value: String): HttpResponse =
    copy(headers = headers :+ (name -> value))
}

object HttpRequest {

  /** Parse a query string into a map that preserves repeated keys. */
  def parseQuery(raw: String): Map[String, Vector[String]] = {
    if (raw == null || raw.isEmpty) Map.empty
    else {
      val pairs = raw.split("&").toVector.filter(_.nonEmpty).map { pair =>
        val index = pair.indexOf('=')
        if (index < 0) decode(pair) -> ""
        else decode(pair.substring(0, index)) -> decode(pair.substring(index + 1))
      }
      pairs.groupBy(_._1).view.mapValues(_.map(_._2)).toMap
    }
  }

  private def decode(value: String): String =
    try java.net.URLDecoder.decode(value, "UTF-8")
    catch { case _: IllegalArgumentException => value }
}

object ContentTypes {
  val Json: String = "application/json"
  val Text: String = "text/plain; charset=utf-8"

  def isJson(value: String): Boolean = {
    val mediaType = Option(value).getOrElse("").split(";").headOption.getOrElse("").trim
    mediaType.equalsIgnoreCase(Json)
  }
}
