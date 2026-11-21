package dev.scholarchain.services

import org.slf4j.{Logger, LoggerFactory}

/** The service's logging must never emit AWS request signing.
  *
  * Without `src/main/resources/logback.xml`, logback's default configuration logs at DEBUG, and
  * under `SCHOLARCHAIN_RUNTIME=aws` the AWS SDK then writes `x-amz-security-token` and
  * `Authorization` headers to CloudWatch (docs/agent-runs/phase-15/runtime-aws-runbook.md). These
  * assertions use only the SLF4J API, so they test what the running service actually sees.
  */
class LoggingConfigSpec extends munit.FunSuite {

  private def logger(name: String): Logger = LoggerFactory.getLogger(name)

  test("the root logger is INFO: info is enabled, debug is not") {
    val root = logger(Logger.ROOT_LOGGER_NAME)
    assert(root.isInfoEnabled, "root INFO must stay enabled")
    assert(!root.isDebugEnabled, "root DEBUG must be off; the default configuration is DEBUG")
  }

  test("AWS SDK request and signing loggers emit nothing below WARN") {
    Vector(
      "software.amazon.awssdk",
      "software.amazon.awssdk.request",
      "software.amazon.awssdk.auth.signer.internal.AbstractAws4Signer",
      "software.amazon.awssdk.http.auth.aws.internal.signer.DefaultV4RequestSigner",
      "software.amazon.awssdk.core.interceptor.ExecutionInterceptorChain"
    ).foreach { name =>
      val l = logger(name)
      assert(!l.isDebugEnabled, name + " must not log at DEBUG")
      assert(!l.isInfoEnabled, name + " must not log at INFO")
      assert(l.isWarnEnabled, name + " must still log warnings")
    }
  }

  test("HTTP client wire and header loggers emit nothing below WARN") {
    Vector(
      "org.apache.hc.client5.http.headers",
      "org.apache.hc.client5.http.wire",
      "org.apache.http.wire"
    )
      .foreach { name =>
        val l = logger(name)
        assert(!l.isDebugEnabled, name + " must not log at DEBUG")
        assert(!l.isInfoEnabled, name + " must not log at INFO")
      }
  }
}
