package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.graph.BoundedGraphPort
import dev.scholarchain.storage.neptune.NeptuneRuntime

/** The graph binding the AWS composition root builds, with the runtime it traverses through.
  *
  * ## Why the runtime is recorded
  *
  * [[dev.scholarchain.rag.runtime.graph.NeptuneBoundedGraph]] keeps its runtime as a constructor
  * parameter and exposes none of it, so the composed [[BoundedGraphPort]] alone cannot show which
  * Neptune connection a traversal would read. Recording both values here makes that fact checkable
  * at the composition boundary: the port in [[port]] was built over the very [[NeptuneRuntime]] in
  * [[runtime]] that [[AwsRuntime]] also exposes as its Neptune connection.
  *
  * That matters because a graph answer is only evidence-backed if it came from the deployment's own
  * graph. A port over a different runtime - a fixture, a second client, another region - would be
  * indistinguishable at the API boundary, exactly as a hand-built retrieval service would be.
  *
  * ## Redaction
  *
  * The runtime carries the endpoint, port, region and loader role the deployment reads through, so
  * `toString` renders neither field; use the typed accessors.
  *
  * @param port
  *   the composed bounded graph port, populated into `AwsPorts.graph`
  * @param runtime
  *   the Neptune runtime the port was constructed over
  */
final case class GraphBinding(port: BoundedGraphPort, runtime: NeptuneRuntime) {

  /** A redacted rendering: the runtime configuration and the port are omitted. */
  override def toString: String = "GraphBinding(details=redacted)"
}
