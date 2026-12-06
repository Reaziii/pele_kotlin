package io.pele

import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.ComponentsLayout
import io.pele.layout.CompoundLayout
import io.pele.layout.Dir
import io.pele.layout.GroupHierarchy
import io.pele.layout.LanesLayout
import io.pele.layout.LayeredLayout
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.ledge
import io.pele.layout.lnode
import io.pele.util.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong

class LayoutOracleTest {
  private fun jsRandom(seed: Long): () -> Double {
    var state = seed and 0xFFFFFFFFL
    return {
      // 32-bit imul: ((state * 1664525) + 1013904223) >>> 0
      state = ((state * 1664525L + 1013904223L) and 0xFFFFFFFFL)
      state.toDouble() / 4294967296.0
    }
  }

  private val options = LayeredOptions(nodeSep = 40.0, edgeSep = 16.0, rankSep = 48.0, portSep = 20.0)
  private val dirs = arrayOf(Dir.TB, Dir.BT, Dir.LR, Dir.RL)

  private fun edge(src: Int, dst: Int, labelW: Double = 0.0, labelH: Double = 0.0): CEdge =
    CEdge(src = src, dst = dst, minlen = 1, labelW = labelW, labelH = labelH)

  private fun randomCompound(seed: Int): Triple<MutableList<CNode>, MutableList<CEdge>, Dir> {
    val rnd = jsRandom(seed.toLong())
    fun nextInt(n: Int): Int = floor(rnd() * n).toInt()
    val nodes = ArrayList<CNode>()
    val groups = ArrayList<Int>()
    val groupCount = nextInt(5)
    for (g in 0 until groupCount) {
      val parent = if (groups.isNotEmpty() && rnd() < 0.4) groups[nextInt(groups.size)] else -1
      val node = cnode(0.0, 0.0, parent)
      node.isGroup = true
      node.padX = 20.0
      node.padTop = 40.0
      node.padBottom = 20.0
      node.minW = 60.0
      node.dir = if (rnd() < 0.3) dirs[nextInt(4)] else null
      node.seq = 1000.0 + g
      if (seed % 2 == 0) node.span = Double.POSITIVE_INFINITY
      groups.add(nodes.size)
      nodes.add(node)
    }
    val leaves = 3 + nextInt(30)
    for (i in 0 until leaves) {
      val parent = if (groups.isNotEmpty() && rnd() < 0.5) groups[nextInt(groups.size)] else -1
      val node = cnode(30.0 + nextInt(120), 30.0 + nextInt(50), parent)
      node.seq = i.toDouble()
      if (seed % 2 == 0) node.span = min(node.w, node.h) - 24.0
      nodes.add(node)
    }
    val edges = ArrayList<CEdge>()
    val count = nextInt(leaves * 2)
    for (i in 0 until count) {
      val labelled = rnd() < 0.3
      edges.add(
        edge(
          nextInt(nodes.size),
          nextInt(nodes.size),
          if (labelled) 20.0 + nextInt(60) else 0.0,
          if (labelled) 24.0 else 0.0,
        ),
      )
    }
    return Triple(nodes, edges, dirs[nextInt(4)])
  }

  private fun randomLane(seed: Int): Triple<MutableList<CNode>, MutableList<CEdge>, Dir> {
    val rnd = jsRandom(seed.toLong())
    fun nextInt(n: Int): Int = floor(rnd() * n).toInt()
    val nodes = ArrayList<CNode>()
    val leaves = ArrayList<Int>()
    val lanes = ArrayList<Int>()
    val leafCount = 1 + nextInt(30)
    val laneCount = 1 + nextInt(5)
    val inner = ArrayList<Int>()
    for (i in 0 until leafCount) {
      nodes.add(cnode(30.0 + nextInt(120), 24.0 + nextInt(60)))
      leaves.add(i)
    }
    for (k in 0 until laneCount) {
      lanes.add(nodes.size)
      val g = cnode(0.0, 0.0)
      g.isGroup = true
      g.padX = 20.0
      g.padTop = 36.0
      g.padBottom = 20.0
      g.minW = 60.0
      nodes.add(g)
    }
    var kInner = 0
    while (kInner < nextInt(4)) {
      val lane = lanes[nextInt(laneCount)]
      inner.add(nodes.size)
      val g = cnode(0.0, 0.0, lane)
      kInner++
      g.isGroup = true
      g.padX = 20.0
      g.padTop = 36.0
      g.padBottom = 20.0
      g.minW = 60.0
      nodes.add(g)
    }
    for (i in leaves) {
      nodes[i].parent = if (inner.isNotEmpty() && rnd() < 0.25) inner[nextInt(inner.size)] else lanes[nextInt(laneCount)]
    }
    val edges = ArrayList<CEdge>()
    val count = nextInt(leafCount * 2)
    for (k in 0 until count) {
      val labelled = rnd() < 0.3
      edges.add(
        edge(
          nextInt(leafCount),
          nextInt(leafCount),
          if (labelled) 20.0 + nextInt(80) else 0.0,
          if (labelled) 18.0 else 0.0,
        ),
      )
    }
    if (rnd() < 0.3) edges.add(edge(lanes[0], leaves[0]))
    return Triple(nodes, edges, dirs[nextInt(4)])
  }

