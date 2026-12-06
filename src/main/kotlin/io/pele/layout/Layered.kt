package io.pele.layout

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal object Kind {
  const val Node = 0
  const val Dummy = 1
  const val Label = 2
  const val StartPort = 3
  const val EndPort = 4
}

internal class LNode(
  var w: Double,
  var h: Double,
  var kind: Int = Kind.Node,
  var pin: Int = 0,
  var hint: Double = Double.NaN,
  var key: Double = Double.NaN,
  var span: Double = 0.0,
  var x: Double = 0.0,
  var y: Double = 0.0,
  var rank: Int = 0,
)

internal class LEdge(
  var tail: Int,
  var head: Int,
  var minlen: Int = 1,
  var labelW: Double = 0.0,
  var labelH: Double = 0.0,
  var tailDx: Double = 0.0,
  var headDx: Double = 0.0,
  var tailFixed: Boolean = false,
  var headFixed: Boolean = false,
  var reversed: Boolean = false,
  var points: DoubleArray = DoubleArray(0),
  var labelX: Double = 0.0,
  var labelY: Double = 0.0,
)

internal class GroupHierarchy(
  val of: IntArray,
  val parent: IntArray,
)

internal data class LayeredOptions(
  val nodeSep: Double,
  val edgeSep: Double,
  val rankSep: Double,
  val portSep: Double,
  val tracks: Boolean = false,
  val straight: Boolean = false,
  val apart: Boolean = false,
  val headRoom: Double = 0.0,
  val groups: GroupHierarchy? = null,
  val orderOnly: Boolean = false,
)

internal data class LayeredResult(
  val width: Double,
  val height: Double,
  val crossings: Int? = null,
  val declared: Int? = null,
)

internal fun lnode(w: Double, h: Double, kind: Int = Kind.Node): LNode = LNode(w, h, kind)

internal fun ledge(
  tail: Int,
  head: Int,
  minlen: Int = 1,
  labelW: Double = 0.0,
  labelH: Double = 0.0,
): LEdge = LEdge(tail, head, minlen, labelW, labelH)

internal object EndKind {
  const val Held = 0
  const val Leaves = 1
  const val Arrives = 2
}

internal class Pieces {
  val from = ArrayList<Double>()
  val to = ArrayList<Double>()
  val rank = ArrayList<Int>()
  val lower = ArrayList<Int>()
  val track = ArrayList<Int>()
  val levels = ArrayList<Int>()
  val wide = ArrayList<Int>()
}

internal class LayeredGraph(
  val n: Int,
  val real: Int,
  val maxRank: Int,
  val W: DoubleArray,
  val KIND: IntArray,
  val RANK: IntArray,
  val EF: IntArray,
  val ET: IntArray,
  val EFD: DoubleArray,
  val ETD: DoubleArray,
  val succStart: IntArray,
  val succE: IntArray,
  val predStart: IntArray,
  val predE: IntArray,
  val layerStart: IntArray,
  val order: IntArray,
  val pos: IntArray,
  val offsets: Boolean,
  val fixed: BooleanArray,
  val GRP: IntArray?,
  val groupParent: IntArray?,
)

internal object LayeredLayout {
  private const val MAX_DUMMIES = 20000
  private const val MIN_SLOPE = 0.125
  internal const val MAX_GAP = 3.0
  private const val TRACK_MARGIN = 18.0
  private const val TRACK_PITCH = 10.0
  private const val TRACK_SPREAD = 14.0
  private const val LEVEL_WIDE = 2.0
  private const val LEVEL_MARGIN = 28.0
  private const val LEVEL_PITCH = 12.0

  fun ease(across: Double, along: Double): Double {
    val denom = if (across == 0.0) 1.0 else abs(across)
    return max(0.25, min(0.5, (4.0 * abs(along)) / denom))
  }

  fun halfRoom(g: LayeredGraph, opt: LayeredOptions, v: Int): Double =
    g.W[v] / 2.0 + (if (g.KIND[v] == Kind.Node) opt.nodeSep else opt.edgeSep) / 2.0

