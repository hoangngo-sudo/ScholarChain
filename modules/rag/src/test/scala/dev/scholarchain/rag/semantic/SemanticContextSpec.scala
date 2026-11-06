package dev.scholarchain.rag.semantic

class SemanticContextSpec extends munit.FunSuite {

  private val textHash = "a" * 64

  private def item(
      entityId: String = "sch1:" + ("c" * 64),
      documentType: String = "researcher-profile",
      distance: Double = 0.1234567,
      yearStart: Option[Int] = Some(1998),
      yearEnd: Option[Int] = Some(2020),
      topicId: Option[String] = None,
      institutionId: Option[String] = None
  ): SemanticContextItem =
    SemanticContextItem(
      vectorKey = documentType + "#" + entityId + "#local-hashing-v1-" + textHash.take(16),
      entityId = entityId,
      entityKind = "researcher",
      documentType = documentType,
      textRef = "semantic-context/openalex/run=r1/v=local-hashing-v1/" + documentType + ".txt",
      textHash = textHash,
      modelVersion = "local-hashing-v1",
      yearStart = yearStart,
      yearEnd = yearEnd,
      distance = distance,
      topicId = topicId,
      institutionId = institutionId
    )

  private val context = SemanticContext(
    queryText = "who collaborated on analytical engines",
    modelVersion = "local-hashing-v1",
    items = Vector(item(), item(entityId = "sch1:" + ("d" * 64), distance = 0.98)),
    droppedWithoutTextRef = 2
  )

  test("the render opens with the fixed header and the exactness banner") {
    val rendered = context.render
    val lines = rendered.split("\n").toVector
    assertEquals(lines.head, SemanticContext.Header)
    assertEquals(lines(1), SemanticContext.ExactnessBanner)
    assertEquals(
      SemanticContext.Header,
      "Semantic context (retrieved by vector similarity; not a source of exact metrics)"
    )
    assertEquals(
      SemanticContext.ExactnessBanner,
      "Exact counts, shortest paths, components and bridge metrics come from the graph and metric " +
        "stores, never from vector similarity."
    )
  }

  test("the rendered context never mentions a metric name") {
    val rendered = context.render
    Vector("publications=", "coauthors=", "component=", "weightedDegree=").foreach { name =>
      assert(!rendered.contains(name), "the render contains metric-like text '" + name + "'")
    }
    Vector("publicationCount", "coauthorCount", "componentId", "weightedDegree").foreach { name =>
      assert(!rendered.contains(name), "the render contains the metric name '" + name + "'")
    }
  }

  test("the item type carries no metric field") {
    val fields = classOf[SemanticContextItem].getDeclaredFields.map(_.getName).toSet
    Vector("publicationCount", "coauthorCount", "componentId", "weightedDegree", "bridge").foreach {
      name =>
        assert(
          !fields.contains(name),
          "SemanticContextItem declares the metric field '" + name + "'"
        )
    }
    assertEquals(
      fields,
      Set(
        "vectorKey",
        "entityId",
        "entityKind",
        "documentType",
        "textRef",
        "textHash",
        "modelVersion",
        "yearStart",
        "yearEnd",
        "distance",
        "topicId",
        "institutionId"
      )
    )
  }

  test("topic and institution are rendered only when the item carries them") {
    val plain = SemanticContext(
      "q",
      "local-hashing-v1",
      Vector(item()),
      droppedWithoutTextRef = 0
    ).render
    assert(!plain.contains(" topic="), plain)
    assert(!plain.contains(" institution="), plain)

    val identified = SemanticContext(
      "q",
      "local-hashing-v1",
      Vector(
        item(
          topicId = Some("sch1:" + ("e" * 64)),
          institutionId = Some("sch1:" + ("f" * 64))
        )
      ),
      droppedWithoutTextRef = 0
    ).render
    assert(identified.contains(" topic=sch1:" + ("e" * 64)), identified)
    assert(identified.contains(" institution=sch1:" + ("f" * 64)), identified)
    assert(identified.endsWith("\n"))
  }

  test("the render is deterministic and preserves the retrieved order") {
    assertEquals(context.render, context.render)
    val rendered = context.render
    val first = rendered.indexOf("sch1:" + ("c" * 64))
    val second = rendered.indexOf("sch1:" + ("d" * 64))
    assert(first >= 0 && second > first, "items must render in the order they were given")
    assert(rendered.endsWith("\n"))
    assert(!rendered.endsWith("\n\n"))
  }

  test("the item line carries the six-decimal distance, pointer, hash and model version") {
    val rendered = context.render
    assert(rendered.contains("distance=0.123457"), "the distance must be rendered to six decimals")
    assert(rendered.contains("distance=0.980000"))
    assert(rendered.contains("textRef=semantic-context/openalex/run=r1/v=local-hashing-v1/"))
    assert(rendered.contains("textHash=" + textHash))
    assert(rendered.contains("modelVersion=local-hashing-v1"))
    assert(rendered.contains("[researcher-profile] sch1:" + ("c" * 64)))
  }

  test("the dropped counts are reported") {
    val rendered = context.render
    assert(rendered.contains("droppedWithoutTextRef: 2"))
    assert(rendered.contains("droppedOtherModelVersion: 0"))
    assert(rendered.contains("droppedSuperseded: 0"))
    assert(rendered.contains("query: who collaborated on analytical engines"))
    assert(rendered.contains("items: 2"))
    val empty = SemanticContext("q", "local-hashing-v1", Vector.empty, 0)
    assert(empty.render.contains("droppedWithoutTextRef: 0"))
    assert(empty.render.contains("items: 0"))
    val counted = SemanticContext(
      "q",
      "local-hashing-v1",
      Vector.empty,
      droppedWithoutTextRef = 1,
      droppedOtherModelVersion = 2,
      droppedSuperseded = 3
    )
    assert(counted.render.contains("droppedWithoutTextRef: 1"))
    assert(counted.render.contains("droppedOtherModelVersion: 2"))
    assert(counted.render.contains("droppedSuperseded: 3"))
  }

  test("an unknown or partial year window renders deterministically") {
    assertEquals(SemanticContext.yearsText(None, None), "unknown")
    assertEquals(SemanticContext.yearsText(Some(1998), Some(2020)), "1998-2020")
    assertEquals(SemanticContext.yearsText(Some(1998), None), "1998-unknown")
    assertEquals(SemanticContext.yearsText(None, Some(2020)), "unknown-2020")
    val rendered = SemanticContext(
      "q",
      "local-hashing-v1",
      Vector(item(yearStart = None, yearEnd = None)),
      0
    ).render
    assert(rendered.contains("years=unknown"))
  }
}