  private fun r3(v: Double): Double = (v * 1000.0).roundToLong() / 1000.0

  @Test
  fun layeredOrdersGroupsAndCountsCrossings() {
    val nodes = Array(6) { lnode(40.0, 40.0) }.toMutableList()
    val of = intArrayOf(0, 1, 0, -1, 0, -1)
    val edges = mutableListOf(ledge(0, 4), ledge(1, 4), ledge(2, 5), ledge(3, 4), ledge(3, 5))
    val res = LayeredLayout.layered(
      nodes,
      edges,
      LayeredOptions(
        nodeSep = 40.0,
        edgeSep = 16.0,
        rankSep = 48.0,
        portSep = 20.0,
        groups = GroupHierarchy(of = of, parent = intArrayOf(-1, -1)),
        orderOnly = true,
      ),
    )
    val pieces = ArrayList<DoubleArray>()
    for (e in edges) {
      var k = 2
      while (k < e.points.size) {
        pieces.add(doubleArrayOf(e.points[k - 2], e.points[k - 1], e.points[k + 1]))
        k += 2
      }
    }
    var crossed = 0
    for (i in pieces.indices) {
      for (j in i + 1 until pieces.size) {
        val (r, a0, a1) = pieces[i]
        val (s, b0, b1) = pieces[j]
        if (r == s && (a0 - b0) * (a1 - b1) < 0.0) crossed++
      }
    }
    assertEquals(crossed, res.crossings)
    for (i in nodes.indices) {
      for (j in nodes.indices) {
        if (of[i] < 0 || of[j] != of[i] || nodes[i].rank != nodes[j].rank || nodes[i].x >= nodes[j].x) continue
        for (k in nodes.indices) {
          val between = nodes[k].rank == nodes[i].rank && nodes[k].x > nodes[i].x && nodes[k].x < nodes[j].x
          assertFalse("node $k between $i and $j", between && of[k] != of[i])
        }
      }
    }
  }

  @Test
  fun compoundLayoutMatchesNodeOracleAcross100RandomGraphs() {
    val stream = javaClass.getResourceAsStream("/oracle/compound_oracle.jsonl")
      ?: error("Missing compound_oracle.jsonl")
    val lines = stream.bufferedReader().readLines().filter { it.isNotBlank() }
    assertEquals(100, lines.size)

    for (line in lines) {
      @Suppress("UNCHECKED_CAST")
      val row = JsonParser.parse(line) as Map<String, Any?>
      val seed = (row["seed"] as Number).toInt()
      val expW = (row["w"] as Number).toDouble()
      val expH = (row["h"] as Number).toDouble()
      @Suppress("UNCHECKED_CAST")
      val expNodes = row["nodes"] as List<List<Number>>
      @Suppress("UNCHECKED_CAST")
      val expEdges = row["edges"] as List<List<Any?>>

      val (nodes, edges, dir) = randomCompound(seed)
      val res = CompoundLayout.compoundLayout(nodes, edges, dir, options)

      assertEquals("compound seed=$seed width", expW, r3(res.width), 0.002)
      assertEquals("compound seed=$seed height", expH, r3(res.height), 0.002)
      assertEquals(expNodes.size, nodes.size)
      for (i in nodes.indices) {
        val en = expNodes[i]
        assertTrue(
          "compound seed=$seed node=$i expected=$en actual=[${r3(nodes[i].x)}, ${r3(nodes[i].y)}, ${r3(nodes[i].w)}, ${r3(nodes[i].h)}]",
          abs(en[0].toDouble() - r3(nodes[i].x)) <= 0.002 &&
            abs(en[1].toDouble() - r3(nodes[i].y)) <= 0.002 &&
            abs(en[2].toDouble() - r3(nodes[i].w)) <= 0.002 &&
            abs(en[3].toDouble() - r3(nodes[i].h)) <= 0.002,
        )
      }
      assertEquals(expEdges.size, edges.size)
      for (i in edges.indices) {
        val ee = expEdges[i]
        @Suppress("UNCHECKED_CAST")
        val expRoute = ee[0] as List<Number>
        assertEquals("compound seed=$seed edge=$i route len", expRoute.size, edges[i].route.size)
        for (k in expRoute.indices) {
          assertEquals("compound seed=$seed edge=$i route[$k]", expRoute[k].toDouble(), r3(edges[i].route[k]), 0.002)
        }
        assertEquals("compound seed=$seed edge=$i labelX", (ee[1] as Number).toDouble(), r3(edges[i].labelX), 0.002)
        assertEquals("compound seed=$seed edge=$i labelY", (ee[2] as Number).toDouble(), r3(edges[i].labelY), 0.002)
      }
    }
  }

