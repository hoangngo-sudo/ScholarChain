package dev.scholarchain.hadoop.xml

import java.io.StringReader

import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLResolver
import javax.xml.stream.XMLStreamReader

/** Hardened StAX factories shared by every Phase 4 XML reader.
  *
  * The settings are not optional. For each factory this object:
  *
  *   - disables DTD support (`SUPPORT_DTD=false`), so a DOCTYPE internal subset is never processed
  *     and a billion-laughs entity expansion cannot occur;
  *   - disables external entity support (`IS_SUPPORTING_EXTERNAL_ENTITIES=false`), so an external
  *     DTD reference is never fetched;
  *   - disables entity replacement (`IS_REPLACING_ENTITY_REFERENCES=false`), so an undeclared
  *     entity surfaces as an event the caller can turn into a typed reject instead of silently
  *     disappearing;
  *   - installs an [[javax.xml.stream.XMLResolver]] that returns `null` for every request, a second
  *     barrier against network access;
  *   - enables `XMLConstants.FEATURE_SECURE_PROCESSING`;
  *   - enables text coalescing, so CDATA and character data arrive as one `CHARACTERS` run.
  *
  * Every property is set defensively: a provider that does not support one of them is left alone
  * rather than failing construction, because the resolver barrier and the two DTD flags are the
  * load-bearing protections.
  */
object SecureXml {

  /** A factory for documents without namespaces (the DBLP dump). */
  def dblpFactory(): XMLInputFactory = create(namespaceAware = false)

  /** A factory for namespace-heavy documents (ORCID). */
  def namespaceAwareFactory(): XMLInputFactory = create(namespaceAware = true)

  /** Create a reader over `text`. The caller owns `close()`. */
  def reader(factory: XMLInputFactory, text: String): XMLStreamReader =
    factory.createXMLStreamReader(new StringReader(text))

  private def create(namespaceAware: Boolean): XMLInputFactory = {
    val factory = XMLInputFactory.newInstance()
    setProperty(
      factory,
      XMLInputFactory.IS_NAMESPACE_AWARE,
      java.lang.Boolean.valueOf(namespaceAware)
    )
    setProperty(factory, XMLInputFactory.SUPPORT_DTD, java.lang.Boolean.FALSE)
    setProperty(factory, XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, java.lang.Boolean.FALSE)
    setProperty(factory, XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, java.lang.Boolean.FALSE)
    setProperty(factory, XMLInputFactory.IS_COALESCING, java.lang.Boolean.TRUE)
    setProperty(factory, XMLConstants.FEATURE_SECURE_PROCESSING, java.lang.Boolean.TRUE)
    factory.setXMLResolver(new XMLResolver {
      override def resolveEntity(
          publicID: String,
          systemID: String,
          baseURI: String,
          namespace: String
      ): Object = null
    })
    factory
  }

  private def setProperty(factory: XMLInputFactory, name: String, value: Object): Unit = {
    try factory.setProperty(name, value)
    catch {
      case _: IllegalArgumentException => ()
    }
  }
}
