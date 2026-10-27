package dev.scholarchain.hadoop.dblp

import java.nio.charset.StandardCharsets

import dev.scholarchain.hadoop.contract.ReasonCodes

class DblpXmlDecoderSpec extends munit.FunSuite {

  private val latin1Body =
    "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>\n<article><title>Caf\u00e9</title></article>"

  test("decodes ISO-8859-1 bytes that are invalid UTF-8") {
    val bytes = latin1Body.getBytes(StandardCharsets.ISO_8859_1)
    val decoded = DblpXmlDecoder.decode(bytes)
    assert(decoded.isRight, decoded.toString)
    assert(decoded.toOption.get.contains("Caf\u00e9"))
  }

  test("decodes UTF-8 with and without a byte-order mark") {
    val text = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><article><title>Naïve</title></article>"
    val plain = text.getBytes(StandardCharsets.UTF_8)
    assertEquals(DblpXmlDecoder.decode(plain), Right(text))
    val withBom = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte) ++ plain
    assertEquals(DblpXmlDecoder.decode(withBom), Right(text))
  }

  test("defaults to UTF-8 when the declaration omits encoding") {
    val text = "<?xml version=\"1.0\"?><article><title>ok</title></article>"
    assertEquals(
      DblpXmlDecoder.decode(text.getBytes(StandardCharsets.UTF_8)),
      Right(text)
    )
  }

  test("rejects an invalid UTF-8 byte sequence") {
    val bytes = Array[Byte](0x3c, 0x61, 0x3e, 0xc3.toByte, 0x28, 0x3c, 0x2f, 0x61, 0x3e)
    val decoded = DblpXmlDecoder.decode(bytes)
    assert(decoded.isLeft)
    assertEquals(decoded.left.toOption.get.code, ReasonCodes.DblpDecodeInvalidBytes)
  }

  test("rejects an unsupported declared encoding") {
    val text = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><article/>"
    val decoded = DblpXmlDecoder.decode(text.getBytes(StandardCharsets.UTF_16))
    assert(decoded.isLeft)
    assertEquals(decoded.left.toOption.get.code, ReasonCodes.DblpDecodeUnknownEncoding)
  }

  test("rejects a UTF-16 byte-order mark explicitly") {
    val bytes = Array[Byte](0xff.toByte, 0xfe.toByte, 0x3c.toByte, 0x00.toByte)
    val decoded = DblpXmlDecoder.decode(bytes)
    assert(decoded.isLeft)
    assertEquals(decoded.left.toOption.get.code, ReasonCodes.DblpDecodeUnknownEncoding)
  }

  test("rejects null and empty input") {
    assertEquals(
      DblpXmlDecoder.decode(null).left.toOption.get.code,
      ReasonCodes.DblpDecodeEmptyInput
    )
    assertEquals(
      DblpXmlDecoder.decode(Array.emptyByteArray).left.toOption.get.code,
      ReasonCodes.DblpDecodeEmptyInput
    )
  }

  test("declaredEncoding reads the declaration without decoding the body") {
    assertEquals(
      DblpXmlDecoder.declaredEncoding(latin1Body.getBytes(StandardCharsets.ISO_8859_1)),
      Right("ISO-8859-1")
    )
    assertEquals(
      DblpXmlDecoder.declaredEncoding("<article/>".getBytes(StandardCharsets.UTF_8)),
      Right("UTF-8")
    )
  }
}
