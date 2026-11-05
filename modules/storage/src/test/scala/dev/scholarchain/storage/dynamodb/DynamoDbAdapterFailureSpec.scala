package dev.scholarchain.storage.dynamodb

import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.dynamodb.DynamoDbClient

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.WriteCondition

/** Guards the DynamoDB adapter's SDK-exception mapping and key-presence check without AWS.
  *
  * A dynamic proxy stands in for `DynamoDbClient`: every service call throws an SDK client
  * exception. The adapter must translate it to a typed error, and must reject an item that lacks
  * its key attributes *before* calling the service.
  */
class DynamoDbAdapterFailureSpec extends munit.FunSuite {

  private def failingClient: DynamoDbClient = {
    val handler = new java.lang.reflect.InvocationHandler {
      override def invoke(
          proxy: AnyRef,
          method: java.lang.reflect.Method,
          args: Array[AnyRef]
      ): AnyRef =
        method.getName match {
          case "serviceName" => "dynamodb"
          case "close" => null
          case "equals" => java.lang.Boolean.valueOf(proxy eq args(0))
          case "hashCode" => Integer.valueOf(System.identityHashCode(proxy))
          case "toString" => "DynamoDbClientProxy"
          case _ => throw SdkClientException.create("simulated service failure")
        }
    }
    java.lang.reflect.Proxy
      .newProxyInstance(getClass.getClassLoader, Array(classOf[DynamoDbClient]), handler)
      .asInstanceOf[DynamoDbClient]
  }

  private def item(hasSortKey: Boolean): Row = {
    val base = Vector("pk" -> (StorageValue.Text("RUN#r"): StorageValue))
    val withSort =
      if (hasSortKey) base :+ ("sk" -> (StorageValue.Text("META"): StorageValue)) else base
    Row(withSort :+ ("value" -> (StorageValue.Text("x"): StorageValue)))
  }

  test("a service failure is returned as a typed BackendUnavailable error") {
    val adapter = new DynamoDbAdapter(failingClient)
    val result = adapter.put("RunLedger", item(hasSortKey = true), WriteCondition.Always)
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]), result.toString)
  }

  test("an item missing its key attributes is rejected before the service is called") {
    val adapter = new DynamoDbAdapter(failingClient)
    val result = adapter.put("RunLedger", item(hasSortKey = false), WriteCondition.Always)
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedMetadata]), result.toString)
  }
}
