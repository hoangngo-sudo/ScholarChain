package dev.scholarchain.services.http

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

import com.sun.net.httpserver.{HttpExchange, HttpHandler, HttpServer}
import org.slf4j.LoggerFactory

/** The JDK HTTP adapter.
  *
  * It reads a bounded body, converts the exchange into the transport-neutral [[HttpRequest]], calls
  * the router, and writes the response. All policy lives in the router; this class only moves
  * bytes.
  *
  * The JDK server is chosen for Phase 10 because it adds no dependency (see `decisions.md` D1). The
  * worker pool is fixed, so a slow request consumes a bounded thread rather than an unbounded one.
  */
final class JdkHttpServer(
    host: String,
    port: Int,
    router: Router,
    maxRequestBytes: Int,
    poolSize: Int = 16
) {

  private val logger = LoggerFactory.getLogger(classOf[JdkHttpServer])
  private val server = HttpServer.create(new InetSocketAddress(host, port), 0)
  private val executor =
    Executors.newFixedThreadPool(
      math.max(1, poolSize),
      ServiceStack.daemonThreads("scholarchain-http")
    )

  server.setExecutor(executor)
  server.createContext(
    "/",
    new HttpHandler {
      def handle(exchange: HttpExchange): Unit = serve(exchange)
    }
  )

  def start(): Unit = server.start()

  /** The bound port, useful when the caller asked for port 0. */
  def boundPort: Int = server.getAddress.getPort

  def stop(): Unit = {
    server.stop(0)
    executor.shutdownNow(): Unit
  }

  private def serve(exchange: HttpExchange): Unit = {
    try {
      val body = readBody(exchange)
      val headers = new scala.collection.mutable.HashMap[String, String]
      exchange.getRequestHeaders.forEach { (name, values) =>
        if (values != null && !values.isEmpty)
          headers.put(name.toLowerCase(java.util.Locale.ROOT), values.get(0)): Unit
      }
      val uri = exchange.getRequestURI
      val request = HttpRequest(
        method = exchange.getRequestMethod.toUpperCase(java.util.Locale.ROOT),
        path = Option(uri.getRawPath).getOrElse("/"),
        query = HttpRequest.parseQuery(uri.getRawQuery),
        headers = headers.toMap,
        body = body.text
      )
      val response =
        if (body.tooLarge) router.payloadTooLarge(request) else router.handle(request)
      val bytes = response.body.getBytes(StandardCharsets.UTF_8)
      response.headers.foreach { case (name, value) =>
        exchange.getResponseHeaders.set(name, value)
      }
      exchange.sendResponseHeaders(response.status, bytes.length.toLong)
      val out = exchange.getResponseBody
      try {
        out.write(bytes)
        out.flush()
      } finally out.close()
    } catch {
      case error: Throwable =>
        logger.warn("http adapter failed: {}", error.getClass.getSimpleName)
        try {
          val request = HttpRequest(
            method = Option(exchange.getRequestMethod).getOrElse("GET"),
            path = Option(exchange.getRequestURI)
              .flatMap(uri => Option(uri.getRawPath))
              .getOrElse("/")
          )
          val response = router.internalError(request)
          val bytes = response.body.getBytes(StandardCharsets.UTF_8)
          val out = exchange.getResponseBody
          try {
            response.headers.foreach { case (name, value) =>
              exchange.getResponseHeaders.set(name, value)
            }
            exchange.sendResponseHeaders(response.status, bytes.length.toLong)
            out.write(bytes)
            out.flush()
          } finally out.close()
        } catch { case _: Throwable => () }
    } finally exchange.close()
  }

  private def readBody(exchange: HttpExchange): Body = {
    val input = exchange.getRequestBody
    val buffer = new Array[Byte](8192)
    val output = new ByteArrayOutputStream()
    var total = 0
    var done = false
    var tooLarge = false
    while (!done) {
      val read = input.read(buffer)
      if (read < 0) done = true
      else {
        total += read
        if (total > maxRequestBytes) {
          tooLarge = true
          done = true
        } else output.write(buffer, 0, read)
      }
    }
    try input.close()
    catch { case _: Throwable => () }
    Body(new String(output.toByteArray, StandardCharsets.UTF_8), tooLarge)
  }

  private final case class Body(text: String, tooLarge: Boolean)
}
