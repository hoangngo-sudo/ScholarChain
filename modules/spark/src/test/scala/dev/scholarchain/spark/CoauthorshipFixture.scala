package dev.scholarchain.spark

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import dev.scholarchain.spark.components.ComponentsConfig
import dev.scholarchain.spark.community.CommunityConfig
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.metrics.MetricsConfig
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.ProvenanceRef
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.paths.PathQueryConfig
import dev.scholarchain.spark.support.SparkTestSession

/** The hand-checkable coauthorship fixture, generated inside the test process.
  *
  * The fixture is written in the real Phase 4 export layout and the real Phase 5 run layout, so the
  * coauthorship suite exercises the production readers, the S1 canonicalisation and the S2 build in
  * one chain. Nothing is read from disk in the repository and no clock is read.
  *
  * The scenario is small enough to check by hand. Mentions `m01`-`m16` belong to works `W1`-`W7`;
  * five Phase 5 clusters claim four people, and one cluster is conflicted and therefore claims
  * nothing - but, since human decision D1(b), its two members are two **provisional** nodes:
  *
  * {{{
  * W1 2001  m01 Alice, m02 Bob                     -> A-B
  * W2 2005  m03 Alice, m04 Bob, m05 Carol           -> A-B, A-C, B-C
  * W3 2003  m06 Alice, m07 Alice                    -> self pair only
  * W4 ----  m08 Alice, m09 Dave                     -> no year, so no window
  * W5 2002  m10 Alice, m11 Erin (never claimed)     -> no node for Erin: unresolved endpoint
  * W6 2006  m12 Carol, m13 Dave, m14 Dave           -> C-D twice, one self pair
  * W7 2007  m15 Frank, m16 Frank (conflicted cl.)   -> two provisional nodes, one edge
  *
  * cluster c1 {m01,m03,m06,m07,m08,m10} -> Alice
  * cluster c2 {m02,m04}                 -> Bob
  * cluster c3 {m05,m12}                 -> Carol
  * cluster c4 {m09,m13,m14}             -> Dave
  * cluster c5 {m15,m16}                 -> conflicted: two provisional nodes, never merged
  * }}}
  *
  * Expected full-window result (2000-2026): five rows
  *
  * {{{
  * Alice-Bob      works {W1,W2}  weight 2  first 2001  last 2005  observations 2  resolved
  * Alice-Carol    works {W2}     weight 1  first 2005  last 2005  observations 1  resolved
  * Bob-Carol      works {W2}     weight 1  first 2005  last 2005  observations 1  resolved
  * Carol-Dave     works {W6}     weight 1  first 2006  last 2006  observations 2  resolved
  * prov(m15)-prov(m16) works {W7} weight 1 first 2007 last 2007  observations 1  provisional
  * }}}
  *
  * The last row is the D1(b) behaviour: the two members of the conflicted cluster are two nodes, a
  * real work supports their authorship pair, and the edge says `provisional` - it is never a
  * verified researcher-level match. It is not a self-loop, because the two nodes are distinct.
  *
  * and the counters `work-author-pair-observations=11`, `classified-pair-observations=11`,
  * `unresolved-endpoint-dropped=1`, `self-pairs-dropped=2`, `year-unknown-dropped=1`,
  * `out-of-window-dropped=0`, `in-window-pair-observations=7`, `distinct-pair-work-facts=6`,
  * `repeat-pair-work-observations=1`, `additional-pair-work-facts=1`, `pairs-emitted=5` (4 resolved
  * + 1 provisional + 0 mixed), `equal-edge-id-pair-observations=0`,
  * `conflicted-cluster-no-claim=1`.
  */
object CoauthorshipFixture {

  /** The inclusive window the canonical tables are stamped with. */
  val Window: GraphWindow = GraphWindow(2000, 2026)

  /** A narrow window: only `W1` (2001), `W3` (2003, self pair) and `W5` (2002, unresolved) fall in
    * it, so exactly one coauthorship row survives.
    */
  val NarrowWindow: GraphWindow = GraphWindow(2001, 2003)

  /** The fixed provenance timestamp. Never a clock read. */
  val RetrievedAtUtc: String = "2026-11-01T00:00:00Z"

  val SnapshotId: String = "s2-fixture-2026-11-01"

  val SnapshotDate: String = "2026-11-01"

  val Phase4RunId: String = "phase06-s2-fixture-phase4"

  val Phase5RunId: String = "phase06-s2-fixture-phase5"

  /** Three output partitions: deliberately different from the session's shuffle width (4), so a
    * test can tell the configured number apart from the session default.
    */
  val PartitionCount: Int = 3

  val EvidenceWorkIdLimit: Int = 4

  val Alice: String = "sch1:fixture-identity-alice"

  val Bob: String = "sch1:fixture-identity-bob"

  val Carol: String = "sch1:fixture-identity-carol"

  val Dave: String = "sch1:fixture-identity-dave"

  val WorkOne: String = "sch1:fixture-work-0001"

  val WorkTwo: String = "sch1:fixture-work-0002"

  val WorkThree: String = "sch1:fixture-work-0003"

  val WorkFour: String = "sch1:fixture-work-0004"

  val WorkFive: String = "sch1:fixture-work-0005"

  val WorkSix: String = "sch1:fixture-work-0006"

  val WorkSeven: String = "sch1:fixture-work-0007"

  /** The never-claimed mention on `W5`. */
  val UnclaimedMention: String = "sch1:fixture-mention-0011"

  /** The two mentions of the conflicted cluster on `W7`. */
  val ConflictedMentionOne: String = "sch1:fixture-mention-0015"

  val ConflictedMentionTwo: String = "sch1:fixture-mention-0016"

  /** The provenance fixture: one work per identity-provenance value (see `createProvenance`). */
  val ProvAlice: String = "sch1:fixture-prov-identity-alice"

  val ProvBob: String = "sch1:fixture-prov-identity-bob"

  val ProvWorkOne: String = "sch1:fixture-prov-work-0001"

  val ProvWorkTwo: String = "sch1:fixture-prov-work-0002"

  val ProvWorkThree: String = "sch1:fixture-prov-work-0003"

  val ProvAliceMentionOne: String = "sch1:fixture-prov-mention-0001"

  /** The member of a single-member conflicted cluster: its provisional node coauthors with Alice.
    */
  val ProvFrankMention: String = "sch1:fixture-prov-mention-0002"

  /** The two mentions of one conflicted cluster: two provisional nodes that never merge. */
  val ProvGinaMention: String = "sch1:fixture-prov-mention-0003"

  val ProvHankMention: String = "sch1:fixture-prov-mention-0004"

  val ProvAliceMentionTwo: String = "sch1:fixture-prov-mention-0005"

  val ProvBobMention: String = "sch1:fixture-prov-mention-0006"

  /** The Phase 5 candidate pair that no work supports, so no edge may exist for it. */
  val ProvDecidedPairKey: String = "sch1:fixture-prov-decided-pair-0001"

  /** The fixture's coauthorship configuration over the full window. */
  val Config: CoauthorshipConfig =
    CoauthorshipConfig(Window, PartitionCount, EvidenceWorkIdLimit)

  /** The same fixture under the narrow window. */
  val NarrowConfig: CoauthorshipConfig =
    CoauthorshipConfig(NarrowWindow, PartitionCount, EvidenceWorkIdLimit)

  /** An evidence cap of one, so the two-work pair has to report truncation. */
  val TruncatedConfig: CoauthorshipConfig = CoauthorshipConfig(Window, PartitionCount, 1)

  // -------------------------------------------------------------------------
  // The S3 researcher-metrics scenario. Five resolved researchers and one
  // conflicted cluster whose two members become two provisional nodes, over
  // four works, so every metric can be checked by hand.
  // -------------------------------------------------------------------------

  /** The inclusive window the metrics scenario is measured over. */
  val MetricsWindow: GraphWindow = GraphWindow(2000, 2020)

  /** A narrow metrics window: only the two early works fall in it, so two resolved researchers and
    * the second provisional node have no in-window publication.
    */
  val MetricsNarrowWindow: GraphWindow = GraphWindow(2001, 2003)

  /** Three output partitions of the metrics table, deliberately different from the session's
    * shuffle width (4), so a test can tell the configured number apart from the session default.
    */
  val MetricsPartitionCount: Int = 3

  /** The cap on the work-id list behind `M_r`; larger than any list this fixture produces, except
    * where a test deliberately lowers it.
    */
  val MetricsWorkIdLimit: Int = 4

  val MetricsAna: String = "sch1:metrics-identity-ana"

  val MetricsBen: String = "sch1:metrics-identity-ben"

  val MetricsCid: String = "sch1:metrics-identity-cid"

  val MetricsDee: String = "sch1:metrics-identity-dee"

  val MetricsFaye: String = "sch1:metrics-identity-faye"

  val MetricsWorkOne: String = "sch1:metrics-work-0001"

  val MetricsWorkTwo: String = "sch1:metrics-work-0002"

  val MetricsWorkThree: String = "sch1:metrics-work-0003"

  val MetricsWorkFour: String = "sch1:metrics-work-0004"

  /** One member of the conflicted cluster; its work with Ana and Ben is `MetricsWorkTwo`. */
  val MetricsDaraMention: String = "sch1:metrics-mention-0009"

  /** The other member of the conflicted cluster; it has a mention but no authorship record. */
  val MetricsEveMention: String = "sch1:metrics-mention-0010"

  val MetricsDara: String = Researcher.provisionalIdFor(MetricsDaraMention)

  val MetricsEve: String = Researcher.provisionalIdFor(MetricsEveMention)

  /** Clearly synthetic coverage figures for the fixture, in the shape the run records.
    *
    * The numbers are not a measurement of any phase: the source string says so, and a test asserts
    * that the metrics output carries them verbatim.
    */
  val MetricsCoverage: IdentityCoverage =
    IdentityCoverage(
      source = "s3-metrics-fixture (synthetic; not a measurement of any phase)",
      decidedPairRows = 10L,
      authorCandidatePairs = 8L,
      workCandidatePairs = 2L,
      acceptedAuthorPairs = 3L,
      conflictedAuthorPairs = 4L,
      unresolvedAuthorPairs = 1L,
      recordedAcceptedSharePercent = 37.5
    )

