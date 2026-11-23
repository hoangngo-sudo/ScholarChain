package dev.scholarchain.services.runtime

import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

import dev.scholarchain.storage.neptune.NeptuneSdkRuntime
import dev.scholarchain.storage.s3.S3BlobStore
import dev.scholarchain.storage.s3vectors.S3VectorsSdkRuntime

/** Builds the AWS SDK clients the production root needs.
  *
  * The seam exists so composition is testable without AWS: a test supplies a recording factory and
  * proves that no SDK method is invoked. Building a client resolves no credential and issues no
  * request; the SDK default credential chain resolves lazily, on the first call.
  *
  * Four clients are needed because the retrieval binding reads long text from ordinary S3 (the `s3`
  * client), queries S3 Vectors (`s3Vectors`), loads the graph into Neptune (`neptune`) and appends
  * audit records to DynamoDB (`dynamo`).
  */
trait AwsClientFactory {

  /** A `neptunedata` client for `region`, addressed to the cluster `endpoint` and `port`. */
  def neptune(region: String, endpoint: String, port: Int): NeptunedataClient

  /** An `s3vectors` client for `region`. */
  def s3Vectors(region: String): S3VectorsClient

  /** An ordinary-S3 client for `region`, used by the semantic text store. */
  def s3(region: String): S3Client

  /** A `dynamodb` client for `region`, used by the audit table adapter. */
  def dynamo(region: String): DynamoDbClient
}

object AwsClientFactory {

  /** The production factory, delegating to the storage module's client builders. */
  val live: AwsClientFactory = new AwsClientFactory {
    def neptune(region: String, endpoint: String, port: Int): NeptunedataClient =
      NeptuneSdkRuntime.buildClient(region, endpoint, port)
    def s3Vectors(region: String): S3VectorsClient = S3VectorsSdkRuntime.buildClient(region)
    def s3(region: String): S3Client = S3BlobStore.buildClient(region)
    def dynamo(region: String): DynamoDbClient =
      DynamoDbClient.builder().region(Region.of(region)).build()
  }
}
