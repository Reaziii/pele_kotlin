package io.pele.layout

import io.pele.layout.LayeredLayout.jsCmp
import io.pele.util.JsHelpers
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal object LanesLayout {
  private const val LANE_HEAD = 34.0
  private const val LANE_PAD = 24.0
  private const val SWEEPS = 8
  private const val MAX_DUMMIES = 20000
  private const val MAX_HOPS = 10000
  private const val ROUTE_BUDGET = 2000000
  private const val NEAR = 4.0
  private const val ROUNDS = 3
  private const val RELAY = 8
  private const val TURN = 20.0
  private const val MARGIN = 20.0
  private const val LEG = 14.0
  private const val CLOSE = 3.0

  private class PlaceResult(
    val width: Double,
    val height: Double,
    val routed: BooleanArray,
    val margins: BooleanArray,
    val work: Int,
  )

  private class AroundWay(val pts: DoubleArray, val cost: Double, val lane: Int)

  private fun border(from: CNode, to: CNode): Pair<Double, Double> {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val hw = max(from.w / 2.0, 0.5)
    val hh = max(from.h / 2.0, 0.5)
    if (abs(dx) < hw && abs(dy) < hh) {
      val toSide = hw - abs(dx)
      val toEnd = hh - abs(dy)
      return if (toSide < toEnd) {
        (from.x + (if (dx < 0.0) -hw else hw)) to to.y
      } else {
        to.x to (from.y + (if (dy < 0.0) -hh else hh))
      }
    }
    val sx = if (dx != 0.0) hw / abs(dx) else Double.POSITIVE_INFINITY
    val sy = if (dy != 0.0) hh / abs(dy) else Double.POSITIVE_INFINITY
    val scale = min(sx, sy)
    return (from.x + dx * scale) to (from.y + dy * scale)
  }

  fun laneLayout(
    nodes: List<CNode>,
    edges: List<CEdge>,
    dir: Dir,
    opt: LayeredOptions,
    lanePad: Double = LANE_PAD,
  ): CompoundResult {
    val n = nodes.size
    if (n == 0) return CompoundResult(0.0, 0.0)
    val sideways = dir == Dir.LR || dir == Dir.RL
    val flipped = dir == Dir.BT || dir == Dir.RL

    val lanes = ArrayList<Int>()
    for (i in n - 1 downTo 0) {
      if (nodes[i].parent < 0 && nodes[i].isGroup) lanes.add(i)
    }
    val laneCount = max(1, lanes.size)
    val laneSlot = IntArray(n) { -1 }
    for (k in lanes.indices) laneSlot[lanes[k]] = k
    val hasChild = BooleanArray(n)
    for (i in 0 until n) if (nodes[i].parent >= 0) hasChild[nodes[i].parent] = true

    val lanePads = DoubleArray(laneCount) { lanePad }
    var endPad = lanePad
    fun laneOf(i: Int): Int {
      var t = i
      var room = lanePad
      var hops = 0
      while (nodes[t].parent >= 0 && hops < MAX_HOPS) {
        t = nodes[t].parent
        if (laneSlot[t] < 0) room += max(nodes[t].padX, max(nodes[t].padTop, nodes[t].padBottom))
        hops++
      }
      val lane = max(0, laneSlot[t])
      if (room > lanePads[lane]) lanePads[lane] = room
      if (room > endPad) endPad = room
      return lane
    }

    val itemOf = IntArray(n) { -1 }
    val real = ArrayList<Int>()
    for (i in 0 until n) {
      if (laneSlot[i] >= 0) continue
      if (!nodes[i].isGroup || !hasChild[i]) {
        itemOf[i] = real.size
        real.add(i)
      }
    }

    fun along(c: CNode): Double = if (sideways) c.w else c.h
    fun cross(c: CNode): Double = if (sideways) c.h else c.w
    val lnodes = real.map { i -> lnode(cross(nodes[i]), along(nodes[i])) }
    val ledges = ArrayList<LEdge>()
    val edgeOf = ArrayList<Int>()
    var step = 1
    run {
      val seen = HashSet<Long>()
      for (ei in edges.indices) {
        val e = edges[ei]
        val a = itemOf[e.src]
        val b = itemOf[e.dst]
        if (a < 0 || b < 0 || a == b) continue
        val key = min(a, b).toLong() * real.size.toLong() + max(a, b).toLong()
        if (e.labelW > 0.0 || !seen.add(key)) step = 2
        ledges.add(
          ledge(
            a,
            b,
            e.minlen,
            if (sideways) e.labelH else e.labelW,
            if (sideways) e.labelW else e.labelH,
          ),
        )
        edgeOf.add(ei)
      }
    }

    LayeredLayout.orient(lnodes, ledges)
    LayeredLayout.rank(lnodes, ledges, step)
    val m = ledges.size
    val itemLane = IntArray(real.size) { k -> laneOf(real[k]) }

    fun place(plain: BooleanArray, margins: BooleanArray): PlaceResult {
      val pad = DoubleArray(laneCount) { lane -> if (margins[lane]) max(lanePads[lane], MARGIN) else lanePads[lane] }
      val used = BooleanArray(laneCount)
      var dummies = 0
      val span = IntArray(m)
      for (k in 0 until m) {
        span[k] = abs(lnodes[ledges[k].head].rank - lnodes[ledges[k].tail].rank)
        if (!plain[k]) dummies += span[k] - 1
      }
      val direct = dummies > MAX_DUMMIES
      val total = real.size + (if (direct) 0 else dummies)
      val RANK = IntArray(total)
      val LANE = IntArray(total)
      val SIZE = DoubleArray(total)
      val DEPTH = DoubleArray(total)
      val DUMMY = BooleanArray(total)
      var maxRank = 0
      for (k in real.indices) {
        RANK[k] = lnodes[k].rank
        LANE[k] = itemLane[k]
        SIZE[k] = lnodes[k].w
        DEPTH[k] = lnodes[k].h
        if (RANK[k] > maxRank) maxRank = RANK[k]
      }
      val firstDummy = IntArray(m) { -1 }
      val labelItem = IntArray(m) { -1 }
      val links = ArrayList<Int>()
      run {
        var next = real.size
        for (k in 0 until m) {
          val e = ledges[k]
          val a = if (e.reversed) e.head else e.tail
          val b = if (e.reversed) e.tail else e.head
          if (direct || span[k] < 2 || plain[k]) {
            links.add(a); links.add(b)
            continue
          }
          val ra = RANK[a]
          val rb = RANK[b]
          var labelRank = -1
          if (e.labelW > 0.0) {
            labelRank = ra + ((rb - ra) shr 1)
            if (step == 2 && (labelRank and 1) == 0) labelRank--
          }
          firstDummy[k] = next
          var prev = a
          for (r in ra + 1 until rb) {
            val d = next++
            RANK[d] = r
            LANE[d] = LANE[a] + JsHelpers.jsRoundLong(((LANE[b] - LANE[a]).toDouble() * (r - ra)) / (rb - ra)).toInt()
            DUMMY[d] = true
            if (r == labelRank) {
              SIZE[d] = e.labelW
              DEPTH[d] = e.labelH
              labelItem[k] = d
            }
            links.add(prev); links.add(d)
            prev = d
          }
          links.add(prev); links.add(b)
        }
      }

      val upStart = IntArray(total + 1)
      val downStart = IntArray(total + 1)
      run {
        var k = 0
        while (k < links.size) {
          downStart[links[k] + 1]++
          upStart[links[k + 1] + 1]++
          k += 2
        }
      }
      for (i in 0 until total) {
        upStart[i + 1] += upStart[i]
        downStart[i + 1] += downStart[i]
      }
      val up = IntArray(links.size / 2)
      val down = IntArray(links.size / 2)
      run {
        val uf = upStart.copyOf(total)
        val df = downStart.copyOf(total)
        var k = 0
        while (k < links.size) {
          down[df[links[k]]++] = links[k + 1]
          up[uf[links[k + 1]]++] = links[k]
          k += 2
        }
      }

      val rows = Array(maxRank + 1) { ArrayList<Int>() }
      for (i in 0 until total) rows[RANK[i]].add(i)
      val pos = DoubleArray(total)
      val key = DoubleArray(total)
      fun settle(row: MutableList<Int>) {
        row.sortWith { a, b ->
          var cmp = LANE[a] - LANE[b]
          if (cmp == 0) cmp = jsCmp(key[a] - key[b])
          if (cmp == 0) cmp = a - b
          cmp
        }
        for (k in row.indices) pos[row[k]] = k.toDouble()
      }
      for (row in rows) {
        for (k in row.indices) key[row[k]] = k.toDouble()
        settle(row)
      }
      var sweep = 0
      while (sweep < SWEEPS && maxRank > 0) {
        val downward = (sweep and 1) == 0
        for (s in 1..maxRank) {
          val row = rows[if (downward) s else maxRank - s]
          val start = if (downward) upStart else downStart
          val list = if (downward) up else down
          for (i in row) {
            var sum = 0.0
            val count = start[i + 1] - start[i]
            for (k in start[i] until start[i + 1]) sum += pos[list[k]]
            key[i] = if (count > 0) sum / count else pos[i]
          }
          settle(row)
        }
        sweep++
      }

      fun gap(a: Int, b: Int): Double = if (DUMMY[a] || DUMMY[b]) opt.edgeSep else opt.nodeSep
      fun eachRun(row: List<Int>, visit: (List<Int>, Int, Int) -> Unit) {
        var from = 0
        while (from < row.size) {
          var to = from
          while (to + 1 < row.size && LANE[row[to + 1]] == LANE[row[from]]) to++
          visit(row, from, to)
          from = to + 1
        }
      }
      fun runSize(row: List<Int>, from: Int, to: Int): Double {
        var size = SIZE[row[from]]
        for (k in from until to) size += gap(row[k], row[k + 1]) + SIZE[row[k + 1]]
        return size
      }

      val breadth = DoubleArray(laneCount)
      var head = if (lanes.isNotEmpty()) LANE_HEAD else 0.0
      for (k in lanes.indices) {
        val lane = nodes[lanes[k]]
        breadth[k] = max(0.0, lane.minW - 2.0 * pad[k])
        if (lane.padTop > head) head = lane.padTop
      }
      for (row in rows) {
        eachRun(row) { rList, from, to ->
          val sz = runSize(rList, from, to)
          if (sz > breadth[LANE[rList[from]]]) breadth[LANE[rList[from]]] = sz
        }
      }
      val laneStart = DoubleArray(laneCount + 1)
      for (k in 0 until laneCount) laneStart[k + 1] = laneStart[k] + breadth[k] + 2.0 * pad[k]

      val C = DoubleArray(total)
      val want = DoubleArray(total)
      fun center(row: List<Int>, from: Int, to: Int) {
        val lane = LANE[row[from]]
        var at = (laneStart[lane] + pad[lane] + (laneStart[lane + 1] - pad[lane]) - runSize(row, from, to)) / 2.0
        for (k in from..to) {
          C[row[k]] = at + SIZE[row[k]] / 2.0
          if (k < to) at += SIZE[row[k]] + gap(row[k], row[k + 1])
        }
      }
      fun align(row: List<Int>, from: Int, to: Int) {
        val lane = LANE[row[from]]
        var floorVal = laneStart[lane] + pad[lane]
        for (k in from..to) {
          val i = row[k]
          C[i] = max(want[i], floorVal + SIZE[i] / 2.0)
          if (k < to) floorVal = C[i] + SIZE[i] / 2.0 + gap(i, row[k + 1])
        }
        var ceilVal = laneStart[lane + 1] - pad[lane]
        for (k in to downTo from) {
          val i = row[k]
          C[i] = min(C[i], ceilVal - SIZE[i] / 2.0)
          if (k > from) ceilVal = C[i] - SIZE[i] / 2.0 - gap(row[k - 1], i)
        }
      }

      for (row in rows) eachRun(row, ::center)
      var pass = 0
      while (pass < 4 && maxRank > 0) {
        val downward = (pass and 1) == 0
        for (s in 1..maxRank) {
          val row = rows[if (downward) s else maxRank - s]
          val start = if (downward) upStart else downStart
          val list = if (downward) up else down
          for (i in row) {
            var sum = 0.0
            var count = 0
            for (k in start[i] until start[i + 1]) {
              if (LANE[list[k]] != LANE[i]) continue
              sum += C[list[k]]
              count++
            }
            want[i] = if (count > 0) sum / count else C[i]
          }
          eachRun(row, ::align)
        }
        pass++
      }

      val bandStart = DoubleArray(maxRank + 1)
      val bandEnd = DoubleArray(maxRank + 1)
      val sep = DoubleArray(maxRank + 1) { opt.rankSep / step }
      if (plain.any { it }) {
        val full = opt.rankSep / step
        sep.fill(full / CLOSE)
        for (k in 0 until m) {
          val e = ledges[k]
          val a = if (e.reversed) e.head else e.tail
          val b = if (e.reversed) e.tail else e.head
          if (plain[k]) {
            if (e.labelH <= 0.0 || span[k] > step) continue
            val room = min(full, (e.labelH + 2.0 * TURN - min(DEPTH[a], DEPTH[b]) / 2.0) / span[k])
            for (r in RANK[a] until RANK[b]) if (room > sep[r]) sep[r] = room
            continue
          }
          val d0 = firstDummy[k]
          if (d0 < 0 || span[k] <= step * e.minlen) {
            for (r in RANK[a] until RANK[b]) sep[r] = full
            continue
          }
          for (d in d0 - 1 until d0 + span[k] - 1) {
            val u = if (d < d0) a else d
            val v = if (d + 1 < d0 + span[k] - 1) d + 1 else b
            if (LANE[u] != LANE[v] || abs(C[u] - C[v]) >= 0.5) sep[RANK[u]] = full
          }
        }
      }

      var at = head + endPad
      for (r in 0..maxRank) {
        var depth = 0.0
        for (i in rows[r]) if (DEPTH[i] > depth) depth = DEPTH[i]
        bandStart[r] = at
        bandEnd[r] = at + depth
        at += depth + (if (r == maxRank) 0.0 else sep[r])
      }
      val length = at + endPad
      val breadthTotal = laneStart[laneCount]
      fun flip(a: Double): Double = if (flipped) head + length - a else a
      fun px(c: Double, a: Double): Double = if (sideways) flip(a) else c
      fun py(c: Double, a: Double): Double = if (sideways) c else flip(a)
      val axis = if (sideways) 1.0 else 0.0

      for (k in real.indices) {
        val node = nodes[real[k]]
        val a = (bandStart[RANK[k]] + bandEnd[RANK[k]]) / 2.0
        node.x = px(C[k], a)
        node.y = py(C[k], a)
      }
      for (k in lanes.indices) {
        val lane = nodes[lanes[k]]
        val c = (laneStart[k] + laneStart[k + 1]) / 2.0
        val size = laneStart[k + 1] - laneStart[k]
        lane.x = if (sideways) length / 2.0 else c
        lane.y = if (sideways) c else length / 2.0
        lane.w = if (sideways) length else size
        lane.h = if (sideways) size else length
        lane.padTop = head
      }

      val depthOf = IntArray(n)
      val inner = ArrayList<Int>()
      for (i in 0 until n) {
        if (!nodes[i].isGroup || laneSlot[i] >= 0 || itemOf[i] >= 0) continue
        var d = 0
        var p = nodes[i].parent
        while (p >= 0 && d < MAX_HOPS) {
          d++
          p = nodes[p].parent
        }
        depthOf[i] = d
        inner.add(i)
      }
      inner.sortWith { a, b ->
        val d = depthOf[b] - depthOf[a]
        if (d != 0) d else a - b
      }
      val box = DoubleArray(n * 4)
      for (i in 0 until n) {
        box[i * 4] = Double.POSITIVE_INFINITY
        box[i * 4 + 1] = Double.POSITIVE_INFINITY
        box[i * 4 + 2] = Double.NEGATIVE_INFINITY
        box[i * 4 + 3] = Double.NEGATIVE_INFINITY
      }
      fun grow(g: Int, c: CNode) {
        if (c.x - c.w / 2.0 < box[g * 4]) box[g * 4] = c.x - c.w / 2.0
        if (c.y - c.h / 2.0 < box[g * 4 + 1]) box[g * 4 + 1] = c.y - c.h / 2.0
        if (c.x + c.w / 2.0 > box[g * 4 + 2]) box[g * 4 + 2] = c.x + c.w / 2.0
        if (c.y + c.h / 2.0 > box[g * 4 + 3]) box[g * 4 + 3] = c.y + c.h / 2.0
      }
      for (i in real) if (nodes[i].parent >= 0 && laneSlot[nodes[i].parent] < 0) grow(nodes[i].parent, nodes[i])
      for (g in inner) {
        val c = nodes[g]
        if (box[g * 4] == Double.POSITIVE_INFINITY) continue
        val w = max(box[g * 4 + 2] - box[g * 4] + 2.0 * c.padX, c.minW)
        c.x = (box[g * 4] + box[g * 4 + 2]) / 2.0
        c.w = w
        c.y = (box[g * 4 + 1] - c.padTop + box[g * 4 + 3] + c.padBottom) / 2.0
        c.h = box[g * 4 + 3] - box[g * 4 + 1] + c.padTop + c.padBottom
        if (c.parent >= 0 && laneSlot[c.parent] < 0) grow(c.parent, c)
      }

      for (e in edges) e.route = ArrayList()
      for (k in 0 until m) {
        val e = ledges[k]
        val out = edges[edgeOf[k]]
        val a = if (e.reversed) e.head else e.tail
        val b = if (e.reversed) e.tail else e.head
        val pts = ArrayList<Double>()
        pts.add(C[a])
        pts.add(bandEnd[RANK[a]] - (bandEnd[RANK[a]] - bandStart[RANK[a]] - DEPTH[a]) / 2.0)
        val d0 = firstDummy[k]
        if (d0 >= 0) {
          for (d in d0 until d0 + span[k] - 1) {
            pts.add(C[d])
            pts.add(bandStart[RANK[d]])
            if (bandEnd[RANK[d]] > bandStart[RANK[d]]) {
              pts.add(C[d])
              pts.add(bandEnd[RANK[d]])
            }
          }
        }
        pts.add(C[b])
        pts.add(bandStart[RANK[b]] + (bandEnd[RANK[b]] - bandStart[RANK[b]] - DEPTH[b]) / 2.0)
        val route = ArrayList<Double>((pts.size / 2) * 3)
        var p = 0
        while (p < pts.size) {
          route.add(px(pts[p], pts[p + 1]))
          route.add(py(pts[p], pts[p + 1]))
          route.add(axis)
          p += 2
        }
        if (e.reversed) {
          var i = 0
          var j = route.size - 3
          while (i < j) {
            for (t in 0 until 2) {
              val keep = route[i + t]
              route[i + t] = route[j + t]
              route[j + t] = keep
            }
            i += 3
            j -= 3
          }
        }
        out.route = route
        val label = labelItem[k]
        if (label >= 0) {
          val mid = (bandStart[RANK[label]] + bandEnd[RANK[label]]) / 2.0
          out.labelX = px(C[label], mid)
          out.labelY = py(C[label], mid)
        } else {
          out.labelX = (route[0] + route[route.size - 3]) / 2.0
          out.labelY = (route[1] + route[route.size - 2]) / 2.0
        }
      }

      for (e in edges) {
        if (e.route.isNotEmpty() || e.src == e.dst) continue
        val a = nodes[e.src]
        val b = nodes[e.dst]
        val (ax, ay) = border(a, b)
        val (bx, by) = border(b, a)
        val flat = if (abs(bx - ax) > abs(by - ay)) 1.0 else 0.0
        e.route = mutableListOf(ax, ay, flat, bx, by, flat)
        e.labelX = (ax + bx) / 2.0
        e.labelY = (ay + by) / 2.0
      }

      val routed = BooleanArray(m)
      val routePoints = edges.sumOf { it.route.size / 3 }
      val work = m * (real.size + edges.size + routePoints)
      if (work <= ROUTE_BUDGET) {
        fun amid(i: Int): Double = (bandStart[RANK[i]] + bandEnd[RANK[i]]) / 2.0
        val labels = Array(edges.size) { i ->
          val e = edges[i]
          doubleArrayOf(if (sideways) e.labelY else e.labelX, flip(if (sideways) e.labelX else e.labelY))
        }
        fun overlaps(c0: Double, a0: Double, c1: Double, a1: Double, lc: Double, la: Double, cw: Double, ah: Double): Boolean =
          c1 > lc - cw / 2.0 && c0 < lc + cw / 2.0 && a1 > la - ah / 2.0 && a0 < la + ah / 2.0
        fun clear(c0: Double, a0: Double, c1: Double, a1: Double, src: Int, dst: Int, ei: Int): Boolean {
          for (i in real.indices) {
            if (i != src && i != dst && overlaps(c0, a0, c1, a1, C[i], amid(i), SIZE[i] + 8.0, DEPTH[i] + 8.0)) return false
          }
          for (i in edges.indices) {
            val e = edges[i]
            if (i != ei && e.labelW > 0.0 && e.src != e.dst &&
              overlaps(
                c0, a0, c1, a1,
                labels[i][0], labels[i][1],
                if (sideways) e.labelH else e.labelW,
                if (sideways) e.labelW else e.labelH,
              )
            ) return false
          }
          return true
        }
        fun crossings(x0: Double, y0: Double, x1: Double, y1: Double, ei: Int): Int {
          var count = 0
          for (i in edges.indices) {
            if (i == ei) continue
            val route = edges[i].route
            var j = 3
            while (j < route.size) {
              if (max(route[j - 3], route[j]) > x0 && min(route[j - 3], route[j]) < x1 &&
                max(route[j - 2], route[j + 1]) > y0 && min(route[j - 2], route[j + 1]) < y1
              ) {
                count++
                break
              }
              j += 3
            }
          }
          return count
        }
        fun meets(x: Double, y: Double, ei: Int): Int {
          var count = 0
          for (i in edges.indices) {
            val route = edges[i].route
            if (i == ei || route.isEmpty()) continue
            val last = route.size - 3
            if ((abs(route[0] - x) < 1.0 && abs(route[1] - y) < 1.0) ||
              (abs(route[last] - x) < 1.0 && abs(route[last + 1] - y) < 1.0)
            ) count++
          }
          return count
        }
        fun retraces(x0: Double, y0: Double, x1: Double, y1: Double, ei: Int): Boolean {
          val upright = abs(x1 - x0) < 0.5
          val lo = if (upright) min(y0, y1) else min(x0, x1)
          val hi = if (upright) max(y0, y1) else max(x0, x1)
          val line = if (upright) x0 else y0
          for (i in edges.indices) {
            val other = edges[i]
            if (i == ei || other.src == edges[ei].src || other.dst == edges[ei].dst) continue
            val route = other.route
            var j = 3
            while (j < route.size) {
              val offU = if (upright) 0 else 1
              val offV = if (upright) 1 else 0
              val u0 = route[j - 3 + offU]
              val u1 = route[j + offU]
              if (abs(u0 - line) < NEAR && abs(u1 - line) < NEAR) {
                val v0 = route[j - 3 + offV]
                val v1 = route[j + offV]
                if (min(hi, max(v0, v1)) - max(lo, min(v0, v1)) > 1.0) return true
              }
              j += 3
            }
          }
          return false
        }

        for (k in 0 until m) {
          val e = ledges[k]
          val ei = edgeOf[k]
          val out = edges[ei]
          val a = e.tail
          val b = e.head
          if (LANE[a] == LANE[b] || abs(C[b] - C[a]) < 1.0) continue
          val ac = C[a]
          val bc = C[b]
          val aa = amid(a)
          val ba = amid(b)
          val dc = sign(bc - ac)
          val da = sign(ba - aa)

          fun attempt(pts: DoubleArray, margin: Double): Boolean {
            run {
              var p = 2
              while (p < pts.size) {
                if (!clear(
                    min(pts[p - 2], pts[p]) - margin, min(pts[p - 1], pts[p + 1]) - margin,
                    max(pts[p - 2], pts[p]) + margin, max(pts[p - 1], pts[p + 1]) + margin,
                    a, b, ei,
                  )
                ) return false
                if (retraces(
                    px(pts[p - 2], pts[p - 1]), py(pts[p - 2], pts[p - 1]),
                    px(pts[p], pts[p + 1]), py(pts[p], pts[p + 1]),
                    ei,
                  )
                ) return false
                p += 2
              }
            }
            var lc = 0.0
            var la = 0.0
            var longest = -1.0
            if (out.labelW > 0.0) {
              val cw = e.labelW
              val ah = e.labelH
              var p = 2
              while (p < pts.size) {
                val cc = (pts[p - 2] + pts[p]) / 2.0
                val ca = (pts[p - 1] + pts[p + 1]) / 2.0
                val across = abs(pts[p] - pts[p - 2])
                val runDist = across + abs(pts[p + 1] - pts[p - 1])
                val alongDist = abs(pts[p + 1] - pts[p - 1])
                if (runDist > longest &&
                  !(if (across > 0.0) across < cw + 8.0 else alongDist < ah + 8.0) &&
                  cc - cw / 2.0 >= 0.0 && cc + cw / 2.0 <= breadthTotal &&
                  ca - ah / 2.0 >= 0.0 && ca + ah / 2.0 <= length &&
                  clear(cc - cw / 2.0, ca - ah / 2.0, cc + cw / 2.0, ca + ah / 2.0, -1, -1, ei)
                ) {
                  val lx = px(cc, ca)
                  val ly = py(cc, ca)
                  if (crossings(lx - out.labelW / 2.0, ly - out.labelH / 2.0, lx + out.labelW / 2.0, ly + out.labelH / 2.0, ei) == 0) {
                    lc = cc
                    la = ca
                    longest = runDist
                  }
                }
                p += 2
              }
              if (longest < 0.0) return false
            }
            val way = ArrayList<Double>()
            way.add(pts[0])
            way.add(pts[1])
            var p = 2
            while (p < pts.size) {
              val dx = pts[p] - pts[p - 2]
              val dy = pts[p + 1] - pts[p - 1]
              val runDist = abs(dx) + abs(dy)
              val first = if (p > 2) TURN else 0.0
              val last = if (p + 2 < pts.size) TURN else 0.0
              if (runDist > first + last + 1.0) {
                if (first != 0.0) {
                  way.add(pts[p - 2] + (dx / runDist) * first)
                  way.add(pts[p - 1] + (dy / runDist) * first)
                }
                if (last != 0.0) {
                  way.add(pts[p] - (dx / runDist) * last)
                  way.add(pts[p + 1] - (dy / runDist) * last)
                }
              }
              way.add(pts[p])
              way.add(pts[p + 1])
              p += 2
            }
            val newRoute = ArrayList<Double>((way.size / 2) * 3)
            var wp = 0
            while (wp < way.size) {
              val crosswise = if (wp == 0) way[0] != way[2] else way[wp] != way[wp - 2]
              newRoute.add(px(way[wp], way[wp + 1]))
              newRoute.add(py(way[wp], way[wp + 1]))
              newRoute.add(if (crosswise) 1.0 - axis else axis)
              wp += 2
            }
            out.route = newRoute
            if (out.labelW > 0.0) {
              out.labelX = px(lc, la)
              out.labelY = py(lc, la)
              labels[ei][0] = lc
              labels[ei][1] = la
            }
            routed[k] = true
            return true
          }

          if (attempt(doubleArrayOf(ac + dc * SIZE[a] / 2.0, aa, bc, aa, bc, ba - da * DEPTH[b] / 2.0), 2.0)) continue
          if (attempt(doubleArrayOf(ac, aa + da * DEPTH[a] / 2.0, ac, ba, bc - dc * SIZE[b] / 2.0, ba), 2.0)) continue
          if (work > ROUTE_BUDGET / RELAY) continue

          val around = ArrayList<AroundWay>()
          val laneOrder = if (LANE[a] < LANE[b]) intArrayOf(LANE[b], LANE[a]) else intArrayOf(LANE[a], LANE[b])
          for (lane in laneOrder) {
            val inset = max(pad[lane] - LEG, min(pad[lane] / 2.0, MARGIN - LEG))
            for (ch in doubleArrayOf(laneStart[lane] + inset, laneStart[lane + 1] - inset)) {
              if (abs(ch - ac) < SIZE[a] / 2.0 + 4.0 || abs(ch - bc) < SIZE[b] / 2.0 + 4.0) continue
              val pts = doubleArrayOf(
                ac + sign(ch - ac) * SIZE[a] / 2.0, aa,
                ch, aa,
                ch, ba,
                bc + sign(ch - bc) * SIZE[b] / 2.0, ba,
              )
              var cost = (meets(px(pts[0], pts[1]), py(pts[0], pts[1]), ei) + meets(px(pts[6], pts[7]), py(pts[6], pts[7]), ei)) * 1e6
              var p = 2
              while (p < pts.size) {
                val x0 = px(pts[p - 2], pts[p - 1])
                val y0 = py(pts[p - 2], pts[p - 1])
                val x1 = px(pts[p], pts[p + 1])
                val y1 = py(pts[p], pts[p + 1])
                cost += crossings(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), ei) * 1e6 + abs(x1 - x0) + abs(y1 - y0)
                p += 2
              }
              around.add(AroundWay(pts, cost, lane))
            }
          }
          around.sortWith { p, q -> jsCmp(p.cost - q.cost) }
          for (way in around) {
            if (!attempt(way.pts, 1.0)) continue
            used[way.lane] = true
            break
          }
        }
      }
      return PlaceResult(
        width = if (sideways) length else breadthTotal,
        height = if (sideways) breadthTotal else length,
        routed = routed,
        margins = used,
        work = work,
      )
    }

    var plain = BooleanArray(m)
    var margins = BooleanArray(laneCount)
    var placed = place(plain, margins)
    var round = 0
    while (round < ROUNDS && placed.work <= ROUTE_BUDGET / RELAY) {
      val next = if (round == 0) placed.routed else BooleanArray(m) { k -> plain[k] && placed.routed[k] }
      var same = true
      for (k in 0 until m) if (next[k] != plain[k]) { same = false; break }
      if (same) {
        for (k in 0 until laneCount) if (placed.margins[k] != margins[k]) { same = false; break }
      }
      if (same) break
      plain = next
      margins = placed.margins
      placed = place(plain, margins)
      round++
    }
    var lost = false
    for (k in 0 until m) {
      if (plain[k] && !placed.routed[k]) {
        lost = true
        break
      }
    }
    if (lost) placed = place(BooleanArray(m), BooleanArray(laneCount))
    return CompoundResult(placed.width, placed.height)
  }
}