  fun jsCmp(d: Double): Int = when {
    d < 0.0 -> -1
    d > 0.0 -> 1
    else -> 0
  }

  fun orient(nodes: List<LNode>, edges: List<LEdge>) {
    val n = nodes.size
    val m = edges.size
    val start = IntArray(n + 1)
    for (i in 0 until m) {
      val e = edges[i]
      e.reversed = nodes[e.head].kind == Kind.StartPort || nodes[e.tail].kind == Kind.EndPort
      if (!e.reversed) start[e.tail + 1]++
    }
    for (i in 0 until n) start[i + 1] += start[i]
    val out = IntArray(start[n])
    run {
      val fill = start.copyOf(n)
      for (i in 0 until m) {
        if (!edges[i].reversed) out[fill[edges[i].tail]++] = i
      }
    }
    val state = IntArray(n)
    val cursor = start.copyOf(n)
    val stack = ArrayList<Int>()
    for (root in 0 until n) {
      if (state[root] != 0) continue
      stack.add(root)
      state[root] = 1
      while (stack.isNotEmpty()) {
        val v = stack[stack.size - 1]
        if (cursor[v] < start[v + 1]) {
          val e = edges[out[cursor[v]++]]
          val w = e.head
          if (state[w] == 1) e.reversed = true
          else if (state[w] == 0) {
            state[w] = 1
            stack.add(w)
          }
        } else {
          state[v] = 2
          stack.removeAt(stack.size - 1)
        }
      }
    }
  }

  fun rank(nodes: List<LNode>, edges: List<LEdge>, step: Int) {
    val n = nodes.size
    val m = edges.size
    val from = IntArray(m)
    val to = IntArray(m)
    val len = IntArray(m)
    val outStart = IntArray(n + 1)
    val inStart = IntArray(n + 1)
    for (i in 0 until m) {
      val e = edges[i]
      val a = if (e.reversed) e.head else e.tail
      val b = if (e.reversed) e.tail else e.head
      from[i] = a
      to[i] = b
      len[i] = max(1, e.minlen) * step
      outStart[a + 1]++
      inStart[b + 1]++
    }
    for (i in 0 until n) {
      outStart[i + 1] += outStart[i]
      inStart[i + 1] += inStart[i]
    }
    val outE = IntArray(m)
    val inE = IntArray(m)
    run {
      val of = outStart.copyOf(n)
      val inf = inStart.copyOf(n)
      for (i in 0 until m) {
        outE[of[from[i]]++] = i
        inE[inf[to[i]]++] = i
      }
    }
    val r = IntArray(n)
    for (i in 0 until n) {
      if (nodes[i].kind == Kind.StartPort) r[i] = -step
    }
    val indeg = IntArray(n) { i -> inStart[i + 1] - inStart[i] }
    val topo = IntArray(n)
    var count = 0
    for (i in 0 until n) {
      if (indeg[i] == 0) topo[count++] = i
    }
    var q = 0
    while (q < count) {
      val v = topo[q]
      for (k in outStart[v] until outStart[v + 1]) {
        val ei = outE[k]
        val w = to[ei]
        if (r[v] + len[ei] > r[w]) r[w] = r[v] + len[ei]
        if (--indeg[w] == 0) topo[count++] = w
      }
      q++
    }
    for (pass in 0 until 8) {
      var changed = false
      for (qi in count - 1 downTo 0) {
        val v = topo[qi]
        val ins = inStart[v + 1] - inStart[v]
        val outs = outStart[v + 1] - outStart[v]
        if (ins == 0 && outs == 0) continue
        var lo = Double.NEGATIVE_INFINITY
        var hi = Double.POSITIVE_INFINITY
        for (k in inStart[v] until inStart[v + 1]) {
          val ei = inE[k]
          lo = max(lo, (r[from[ei]] + len[ei]).toDouble())
        }
        for (k in outStart[v] until outStart[v + 1]) {
          val ei = outE[k]
          hi = min(hi, (r[to[ei]] - len[ei]).toDouble())
        }
        var next = r[v]
        if (outs > ins && hi != Double.POSITIVE_INFINITY) next = hi.toInt()
        else if (ins > outs && lo != Double.NEGATIVE_INFINITY) next = lo.toInt()
        if (next != r[v]) {
          r[v] = next
          changed = true
        }
      }
      if (!changed) break
    }
    var minRankVal = Int.MAX_VALUE
    var maxRankVal = Int.MIN_VALUE
    var startPorts = false
    for (i in 0 until n) {
      val kind = nodes[i].kind
      if (kind == Kind.StartPort) startPorts = true
      if (kind == Kind.StartPort || kind == Kind.EndPort) continue
      if (r[i] < minRankVal) minRankVal = r[i]
      if (r[i] > maxRankVal) maxRankVal = r[i]
    }
    if (minRankVal == Int.MAX_VALUE) {
      minRankVal = 0
      maxRankVal = 0
    }
    for (i in 0 until n) {
      if (nodes[i].kind == Kind.StartPort) r[i] = minRankVal - step
      else if (nodes[i].kind == Kind.EndPort) r[i] = maxRankVal + step
    }
    if (startPorts) minRankVal -= step
    for (i in 0 until n) nodes[i].rank = r[i] - minRankVal
  }

