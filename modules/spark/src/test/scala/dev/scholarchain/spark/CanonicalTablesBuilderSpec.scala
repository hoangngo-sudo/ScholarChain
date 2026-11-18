package dev.scholarchain.spark

import org.apache.spark.sql.Row
import org.apache.spark.sql.functions.col

import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalSchemas
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.io.Phase4AuthorMention
import dev.scholarchain.spark.io.Phase4AuthorPaper
import dev.scholarchain.spark.io.Phase4Institution
import dev.scholarchain.spark.io.Phase4Venue
import dev.scholarchain.spark.io.Phase4Work
import dev.scholarchain.spark.io.Phase5IdentityCluster
import dev.scholarchain.spark.io.ReadResult
import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.model.ResolutionStatus
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the canonical table layer on a hand-checkable fixture.
  *
  * Every assertion is decidable by reading the fixture comment in [[Phase6Fixture]]: three mentions
  * in one non-conflicted cluster must collapse to exactly one `resolved` researcher, the single
  * member of the conflicted cluster must appear as exactly one `provisional` node (human decision
  * D1(b): one node per member, never merged, never presented as a distinct real person), an
  * unmerged mention must survive as an unresolved row, and each `author-paper` row must produce
  * exactly one `AUTHORED` edge with the right endpoints.
  *
  * Two further scenarios are generated in memory by `inMemoryTables` because the committed disk
  * fixture cannot express them without rewriting a Phase 5 record: a conflicted cluster of three
  * members, and a member named by two conflicted clusters, one of which is also resolved.
  */
class CanonicalTablesBuilderSpec extends SparkSuite {

