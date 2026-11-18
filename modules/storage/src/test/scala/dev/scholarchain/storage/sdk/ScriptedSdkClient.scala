package dev.scholarchain.storage.sdk

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

import scala.collection.mutable

/** A scripted AWS SDK client backed by a dynamic proxy.
  *
  * The runtime takes an SDK client interface, so a dynamic proxy is enough to prove request mapping
  * and error mapping without a network call and without implementing every method of the service
  * interface. Each business call records its request and consumes the next scripted outcome:
  * `Right(response)` is returned, `Left(exception)` is thrown through the proxy, which is exactly
  * how the real client reports a service failure.
  *
  * A missing scripted outcome fails the test immediately with `IllegalStateException`; that keeps
  * an unexpected extra call visible instead of silently succeeding.
  */
final class ScriptedSdkClient private (script: Vector[Either[Throwable, AnyRef]])
    extends InvocationHandler {

  private val pending = mutable.Queue.from(script)
  private val recorded = mutable.ArrayBuffer.empty[(String, Any)]

  /** Every recorded call, in order. */
  def calls: Vector[(String, Any)] = recorded.toVector

  /** The recorded request of every call, in order. */
  def requests: Vector[Any] = recorded.toVector.map(_._2)

  /** How many times a named method was called. */
  def callCount(name: String): Int = recorded.count { case (recordedName, _) =>
    recordedName == name
  }

  /** Scripted outcomes that were never consumed. */
  def unconsumed: Int = pending.size

  def invoke(proxy: Any, method: Method, arguments: Array[AnyRef]): AnyRef =
    method.getName match {
      case "close" => null
      case "toString" => "ScriptedSdkClient"
      case "hashCode" => Integer.valueOf(System.identityHashCode(proxy))
      case "equals" =>
        java.lang.Boolean.valueOf(
          arguments != null && arguments.length == 1 &&
            (proxy.asInstanceOf[AnyRef] eq arguments(0))
        )
      case name =>
        val request = if (arguments == null || arguments.isEmpty) null else arguments(0)
        recorded += ((name, request))
        if (pending.isEmpty)
          throw new IllegalStateException("unexpected AWS SDK call: " + name)
        else
          pending.dequeue() match {
            case Right(response) => response
            case Left(error) => throw error
          }
    }
}

object ScriptedSdkClient {

  /** Build a proxy for `iface`, scripted with one outcome per expected call. */
  def proxy[T](
      iface: Class[T],
      script: Vector[Either[Throwable, AnyRef]]
  ): (T, ScriptedSdkClient) = {
    val handler = new ScriptedSdkClient(script)
    val instance =
      Proxy
        .newProxyInstance(iface.getClassLoader, Array[Class[_]](iface), handler)
        .asInstanceOf[T]
    (instance, handler)
  }
}
