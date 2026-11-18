package dev.scholarchain.services

import dev.scholarchain.core.config.ConfigLoader
import dev.scholarchain.rag.remote.JavaHttpTransport
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.http.{JdkHttpServer, ServiceRole, ServiceStack}
import dev.scholarchain.services.runtime.{
  AwsClientFactory,
  AwsPorts,
  AwsRuntime,
  ProductionStoragePolicy,
  RuntimeBootstrap
}

/** The service entry point.
  *
  * Usage:
  * {{{
  *   SCHOLARCHAIN_API_TOKEN=... sbt "services/runMain dev.scholarchain.services.ServiceMain --role=all"
  *   SCHOLARCHAIN_RUNTIME=aws SCHOLARCHAIN_API_TOKEN=... sbt "services/runMain dev.scholarchain.services.ServiceMain"
  * }}}
  *
  * The runtime is selected by `SCHOLARCHAIN_RUNTIME`, which defaults to `local`. Local mode
  * composes the real Phase 9 workflow over the in-memory
  * [[dev.scholarchain.services.runtime.LocalRuntime]]: it does not contact AWS, does not read a
  * credential, does not load the AWS configuration and never prints the token. AWS mode composes
  * the production root in [[dev.scholarchain.services.runtime.AwsRuntime]] behind an explicit `aws`
  * value; that root binds all six workflow ports itself and is supplied the single approved
  * [[ProductionStoragePolicy]] rather than a guessed default. An unrecognised mode is a startup
  * error naming the accepted values; there is no silent fallback.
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
        RuntimeBootstrap.select(sys.env, () => awsEnvironment) match {
          case Left(failure) =>
            failure.messages.foreach(message =>
              System.err.println("scholarchain-services: " + message)
            )
            sys.exit(2)
          case Right(RuntimeBootstrap.Local(runtime)) =>
            serve(
              config,
              role,
              ServiceStack.local(
                config,
                runtime.workflowFactory,
                runtime.graph,
                role,
                () => System.currentTimeMillis()
              )
            )
          case Right(RuntimeBootstrap.Aws(runtime)) =>
            serve(
              config,
              role,
              ServiceStack.composed(
                config,
                runtime.workflowFactory,
                runtime.graph,
                role,
                () => System.currentTimeMillis()
              )
            )
        }
    }
  }

  /** The AWS bindings, evaluated only when `SCHOLARCHAIN_RUNTIME=aws`.
    *
    * `storagePolicy` is [[ProductionStoragePolicy.value]], the single approved production policy
    * whose five values are each backed by recorded evidence; and `ports` is [[AwsPorts.none]]
    * because the composition root binds every workflow port itself and refuses a supplied one.
    * [[dev.scholarchain.services.runtime.StorageConfigMapping.map]] still refuses a `None` policy
    * with the five settings and their owners named, so the refusal path remains for any caller that
    * states nothing rather than this deployment's values.
    */
  private def awsEnvironment: RuntimeBootstrap.AwsEnvironment =
    RuntimeBootstrap.AwsEnvironment(
      loadAppConfig =
        () => ConfigLoader.loadFromSystemEnvironment().left.map(errors => errors.map(_.message)),
      loaderRoleArn = sys.env.getOrElse(AwsRuntime.LoaderRoleEnvironmentVariable, ""),
      storagePolicy = Some(ProductionStoragePolicy.value),
      ports = AwsPorts.none,
      clients = AwsClientFactory.live,
      transport = new JavaHttpTransport()
    )

  /** Start the server and release it on shutdown. */
  private def serve(config: ServiceConfig, role: ServiceRole, stack: ServiceStack): Unit = {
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