  private var tables: CanonicalTables = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = Phase6Fixture.create("canonical-tables")
    val inputs =
      CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, Phase6Fixture.Window)
  }

  test("three member mentions in one non-conflicted cluster collapse to one researcher") {
    assertEquals(tables.researchers.count(), 1L)
    val researcher = tables.researchers.take(2)(0)
    assertEquals(researcher.getAs[String]("identityId"), Phase6Fixture.IdentityOne)
    assertEquals(researcher.getAs[String]("identityStatus"), IdentityStatus.Resolved)
    assertEquals(researcher.getAs[String]("clusterId"), Phase6Fixture.ClusterOne)
    assertEquals(researcher.getAs[Int]("memberCount"), 3)
    assertEquals(
      researcher.getAs[Seq[String]]("memberMentionIds").toVector.sorted,
      Vector(
        Phase6Fixture.MentionOne,
        Phase6Fixture.MentionTwo,
        Phase6Fixture.MentionThree
      ).sorted
    )
    assertEquals(researcher.getAs[String]("clusterPolicyVersion"), "s1-fixture-policy")
    assertEquals(tables.counters.resolvedResearcherNodes, 1L)
    assertEquals(tables.counters.claimedMentions, 3L)
  }

  test("the display name is derived from the most frequent mention name") {
    // Fixture mentions: "alice example" twice (M1, M3) and "alice e example" once (M2), so the
    // resolved node's name is the majority spelling, not an id and not a placeholder.
    val researcher = tables.researchers.take(1)(0)
    assertEquals(researcher.getAs[String]("displayName"), "Alice Example")
    // A provisional node represents one mention, so it carries that mention's own name.
    val provisional = tables.provisionalResearchers.take(1)(0)
    assertEquals(provisional.getAs[String]("displayName"), "Bob Example")
  }

  test("a tie between equally frequent names is broken deterministically") {
    // Both mentions are seen once, so frequency cannot decide. The rule is the lexicographically
    // smallest normalised name, which makes the outcome independent of partition order.
    val scenario = inMemoryTables(
      mentions = Vector("r1a-m1", "r1a-m2"),
      clusters = Vector(
        cluster("r1a-c1", Some("r1a-i1"), Vector("r1a-m1", "r1a-m2"), conflicted = false)
      )
    )
    val researcher = scenario.researchers.take(1)(0)
    assertEquals(researcher.getAs[String]("displayName"), "Fixture r1a-m1")
  }

  test("a node whose mentions carry no usable name gets null, never a placeholder") {
    val scenario = inMemoryTables(
      mentions = Vector("r1a-m1", "r1a-m2"),
      clusters = Vector(
        cluster("r1a-c1", Some("r1a-i1"), Vector("r1a-m1", "r1a-m2"), conflicted = false)
      ),
      names = Map("r1a-m1" -> ("", ""), "r1a-m2" -> ("   ", "   "))
    )
    val researcher = scenario.researchers.take(1)(0)
    assert(
      researcher.isNullAt(researcher.fieldIndex("displayName")),
      "a blank mention name must produce null, not the identity id or an empty string"
    )
    assertEquals(researcher.getAs[String]("displayName"), null)
  }

  test("a conflicted cluster claims no identity but its member becomes one provisional node") {
    assertEquals(tables.counters.conflictedClusterNoClaim, 1L)
    assertEquals(tables.counters.identityClusters, 2L)
    assertEquals(tables.counters.duplicateClusterClaims, 0L)
    // The resolved slice is unchanged: a conflicted cluster creates no resolved person.
    val resolvedIdentities =
      tables.researchers.select("identityId").take(10).map(_.getString(0)).toVector
    assertEquals(resolvedIdentities, Vector(Phase6Fixture.IdentityOne))
    val resolvedMemberSets = tables.researchers
      .select("memberMentionIds")
      .take(10)
      .map(row => row.getAs[Seq[String]](0).toVector)
      .toVector
    assert(
      !resolvedMemberSets.exists(members => members.contains(Phase6Fixture.MentionFour)),
      "the conflicted cluster's member must not be claimed by any resolved node"
    )
    // The member is represented, provisionally, by exactly one node derived from its mention.
    assertEquals(tables.counters.provisionalNodesCreated, 1L)
    val provisional: Vector[Row] = tables.provisionalResearchers.take(10).toVector
    assertEquals(provisional.length, 1)
    val node = provisional.head
    assertEquals(node.getAs[String]("identityStatus"), IdentityStatus.Provisional)
    assertEquals(
      node.getAs[String]("identityId"),
      Researcher.provisionalIdFor(Phase6Fixture.MentionFour)
    )
    assertEquals(node.getAs[String]("clusterId"), Phase6Fixture.ClusterTwo)
    assertEquals(node.getAs[Int]("memberCount"), 1)
    assertEquals(
      node.getAs[Seq[String]]("memberMentionIds").toVector,
      Vector(Phase6Fixture.MentionFour)
    )
    // The node table is the resolved and provisional rows together, and every row names its status.
    assertEquals(tables.counters.researcherNodes, 2L)
    assertEquals(tables.researcherNodes.count(), 2L)
    val statuses = tables.researcherNodes
      .select("identityStatus")
      .take(10)
      .map(_.getString(0))
      .toVector
      .sorted
    assertEquals(statuses, Vector(IdentityStatus.Provisional, IdentityStatus.Resolved))
    // No provisional node carries another node's identity id, and no two share one.
    val allIdentities = tables.researcherNodes
      .select("identityId")
      .take(10)
      .map(_.getString(0))
      .toVector
    assertEquals(allIdentities.distinct.length, allIdentities.length)
  }

  test("a conflicted cluster of three members yields three provisional nodes with distinct ids") {
    val scenario = inMemoryTables(
      mentions = Vector("r1a-m1", "r1a-m2", "r1a-m3"),
      clusters = Vector(
        cluster(
          "r1a-c1",
          None,
          Vector("r1a-m1", "r1a-m2", "r1a-m3"),
          conflicted = true
        )
      )
    )
    assertEquals(scenario.counters.conflictedClusterNoClaim, 1L)
    assertEquals(scenario.counters.provisionalNodesCreated, 3L)
    assertEquals(scenario.counters.resolvedResearcherNodes, 0L)
    assertEquals(scenario.counters.researcherNodes, 3L)
    val nodes: Vector[Row] = scenario.provisionalResearchers.take(10).toVector
    assertEquals(nodes.length, 3)
    val ids = nodes.map(_.getAs[String]("identityId")).sorted
    assertEquals(ids.distinct.length, 3)
    assertEquals(
      ids,
      Vector("r1a-m1", "r1a-m2", "r1a-m3").map(Researcher.provisionalIdFor).sorted
    )
    assert(
      nodes.forall(_.getAs[String]("identityStatus") == IdentityStatus.Provisional),
      "every node of a conflicted cluster must be provisional"
    )
    assert(
      nodes.forall(row => row.getAs[Int]("memberCount") == 1),
      "a provisional node represents exactly one mention"
    )
    val represented = nodes
      .map(row => row.getAs[Seq[String]]("memberMentionIds").head)
      .sorted
    assertEquals(represented, Vector("r1a-m1", "r1a-m2", "r1a-m3").sorted)
    // Equal-do-not-merge holds: no two provisional nodes stand for the same mention, and none of
    // them is presented as a resolved person.
    assertEquals(scenario.researchers.count(), 0L)
    // The mentions themselves stay unresolved; a provisional node is not a promotion.
    assertEquals(scenario.counters.unresolvedMentions, 3L)
    assert(
      scenario.authoredEdges
        .take(10)
        .forall(_.getAs[String]("authorKind") == AuthorKind.UnresolvedMention),
      "a provisional node must not rewrite the authorship fact's author kind"
    )
  }

  test("two conflicted clusters naming the same member yield one provisional node") {
    val scenario = inMemoryTables(
      mentions = Vector("r1a-m1", "r1a-m2"),
      clusters = Vector(
        cluster("r1a-c1", None, Vector("r1a-m1", "r1a-m2"), conflicted = true),
        cluster("r1a-c2", None, Vector("r1a-m1"), conflicted = true),
        cluster("r1a-c3", Some("r1a-i3"), Vector("r1a-m2"), conflicted = false)
      )
    )
    assertEquals(scenario.counters.conflictedClusterNoClaim, 2L)
    // `r1a-m1` is named twice but derives one node; `r1a-m2` is already a resolved person, so it is
    // not also represented provisionally - and the exclusion is counted rather than silent.
    assertEquals(scenario.counters.provisionalNodesCreated, 1L)
    assertEquals(scenario.counters.provisionalNodesSuppressedByResolvedClaim, 1L)
    assertEquals(scenario.counters.resolvedResearcherNodes, 1L)
    assertEquals(scenario.counters.researcherNodes, 2L)
    val nodes: Vector[Row] = scenario.provisionalResearchers.take(10).toVector
    assertEquals(nodes.length, 1)
    assertEquals(nodes.head.getAs[String]("identityId"), Researcher.provisionalIdFor("r1a-m1"))
    // The surviving row records the lexicographically smallest naming cluster, not a partition race.
    assertEquals(nodes.head.getAs[String]("clusterId"), "r1a-c1")
  }

  test("an unmerged mention survives as an unresolved mention row with its source record id") {
    assertEquals(tables.counters.authorMentions, 4L)
    assertEquals(tables.counters.resolvedMentions, 3L)
    assertEquals(tables.counters.unresolvedMentions, 1L)
    val rows: Vector[Row] = tables.mentions.orderBy("authorMentionId").take(10).toVector
    assertEquals(rows.length, 4)
    val unresolved =
      rows.filter(row => row.getAs[String]("authorMentionId") == Phase6Fixture.MentionFour)
    assertEquals(unresolved.length, 1)
    val mention = unresolved.head
    assertEquals(mention.getAs[String]("resolutionStatus"), ResolutionStatus.Unresolved)
    assertEquals(mention.getAs[String]("resolvedIdentityId"), null)
    assertEquals(mention.getAs[String]("displayName"), "Bob Example")
    assertEquals(mention.getAs[String]("sourceRecordId"), "fixture/an/2")
    assertEquals(mention.getAs[String]("pipelineRunId"), Phase6Fixture.Phase4RunId)
    val resolved =
      rows.filter(row => row.getAs[String]("authorMentionId") == Phase6Fixture.MentionThree)
    assertEquals(resolved.length, 1)
    assertEquals(resolved.head.getAs[String]("resolvedIdentityId"), Phase6Fixture.IdentityOne)
    assertEquals(resolved.head.getAs[String]("resolutionStatus"), ResolutionStatus.Resolved)
  }

  test("an author-paper row produces exactly one AUTHORED edge with the right endpoints") {
    assertEquals(tables.counters.authoredEdges, 4L)
    assertEquals(tables.counters.authoredEdgesResolvedAuthor, 3L)
    assertEquals(tables.counters.authoredEdgesUnresolvedAuthor, 1L)
    assertEquals(tables.counters.authoredEdgesWithoutMention, 0L)
    val rows: Vector[Row] = tables.authoredEdges.orderBy("mentionId").take(10).toVector
    assertEquals(rows.length, 4)
    assertEquals(rows.map(_.getAs[String]("mentionId")).distinct.length, 4)
    val resolvedEdge =
      rows.filter(row => row.getAs[String]("mentionId") == Phase6Fixture.MentionThree).head
    assertEquals(resolvedEdge.getAs[String]("authorKind"), AuthorKind.Researcher)
    assertEquals(resolvedEdge.getAs[String]("authorId"), Phase6Fixture.IdentityOne)
    assertEquals(resolvedEdge.getAs[String]("workId"), Phase6Fixture.WorkTwo)
    assertEquals(resolvedEdge.getAs[Int]("position"), 0)
    assertEquals(resolvedEdge.getAs[Int]("year"), 2012)
    val unresolvedEdge =
      rows.filter(row => row.getAs[String]("mentionId") == Phase6Fixture.MentionFour).head
    assertEquals(unresolvedEdge.getAs[String]("authorKind"), AuthorKind.UnresolvedMention)
    assertEquals(unresolvedEdge.getAs[String]("authorId"), Phase6Fixture.MentionFour)
    assertEquals(unresolvedEdge.getAs[String]("workId"), Phase6Fixture.WorkTwo)
    // The edge id is the repository's stable-id formula over the authorship fact.
    assert(resolvedEdge.getAs[String]("edgeId").startsWith("sch1:"))
  }

  test("the counters report the fixture exactly, with no rejected line") {
    val counters = tables.counters
    assertEquals(counters.identityClusters, 2L)
    assertEquals(counters.conflictedClusterNoClaim, 1L)
    assertEquals(counters.duplicateClusterClaims, 0L)
    assertEquals(counters.claimedMentions, 3L)
    assertEquals(counters.resolvedResearcherNodes, 1L)
    assertEquals(counters.provisionalNodesCreated, 1L)
    assertEquals(counters.researcherNodes, 2L)
    assertEquals(counters.provisionalNodesSuppressedByResolvedClaim, 0L)
    assertEquals(counters.authorMentions, 4L)
    assertEquals(counters.resolvedMentions, 3L)
    assertEquals(counters.unresolvedMentions, 1L)
    assertEquals(counters.duplicateAuthorMentionIds, 0L)
    assertEquals(counters.mentionsWithoutAuthorshipRecord, 0L)
    assertEquals(counters.authoredEdges, 4L)
    assertEquals(counters.authoredEdgesResolvedAuthor, 3L)
    assertEquals(counters.authoredEdgesUnresolvedAuthor, 1L)
    assertEquals(counters.authoredEdgesWithoutMention, 0L)
    assertEquals(counters.works, 2L)
    assertEquals(counters.venues, 1L)
    assertEquals(counters.institutions, 1L)
    assertEquals(counters.topics, 0L)
    assertEquals(counters.rejectedLines, 0L)
    assertEquals(counters.rejectsByEntity.length, 6)
    assert(counters.render.contains("authoredEdges=4"), counters.render)
    // Every counter is a measured value, and the total is reported next to its split.
    assert(counters.render.contains("provisionalNodesCreated=1"), counters.render)
    assert(counters.render.contains("resolvedResearcherNodes=1"), counters.render)
    assert(counters.render.contains("researcherNodes=2"), counters.render)
  }

  test("the counter partitions are measured, and a broken partition cannot hide") {
    val counters = tables.counters
    assertEquals(counters.partitionFailures, Vector.empty[String])
    assert(counters.partitionsHold)
    // The counters agree with the tables they describe, counted independently of the builder.
    assertEquals(
      tables.mentions.filter(col("resolutionStatus") === ResolutionStatus.Unresolved).count(),
      counters.unresolvedMentions
    )
    assertEquals(
      tables.authoredEdges.filter(col("authorKind") === AuthorKind.UnresolvedMention).count(),
      counters.authoredEdgesUnresolvedAuthor
    )

    // The builder itself cannot be fed a mis-classified record: both mention counters are filters
    // over the same `mentionIndex` with complementary predicates (`isResolved` / `!isResolved`),
    // and `AuthorKind` has exactly two values, so no input record can make the builder emit a
    // broken partition. A break is a code defect (for example counting two different frames), and
    // the identity function is what has to catch it; the copies below simulate exactly that.
    val brokenMentions = counters.copy(unresolvedMentions = counters.unresolvedMentions + 1L)
    assertEquals(brokenMentions.partitionFailures.length, 1)
    assert(
      brokenMentions.partitionFailures.head.startsWith(
        "author-mentions = resolved + unresolved"
      ),
      brokenMentions.partitionFailures.head
    )
    val mentionError = intercept[IllegalStateException](brokenMentions.requirePartitioned())
    assert(mentionError.getMessage.contains("author-mentions"), mentionError.getMessage)

    val brokenEdges =
      counters.copy(authoredEdgesUnresolvedAuthor = counters.authoredEdgesUnresolvedAuthor + 1L)
    assertEquals(brokenEdges.partitionFailures.length, 1)
    assert(
      brokenEdges.partitionFailures.head.startsWith(
        "authored-edges = resolved-author + unresolved-author"
      ),
      brokenEdges.partitionFailures.head
    )
    intercept[IllegalStateException](brokenEdges.requirePartitioned())
  }

  test("every table carries the declared schema, the window and the verbatim provenance") {
    assertEquals(tables.researchers.schema, CanonicalSchemas.Researcher)
    assertEquals(tables.provisionalResearchers.schema, CanonicalSchemas.Researcher)
    assertEquals(tables.researcherNodes.schema, CanonicalSchemas.Researcher)
    assertEquals(tables.works.schema, CanonicalSchemas.Work)
    assertEquals(tables.venues.schema, CanonicalSchemas.Venue)
    assertEquals(tables.institutions.schema, CanonicalSchemas.Institution)
    assertEquals(tables.topics.schema, CanonicalSchemas.Topic)
    assertEquals(tables.mentions.schema, CanonicalSchemas.AuthorMention)
    assertEquals(tables.authoredEdges.schema, CanonicalSchemas.AuthoredEdge)
    assertEquals(tables.tableName("work"), "work_w2000-2026")
    assertEquals(tables.frames.map(entry => entry._1).sorted.length, 7)

    val windowRows = tables.authoredEdges.select("windowStartYear", "windowEndYear").take(10)
    assert(windowRows.nonEmpty)
    assert(
      windowRows.forall(row => row.getInt(0) == 2000 && row.getInt(1) == 2026),
      "every row must carry the configured window"
    )
    val timestamps = tables.authoredEdges.select("retrievedAtUtc").take(10)
    assert(
      timestamps.forall(row => row.getString(0) == Phase6Fixture.RetrievedAtUtc),
      "the builder must copy the wire timestamp, never a clock reading"
    )
    assertEquals(tables.works.count(), 2L)
    assertEquals(tables.topics.count(), 0L)
    // The exported `researcher` table is the node table, not the resolved-only slice.
    assert(
      tables.frames.exists(entry => entry._2 eq tables.researcherNodes),
      "the researcher table must publish the resolved and provisional rows together"
    )
  }

  // -------------------------------------------------------------------------
  // Canonical schema hygiene.
  //
  // `CanonicalSchemas.Work` used to project `sourceRecordId` twice - once as the work's own field
  // and once inside the shared provenance block - so Spark rejected the Parquet write with
  // `COLUMN_ALREADY_EXISTS` and the export had to declare `works` absent. The blocker is recorded
  // in `raw/BLOCKER-S11-work-schema-duplicate-column.md`. These checks exist so no schema can
  // reintroduce it, and they are asserted over EVERY schema rather than only `Work`, because the
  // next collision will be somewhere else.
  // -------------------------------------------------------------------------

  private lazy val everySchema: Vector[(String, org.apache.spark.sql.types.StructType)] =
    Vector(
      "Researcher" -> CanonicalSchemas.Researcher,
      "Work" -> CanonicalSchemas.Work,
      "Venue" -> CanonicalSchemas.Venue,
      "Institution" -> CanonicalSchemas.Institution,
      "Topic" -> CanonicalSchemas.Topic,
      "AuthorMention" -> CanonicalSchemas.AuthorMention,
      "AuthoredEdge" -> CanonicalSchemas.AuthoredEdge
    )

  test("no canonical schema declares a duplicate field name") {
    everySchema.foreach { case (name, schema) =>
      val fields = schema.fieldNames.toVector
      assertEquals(
        fields.distinct.size,
        fields.size,
        name + " declares a duplicate column; Spark rejects such a write with " +
          "COLUMN_ALREADY_EXISTS. Fields: " + fields.mkString(", ")
      )
    }
  }

  test("every canonical schema declares sourceRecordId exactly once") {
    everySchema.foreach { case (name, schema) =>
      val count = schema.fieldNames.count(_ == "sourceRecordId")
      assert(
        count <= 1,
        name + " declares sourceRecordId " + count.toString + " times"
      )
    }
    // Work must still carry it: dropping the column instead of de-duplicating it would silently
    // remove the identifier the export and the manifest both rely on.
    assert(
      CanonicalSchemas.Work.fieldNames.contains("sourceRecordId"),
      "Work must still export sourceRecordId"
    )
  }

  test("the works row converter emits exactly one value per declared column") {
    // A row wider or narrower than its schema fails at `createDataFrame` with an unhelpful message;
    // the duplicate-column repair changed both, so they are checked together here.
    val workRows = tables.works.take(5)
    assert(workRows.nonEmpty, "the fixture must contain at least one work")
    workRows.foreach { row =>
      assertEquals(
        row.length,
        CanonicalSchemas.Work.length,
        "the work row width must equal the schema width"
      )
    }
    // The surviving column must carry the work's own top-level identifier, not the provenance
    // copy. The fixture sets them to the same value, so the check is that the *value* survives the
    // de-duplication and that workId still maps to its own record id.
    val indexOfWorkId = CanonicalSchemas.Work.fieldNames.indexOf("workId")
    val indexOfSourceRecordId = CanonicalSchemas.Work.fieldNames.indexOf("sourceRecordId")
    assert(indexOfSourceRecordId >= 0, "sourceRecordId must be a declared column")
    val byWorkId = workRows.map { row =>
      row.getString(indexOfWorkId) -> row.getString(indexOfSourceRecordId)
    }.toMap
    assertEquals(
      byWorkId.get(Phase6Fixture.WorkOne),
      Some("fixture/work/1"),
      "the surviving sourceRecordId must be the work's own top-level identifier"
    )
    assertEquals(
      byWorkId.get(Phase6Fixture.WorkTwo),
      Some("fixture/work/2"),
      "the surviving sourceRecordId must be the work's own top-level identifier"
    )
  }

  // -------------------------------------------------------------------------
  // In-memory fixtures.
  //
  // Synthetic and hand-checkable (RR9: never counted as data). They exist because the committed disk
  // fixture carries one single-member conflicted cluster, and a Phase 5 record may not be rewritten
  // to widen it.
  // -------------------------------------------------------------------------

  /** Build the canonical tables from records constructed in the test process. */
  private def inMemoryTables(
      mentions: Vector[String],
      clusters: Vector[Phase5IdentityCluster],
      names: Map[String, (String, String)] = Map.empty
  ): CanonicalTables = {
    val context = session.sparkContext
    val inputs = CanonicalInputs(
      authorMentions = ReadResult.empty(
        "author-mention",
        context.parallelize(mentions.map(id => mention("r1a-w1", id, names.get(id))))
      ),
      authorPapers = ReadResult.empty(
        "author-paper",
        context.parallelize(mentions.map(paper("r1a-w1", _)))
      ),
      works = ReadResult.empty("work", context.emptyRDD[Phase4Work]),
      venues = ReadResult.empty("venue", context.emptyRDD[Phase4Venue]),
      institutions = ReadResult.empty("institution", context.emptyRDD[Phase4Institution]),
      identityClusters = ReadResult.empty("identity-cluster", context.parallelize(clusters))
    )
    CanonicalTablesBuilder.build(session, inputs, Phase6Fixture.Window)
  }

  private def mention(
      workId: String,
      mentionId: String,
      name: Option[(String, String)] = None
  ): Phase4AuthorMention = {
    val (displayName, normalizedName) =
      name.getOrElse(("Fixture " + mentionId, "fixture " + mentionId))
    Phase4AuthorMention(
      authorMentionId = mentionId,
      workId = workId,
      displayName = displayName,
      normalizedName = normalizedName,
      position = 0,
      orcid = None,
      dblpAuthorId = None,
      openalexAuthorId = None,
      affiliationInstitutionIds = Vector.empty,
      provenance = Phase6Fixture.provenance
    )
  }

  private def paper(workId: String, mentionId: String): Phase4AuthorPaper =
    Phase4AuthorPaper(
      authorMentionId = mentionId,
      workId = workId,
      position = 0,
      year = Some(2010),
      source = "DBLP",
      provenance = Phase6Fixture.provenance
    )

  private def cluster(
      clusterId: String,
      identityId: Option[String],
      members: Vector[String],
      conflicted: Boolean
  ): Phase5IdentityCluster =
    Phase5IdentityCluster(
      clusterId = clusterId,
      identityId = identityId,
      memberIds = members,
      conflicted = conflicted,
      conflictingPairs = Vector.empty,
      policyVersion = "r1a-fixture-policy",
      provenance = Phase6Fixture.provenance
    )
}
