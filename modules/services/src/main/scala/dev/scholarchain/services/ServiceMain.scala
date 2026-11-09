package dev.scholarchain.services

import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.http.{JdkHttpServer, ServiceRole, ServiceStack}
import dev.scholarchain.services.runtime.LocalRuntime

/** The local service entry point.
  *
  * Usage:
  * {{{
  *   SCHOLARCHAIN_API_TOKEN=... sbt "services/runMain dev.scholarchain.services.ServiceMain --role=all"
  * }}}
  *
  * The process composes the real Phase 9 workflow over the local in-memory runtime. It does not
  * contact AWS, does not read a credential file, and never prints the token. A live deployment must
  * supply an equivalent `ServiceStack` whose factory uses the Neptune, S3 Vectors and Bedrock
  * adapters; that wiring is Phase 12+ work and is not faked here.
  */
object ServiceMain {

  def main(args: Array[String]): Unit = {
    val role = ServiceRole.fromArgs(args) match {
      case Right(value) => value
      case Left(problem) =>
        System.err.println("scholarchain-services: " + problem)
        System.err.println(
          "scholarchain-services: roles are " + ServiceRole.known.map(_.name).mkString(", ")
        )
        sys.exit(2)
    }

    ServiceConfig.fromEnvironment(sys.env) match {
      case Left(problems) =>
        problems.foreach(problem => System.err.println("scholarchain-services config: " + problem))
        sys.exit(2)
      case Right(config) =>
        val runtime = new LocalRuntime
        val stack = ServiceStack.local(
          config,
          runtime.workflowFactory,
          runtime.graph,
          role,
          () => System.currentTimeMillis()
        )
        val server =
          new JdkHttpServer(config.host, config.port, stack.router, config.maxRequestBytes)
        server.start()
        Runtime.getRuntime.addShutdownHook(
          new Thread(
            new Runnable {
              def run(): Unit = {
                server.stop()
                stack.close()
              }
            },
            "scholarchain-shutdown"
          )
        )
        println(
          "scholarchain-services role=" + role.name + " listening on http://" + config.host +
            ":" + server.boundPort.toString
        )
    }
  }
}