  /** The metrics configuration over the full scenario window. */
  val MetricsJobConfig: MetricsConfig =
    MetricsConfig(MetricsWindow, MetricsPartitionCount, MetricsWorkIdLimit, MetricsCoverage)

  /** The same scenario measured over the narrow window. */
  val MetricsNarrowJobConfig: MetricsConfig =
    MetricsConfig(MetricsNarrowWindow, MetricsPartitionCount, MetricsWorkIdLimit, MetricsCoverage)

  // -------------------------------------------------------------------------
  // The S4 connected-components scenario. Seven resolved researchers and one
  // provisional node over six works, so both scopes can be checked by hand.
  // -------------------------------------------------------------------------

  /** The inclusive window the components scenario is measured over. */
  val ComponentsWindow: GraphWindow = GraphWindow(2000, 2026)

  /** Three output partitions, deliberately different from the session's shuffle width (4). */
  val ComponentsPartitionCount: Int = 3

  /** A second, wider partition count, used to prove the assignment does not depend on it. */
  val ComponentsWidePartitionCount: Int = 5

  /** The checkpoint root of the components builds. Under `target/`, never version-controlled. */
  val ComponentsCheckpointRoot: String =
    new File(SparkTestSession.targetRoot, "components-checkpoints").getAbsolutePath

  val CmpAA: String = "sch1:components-identity-aa"

  val CmpBB: String = "sch1:components-identity-bb"

  val CmpCC: String = "sch1:components-identity-cc"

  val CmpDD: String = "sch1:components-identity-dd"

  val CmpEE: String = "sch1:components-identity-ee"

  val CmpFF: String = "sch1:components-identity-ff"

  val CmpGG: String = "sch1:components-identity-gg"

  /** The one member mention of the conflicted cluster; its provisional node bridges `CmpCC` and
    * `CmpDD`.
    */
  val CmpProvisionalMention: String = "sch1:components-mention-0004"

  /** The provisional node id, derived by S1's own rule from the mention it represents. */
  val CmpProvisional: String = Researcher.provisionalIdFor(CmpProvisionalMention)

  val CmpWorkOne: String = "sch1:components-work-0001"

  val CmpWorkTwo: String = "sch1:components-work-0002"

  val CmpWorkThree: String = "sch1:components-work-0003"

  val CmpWorkFour: String = "sch1:components-work-0004"

  val CmpWorkFive: String = "sch1:components-work-0005"

  val CmpWorkSix: String = "sch1:components-work-0006"

  /** Clearly synthetic coverage figures for the fixture, in the shape the run records. */
  val ComponentsCoverageFigures: IdentityCoverage =
    IdentityCoverage(
      source = "s4-components-fixture (synthetic; not a measurement of any phase)",
      decidedPairRows = 8L,
      authorCandidatePairs = 6L,
      workCandidatePairs = 2L,
      acceptedAuthorPairs = 3L,
      conflictedAuthorPairs = 1L,
      unresolvedAuthorPairs = 2L,
      recordedAcceptedSharePercent = 50.0
    )

  /** One components configuration over a named checkpoint subdirectory. */
  def componentsConfig(partitionCount: Int, checkpointName: String): ComponentsConfig =
    ComponentsConfig(
      window = ComponentsWindow,
      partitionCount = partitionCount,
      maxIterations = ComponentsConfig.FixtureMaxIterations,
      checkpointDirectory = ComponentsCheckpointRoot + "/" + checkpointName,
      coverage = ComponentsCoverageFigures
    )

  /** The configuration the components suite builds with. */
  val ComponentsJobConfig: ComponentsConfig =
    componentsConfig(ComponentsPartitionCount, "full")

  /** The same scenario with a different partition count, for the determinism test. */
  val ComponentsWideJobConfig: ComponentsConfig =
    componentsConfig(ComponentsWidePartitionCount, "wide")

