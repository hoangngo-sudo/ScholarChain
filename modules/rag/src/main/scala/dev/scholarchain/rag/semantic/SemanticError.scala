package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.error.StorageError

/** Typed failures of the Graph-RAG semantic layer.
  *
  * Every function in this package returns `Either[SemanticError, A]` rather than throwing, so a
  * caller can tell an unusable input from a chunking failure from a model that is declared but
  * deliberately not invoked. The `message` of each case is human-readable but is **not** a
  * contract: callers branch on the case, never on the string.
  *
  * Only [[SemanticError.ModelUnavailable]] is retryable. Retrying a deterministic failure would
  * repeat the same work and produce the same result, so [[SemanticError.isRetryable]] is the single
  * place that decides.
  */
sealed trait SemanticError extends Product with Serializable {

  /** A human-readable description. Never used for programmatic decisions. */
  def message: String
}

object SemanticError {

  /** An input field is missing, blank or otherwise unusable. */
  final case class InvalidInput(field: String, reason: String) extends SemanticError {
    def message: String = "invalid input '" + String.valueOf(field) + "': " + reason
  }

  /** The text could not be split into chunks under the policy. */
  final case class Chunking(reason: String) extends SemanticError {
    def message: String = "chunking failed: " + reason
  }

  /** The model transiently could not be reached. The only retryable case. */
  final case class ModelUnavailable(modelId: String, reason: String) extends SemanticError {
    def message: String = "embedding model '" + String.valueOf(modelId) + "' unavailable: " + reason
  }

  /** The model is declared for identification only and must not be invoked.
    *
    * Returned by the Bedrock descriptor in this phase: a live call needs separate authorization, so
    * the descriptor refuses instead of opening a network connection.
    */
  final case class ModelInvocationDisabled(modelId: String) extends SemanticError {
    def message: String =
      "embedding model '" + String.valueOf(modelId) + "' is declared but invocation is disabled"
  }

  /** The model ran but produced no usable output (no tokens, a zero vector, a wrong dimension). */
  final case class ModelOutput(modelId: String, reason: String) extends SemanticError {
    def message: String =
      "embedding model '" + String.valueOf(modelId) + "' produced no usable output: " + reason
  }

  /** A vector lookup or a text-pointer resolution failed. */
  final case class Retrieval(reason: String) extends SemanticError {
    def message: String = "retrieval failed: " + reason
  }

  /** The storage layer refused the operation. The underlying message is always preserved. */
  final case class StorageFailure(error: StorageError) extends SemanticError {
    def message: String =
      "storage failure: " + (if (error == null) "no detail supplied" else error.message)
  }

  /** True only for [[ModelUnavailable]]; every other case would fail identically on a retry. */
  def isRetryable(error: SemanticError): Boolean =
    if (error == null) false
    else
      error match {
        case _: ModelUnavailable => true
        case _ => false
      }
}