  fun layered(nodes: List<LNode>, edges: List<LEdge>, opt: LayeredOptions): LayeredResult {
    val real = nodes.size
    if (real == 0) return LayeredResult(0.0, 0.0)
    val m = edges.size
    if (real == 1 && m == 0 && nodes[0].kind == Kind.Node) {
      val node = nodes[0]
      node.rank = 0
      node.x = node.w / 2.0
      node.y = node.h / 2.0
      return LayeredResult(node.w, node.h)
    }

    var step = 1
    if (m > 0) {
      val seen = HashSet<Long>()
      for (e in edges) {
        val a = min(e.tail, e.head).toLong()
        val b = max(e.tail, e.head).toLong()
        val key = a * real.toLong() + b
        if (e.labelW > 0.0 || !seen.add(key)) {
          step = 2
          break
        }
      }
    }
    orient(nodes, edges)
    rank(nodes, edges, step)

    val span = IntArray(m)
    var dummies = 0
    for (ei in 0 until m) {
      val e = edges[ei]
      span[ei] = abs(nodes[e.head].rank - nodes[e.tail].rank)
      if (span[ei] > 1) dummies += span[ei] - 1
    }
    val direct = BooleanArray(m)
    if (dummies > MAX_DUMMIES) {
      val longest = ArrayList<Int>()
      for (ei in 0 until m) if (span[ei] > 1) longest.add(ei)
      longest.sortWith { a, b ->
        val d = span[b] - span[a]
        if (d != 0) d else a - b
      }
      for (ei in longest) {
        if (dummies <= MAX_DUMMIES) break
        direct[ei] = true
        dummies -= span[ei] - 1
      }
    }

    val n = real + dummies
    val W = DoubleArray(n)
    val H = DoubleArray(n)
    val KIND = IntArray(n)
    val RANK = IntArray(n)
    var maxRank = 0
    for (i in 0 until real) {
      val node = nodes[i]
      W[i] = node.w
      H[i] = node.h
      KIND[i] = node.kind
      RANK[i] = node.rank
      if (node.rank > maxRank) maxRank = node.rank
    }

    var segments = 0
    for (ei in 0 until m) if (!direct[ei]) segments += span[ei]
    val EF = IntArray(segments)
    val ET = IntArray(segments)
    val EFD = DoubleArray(segments)
    val ETD = DoubleArray(segments)
    val firstDummy = IntArray(m) { -1 }
    val heads = IntArray(maxRank + 1)
    val labelNode = IntArray(m) { -1 }
    var spans = false
    for (i in 0 until real) {
      if (nodes[i].span > 0.0 && nodes[i].kind == Kind.Node) {
        spans = true
        break
      }
    }
    val EFK = if (spans) IntArray(segments) else null
    val ETK = if (spans) IntArray(segments) else null
    val firstSeg = IntArray(m) { -1 }
    val lastSeg = IntArray(m) { -1 }
    val KEY = DoubleArray(n) { Double.NaN }
    for (i in 0 until real) KEY[i] = nodes[i].key
    var offsets = false

    run {
      var next = real
      var ce = 0
      for (ei in 0 until m) {
        if (direct[ei]) continue
        val e = edges[ei]
        val a = if (e.reversed) e.head else e.tail
        val b = if (e.reversed) e.tail else e.head
        val aDx = if (e.reversed) e.headDx else e.tailDx
        val bDx = if (e.reversed) e.tailDx else e.headDx
        if (aDx != 0.0 || bDx != 0.0) offsets = true
        val ra = RANK[a]
        val rb = RANK[b]
        var labelRank = -1
        if (e.labelW > 0.0) {
          labelRank = ra + ((rb - ra) shr 1)
          if (step == 2 && rb - ra >= 4) {
            if ((labelRank and 1) == 1) labelRank += if (e.reversed) 1 else -1
          } else if (step == 2 && (labelRank and 1) == 0) {
            labelRank += if (e.reversed) 1 else -1
          }
        }
        var prev = a
        if (rb - ra > 1) firstDummy[ei] = next
        firstSeg[ei] = ce
        if (EFK != null && !(if (e.reversed) e.headFixed else e.tailFixed)) {
          EFK[ce] = if (e.reversed) EndKind.Arrives else EndKind.Leaves
        }
        for (r in ra + 1 until rb) {
          val d = next++
          RANK[d] = r
          KEY[d] = KEY[a] + ((KEY[b] - KEY[a]) * (r - ra)) / (rb - ra)
          if (r == labelRank) {
            W[d] = e.labelW
            H[d] = e.labelH
            KIND[d] = Kind.Label
            labelNode[ei] = d
            heads[r] = heads[r] or if (e.reversed) 2 else 1
          } else {
            KIND[d] = Kind.Dummy
          }
          EF[ce] = prev
          ET[ce] = d
          EFD[ce] = if (prev == a) aDx else 0.0
          ce++
          prev = d
        }
        EF[ce] = prev
        ET[ce] = b
        EFD[ce] = if (prev == a) aDx else 0.0
        ETD[ce] = bDx
        if (ETK != null && !(if (e.reversed) e.tailFixed else e.headFixed)) {
          ETK[ce] = if (e.reversed) EndKind.Leaves else EndKind.Arrives
        }
        lastSeg[ei] = ce
        ce++
      }
    }

    var grp: IntArray? = null
    if (opt.groups != null) {
      val of = opt.groups.of
      val parent = opt.groups.parent
      val gArr = IntArray(n)
      for (i in 0 until real) gArr[i] = of[i]
      fun depth(grStart: Int): Int {
        var gr = grStart
        var d = 0
        while (gr >= 0) {
          d++
          gr = parent[gr]
        }
        return d
      }
      fun lca(xStart: Int, yStart: Int): Int {
        var x = xStart
        var y = yStart
        var dx = depth(x)
        var dy = depth(y)
        while (dx > dy) {
          x = parent[x]
          dx--
        }
        while (dy > dx) {
          y = parent[y]
          dy--
        }
        while (x != y) {
          x = parent[x]
          y = parent[y]
        }
        return x
      }
      for (ei in 0 until m) {
        if (firstDummy[ei] < 0) continue
        val e = edges[ei]
        val gr = lca(of[e.tail], of[e.head])
        val end = firstDummy[ei] + span[ei] - 1
        for (d in firstDummy[ei] until end) gArr[d] = gr
      }
      grp = gArr
    }

    val succStart = IntArray(n + 1)
    val predStart = IntArray(n + 1)
    for (e in 0 until segments) {
      succStart[EF[e] + 1]++
      predStart[ET[e] + 1]++
    }
    for (i in 0 until n) {
      succStart[i + 1] += succStart[i]
      predStart[i + 1] += predStart[i]
    }
    val succE = IntArray(segments)
    val predE = IntArray(segments)
    run {
      val sf = succStart.copyOf(n)
      val pf = predStart.copyOf(n)
      for (e in 0 until segments) {
        succE[sf[EF[e]]++] = e
        predE[pf[ET[e]]++] = e
      }
    }

    val layerStart = IntArray(maxRank + 2)
    for (i in 0 until n) layerStart[RANK[i] + 1]++
    for (r in 0..maxRank) layerStart[r + 1] += layerStart[r]

    val order = IntArray(n)
    val pos = IntArray(n)
    run {
      val byRank = IntArray(n)
      val fill = layerStart.copyOf(maxRank + 1)
      for (i in 0 until n) byRank[fill[RANK[i]]++] = i
      for (r in 0..maxRank) fill[r] = layerStart[r]
      val visited = BooleanArray(n)
      val stack = ArrayList<Int>()
      for (k in 0 until n) {
        if (visited[byRank[k]]) continue
        stack.add(byRank[k])
        while (stack.isNotEmpty()) {
          val v = stack.removeAt(stack.size - 1)
          if (visited[v]) continue
          visited[v] = true
          order[fill[RANK[v]]++] = v
          for (j in succStart[v + 1] - 1 downTo succStart[v]) {
            val w = ET[succE[j]]
            if (!visited[w]) stack.add(w)
          }
        }
      }
    }

    fun sortRank(r: Int, keyFn: (Int) -> Double): Boolean {
      val s = layerStart[r]
      val e = layerStart[r + 1]
      if (e - s < 2) return false
      for (i in s until e) if (keyFn(order[i]).isNaN()) return false
      val layer = Array(e - s) { idx -> order[s + idx] }
      val index = HashMap<Int, Int>(e - s)
      for (idx in layer.indices) index[layer[idx]] = idx
      layer.sortWith { a, b ->
        val d = jsCmp(keyFn(a) - keyFn(b))
        if (d != 0) d else index[a]!! - index[b]!!
      }
      for (idx in layer.indices) order[s + idx] = layer[idx]
      return true
    }

    for (r in 0..maxRank) sortRank(r) { v -> KEY[v] }

    var pinned = false
    for (i in 0 until real) {
      if (nodes[i].pin != 0) {
        pinned = true
        break
      }
    }
    if (pinned) {
      for (r in 0..maxRank) {
        val s = layerStart[r]
        val e = layerStart[r + 1]
        val layer = Array(e - s) { idx -> order[s + idx] }
        val index = HashMap<Int, Int>(e - s)
        for (idx in layer.indices) index[layer[idx]] = idx
        fun pinOf(v: Int): Int = if (v < real) nodes[v].pin else 0
        layer.sortWith { a, b ->
          val d = pinOf(a) - pinOf(b)
          if (d != 0) d else index[a]!! - index[b]!!
        }
        for (idx in layer.indices) order[s + idx] = layer[idx]
      }
    }

    val fixed = BooleanArray(maxRank + 1)
    fun hint(v: Int): Double =
      if (v < real && (nodes[v].kind == Kind.StartPort || nodes[v].kind == Kind.EndPort)) nodes[v].hint else Double.NaN
    for (r in intArrayOf(0, maxRank)) {
      if (sortRank(r, ::hint)) fixed[r] = true
    }

    fun setPositions() {
      for (r in 0..maxRank) {
        val s = layerStart[r]
        val e = layerStart[r + 1]
        for (i in s until e) pos[order[i]] = i - s
      }
    }
    setPositions()

    val g = LayeredGraph(
      n = n,
      real = real,
      maxRank = maxRank,
      W = W,
      KIND = KIND,
      RANK = RANK,
      EF = EF,
      ET = ET,
      EFD = EFD,
      ETD = ETD,
      succStart = succStart,
      succE = succE,
      predStart = predStart,
      predE = predE,
      layerStart = layerStart,
      order = order,
      pos = pos,
      offsets = offsets,
      fixed = fixed,
      GRP = grp,
      groupParent = opt.groups?.parent,
    )

    var crossings = 0
    var declared = 0
    if (segments > 0 && maxRank > 0) {
      val res = LayeredHelpers.reduceCrossings(g, nodes)
      crossings = res.first
      declared = res.second
      setPositions()
    }

    if (opt.orderOnly) {
      val at = LayeredHelpers.position(g, opt)
      for (i in 0 until real) nodes[i].x = at[i]
      for (ei in 0 until m) {
        val e = edges[ei]
        val a = if (e.reversed) e.head else e.tail
        val b = if (e.reversed) e.tail else e.head
        val pts = ArrayList<Double>()
        pts.add(RANK[a].toDouble())
        pts.add(at[a])
        if (!direct[ei] && firstDummy[ei] >= 0) {
          val end = firstDummy[ei] + span[ei] - 1
          for (d in firstDummy[ei] until end) {
            pts.add(RANK[d].toDouble())
            pts.add(at[d])
          }
        }
        pts.add(RANK[b].toDouble())
        pts.add(at[b])
        e.points = pts.toDoubleArray()
      }
      return LayeredResult(0.0, 0.0, crossings, declared)
    }

    if (EFK != null && ETK != null) LayeredHelpers.spread(g, nodes, EFK, ETK)
    val xs = LayeredHelpers.position(g, opt)
    val empty = LayeredHelpers.emptyRanks(g)
    if (EFK != null && ETK != null) {
      val free = LayeredHelpers.freeEnds(g, EFK, ETK)
      LayeredHelpers.alignLabels(g, nodes, xs, free, opt, empty)
      LayeredHelpers.settle(g, nodes, xs, EFK, ETK, free, empty)
      LayeredHelpers.snap(g, xs, empty, opt)
      for (ei in 0 until m) {
        if (direct[ei]) continue
        val e = edges[ei]
        val aDx = EFD[firstSeg[ei]]
        val bDx = ETD[lastSeg[ei]]
        e.tailDx = if (e.reversed) bDx else aDx
        e.headDx = if (e.reversed) aDx else bDx
      }
    }
    LayeredHelpers.alignPorts(g, xs, empty)

    val onLine = BooleanArray(n)
    if (empty != null && !opt.tracks) {
      LayeredHelpers.straighten(g, xs, empty, firstDummy, span, if (opt.apart) 0.0 else opt.edgeSep, onLine)
    }
    if (!opt.tracks) {
      LayeredHelpers.pastLabels(g, xs, firstDummy, span, opt.edgeSep, onLine)
    }

    val pieceStart = IntArray(m + 1)
    val pieces: Pieces? = if (opt.tracks || (EFK != null && !opt.straight)) Pieces() else null
    val trackCount = IntArray(maxRank + 1)
    if (pieces != null) {
      for (ei in 0 until m) {
        pieceStart[ei] = pieces.from.size
        if (direct[ei]) continue
        val d0 = firstDummy[ei]
        val end = if (d0 < 0) d0 else d0 + span[ei] - 1
        var twin = false
        for (d in d0 until end) {
          val bare = empty != null && empty[RANK[d]]
          if (!opt.tracks && bare != onLine[d]) {
            twin = true
            break
          }
        }
        if (twin) continue
        var x = xs[EF[firstSeg[ei]]] + EFD[firstSeg[ei]]
        var r = RANK[EF[firstSeg[ei]]]
        for (d in d0 until end) {
          if (empty != null && empty[RANK[d]]) continue
          pieces.from.add(x)
          pieces.to.add(xs[d])
          pieces.rank.add(r)
          pieces.lower.add(d)
          x = xs[d]
          r = RANK[d]
        }
        pieces.from.add(x)
        pieces.to.add(xs[ET[lastSeg[ei]]] + ETD[lastSeg[ei]])
        pieces.rank.add(r)
        pieces.lower.add(-1)
      }
      pieceStart[m] = pieces.from.size
    }

    fun portOnly(r: Int, kind: Int): Boolean {
      var found = false
      for (i in layerStart[r] until layerStart[r + 1]) {
        val k = KIND[order[i]]
        if (k == kind) found = true
        else if (k != Kind.Dummy) return false
      }
      return found
    }

    val startRanks = if (portOnly(0, Kind.StartPort)) step else 0
    val endRanks = if (portOnly(maxRank, Kind.EndPort)) step else 0

    val run = DoubleArray(maxRank + 1)
    for (e in 0 until segments) {
      val across = abs(xs[EF[e]] + EFD[e] - xs[ET[e]] - ETD[e])
      if (across > run[RANK[EF[e]]]) run[RANK[EF[e]]] = across
    }

    val bandTop = DoubleArray(maxRank + 1)
    val bandBottom = DoubleArray(maxRank + 1)
    fun usual(r: Int): Double = (if (r < startRanks || r >= maxRank - endRanks) opt.portSep else opt.rankSep) / step
    val gapUnder = DoubleArray(maxRank + 1)
    for (r in 0 until maxRank) {
      gapUnder[r] = if (pieces != null) {
        usual(r)
      } else {
        max(usual(r), min((MAX_GAP * opt.rankSep) / step, run[r] * MIN_SLOPE))
      }
    }

    val between = BooleanArray(maxRank + 1) { true }
    for (i in 0 until real) between[RANK[i]] = false
    for (r in 1 until maxRank) {
      if (opt.tracks || !between[r] || (heads[r] != 1 && heads[r] != 2)) continue
      val shift = min(opt.headRoom / 2.0, gapUnder[if (heads[r] == 1) r - 1 else r] / 2.0)
      gapUnder[r - 1] += if (heads[r] == 1) -shift else shift
      gapUnder[r] += if (heads[r] == 1) shift else -shift
    }

    fun inset(d: Int): Double =
      if (KIND[d] == Kind.Dummy && between[RANK[d]] && !opt.tracks) {
        (bandBottom[RANK[d]] - bandTop[RANK[d]]) / 4.0
      } else {
        0.0
      }

    val margin = if (opt.tracks) TRACK_MARGIN else LEVEL_MARGIN
    val leastPitch = if (opt.tracks) TRACK_PITCH else LEVEL_PITCH
    val mostPitch = if (opt.tracks) TRACK_SPREAD else LEVEL_PITCH
    val below = IntArray(maxRank + 1)
    if (pieces != null) {
      val room = DoubleArray(maxRank + 1)
      for (r in 0 until maxRank) {
        if (empty != null && empty[r]) continue
        var next = r + 1
        room[r] = gapUnder[r]
        while (next < maxRank && empty != null && empty[next]) room[r] += gapUnder[next++]
        below[r] = next
      }
      for (k in pieces.from.indices) {
        pieces.wide.add(if (abs(pieces.from[k] - pieces.to[k]) > LEVEL_WIDE * room[pieces.rank[k]]) 1 else 0)
      }
      val tall = DoubleArray(maxRank + 1)
      LayeredHelpers.assignTracks(pieces, trackCount, !opt.tracks, room, tall)
      for (r in 0 until maxRank) {
        if (trackCount[r] > 0) gapUnder[r] += max(0.0, 2.0 * margin + (trackCount[r] - 1) * leastPitch - room[r])
        else if (tall[r] > 0.0) gapUnder[r] += max(0.0, min(MAX_GAP * opt.rankSep, tall[r]) - room[r])
      }
    }

    var y = 0.0
    for (r in 0..maxRank) {
      var h = 0.0
      for (i in layerStart[r] until layerStart[r + 1]) {
        if (H[order[i]] > h) h = H[order[i]]
      }
      bandTop[r] = y
      bandBottom[r] = y + h
      y += h + gapUnder[r]
    }
    val height = y

    fun trackY(piece: Int, onTrack: Int = pieces!!.track[piece]): Double {
      val p = pieces!!
      val r = p.rank[piece]
      val top = bandBottom[r]
      val bottom = bandTop[below[r]]
      val count = if (opt.tracks) trackCount[r] else p.levels[piece]
      val pitch = if (count > 1) min(mostPitch, (bottom - top - 2.0 * margin) / (count - 1)) else 0.0
      return (top + bottom) / 2.0 + (onTrack - (count - 1) / 2.0) * pitch
    }

    var minX = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    for (i in 0 until n) {
      val half = W[i] / 2.0
      if (xs[i] - half < minX) minX = xs[i] - half
      if (xs[i] + half > maxX) maxX = xs[i] + half
    }

    val arrives = BooleanArray(maxRank + 1)
    val leaves = BooleanArray(maxRank + 1)
    for (i in 0 until real) {
      if (KIND[i] != Kind.Node || EFK == null) continue
      if (predStart[i + 1] > predStart[i]) arrives[RANK[i]] = true
      if (succStart[i + 1] > succStart[i]) leaves[RANK[i]] = true
    }

    for (i in 0 until real) {
      val node = nodes[i]
      val r = node.rank
      node.x = xs[i] - minX
      node.y = if (KIND[i] == Kind.Node && leaves[r] && !arrives[r]) {
        bandBottom[r] - node.h / 2.0
      } else if (KIND[i] == Kind.Node && arrives[r] && !leaves[r]) {
        bandTop[r] + node.h / 2.0
      } else {
        (bandTop[r] + bandBottom[r]) / 2.0
      }
    }

    for (ei in 0 until m) {
      val e = edges[ei]
      val first = nodes[if (e.reversed) e.head else e.tail]
      val last = nodes[if (e.reversed) e.tail else e.head]
      val pts = ArrayList<Double>()
      pts.add(first.x + (if (e.reversed) e.headDx else e.tailDx))
      pts.add(first.y + first.h / 2.0)
      val d0 = firstDummy[ei]
      if (pieces != null && pieceStart[ei + 1] > pieceStart[ei]) {
        for (k in pieceStart[ei] until pieceStart[ei + 1]) {
          if (pieces.track[k] >= 0 && (opt.tracks || pieces.wide[k] == 1)) {
            val across = trackY(k)
            pts.add(pieces.from[k] - minX)
            pts.add(across)
            pts.add(pieces.to[k] - minX)
            pts.add(across)
          } else if (pieces.track[k] > 0) {
            pts.add(pieces.from[k] - minX)
            pts.add(trackY(k, pieces.track[k] - 1))
          }
          val d = pieces.lower[k]
          if (d < 0) continue
          pts.add(xs[d] - minX)
          pts.add(bandTop[RANK[d]] + inset(d))
          if (bandBottom[RANK[d]] > bandTop[RANK[d]]) {
            pts.add(xs[d] - minX)
            pts.add(bandBottom[RANK[d]] - inset(d))
          }
        }
      } else if (d0 >= 0) {
        val end = d0 + span[ei] - 1
        for (d in d0 until end) {
          if (onLine[d]) continue
          val x = xs[d] - minX
          val top = bandTop[RANK[d]]
          val bottom = bandBottom[RANK[d]]
          pts.add(x)
          pts.add(top + inset(d))
          if (bottom > top) {
            pts.add(x)
            pts.add(bottom - inset(d))
          }
        }
      }
      pts.add(last.x + (if (e.reversed) e.tailDx else e.headDx))
      pts.add(last.y - last.h / 2.0)
      if (e.reversed) {
        var i = 0
        var j = pts.size - 2
        while (i < j) {
          val tx = pts[i]
          val ty = pts[i + 1]
          pts[i] = pts[j]
          pts[i + 1] = pts[j + 1]
          pts[j] = tx
          pts[j + 1] = ty
          i += 2
          j -= 2
        }
      }
      e.points = pts.toDoubleArray()
      val ln = labelNode[ei]
      if (ln >= 0) {
        e.labelX = xs[ln] - minX
        e.labelY = (bandTop[RANK[ln]] + bandBottom[RANK[ln]]) / 2.0
      } else if (e.labelW > 0.0) {
        e.labelX = (pts[0] + pts[pts.size - 2]) / 2.0
        e.labelY = (pts[1] + pts[pts.size - 1]) / 2.0
      }
    }

    return LayeredResult(maxX - minX, height)
  }
}
