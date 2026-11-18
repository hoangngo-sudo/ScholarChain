package dev.scholarchain.services.runtime

import scala.util.control.NonFatal

import dev.scholarchain.core.config.AppConfig
import dev.scholarchain.rag.remote.HttpTransport

/** Selects and composes the runtime for this process.
  *
  * The switch is [[RuntimeMode]]. `local` is the default, so a process started without
  * `SCHOLARCHAIN_RUNTIME` composes [[LocalRuntime]] and cannot reach AWS. `aws` is selected only by
  * naming it, and even then every dependency the AWS root needs is supplied lazily: the
  * [[AwsEnvironment]] thunk is not evaluated in local mode, so `local` cannot load the AWS
  * configuration, build a client, resolve a secret or read a loader role ARN.
  *
  * No case throws. A failure is a [[Failure]] whose messages are safe to print.
  */
object RuntimeBootstrap {

  /** Everything the `aws` path needs, built only when that mode is selected.
    *
    * `loadAppConfig` is a thunk because configuration loading has its own error surface and must
    * not run in local mode. The loader role ARN is a value the process reads from its environment;
    * `toString` is redacted so an incidental log line cannot carry it.
    */
  final case class AwsEnvironment(
      loadAppConfig: () => Either[Vector[String], AppConfig],
      loaderRoleArn: String,
      storagePolicy: Option[StoragePolicy],
      ports: AwsPorts,
      clients: AwsClientFactory,
      transport: HttpTransport
  ) {

    /** A redacted rendering: the loader role ARN and every configured value are omitted. */
    override def toString: String = "AwsEnvironment(details=redacted)"
  }

  /** What the process will run. */
  sealed trait Selection extends Product with Serializable

  /** The in-memory runtime. */
  final case class Local(runtime: LocalRuntime) extends Selection

  /** The AWS production root. */
  final case class Aws(runtime: AwsRuntime) extends Selection

  /** A startup refusal: one message per line, already redacted. */
  final case class Failure(messages: Vector[String]) {

    /** The messages joined by newlines. */
    def render: String = messages.mkString("\n")
  }

  /** Resolve the mode and compose its runtime.
    *
    * @param env
    *   the process environment, supplied explicitly so a test never mutates `sys.env`
    * @param awsEnvironment
    *   the AWS bindings, evaluated only when the mode is [[RuntimeMode.Aws]]
    */
  def select(
      env: Map[String, String],
      awsEnvironment: () => AwsEnvironment
  ): Either[Failure, Selection] =
    RuntimeMode.fromEnvironment(env) match {
      case Left(problem) => Left(Failure(Vector(problem)))
      case Right(RuntimeMode.Local) => Right(Local(new LocalRuntime))
      case Right(RuntimeMode.Aws) =>
        if (awsEnvironment == null)
          Left(Failure(Vector("the aws runtime cannot start: no environment was supplied")))
        else {
          val environment = awsEnvironment()
          if (environment == null)
            Left(Failure(Vector("the aws runtime cannot start: no environment was supplied")))
          else
            loaded(environment) match {
              case Left(problems) =>
                Left(Failure(problems.map(problem => "configuration: " + problem)))
              case Right(appConfig) =>
                AwsRuntime.compose(
                  appConfig = appConfig,
                  loaderRoleArn = environment.loaderRoleArn,
                  policy = environment.storagePolicy,
                  ports = environment.ports,
                  clients = environment.clients,
                  transport = environment.transport
                ) match {
                  case Left(error) => Left(Failure(error.lines))
                  case Right(runtime) => Right(Aws(runtime))
                }
            }
        }
    }

  private def loaded(
      environment: AwsEnvironment
  ): Either[Vector[String], AppConfig] =
    if (environment.loadAppConfig == null)
      Left(Vector("no configuration loader was supplied"))
    else
      try environment.loadAppConfig()
      catch {
        case NonFatal(error) =>
          Left(Vector("the configuration loader failed with " + error.getClass.getSimpleName))
      }
}
