package dev.scholarchain.spark

/** A minimal, self-contained label-propagation stepper used only to prove that the published
  * tie-break is load-bearing.
  *
  * ## Why this exists
  *
  * Review round 6b found that the S6 tie-break test pinned a fixture outcome but never ran a
  * reversed rule. Round 6c deferred the differential proof to S7. Round 7 found that the first
  * attempt at this harness quoted a "hand-derived" table which was in fact read off the harness's
  * own output, and mis-described the tie as two-way when it is three-way. This version states the
  * support vectors explicitly, so every expected value is derived from the rule without running the
  * code.
  *
  * ## The rule, stated exactly
  *
  * One synchronous round, for each node `n`:
  *
  * {{{
  *   support(n, L) = (1 if L == label(n) else 0)      // the node's own label scores once
  *                 + |{ u in neighbours(n) : label(u) == L }|
  * }}}
  *
  * The winner is the label with the highest support; ties are broken by the comparator, either the
  * smallest label id or the largest. Note the consequence, which decides the expected values below:
  * a node whose own label is not the highest-support label still scores 1 for its own label, and
  * that point can itself create or break a tie.
  *
  * ## The graph
  *
  * {{{
  *   m - a
  *   m - bridge - z
  *   z - b
  * }}}
  *
  * ## Round-1 support vectors, derived by hand
  *
  * Labels start as the node ids. For each node, support is computed from its neighbours' labels
  * plus one for its own label:
  *
  * {{{
  *   node    neighbours   support(m)  support(z)  support(bridge)  support(a)  support(b)
  *   m       a, bridge         1          0             1              1           0
  *   a       m                 1          0             0              1           0
  *   z       b, bridge         0          1             1              0           1
  *   b       z                 0          1             0              0           1
  *   bridge  m, z              1          1             1              0           0
  * }}}
  *
  * Reading `m`: its own label `m` scores 1; neighbour `a` carries `a`, so `support(a)=1`; neighbour
  * `bridge` carries `bridge`, so `support(bridge)=1`. Hence three labels tie at 1.
  *
  * Reading `bridge`: its own label `bridge` scores 1; neighbour `m` carries `m`; neighbour `z`
  * carries `z`. Hence `support` is 1 for each of `bridge`, `m` and `z` — a **three-way tie**, not a
  * two-way tie between the centres. An earlier version of this file said two-way; that was wrong.
  *
  * ## What follows from each comparator
  *
  *   - **smallest wins.** `m`: tie between `a`, `bridge`, `m` → `a`, so `m -> a`. `bridge`: tie
  *     between `bridge`, `m`, `z` → `bridge`, so `bridge -> bridge`. `z`: tie between `b`,
  *     `bridge`, `z` → `b`, so `z -> b`. `a`, `b` have unique top support.
  *   - **largest wins.** `m` → `m`. `bridge` → `z`. `z` → `z`. `a` → `m`. `b` → `z`.
  *
  * After one round:
  *
  * {{{
  *   smallest: m->a, a->a, z->b, b->b, bridge->bridge
  *   largest:  m->m, a->m, z->z, b->z, bridge->z
  * }}}
  *
  * These are what the tests assert, and they are derivable from the table above without running any
  * code — which is what makes this a differential test rather than a restatement.
  *
  * ## Why it does not reuse `LabelPropagation`
  *
  * `LabelPropagation` hard-codes the smallest-label rule and exposes no injection point,
  * deliberately: a production algorithm should not take a flag that silently changes its partition.
  * This harness is a reference implementation of the rule *family*, in test scope only, so no
  * production path can depend on it.
  */
object LabelPropagationTieBreak {

  /** The adjacency of the differential-test graph. */
  private val Adjacency: Map[String, Vector[String]] = Map(
    "m" -> Vector("a", "bridge"),
    "a" -> Vector("m"),
    "z" -> Vector("b", "bridge"),
    "b" -> Vector("z"),
    "bridge" -> Vector("m", "z")
  )

  /** The support of each label at one node, exactly as the rule above defines it. */
  def support(node: String, labels: Map[String, String]): Map[String, Int] = {
    val neighbours = Adjacency.getOrElse(node, Vector.empty)
    val fromNeighbours = neighbours
      .map(neighbour => labels(neighbour))
      .groupBy(identity)
      .map { case (label, occurrences) => label -> occurrences.size }

    // The node's own label scores once, in addition to any neighbour carrying it.
    val own = labels(node)
    fromNeighbours.updated(own, fromNeighbours.getOrElse(own, 0) + 1)
  }

  /** One synchronous round, applying the comparator to each node's support vector. */
  private def round(
      labels: Map[String, String],
      minWins: Boolean
  ): Map[String, String] =
    labels.keys.map { node =>
      val scores = support(node, labels)
      val topSupport = scores.values.max
      val candidates = scores.filter { case (_, value) => value == topSupport }.keys
      val winner = if (minWins) candidates.min else candidates.max
      node -> winner
    }.toMap

  /** Run the rule to a fixed point and return the assignment. */
  def settle(minWins: Boolean): Map[String, String] = {
    var current = Adjacency.keys.map(node => node -> node).toMap
    var rounds = 0
    while (rounds < 32) {
      val next = round(current, minWins)
      if (next == current) return current
      current = next
      rounds += 1
    }
    current
  }

  /** The assignment after exactly one synchronous round, which is where the ties are decided. */
  def afterOneRound(minWins: Boolean): Map[String, String] =
    round(Adjacency.keys.map(node => node -> node).toMap, minWins)

  /** The graph's node count, so a test can assert the sample bound exceeds it. */
  def nodeCount: Int = Adjacency.size
}