  @Test
  fun laneLayoutMatchesNodeOracleAcross60RandomGraphs() {
    val stream = javaClass.getResourceAsStream("/oracle/lanes_oracle.jsonl")
      ?: error("Missing lanes_oracle.jsonl")
    val lines = stream.bufferedReader().readLines().filter { it.isNotBlank() }
    assertEquals(60, lines.size)

    for (line in lines) {
      @Suppress("UNCHECKED_CAST")
      val row = JsonParser.parse(line) as Map<String, Any?>
      val seed = (row["seed"] as Number).toInt()
      val expW = (row["w"] as Number).toDouble()
      val expH = (row["h"] as Number).toDouble()
      @Suppress("UNCHECKED_CAST")
      val expNodes = row["nodes"] as List<List<Number>>
      @Suppress("UNCHECKED_CAST")
      val expEdges = row["edges"] as List<List<Any?>>

      val (nodes, edges, dir) = randomLane(seed)
      val res = LanesLayout.laneLayout(nodes, edges, dir, options)

      assertEquals("lanes seed=$seed width", expW, r3(res.width), 0.002)
      assertEquals("lanes seed=$seed height", expH, r3(res.height), 0.002)
      assertEquals(expNodes.size, nodes.size)
      for (i in nodes.indices) {
        val en = expNodes[i]
        assertTrue(
          "lanes seed=$seed node=$i expected=$en actual=[${r3(nodes[i].x)}, ${r3(nodes[i].y)}, ${r3(nodes[i].w)}, ${r3(nodes[i].h)}]",
          abs(en[0].toDouble() - r3(nodes[i].x)) <= 0.002 &&
            abs(en[1].toDouble() - r3(nodes[i].y)) <= 0.002 &&
            abs(en[2].toDouble() - r3(nodes[i].w)) <= 0.002 &&
            abs(en[3].toDouble() - r3(nodes[i].h)) <= 0.002,
        )
      }
      assertEquals(expEdges.size, edges.size)
      for (i in edges.indices) {
        val ee = expEdges[i]
        @Suppress("UNCHECKED_CAST")
        val expRoute = ee[0] as List<Number>
        assertEquals("lanes seed=$seed edge=$i route len", expRoute.size, edges[i].route.size)
        for (k in expRoute.indices) {
          assertEquals("lanes seed=$seed edge=$i route[$k]", expRoute[k].toDouble(), r3(edges[i].route[k]), 0.002)
        }
        assertEquals("lanes seed=$seed edge=$i labelX", (ee[1] as Number).toDouble(), r3(edges[i].labelX), 0.002)
        assertEquals("lanes seed=$seed edge=$i labelY", (ee[2] as Number).toDouble(), r3(edges[i].labelY), 0.002)
      }
    }
  }

  @Test
  fun componentsWrapPacksBoxes() {
    val nodes = listOf(
      cnode(100.0, 40.0).apply { x = 50.0; y = 20.0 },
      cnode(120.0, 50.0).apply { x = 200.0; y = 25.0 },
      cnode(90.0, 30.0).apply { x = 350.0; y = 15.0 },
    )
    val res = ComponentsLayout.wrapComponents(nodes, emptyList(), width = 200.0, gap = 20.0)
    assertTrue(res != null && res.width <= 200.0 + 1e-6)
  }
}