  /** The connected-components scenario.
    *
    * {{{
    * C1 2010  m1 Ana(aa),  m2 Ben(bb)                -> aa-bb            resolved
    * C2 2011  m3 Cid(cc),  m4 Pat (conflicted cl.)   -> cc-prov(m4)      mixed
    * C3 2012  m4 Pat,      m5 Dee(dd)                -> prov(m4)-dd      mixed
    * C4 2013  m6 Eve(ee)                             -> no edge: singleton
    * C5 2014  m7 Fay(ff),  m8 Gus(gg)                -> ff-gg            resolved
    * C6 2015  m1 Ana,      m2 Ben                    -> aa-bb again: weight 2, one edge
    *
    * clusters: aa {m1,m9}, bb {m2,m10}, cc {m3}, dd {m5}, ee {m6},
    *           ff {m7}, gg {m8}, conflicted {m4}
    * }}}
    *
    * **The `C3` authorship record is a deliberate synthetic topology.** Under human decision D1(b)
    * a provisional node represents exactly one member mention, and a mention belongs to one work,
    * so a provisional node's resolved coauthors are always authors of that same work and are
    * therefore pairwise adjacent in the resolved-only scope. A provisional node can bridge two
    * resolved-only components only when the same mention has authorship records on two works, which
    * is what `m4` does here. S1 does not reject it: its checks are `(mentionId, workId)`
    * uniqueness, endpoint existence and mention existence, and it never compares the mention's own
    * `workId` with the authorship record's. The topology is used only to exercise the scope logic;
    * it is not a claim about the Phase 4 export.
    *
    * Expected components, component id first:
    *
    * {{{
    * resolved-only (7 nodes, 2 edges)
    *   aa            2 members  resolved 2  provisional 0   {aa, bb}
    *   cc            1 member   resolved 1  provisional 0   isolated by the scope filter
    *   dd            1 member   resolved 1  provisional 0   isolated by the scope filter
    *   ee            1 member   resolved 1  provisional 0   isolated in the data
    *   ff            2 members  resolved 2  provisional 0   {ff, gg}
    *   5 components, 3 singletons, largest 2 (tie broken to aa), share 0.285714
    *
    * including-provisional (8 nodes, 4 edges)
    *   prov(m4)      3 members  resolved 2  provisional 1   {cc, prov(m4), dd}
    *   aa            2 members  resolved 2  provisional 0   {aa, bb}
    *   ee            1 member   resolved 1  provisional 0   isolated in the data
    *   ff            2 members  resolved 2  provisional 0   {ff, gg}
    *   4 components, 1 singleton, largest 3, share 0.375
    * }}}
    *
    * The bridge is the scope-independence evidence: `cc` and `dd` are separate components in
    * resolved-only and one component in including-provisional, and that component's id is the
    * provisional node id because it is the smallest member id.
    */
  def createComponents(name: String): Roots = {
    def mentionOf(index: Int): String = {
      val digits = index.toString
      "sch1:components-mention-00" + (if (digits.length < 2) "0" + digits else digits)
    }
    val mentions = Vector(
      mentionLine(mentionOf(1), CmpWorkOne, "Ana Components", 0, "fixture/components/an/1"),
      mentionLine(mentionOf(2), CmpWorkOne, "Ben Components", 1, "fixture/components/an/2"),
      mentionLine(mentionOf(3), CmpWorkTwo, "Cid Components", 0, "fixture/components/an/3"),
      mentionLine(mentionOf(4), CmpWorkTwo, "Pat Components", 1, "fixture/components/an/4"),
      mentionLine(mentionOf(5), CmpWorkThree, "Dee Components", 1, "fixture/components/an/5"),
      mentionLine(mentionOf(6), CmpWorkFour, "Eve Components", 0, "fixture/components/an/6"),
      mentionLine(mentionOf(7), CmpWorkFive, "Fay Components", 0, "fixture/components/an/7"),
      mentionLine(mentionOf(8), CmpWorkFive, "Gus Components", 1, "fixture/components/an/8"),
      mentionLine(mentionOf(9), CmpWorkSix, "Ana Components", 0, "fixture/components/an/9"),
      mentionLine(mentionOf(10), CmpWorkSix, "Ben Components", 1, "fixture/components/an/10")
    )
    val papers = Vector(
      paperLine(mentionOf(1), CmpWorkOne, 0, Some(2010), "fixture/components/ap/1"),
      paperLine(mentionOf(2), CmpWorkOne, 1, Some(2010), "fixture/components/ap/2"),
      paperLine(mentionOf(3), CmpWorkTwo, 0, Some(2011), "fixture/components/ap/3"),
      paperLine(mentionOf(4), CmpWorkTwo, 1, Some(2011), "fixture/components/ap/4a"),
      // The synthetic bridge record: one mention, a second work.
      paperLine(mentionOf(4), CmpWorkThree, 0, Some(2012), "fixture/components/ap/4b"),
      paperLine(mentionOf(5), CmpWorkThree, 1, Some(2012), "fixture/components/ap/5"),
      paperLine(mentionOf(6), CmpWorkFour, 0, Some(2013), "fixture/components/ap/6"),
      paperLine(mentionOf(7), CmpWorkFive, 0, Some(2014), "fixture/components/ap/7"),
      paperLine(mentionOf(8), CmpWorkFive, 1, Some(2014), "fixture/components/ap/8"),
      paperLine(mentionOf(9), CmpWorkSix, 0, Some(2015), "fixture/components/ap/9"),
      paperLine(mentionOf(10), CmpWorkSix, 1, Some(2015), "fixture/components/ap/10")
    )
    val works = Vector(
      work(CmpWorkOne, "Components Fixture Work One", Some(2010), 1),
      work(CmpWorkTwo, "Components Fixture Work Two", Some(2011), 2),
      work(CmpWorkThree, "Components Fixture Work Three", Some(2012), 3),
      work(CmpWorkFour, "Components Fixture Work Four", Some(2013), 4),
      work(CmpWorkFive, "Components Fixture Work Five", Some(2014), 5),
      work(CmpWorkSix, "Components Fixture Work Six", Some(2015), 6)
    )
    val clusters = Vector(
      clusterLine(
        "sch1:components-cluster-0001",
        Some(CmpAA),
        Vector(mentionOf(1), mentionOf(9)),
        conflicted = false
      ),
      clusterLine(
        "sch1:components-cluster-0002",
        Some(CmpBB),
        Vector(mentionOf(2), mentionOf(10)),
        conflicted = false
      ),
      clusterLine("sch1:components-cluster-0003", Some(CmpCC), Vector(mentionOf(3)), false),
      clusterLine("sch1:components-cluster-0004", Some(CmpDD), Vector(mentionOf(5)), false),
      clusterLine("sch1:components-cluster-0005", Some(CmpEE), Vector(mentionOf(6)), false),
      clusterLine("sch1:components-cluster-0006", Some(CmpFF), Vector(mentionOf(7)), false),
      clusterLine("sch1:components-cluster-0007", Some(CmpGG), Vector(mentionOf(8)), false),
      clusterLine(
        "sch1:components-cluster-0008",
        None,
        Vector(mentionOf(4)),
        conflicted = true
      )
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  // -------------------------------------------------------------------------
  // The S6 label-propagation scenario: two clusters joined by one bridging
  // edge, one isolated node, one isolated pair, and one conflicted cluster
  // whose two members become provisional nodes.
  // -------------------------------------------------------------------------

  /** The inclusive window the community scenario is measured over. */
  val CommunityWindow: GraphWindow = GraphWindow(2000, 2026)

  /** Three output partitions, deliberately different from the session's shuffle width (4). */
  val CommunityPartitionCount: Int = 3

  /** A second, wider partition count, used to prove the assignment does not depend on it. */
  val CommunityWidePartitionCount: Int = 5

  val CmnWorkOne: String = "sch1:community-work-0001"

  val CmnWorkTwo: String = "sch1:community-work-0002"

  val CmnWorkThree: String = "sch1:community-work-0003"

  val CmnWorkFour: String = "sch1:community-work-0004"

  val CmnWorkFive: String = "sch1:community-work-0005"

  val CmnWorkSix: String = "sch1:community-work-0006"

  val CmnWorkSeven: String = "sch1:community-work-0007"

  val CmnWorkEight: String = "sch1:community-work-0008"

  val CmnWorkNine: String = "sch1:community-work-0009"

  val CmnWorkTen: String = "sch1:community-work-0010"

  val CmnWorkEleven: String = "sch1:community-work-0011"

  /** Cluster `X`: a triangle `aaa - bbb - ccc`, with `ccc - ddd` leading to cluster `Y`. */
  val CmnA: String = "sch1:community-identity-aaa"

  val CmnB: String = "sch1:community-identity-bbb"

  val CmnC: String = "sch1:community-identity-ccc"

  /** The right-hand cluster: a triangle `eee - fff - ggg`, reached from `ddd`. */
  val CmnD: String = "sch1:community-identity-ddd"

  val CmnE: String = "sch1:community-identity-eee"

  val CmnF: String = "sch1:community-identity-fff"

  val CmnG: String = "sch1:community-identity-ggg"

  /** An isolated node: no in-scope edge at all. */
  val CmnH: String = "sch1:community-identity-hhh"

  /** An isolated pair: a component of two nodes. */
  val CmnI: String = "sch1:community-identity-iii"

  val CmnJ: String = "sch1:community-identity-jjj"

  /** The two members of the one conflicted cluster.
    *
    * These are the mentions the conflicted cluster `sch1:community-cluster-0011` actually names in
    * `createCommunities`: `m19` and `m20`, both on `CmnWorkEleven`. They must stay in step with
    * that cluster, because the provisional node ids below are derived from them and the community
    * tests assert on those ids.
    */
  val CmnProvisionalMentionOne: String = "sch1:community-mention-0019"

  val CmnProvisionalMentionTwo: String = "sch1:community-mention-0020"

  /** The provisional node ids, derived by S1's own rule from the mentions they represent. */
  val CmnProvisionalOne: String = Researcher.provisionalIdFor(CmnProvisionalMentionOne)

  val CmnProvisionalTwo: String = Researcher.provisionalIdFor(CmnProvisionalMentionTwo)

  /** The checkpoint root of the community builds. Under `target/`, never version-controlled. */
  val CommunityCheckpointRoot: String =
    new File(SparkTestSession.targetRoot, "community-checkpoints").getAbsolutePath

  /** Clearly synthetic coverage figures for the fixture, in the shape the run records. */
  val CommunityCoverageFigures: IdentityCoverage =
    IdentityCoverage(
      source = "s6-community-fixture (synthetic; not a measurement of any phase)",
      decidedPairRows = 9L,
      authorCandidatePairs = 7L,
      workCandidatePairs = 2L,
      acceptedAuthorPairs = 4L,
      conflictedAuthorPairs = 2L,
      unresolvedAuthorPairs = 1L,
      recordedAcceptedSharePercent = 57.142857
    )

  /** One community configuration over a named checkpoint subdirectory. */
  def communityConfig(partitionCount: Int, checkpointName: String): CommunityConfig =
    CommunityConfig(
      window = CommunityWindow,
      partitionCount = partitionCount,
      maxIterations = CommunityConfig.FixtureMaxIterations,
      seed = CommunityConfig.FixtureSeed,
      checkpointDirectory = CommunityCheckpointRoot + "/" + checkpointName,
      coverage = CommunityCoverageFigures
    )

  /** The configuration the community suite builds with. */
  val CommunityJobConfig: CommunityConfig =
    communityConfig(CommunityPartitionCount, "full")

  /** The same scenario with a different partition count, for the determinism test. */
  val CommunityWideJobConfig: CommunityConfig =
    communityConfig(CommunityWidePartitionCount, "wide")

  /** The label-propagation scenario.
    *
    * `N1`-`N7` build the resolved graph; `N8` isolates `hhh`; `N9` joins `iii`-`jjj`; `N10` adds
    * the two conflicted-cluster mentions on one work; `N11`/`N12` give the conflicted mentions
    * their records. The mentions and their works are:
    *
    * {{{
    * N1  2010  m1 aaa, m2 bbb                          -> aaa-bbb
    * N2  2011  m3 aaa, m4 ccc                          -> aaa-ccc
    * N3  2012  m5 bbb, m6 ccc                          -> bbb-ccc
    * N4  2013  m6 ccc, m7 ddd                          -> ccc-ddd
    * N5  2014  m7 ddd, m8 eee                          -> ddd-eee   (the only bridge)
    * N6  2015  m9 eee, m10 fff                         -> eee-fff
    * N7  2016  m11 fff, m12 ggg                        -> fff-ggg
    * N8  2017  m13 ggg, m14 ggg                        -> self pair only, no edge
    * N9  2018  m15 hhh                                 -> no edge: isolated
    * N10 2019  m16 iii, m17 jjj                        -> iii-jjj   (the isolated pair)
    * N11 2020  m18 jjj, m19 prov(c1)                   -> jjj-prov(c1)          mixed
    * N12 2020  m19 prov(c1), m20 prov(c2)              -> prov(c1)-prov(c2)     provisional
    *
    * clusters: aaa{m1,m3} bbb{m2,m5} ccc{m4,m6} ddd{m7} eee{m8} fff{m10}
    *           ggg{m12,m14} hhh{m15} iii{m16} jjj{m17,m18} conflicted{m19,m20}
    * }}}
    *
    * Resolved-only node set is `{aaa, bbb, ccc, ddd, eee, fff, ggg, hhh, iii, jjj}` with edges
    * `aaa-bbb`, `aaa-ccc`, `bbb-ccc`, `ccc-ddd`, `ddd-eee`, `eee-fff`, `fff-ggg`, `iii-jjj`; that
    * is 10 nodes and 8 edges, in two components plus the isolated `hhh`.
    *
    * Under the documented rule (synchronous; each node scores its own label once plus once per
    * distinct neighbour carrying it; ties broken by the smallest label id) the hand-computable
    * rounds are:
    *
    * {{{
    * r0  aaa:aaa bbb:bbb ccc:ccc ddd:ddd eee:eee fff:fff ggg:ggg hhh:hhh iii:iii jjj:jjj
    * r1  aaa:aaa bbb:aaa ccc:aaa ddd:ccc eee:ddd fff:eee ggg:fff hhh:hhh iii:iii jjj:iii
    * r2  aaa:aaa bbb:aaa ccc:aaa ddd:aaa eee:ccc fff:ddd ggg:eee hhh:hhh iii:iii jjj:iii
    * r3  aaa:aaa bbb:aaa ccc:aaa ddd:aaa eee:aaa fff:ccc ggg:ddd hhh:hhh iii:iii jjj:iii
    * r4  aaa:aaa bbb:aaa ccc:aaa ddd:aaa eee:aaa fff:aaa ggg:ccc hhh:hhh iii:iii jjj:iii
    * r5  aaa:aaa bbb:aaa ccc:aaa ddd:aaa eee:aaa fff:aaa ggg:aaa hhh:hhh iii:iii jjj:iii
    * r6  no change -> fixed point after 6 rounds
    * }}}
    *
    * **The fixed point is the whole connected cluster.** `aaa`'s own score (1 + two neighbours on
    * `aaa`) beats its neighbours' scores from round 1, the label sweeps along the cluster one node
    * per round, and by r5 the resolved graph is `{aaa ... ggg} -> aaa`, `{hhh}` and `{iii, jjj} ->
    * iii`: **3** communities, 1 singleton, 8 edges, **all 8 internal and none crossing**. That is a
    * real property of label propagation — it tends to swallow a connected graph through its most
    * connected node — and it is stated here rather than hidden. The test asserts that, instead of
    * asserting the two clusters the two-triangle layout might suggest.
    *
    * The tie-break is exercised on **every** round of this graph, not only at one node. Round 1 is
    * almost entirely ties: `aaa`, `bbb` and `ccc` all take support 1, `ddd` ties `ccc` with `eee`,
    * `ggg` ties `fff`, and `iii`/`jjj` tie each other. The rule picks the lexicographically
    * smallest label, which is what lets the sweep move outward from `aaa`; a "largest label" or
    * "whatever the aggregation returns" implementation would leave `ddd` on `eee` and never reach
    * `aaa`, so the published assignment would differ.
    *
    * The including-provisional scope adds the two provisional nodes. `prov(c1)` is adjacent to
    * `jjj` and `prov(c2)`; `prov(c2)` is adjacent to `prov(c1)` only. So the isolated pair becomes
    * a component of four, and the provisional nodes form a community joined through a disputed
    * mention — never a verified researcher-level match.
    */
  def createCommunities(name: String): Roots = {
    def mentionOf(index: Int): String =
      "sch1:community-mention-" + ("000" + index.toString).takeRight(4)
    val mentions = Vector(
      mentionLine(mentionOf(1), CmnWorkOne, "Ana Community", 0, "fixture/community/an/1"),
      mentionLine(mentionOf(2), CmnWorkOne, "Ben Community", 1, "fixture/community/an/2"),
      mentionLine(mentionOf(3), CmnWorkTwo, "Ana Community", 0, "fixture/community/an/3"),
      mentionLine(mentionOf(4), CmnWorkTwo, "Cid Community", 1, "fixture/community/an/4"),
      mentionLine(mentionOf(5), CmnWorkThree, "Ben Community", 0, "fixture/community/an/5"),
      mentionLine(mentionOf(6), CmnWorkThree, "Cid Community", 1, "fixture/community/an/6"),
      mentionLine(mentionOf(7), CmnWorkFour, "Dee Community", 0, "fixture/community/an/7"),
      mentionLine(mentionOf(21), CmnWorkFour, "Cid Community", 1, "fixture/community/an/21"),
      mentionLine(mentionOf(8), CmnWorkFive, "Eve Community", 0, "fixture/community/an/8"),
      mentionLine(mentionOf(22), CmnWorkFive, "Dee Community", 1, "fixture/community/an/22"),
      mentionLine(mentionOf(9), CmnWorkSix, "Fay Community", 0, "fixture/community/an/9"),
      mentionLine(mentionOf(10), CmnWorkSix, "Fay Community", 1, "fixture/community/an/10"),
      mentionLine(mentionOf(23), CmnWorkSix, "Eve Community", 2, "fixture/community/an/23"),
      mentionLine(mentionOf(11), CmnWorkSeven, "Gus Community", 0, "fixture/community/an/11"),
      mentionLine(mentionOf(12), CmnWorkSeven, "Gus Community", 1, "fixture/community/an/12"),
      mentionLine(mentionOf(24), CmnWorkSeven, "Fay Community", 2, "fixture/community/an/24"),
      mentionLine(mentionOf(13), CmnWorkEight, "Hal Community", 0, "fixture/community/an/13"),
      mentionLine(mentionOf(14), CmnWorkEight, "Hal Community", 1, "fixture/community/an/14"),
      mentionLine(mentionOf(15), CmnWorkNine, "Ivy Community", 0, "fixture/community/an/15"),
      mentionLine(mentionOf(16), CmnWorkTen, "Jo Community", 0, "fixture/community/an/16"),
      mentionLine(mentionOf(17), CmnWorkTen, "Jo Community", 1, "fixture/community/an/17"),
      mentionLine(mentionOf(18), CmnWorkEleven, "Kai Community", 0, "fixture/community/an/18"),
      mentionLine(mentionOf(19), CmnWorkEleven, "Lyn Community", 1, "fixture/community/an/19"),
      mentionLine(mentionOf(20), CmnWorkEleven, "Moe Community", 2, "fixture/community/an/20")
    )
    val papers = Vector(
      paperLine(mentionOf(1), CmnWorkOne, 0, Some(2010), "fixture/community/ap/1"),
      paperLine(mentionOf(2), CmnWorkOne, 1, Some(2010), "fixture/community/ap/2"),
      paperLine(mentionOf(3), CmnWorkTwo, 0, Some(2011), "fixture/community/ap/3"),
      paperLine(mentionOf(4), CmnWorkTwo, 1, Some(2011), "fixture/community/ap/4"),
      paperLine(mentionOf(5), CmnWorkThree, 0, Some(2012), "fixture/community/ap/5"),
      paperLine(mentionOf(6), CmnWorkThree, 1, Some(2012), "fixture/community/ap/6"),
      paperLine(mentionOf(7), CmnWorkFour, 0, Some(2013), "fixture/community/ap/7"),
      paperLine(mentionOf(21), CmnWorkFour, 1, Some(2013), "fixture/community/ap/21"),
      paperLine(mentionOf(8), CmnWorkFive, 0, Some(2014), "fixture/community/ap/8"),
      paperLine(mentionOf(22), CmnWorkFive, 1, Some(2014), "fixture/community/ap/22"),
      paperLine(mentionOf(9), CmnWorkSix, 0, Some(2015), "fixture/community/ap/9"),
      paperLine(mentionOf(10), CmnWorkSix, 1, Some(2015), "fixture/community/ap/10"),
      paperLine(mentionOf(23), CmnWorkSix, 2, Some(2015), "fixture/community/ap/23"),
      paperLine(mentionOf(11), CmnWorkSeven, 0, Some(2016), "fixture/community/ap/11"),
      paperLine(mentionOf(12), CmnWorkSeven, 1, Some(2016), "fixture/community/ap/12"),
      paperLine(mentionOf(24), CmnWorkSeven, 2, Some(2016), "fixture/community/ap/24"),
      paperLine(mentionOf(13), CmnWorkEight, 0, Some(2017), "fixture/community/ap/13"),
      paperLine(mentionOf(14), CmnWorkEight, 1, Some(2017), "fixture/community/ap/14"),
      paperLine(mentionOf(15), CmnWorkNine, 0, Some(2018), "fixture/community/ap/15"),
      paperLine(mentionOf(16), CmnWorkTen, 0, Some(2019), "fixture/community/ap/16"),
      paperLine(mentionOf(17), CmnWorkTen, 1, Some(2019), "fixture/community/ap/17"),
      paperLine(mentionOf(18), CmnWorkEleven, 0, Some(2020), "fixture/community/ap/18"),
      paperLine(mentionOf(19), CmnWorkEleven, 1, Some(2020), "fixture/community/ap/19"),
      paperLine(mentionOf(20), CmnWorkEleven, 2, Some(2020), "fixture/community/ap/20")
    )
    val works = Vector(
      work(CmnWorkOne, "Community Fixture Work One", Some(2010), 1),
      work(CmnWorkTwo, "Community Fixture Work Two", Some(2011), 2),
      work(CmnWorkThree, "Community Fixture Work Three", Some(2012), 3),
      work(CmnWorkFour, "Community Fixture Work Four", Some(2013), 4),
      work(CmnWorkFive, "Community Fixture Work Five", Some(2014), 5),
      work(CmnWorkSix, "Community Fixture Work Six", Some(2015), 6),
      work(CmnWorkSeven, "Community Fixture Work Seven", Some(2016), 7),
      work(CmnWorkEight, "Community Fixture Work Eight", Some(2017), 8),
      work(CmnWorkNine, "Community Fixture Work Nine", Some(2018), 9),
      work(CmnWorkTen, "Community Fixture Work Ten", Some(2019), 10),
      work(CmnWorkEleven, "Community Fixture Work Eleven", Some(2020), 11)
    )
    val clusters = Vector(
      clusterLine(
        "sch1:community-cluster-0001",
        Some(CmnA),
        Vector(mentionOf(1), mentionOf(3)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0002",
        Some(CmnB),
        Vector(mentionOf(2), mentionOf(5)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0003",
        Some(CmnC),
        Vector(mentionOf(4), mentionOf(6), mentionOf(21)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0004",
        Some(CmnD),
        Vector(mentionOf(7), mentionOf(22)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0005",
        Some(CmnE),
        Vector(mentionOf(8), mentionOf(23)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0006",
        Some(CmnF),
        Vector(mentionOf(9), mentionOf(10), mentionOf(24)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0007",
        Some(CmnG),
        Vector(mentionOf(11), mentionOf(12)),
        false
      ),
      clusterLine("sch1:community-cluster-0008", Some(CmnH), Vector(mentionOf(15)), false),
      clusterLine("sch1:community-cluster-0009", Some(CmnI), Vector(mentionOf(16)), false),
      clusterLine(
        "sch1:community-cluster-0010",
        Some(CmnJ),
        Vector(mentionOf(17), mentionOf(18)),
        false
      ),
      clusterLine(
        "sch1:community-cluster-0011",
        None,
        Vector(mentionOf(19), mentionOf(20)),
        conflicted = true
      )
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  final case class Roots(phase4Export: String, phase5Run: String)

  /** Write the main fixture under `<target>/s2-fixture/<name>/`. */
  def create(name: String): Roots = {
    val mentions = Vector(
      mention(1, WorkOne, "Alice Example", 0),
      mention(2, WorkOne, "Bob Example", 1),
      mention(3, WorkTwo, "Alice Example", 0),
      mention(4, WorkTwo, "Bob Example", 1),
      mention(5, WorkTwo, "Carol Example", 2),
      mention(6, WorkThree, "Alice Example", 0),
      mention(7, WorkThree, "Alice E. Example", 1),
      mention(8, WorkFour, "Alice Example", 0),
      mention(9, WorkFour, "Dave Example", 1),
      mention(10, WorkFive, "Alice Example", 0),
      mention(11, WorkFive, "Erin Example", 1),
      mention(12, WorkSix, "Carol Example", 0),
      mention(13, WorkSix, "Dave Example", 1),
      mention(14, WorkSix, "Dave D. Example", 2),
      mention(15, WorkSeven, "Frank Example", 0),
      mention(16, WorkSeven, "Frank F. Example", 1)
    )
    val papers = Vector(
      paper(1, WorkOne, 0, Some(2001)),
      paper(2, WorkOne, 1, Some(2001)),
      paper(3, WorkTwo, 0, Some(2005)),
      paper(4, WorkTwo, 1, Some(2005)),
      paper(5, WorkTwo, 2, Some(2005)),
      paper(6, WorkThree, 0, Some(2003)),
      paper(7, WorkThree, 1, Some(2003)),
      paper(8, WorkFour, 0, None),
      paper(9, WorkFour, 1, None),
      paper(10, WorkFive, 0, Some(2002)),
      paper(11, WorkFive, 1, Some(2002)),
      paper(12, WorkSix, 0, Some(2006)),
      paper(13, WorkSix, 1, Some(2006)),
      paper(14, WorkSix, 2, Some(2006)),
      paper(15, WorkSeven, 0, Some(2007)),
      paper(16, WorkSeven, 1, Some(2007))
    )
    val works = Vector(
      work(WorkOne, "First Fixture Work", Some(2001), 1),
      work(WorkTwo, "Second Fixture Work", Some(2005), 2),
      work(WorkThree, "Third Fixture Work", Some(2003), 3),
      work(WorkFour, "Fourth Fixture Work", None, 4),
      work(WorkFive, "Fifth Fixture Work", Some(2002), 5),
      work(WorkSix, "Sixth Fixture Work", Some(2006), 6),
      work(WorkSeven, "Seventh Fixture Work", Some(2007), 7)
    )
    val clusters = Vector(
      cluster("sch1:fixture-cluster-0001", Some(Alice), Vector(1, 3, 6, 7, 8, 10), false),
      cluster("sch1:fixture-cluster-0002", Some(Bob), Vector(2, 4), false),
      cluster("sch1:fixture-cluster-0003", Some(Carol), Vector(5, 12), false),
      cluster("sch1:fixture-cluster-0004", Some(Dave), Vector(9, 13, 14), false),
      cluster("sch1:fixture-cluster-0005", None, Vector(15, 16), true)
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  /** A second, tiny fixture that observes the *same* undirected pair with the author order reversed
    * on the second work, so a canonical pair can be checked end to end.
    *
    * {{{
    * sym-W1 2010  sym-m1 Alice, sym-m2 Bob
    * sym-W2 2011  sym-m3 Bob,   sym-m4 Alice
    * }}}
    */
  def createSymmetric(name: String): Roots = {
    val firstWork = "sch1:fixture-sym-work-0001"
    val secondWork = "sch1:fixture-sym-work-0002"
    val mentions = Vector(
      mention(1, firstWork, "Alice Example", 0, SymmetricPrefix),
      mention(2, firstWork, "Bob Example", 1, SymmetricPrefix),
      mention(3, secondWork, "Bob Example", 0, SymmetricPrefix),
      mention(4, secondWork, "Alice Example", 1, SymmetricPrefix)
    )
    val papers = Vector(
      paper(1, firstWork, 0, Some(2010), SymmetricPrefix),
      paper(2, firstWork, 1, Some(2010), SymmetricPrefix),
      paper(3, secondWork, 0, Some(2011), SymmetricPrefix),
      paper(4, secondWork, 1, Some(2011), SymmetricPrefix)
    )
    val works = Vector(
      work(firstWork, "Symmetric First Work", Some(2010), 1, SymmetricPrefix),
      work(secondWork, "Symmetric Second Work", Some(2011), 2, SymmetricPrefix)
    )
    val clusters = Vector(
      cluster("sch1:fixture-sym-cluster-0001", Some(Alice), Vector(1, 4), false, SymmetricPrefix),
      cluster("sch1:fixture-sym-cluster-0002", Some(Bob), Vector(2, 3), false, SymmetricPrefix)
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  /** The fixture that exercises identity provenance per class, plus the two review-round-1 cases.
    *
    * {{{
    * P1 2015  m1 Alice (resolved), m2 Frank (conflicted cluster cF)  -> ONE work -> mixed
    * P2 2016  m3 Gina, m4 Hank (both members of one conflicted cG)    -> ONE work -> provisional
    *          m3 is recorded twice as an authorship fact (two author-paper
    *          rows for the same mention and work, so the same edgeId)
    * P3 2017  m5 Alice (same cluster as m1), m6 Bob (resolved)        -> ONE work -> resolved
    *
    * decided-pairs: m2 <-> m6, a Phase 5 candidate pair that no work supports
    * }}}
    *
    * Expected: three rows
    *
    * {{{
    * Alice-Frank   works {P1}  weight 1  2015  1 observation   mixed
    * prov(m3)-prov(m4) works {P2} weight 1 2016  2 observations provisional
    * Alice-Bob     works {P3}  weight 1  2017  1 observation   resolved
    * }}}
    *
    * and the counters `work-author-pair-observations=5`, `equal-edge-id-pair-observations=1` (the
    * two records of `m3` on `P2`, split as `equal-edge-id-self-pairs=1` because `m3` has a
    * provisional node), `classified-pair-observations=4`, `self-pairs-dropped=1`,
    * `unresolved-endpoint-dropped=0`, `in-window-pair-observations=4`,
    * `distinct-pair-work-facts=3`, `repeat-pair-work-observations=1`,
    * `additional-pair-work-facts=0`, `pairs-emitted=3` (1 resolved + 1 provisional + 1 mixed).
    *
    * No edge exists between `Frank` and `Bob`: that pair exists only in the Phase 5 decision file.
    */
  def createProvenance(name: String): Roots = {
    val mentions = Vector(
      mentionLine(ProvAliceMentionOne, ProvWorkOne, "Alice Example", 0, "fixture/prov/an/1"),
      mentionLine(ProvFrankMention, ProvWorkOne, "Frank Example", 1, "fixture/prov/an/2"),
      mentionLine(ProvGinaMention, ProvWorkTwo, "Gina Example", 0, "fixture/prov/an/3"),
      mentionLine(ProvHankMention, ProvWorkTwo, "Hank Example", 1, "fixture/prov/an/4"),
      mentionLine(ProvAliceMentionTwo, ProvWorkThree, "Alice Example", 0, "fixture/prov/an/5"),
      mentionLine(ProvBobMention, ProvWorkThree, "Bob Example", 1, "fixture/prov/an/6")
    )
    val papers = Vector(
      paperLine(ProvAliceMentionOne, ProvWorkOne, 0, Some(2015), "fixture/prov/ap/1"),
      paperLine(ProvFrankMention, ProvWorkOne, 1, Some(2015), "fixture/prov/ap/2"),
      paperLine(ProvGinaMention, ProvWorkTwo, 0, Some(2016), "fixture/prov/ap/3a"),
      paperLine(ProvGinaMention, ProvWorkTwo, 0, Some(2016), "fixture/prov/ap/3b"),
      paperLine(ProvHankMention, ProvWorkTwo, 1, Some(2016), "fixture/prov/ap/4"),
      paperLine(ProvAliceMentionTwo, ProvWorkThree, 0, Some(2017), "fixture/prov/ap/5"),
      paperLine(ProvBobMention, ProvWorkThree, 1, Some(2017), "fixture/prov/ap/6")
    )
    val works = Vector(
      work(ProvWorkOne, "Provenance Fixture Work One", Some(2015), 1),
      work(ProvWorkTwo, "Provenance Fixture Work Two", Some(2016), 2),
      work(ProvWorkThree, "Provenance Fixture Work Three", Some(2017), 3)
    )
    val clusters = Vector(
      clusterLine(
        "sch1:fixture-prov-cluster-0001",
        Some(ProvAlice),
        Vector(ProvAliceMentionOne, ProvAliceMentionTwo),
        conflicted = false
      ),
      clusterLine(
        "sch1:fixture-prov-cluster-0002",
        Some(ProvBob),
        Vector(ProvBobMention),
        conflicted = false
      ),
      clusterLine(
        "sch1:fixture-prov-cluster-0003",
        None,
        Vector(ProvFrankMention),
        conflicted = true
      ),
      clusterLine(
        "sch1:fixture-prov-cluster-0004",
        None,
        Vector(ProvGinaMention, ProvHankMention),
        conflicted = true
      )
    )
    val decidedPairs = Vector(
      decidedPairLine(
        ProvDecidedPairKey,
        ProvFrankMention,
        ProvBobMention,
        "UNRESOLVED"
      )
    )
    writeTree(name, mentions, papers, works, clusters, decidedPairs)
  }

  /** The researcher-metrics scenario: five resolved researchers, one conflicted cluster, four
    * works.
    *
    * {{{
    * W1 2001  m1 Ana, m4 Ben, m6 Cid        -> team 3
    * W2 2003  m2 Ana, m5 Ben, m9 Dara       -> team 3, Dara is a provisional node
    * W3 2005  m3 Ana, m7 Dee                -> team 2
    * W4 2007  m8 Faye                      -> team 1, Faye has no coauthor
    *
    * resolved clusters: Ana {m1,m2,m3}, Ben {m4,m5}, Cid {m6}, Dee {m7}, Faye {m8}
    * conflicted cluster: {m9 Dara, m10 Eve} -> two provisional nodes, never merged
    * m10 (Eve) has a mention but no author-paper record, so her provisional node has no work
    * }}}
    *
    * Expected full-window metrics (2000-2020), `resolved-only | including-provisional`:
    *
    * {{{
    * Ana  P 3|3  C 3|4  T 4|5  A 1.333333|1.666667  M 2{W1}|2{W1,W2}  W 4|5
    * Ben  P 2|2  C 2|3  T 3|4  A 1.5|2.0             M 2{W1}|2{W1,W2}  W 3|4
    * Cid  P 1|1  C 2|2  T 2|2  A 2.0|2.0             M 2{W1}|2{W1}     W 2|2
    * Dee  P 1|1  C 1|1  T 1|1  A 1.0|1.0             M 1{W3}|1{W3}     W 1|1
    * Faye P 1|1  C 0|0  T 0|0  A 0.0|0.0             M 0{}|0{}          W 0|0
    * Dara    P -|1  C -|2  T -|2  A -|2.0            M -|2{W2}          W -|2
    * Eve     P -|0  C -|0  T -|0  A -|0.0            M -|0{}            W -|0
    * }}}
    *
    * `-` is `null`: a provisional node has no resolved-only value. The difference between the two
    * scopes is the D1(b) effect in one place: Dara's provisional participation raises Ana's
    * distinct coauthors from 3 to 4, her occurrences and weighted degree from 4 to 5, and her mean
    * from 1.333333 to 1.666667.
    *
    * Counters: nodes 7 (5 resolved, 2 provisional); in-window node/work facts 9 (8 resolved-only);
    * works 4, of which 1 has a provisional author; publication totals 9 (resolved-only 8);
    * occurrence totals 14 (resolved-only 10); weighted-degree totals 14 (resolved-only 10); six
    * edges, four `resolved` and two `mixed`, with edge-weight totals 7 and 5.
    */
  def createMetrics(name: String): Roots = {
    def mentionOf(index: Int): String = {
      val digits = index.toString
      "sch1:metrics-mention-00" + (if (digits.length < 2) "0" + digits else digits)
    }
    val mentions = Vector(
      mentionLine(mentionOf(1), MetricsWorkOne, "Ana Metrics", 0, "fixture/metrics/an/1"),
      mentionLine(mentionOf(2), MetricsWorkTwo, "Ana Metrics", 0, "fixture/metrics/an/2"),
      mentionLine(mentionOf(3), MetricsWorkThree, "Ana Metrics", 0, "fixture/metrics/an/3"),
      mentionLine(mentionOf(4), MetricsWorkOne, "Ben Metrics", 1, "fixture/metrics/an/4"),
      mentionLine(mentionOf(5), MetricsWorkTwo, "Ben Metrics", 1, "fixture/metrics/an/5"),
      mentionLine(mentionOf(6), MetricsWorkOne, "Cid Metrics", 2, "fixture/metrics/an/6"),
      mentionLine(mentionOf(7), MetricsWorkThree, "Dee Metrics", 1, "fixture/metrics/an/7"),
      mentionLine(mentionOf(8), MetricsWorkFour, "Faye Metrics", 0, "fixture/metrics/an/8"),
      mentionLine(mentionOf(9), MetricsWorkTwo, "Dara Metrics", 2, "fixture/metrics/an/9"),
      mentionLine(mentionOf(10), MetricsWorkFour, "Eve Metrics", 1, "fixture/metrics/an/10")
    )
    val papers = Vector(
      paperLine(mentionOf(1), MetricsWorkOne, 0, Some(2001), "fixture/metrics/ap/1"),
      paperLine(mentionOf(4), MetricsWorkOne, 1, Some(2001), "fixture/metrics/ap/4"),
      paperLine(mentionOf(6), MetricsWorkOne, 2, Some(2001), "fixture/metrics/ap/6"),
      paperLine(mentionOf(2), MetricsWorkTwo, 0, Some(2003), "fixture/metrics/ap/2"),
      paperLine(mentionOf(5), MetricsWorkTwo, 1, Some(2003), "fixture/metrics/ap/5"),
      paperLine(mentionOf(9), MetricsWorkTwo, 2, Some(2003), "fixture/metrics/ap/9"),
      paperLine(mentionOf(3), MetricsWorkThree, 0, Some(2005), "fixture/metrics/ap/3"),
      paperLine(mentionOf(7), MetricsWorkThree, 1, Some(2005), "fixture/metrics/ap/7"),
      paperLine(mentionOf(8), MetricsWorkFour, 0, Some(2007), "fixture/metrics/ap/8")
    )
    val works = Vector(
      work(MetricsWorkOne, "Metrics Fixture Work One", Some(2001), 1),
      work(MetricsWorkTwo, "Metrics Fixture Work Two", Some(2003), 2),
      work(MetricsWorkThree, "Metrics Fixture Work Three", Some(2005), 3),
      work(MetricsWorkFour, "Metrics Fixture Work Four", Some(2007), 4)
    )
    val clusters = Vector(
      clusterLine(
        "sch1:metrics-cluster-0001",
        Some(MetricsAna),
        Vector(mentionOf(1), mentionOf(2), mentionOf(3)),
        conflicted = false
      ),
      clusterLine(
        "sch1:metrics-cluster-0002",
        Some(MetricsBen),
        Vector(mentionOf(4), mentionOf(5)),
        conflicted = false
      ),
      clusterLine("sch1:metrics-cluster-0003", Some(MetricsCid), Vector(mentionOf(6)), false),
      clusterLine("sch1:metrics-cluster-0004", Some(MetricsDee), Vector(mentionOf(7)), false),
      clusterLine("sch1:metrics-cluster-0005", Some(MetricsFaye), Vector(mentionOf(8)), false),
      clusterLine(
        "sch1:metrics-cluster-0006",
        None,
        Vector(mentionOf(9), mentionOf(10)),
        conflicted = true
      )
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  // -------------------------------------------------------------------------
  // The S5 bounded-path scenario: two disjoint components, one equal-length
  // diamond, one isolated node and one provisional bridge. Every outcome of the
  // closed set and the tie-break rule is checkable by hand.
  // -------------------------------------------------------------------------

  /** The inclusive window the paths scenario is measured over. */
  val PathsWindow: GraphWindow = GraphWindow(2000, 2026)

  /** Three output partitions for the path result table. */
  val PathsPartitionCount: Int = 3

  /** A second, wider partition count, used to prove the plan does not depend on it. */
  val PathsWidePartitionCount: Int = 5

  /** Per-component diameter sample size. The diamond component has four members, so a sample of 3
    * is a strict subset and the `exhaustive` flag is exercised in both directions on the fixture.
    */
  val PathsDiameterSampleSize: Int = 3

  /** The fixture seed for the diameter sample. Fixed, never a clock read. */
  val PathsDiameterSeed: Long = 20261101L

  /** **The equal-length diamond**, the topology that produces a genuine tie:
    *
    * {{{
    * d1 - d2 - d4        both routes have length 2, so d1 -> d4 has two
    *   \      /          shortest paths and the tie-break must choose one.
    *    d3 --
    * }}}
    *
    * Because `"sch1:paths-identity-d2" < "sch1:paths-identity-d3"`, the rule selects
    * `[d1, d2, d4]`.
    */
  val PathD1: String = "sch1:paths-identity-d1"

  val PathD2: String = "sch1:paths-identity-d2"

  val PathD3: String = "sch1:paths-identity-d3"

  val PathD4: String = "sch1:paths-identity-d4"

  /** A three-hop chain `c1-c2-c3-c4`, so intermediate distances can be asserted exactly. */
  val PathC1: String = "sch1:paths-identity-c1"

  val PathC2: String = "sch1:paths-identity-c2"

  val PathC3: String = "sch1:paths-identity-c3"

  val PathC4: String = "sch1:paths-identity-c4"

  /** A node claimed by a cluster whose member list is empty: it exists, and has no edge. The
    * isolated-node assertions use it.
    */
  val PathZZ: String = "sch1:paths-identity-zz"

  /** Two resolved nodes separated only by a disputed mention: isolated singletons in
    * `resolved-only`, joined through [[PathBridge]] in `including-provisional`.
    */
  val PathQ1: String = "sch1:paths-identity-q1"

  val PathQ2: String = "sch1:paths-identity-q2"

  /** The conflicted-cluster mention whose provisional node bridges `PathQ1` and `PathQ2`. */
  val PathBridgeMention: String = "sch1:paths-mention-0018"

  val PathBridge: String = Researcher.provisionalIdFor(PathBridgeMention)

  val PathWorkOne: String = "sch1:paths-work-0001"

  val PathWorkTwo: String = "sch1:paths-work-0002"

  val PathWorkThree: String = "sch1:paths-work-0003"

  val PathWorkFour: String = "sch1:paths-work-0004"

  val PathWorkFive: String = "sch1:paths-work-0005"

  val PathWorkSix: String = "sch1:paths-work-0006"

  val PathWorkSeven: String = "sch1:paths-work-0007"

  val PathWorkEight: String = "sch1:paths-work-0008"

  val PathWorkNine: String = "sch1:paths-work-0009"

  val PathWorkTen: String = "sch1:paths-work-0010"

  val PathWorkEleven: String = "sch1:paths-work-0011"

  /** The connected-components configuration the paths suite builds the S4 stage with. It is the S4
    * fixture configuration over the paths scenario's window and checkpoint root, so the path suite
    * exercises the real S4 job rather than a re-implementation of it.
    */
  val pathsComponentsConfig: ComponentsConfig =
    ComponentsConfig(
      window = PathsWindow,
      partitionCount = PathsPartitionCount,
      maxIterations = ComponentsConfig.FixtureMaxIterations,
      checkpointDirectory =
        new File(SparkTestSession.targetRoot, "paths-checkpoints").getAbsolutePath,
      coverage = ComponentsCoverageFigures
    )

  /** The checkpoint root of the path builds. Under `target/`, never version-controlled. */
  val PathsCheckpointRoot: String =
    new File(SparkTestSession.targetRoot, "paths-checkpoints").getAbsolutePath

  /** One paths configuration for a given partition count, in the including-provisional scope. */
  def pathsConfig(partitionCount: Int): PathQueryConfig =
    PathQueryConfig(
      window = PathsWindow,
      scope = IdentityScope.IncludingProvisional,
      partitionCount = partitionCount,
      maxSearchDepth = PathQueryConfig.FixtureMaxSearchDepth,
      diameterSampleSize = PathsDiameterSampleSize,
      diameterSeed = PathsDiameterSeed,
      coverageSource = "s5-paths-fixture (synthetic; not a measurement of any phase)",
      checkpointDirectory = PathsCheckpointRoot + "/p" + partitionCount.toString
    )

  /** The paths scenario.
    *
    * Each `W*` line lists the mentions written on that work; an edge exists between two ids when
    * their mentions share a work. `m*` is the mention, `(id)` the id it resolves to (or `prov(Pat)`
    * for the conflicted member `m18`).
    *
    * {{{
    * W1  2010  m1(d1)   m2(d2)                         -> d1-d2
    * W2  2011  m3(d1)   m4(d3)                         -> d1-d3
    * W3  2012  m5(d2)   m6(d3)                         -> d2-d3   (redundant)
    * W4  2013  m7(d2)   m8(d4)                         -> d2-d4
    * W5  2014  m9(d3)   m10(d4)                        -> d3-d4
    * W6  2015  m11(c1)  m21(c2)                        -> c1-c2
    * W7  2016  m12(c2)  m13(c2)  m26(c3)               -> c2-c3
    * W8  2017  m14(c3)  m15(c3)  m22(c4)               -> c3-c4
    * W9  2018  m16(c4)  m23(c3)  m24(c4)  m25(c3)      -> c3-c4   (already an edge; no new one)
    * W10 2019  m17(q1)  m18(prov(Pat))                 -> q1-prov(Pat)
    * W11 2020  m19(prov(Pat))  m20(q2)                 -> prov(Pat)-q2
    *           (the synthetic bridge record: m18 on a second work, 2019)
    * }}}
    *
    * clusters: d1{m1,m3} d2{m2,m5,m7} d3{m4,m6,m9} d4{m8,m10} c1{m11} c2{m12,m13,m21}
    * c3{m14,m15,m22,m23,m25,m26} c4{m16,m24} q1{m17} q2{m20} zz{} conflicted{m18}
    *
    * The **final edge set**, as built: `d1-d2`, `d1-d3`, `d2-d3`, `d2-d4`, `d3-d4`, `c1-c2`,
    * `c2-c3`, `c3-c4`, `q1-prov(Pat)`, `prov(Pat)-q2`. Note that `W7` joins `c2` to `c3` through
    * `m26`, and `W8` joins `c3` to `c4` through `m22`; `W9` joins only nodes already connected.
    *
    * `d1 -> d4` has exactly two shortest paths (`d1-d2-d4` and `d1-d3-d4`, both length 2). The
    * redundant `d2-d3` edge of `W3` does not create a shorter route. `c1 -> c4` is a chain of
    * length 3 (`c1-c2-c3-c4`). `zz` has no member mention, so it is an isolated node with no edge
    * in either scope.
    *
    * `m18` is the **synthetic bridge**: it is a member of the conflicted cluster, so it becomes a
    * provisional node, and its second work (`W11`) lets that provisional node join `q1` and `q2`
    * where no resolved edge does. It is a deliberate topology for exercising scope separation, not
    * a claim about the export.
    */
  def createPaths(name: String): Roots = {
    def mentionOf(index: Int): String =
      "sch1:paths-mention-" + ("000" + index.toString).takeRight(4)

    val mentions = Vector(
      mentionLine(mentionOf(1), PathWorkOne, "Dex Paths", 0, "fixture/paths/an/1"),
      mentionLine(mentionOf(2), PathWorkOne, "Eli Paths", 1, "fixture/paths/an/2"),
      mentionLine(mentionOf(3), PathWorkTwo, "Dex Paths", 0, "fixture/paths/an/3"),
      mentionLine(mentionOf(4), PathWorkTwo, "Fay Paths", 1, "fixture/paths/an/4"),
      mentionLine(mentionOf(5), PathWorkThree, "Eli Paths", 0, "fixture/paths/an/5"),
      mentionLine(mentionOf(6), PathWorkThree, "Fay Paths", 1, "fixture/paths/an/6"),
      mentionLine(mentionOf(7), PathWorkFour, "Eli Paths", 0, "fixture/paths/an/7"),
      mentionLine(mentionOf(8), PathWorkFour, "Gil Paths", 1, "fixture/paths/an/8"),
      mentionLine(mentionOf(9), PathWorkFive, "Fay Paths", 0, "fixture/paths/an/9"),
      mentionLine(mentionOf(10), PathWorkFive, "Gil Paths", 1, "fixture/paths/an/10"),
      mentionLine(mentionOf(11), PathWorkSix, "Hal Paths", 0, "fixture/paths/an/11"),
      mentionLine(mentionOf(21), PathWorkSix, "Ivy Paths", 1, "fixture/paths/an/21"),
      mentionLine(mentionOf(12), PathWorkSeven, "Ivy Paths", 0, "fixture/paths/an/12"),
      mentionLine(mentionOf(13), PathWorkSeven, "Ivy Paths", 1, "fixture/paths/an/13"),
      mentionLine(mentionOf(26), PathWorkSeven, "Jo Paths", 2, "fixture/paths/an/26"),
      mentionLine(mentionOf(14), PathWorkEight, "Jo Paths", 0, "fixture/paths/an/14"),
      mentionLine(mentionOf(15), PathWorkEight, "Jo Paths", 1, "fixture/paths/an/15"),
      mentionLine(mentionOf(22), PathWorkEight, "Kim Paths", 2, "fixture/paths/an/22"),
      mentionLine(mentionOf(16), PathWorkNine, "Kim Paths", 0, "fixture/paths/an/16"),
      mentionLine(mentionOf(23), PathWorkNine, "Hal Paths", 1, "fixture/paths/an/23"),
      mentionLine(mentionOf(24), PathWorkNine, "Jo Paths", 2, "fixture/paths/an/24"),
      mentionLine(mentionOf(25), PathWorkNine, "Hal Paths", 3, "fixture/paths/an/25"),
      mentionLine(mentionOf(17), PathWorkTen, "Lee Paths", 0, "fixture/paths/an/17"),
      mentionLine(mentionOf(18), PathWorkTen, "Pat Paths", 1, "fixture/paths/an/18"),
      mentionLine(mentionOf(19), PathWorkEleven, "Pat Paths", 0, "fixture/paths/an/19"),
      mentionLine(mentionOf(20), PathWorkEleven, "Mo Paths", 1, "fixture/paths/an/20")
    )
    val papers = Vector(
      paperLine(mentionOf(1), PathWorkOne, 0, Some(2010), "fixture/paths/ap/1"),
      paperLine(mentionOf(2), PathWorkOne, 1, Some(2010), "fixture/paths/ap/2"),
      paperLine(mentionOf(3), PathWorkTwo, 0, Some(2011), "fixture/paths/ap/3"),
      paperLine(mentionOf(4), PathWorkTwo, 1, Some(2011), "fixture/paths/ap/4"),
      paperLine(mentionOf(5), PathWorkThree, 0, Some(2012), "fixture/paths/ap/5"),
      paperLine(mentionOf(6), PathWorkThree, 1, Some(2012), "fixture/paths/ap/6"),
      paperLine(mentionOf(7), PathWorkFour, 0, Some(2013), "fixture/paths/ap/7"),
      paperLine(mentionOf(8), PathWorkFour, 1, Some(2013), "fixture/paths/ap/8"),
      paperLine(mentionOf(9), PathWorkFive, 0, Some(2014), "fixture/paths/ap/9"),
      paperLine(mentionOf(10), PathWorkFive, 1, Some(2014), "fixture/paths/ap/10"),
      paperLine(mentionOf(11), PathWorkSix, 0, Some(2015), "fixture/paths/ap/11"),
      paperLine(mentionOf(21), PathWorkSix, 1, Some(2015), "fixture/paths/ap/21"),
      paperLine(mentionOf(12), PathWorkSeven, 0, Some(2016), "fixture/paths/ap/12"),
      paperLine(mentionOf(13), PathWorkSeven, 1, Some(2016), "fixture/paths/ap/13"),
      paperLine(mentionOf(26), PathWorkSeven, 2, Some(2016), "fixture/paths/ap/26"),
      paperLine(mentionOf(14), PathWorkEight, 0, Some(2017), "fixture/paths/ap/14"),
      paperLine(mentionOf(15), PathWorkEight, 1, Some(2017), "fixture/paths/ap/15"),
      paperLine(mentionOf(22), PathWorkEight, 2, Some(2017), "fixture/paths/ap/22"),
      paperLine(mentionOf(16), PathWorkNine, 0, Some(2018), "fixture/paths/ap/16"),
      paperLine(mentionOf(23), PathWorkNine, 1, Some(2018), "fixture/paths/ap/23"),
      paperLine(mentionOf(24), PathWorkNine, 2, Some(2018), "fixture/paths/ap/24"),
      paperLine(mentionOf(25), PathWorkNine, 3, Some(2018), "fixture/paths/ap/25"),
      paperLine(mentionOf(17), PathWorkTen, 0, Some(2019), "fixture/paths/ap/17"),
      paperLine(mentionOf(18), PathWorkTen, 1, Some(2019), "fixture/paths/ap/18"),
      paperLine(mentionOf(19), PathWorkEleven, 0, Some(2020), "fixture/paths/ap/19"),
      paperLine(mentionOf(20), PathWorkEleven, 1, Some(2020), "fixture/paths/ap/20"),
      // The synthetic bridge record: one disputed mention, a second work.
      paperLine(mentionOf(18), PathWorkEleven, 0, Some(2019), "fixture/paths/ap/18b")
    )
    val works = Vector(
      work(PathWorkOne, "Paths Fixture Work One", Some(2010), 1),
      work(PathWorkTwo, "Paths Fixture Work Two", Some(2011), 2),
      work(PathWorkThree, "Paths Fixture Work Three", Some(2012), 3),
      work(PathWorkFour, "Paths Fixture Work Four", Some(2013), 4),
      work(PathWorkFive, "Paths Fixture Work Five", Some(2014), 5),
      work(PathWorkSix, "Paths Fixture Work Six", Some(2015), 6),
      work(PathWorkSeven, "Paths Fixture Work Seven", Some(2016), 7),
      work(PathWorkEight, "Paths Fixture Work Eight", Some(2017), 8),
      work(PathWorkNine, "Paths Fixture Work Nine", Some(2018), 9),
      work(PathWorkTen, "Paths Fixture Work Ten", Some(2019), 10),
      work(PathWorkEleven, "Paths Fixture Work Eleven", Some(2020), 11)
    )
    val clusters = Vector(
      clusterLine(
        "sch1:paths-cluster-0001",
        Some(PathD1),
        Vector(mentionOf(1), mentionOf(3)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0002",
        Some(PathD2),
        Vector(mentionOf(2), mentionOf(5), mentionOf(7)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0003",
        Some(PathD3),
        Vector(mentionOf(4), mentionOf(6), mentionOf(9)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0004",
        Some(PathD4),
        Vector(mentionOf(8), mentionOf(10)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0005",
        Some(PathC1),
        Vector(mentionOf(11)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0006",
        Some(PathC2),
        Vector(mentionOf(12), mentionOf(13), mentionOf(21)),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0007",
        Some(PathC3),
        Vector(
          mentionOf(14),
          mentionOf(15),
          mentionOf(22),
          mentionOf(23),
          mentionOf(25),
          mentionOf(26)
        ),
        false
      ),
      clusterLine(
        "sch1:paths-cluster-0008",
        Some(PathC4),
        Vector(mentionOf(16), mentionOf(24)),
        false
      ),
      clusterLine("sch1:paths-cluster-0009", Some(PathQ1), Vector(mentionOf(17)), false),
      clusterLine("sch1:paths-cluster-0010", Some(PathQ2), Vector(mentionOf(20)), false),
      clusterLine("sch1:paths-cluster-0011", Some(PathZZ), Vector.empty, false),
      clusterLine("sch1:paths-cluster-0012", None, Vector(mentionOf(18)), conflicted = true)
    )
    writeTree(name, mentions, papers, works, clusters)
  }

  /** A tree with no authorship at all, so the empty-graph path is a tested path and not an
    * assumption. One work exists, so the work table is not empty either; there is no mention, no
    * authorship fact and no cluster, so no edge can exist.
    */
  def createEmpty(name: String): Roots =
    writeTree(
      name,
      Vector.empty,
      Vector.empty,
      Vector(work("sch1:fixture-empty-work-0001", "Empty Fixture Work", Some(2020), 1)),
      Vector.empty
    )

  /** The fixed provenance every fixture record carries. */
  def provenance: ProvenanceRef =
    ProvenanceRef(
      sourceName = "DBLP",
      sourceRecordId = "fixture/source-record",
      snapshotId = SnapshotId,
      snapshotDate = SnapshotDate,
      pipelineRunId = Phase4RunId,
      retrievedAtUtc = RetrievedAtUtc,
      transformVersion = "s2-fixture",
      checksum = None
    )

  /** The prefix that switches the fixture writers to the symmetric fixture's id space. */
  private val SymmetricPrefix: String = "sym"

  private def mentionId(index: Int, prefix: String): String =
    if (prefix == SymmetricPrefix) "sch1:fixture-sym-mention-000" + index.toString
    else "sch1:fixture-mention-00" + (if (index < 10) "0" else "") + index.toString

  private def mention(
      index: Int,
      workId: String,
      displayName: String,
      position: Int,
      prefix: String = ""
  ): String =
    mentionLine(
      mentionId(index, prefix),
      workId,
      displayName,
      position,
      "fixture/an/" + index.toString
    )

  private def mentionLine(
      id: String,
      workId: String,
      displayName: String,
      position: Int,
      recordId: String
  ): String = {
    val normalized = displayName.toLowerCase.replace(".", "")
    s"""{"authorMentionId":"$id","workId":"$workId","displayName":"$displayName",""" +
      s""""normalizedName":"$normalized","position":$position,"orcid":null,""" +
      s""""dblpAuthorId":null,"openalexAuthorId":null,"affiliationInstitutionIds":[],""" +
      s""""schemaVersion":"1.0.0","provenance":${provenanceJson(Phase4RunId, recordId)}}"""
  }

  private def paper(
      index: Int,
      workId: String,
      position: Int,
      year: Option[Int],
      prefix: String = ""
  ): String =
    paperLine(
      mentionId(index, prefix),
      workId,
      position,
      year,
      "fixture/ap/" + index.toString
    )

  private def paperLine(
      id: String,
      workId: String,
      position: Int,
      year: Option[Int],
      recordId: String
  ): String = {
    val yearText = year match {
      case Some(value) => value.toString
      case None => "null"
    }
    s"""{"authorMentionId":"$id","workId":"$workId","position":$position,"year":$yearText,""" +
      s""""source":"DBLP","schemaVersion":"1.0.0",""" +
      s""""provenance":${provenanceJson(Phase4RunId, recordId)}}"""
  }

  private def work(
      workId: String,
      title: String,
      year: Option[Int],
      index: Int,
      prefix: String = ""
  ): String = {
    val yearText = year match {
      case Some(value) => value.toString
      case None => "null"
    }
    val normalized = title.toLowerCase
    val recordId = if (prefix == SymmetricPrefix) "fixture/sym-work/" else "fixture/work/"
    val provenance = provenanceJson(Phase4RunId, recordId + index.toString)
    s"""{"workId":"$workId","source":"DBLP","sourceRecordId":"$recordId$index",""" +
      s""""title":"$title","normalizedTitle":"$normalized","year":$yearText,""" +
      s""""venueId":null,"doi":null,"arxivId":null,"authors":[],"abstractTextRef":null,""" +
      s""""schemaVersion":"1.0.0","provenance":$provenance}"""
  }

  private def cluster(
      clusterId: String,
      identityId: Option[String],
      memberIndexes: Vector[Int],
      conflicted: Boolean,
      prefix: String = ""
  ): String =
    clusterLine(
      clusterId,
      identityId,
      memberIndexes.map(index => mentionId(index, prefix)),
      conflicted
    )

  private def clusterLine(
      clusterId: String,
      identityId: Option[String],
      members: Vector[String],
      conflicted: Boolean
  ): String = {
    val identity = identityId match {
      case Some(value) => "\"" + value + "\""
      case None => "null"
    }
    s"""{"clusterId":"$clusterId","identityId":$identity,"memberIds":${stringArray(members)},""" +
      s""""conflicted":$conflicted,"conflictingPairs":[],"policyVersion":"s2-fixture-policy",""" +
      s""""schemaVersion":"1.0.0","provenance":${provenanceJson(Phase5RunId, clusterId)}}"""
  }

  /** One Phase 5 `decided-pairs` line.
    *
    * It is written so the suite can prove that a pair which exists **only** as an entity-resolution
    * candidate never becomes an edge (work order identity rule 8, human decision D1(b)): the
    * builder does not read this artefact at all, and the test shows the artefact is present and
    * decodable while the edge is absent.
    */
  private def decidedPairLine(
      pairKey: String,
      leftMemberId: String,
      rightMemberId: String,
      decisionCode: String
  ): String =
    s"""{"wireVersion":"1.0.0","pairKey":"$pairKey","entityKind":"author",""" +
      s""""blockKeys":["name:DBLP:fixture#0"],""" +
      s""""memberA":{"memberId":"$leftMemberId","displayName":"Fixture Left","normalizedName":""" +
      s""""fixture left","initials":"FL","orcid":null,"openalexAuthorId":null,""" +
      s""""dblpAuthorId":null,"workTitle":null,"year":null,"venue":null,"coauthorContext":[],""" +
      s""""affiliation":null,"sourceRecordId":"fixture/an/left"},""" +
      s""""memberB":{"memberId":"$rightMemberId","displayName":"Fixture Right","normalizedName":""" +
      s""""fixture right","initials":"FR","orcid":null,"openalexAuthorId":null,""" +
      s""""dblpAuthorId":null,"workTitle":null,"year":null,"venue":null,"coauthorContext":[],""" +
      s""""affiliation":null,"sourceRecordId":"fixture/an/right"},""" +
      s""""features":[{"name":"name-similarity","value":1.000000,"available":true}],""" +
      s""""score":0.700000,"usedWeight":0.500000,"band":"unresolved","path":null,""" +
      s""""commonNameGuardActive":false,"decision":{"sourceId":"$leftMemberId",""" +
      s""""targetId":"$rightMemberId","features":[],"decision":"$decisionCode",""" +
      s""""confidence":0.700000,"reasonCodes":[],"rulesFired":[],""" +
      s""""policyVersion":"r1b-fixture-policy","runId":"$Phase5RunId","modelVersion":null,""" +
      s""""decidedAtUtc":"$RetrievedAtUtc","schemaVersion":"1.0.0",""" +
      s""""provenance":${provenanceJson(Phase5RunId, pairKey)}}}"""

  private def provenanceJson(runId: String, sourceRecordId: String): String =
    s"""{"sourceName":"DBLP","sourceRecordId":"$sourceRecordId","snapshotId":"$SnapshotId",""" +
      s""""snapshotDate":"$SnapshotDate","pipelineRunId":"$runId",""" +
      s""""retrievedAtUtc":"$RetrievedAtUtc","transformVersion":"s2-fixture","checksum":null}"""

  private def stringArray(values: Seq[String]): String =
    values.map(value => "\"" + value + "\"").mkString("[", ",", "]")

  private def venueLines: Vector[String] =
    Vector(
      s"""{"venueId":"sch1:fixture-venue-0001","name":"Fixture Venue",""" +
        s""""normalizedName":"fixture venue","issn":null,"venueType":"journal",""" +
        s""""publisher":null,"schemaVersion":"1.0.0",""" +
        s""""provenance":${provenanceJson(Phase4RunId, "fixture/venue/1")}}"""
    )

  private def institutionLines: Vector[String] =
    Vector(
      s"""{"institutionId":"sch1:fixture-institution-0001","name":"Fixture Institution",""" +
        s""""normalizedName":"fixture institution","countryCode":"XX","rorId":null,""" +
        s""""schemaVersion":"1.0.0",""" +
        s""""provenance":${provenanceJson(Phase4RunId, "fixture/institution/1")}}"""
    )

  private def writeTree(
      name: String,
      mentions: Vector[String],
      papers: Vector[String],
      works: Vector[String],
      clusters: Vector[String],
      decidedPairs: Vector[String] = Vector.empty
  ): Roots = {
    val base = new File(SparkTestSession.targetRoot, "s2-fixture/" + name)
    deleteRecursively(base)
    val phase4 = new File(base, "phase4")
    val phase5 = new File(base, "phase5")
    write(phase4, "entity=author-mention/source=DBLP/part-00000.jsonl", mentions)
    write(phase4, "entity=author-paper/source=DBLP/part-00000.jsonl", papers)
    write(phase4, "entity=work/source=DBLP/part-00000.jsonl", works)
    write(phase4, "entity=venue/source=DBLP/part-00000.jsonl", venueLines)
    write(phase4, "entity=institution/source=DBLP/part-00000.jsonl", institutionLines)
    write(phase5, "identity-cluster/part-00000.jsonl", clusters)
    if (decidedPairs.nonEmpty) {
      write(phase5, "decided-pairs/part-00000.jsonl", decidedPairs)
    }
    Roots(phase4.getAbsolutePath, phase5.getAbsolutePath)
  }

  private def write(root: File, relativePath: String, lines: Vector[String]): Unit = {
    val file = new File(root, relativePath)
    val parent = file.getParentFile
    if (parent != null) {
      val created = parent.mkdirs()
      if (!created && !parent.isDirectory) {
        sys.error("cannot create fixture directory " + parent.getAbsolutePath)
      }
    }
    val body = lines.mkString("", "\n", "\n")
    val written = Files.write(file.toPath, body.getBytes(StandardCharsets.UTF_8))
    if (!written.toFile.isFile) {
      sys.error("cannot write fixture file " + file.getAbsolutePath)
    }
  }

  private def deleteRecursively(file: File): Unit =
    if (file.exists()) {
      val children = file.listFiles()
      if (children != null) {
        var index = 0
        while (index < children.length) {
          deleteRecursively(children(index))
          index += 1
        }
      }
      val deleted = file.delete()
      if (!deleted && file.exists()) {
        sys.error("cannot delete stale fixture path " + file.getAbsolutePath)
      }
    }
}
