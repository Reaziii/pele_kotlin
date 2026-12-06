package io.pele.layout

import io.pele.layout.LayeredLayout.MAX_GAP
import io.pele.layout.LayeredLayout.ease
import io.pele.layout.LayeredLayout.halfRoom
import io.pele.layout.LayeredLayout.jsCmp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal object LayeredHelpers {
  private const val MAX_SWEEPS = 24
  private const val PORT_PITCH = 16.0
  private const val MIN_PITCH = 8.0
  private const val LEVEL_CLEAR = 8.0
  private const val LEVEL_TOUCH = 4.0
  private const val LEVEL_LEAD = 12.0
  private const val CROSSED_SLOPE = 0.5
  private const val IN_LINE = 0.5
  private const val TWIN = 1.0
  private const val SNAP = 12.0
  private const val BEND_SNAP = 24.0
  private const val LEAN_CLEAR = 40.0
  private const val MAX_WEIGHED = 400
  private const val SAMPLES = 16

  private fun isDummy(kind: Int): Boolean = kind == Kind.Dummy || kind == Kind.Label

  private fun sortRange(list: IntArray, from: Int, to: Int, key: IntArray) {
    for (i in from + 1 until to) {
      val item = list[i]
      val k = key[item]
      var j = i - 1
      while (j >= from && (key[list[j]] > k || (key[list[j]] == k && list[j] > item))) {
        list[j + 1] = list[j]
        j--
      }
      list[j + 1] = item
    }
  }

  private fun sortIntSlice(arr: IntArray, from: Int, to: Int, cmp: (Int, Int) -> Int) {
    val box = Array(to - from) { idx -> arr[from + idx] }
    box.sortWith(cmp)
    for (idx in box.indices) arr[from + idx] = box[idx]
  }

  private fun sortByBary(
    list: IntArray,
    count: Int,
    bary: DoubleArray,
    pos: IntArray,
    right: Boolean,
    spare: IntArray,
  ) {
    fun before(a: Int, b: Int): Boolean =
      bary[a] < bary[b] || (bary[a] == bary[b] && (if (right) pos[a] > pos[b] else pos[a] < pos[b]))

    val run = 8
    var s = 0
    while (s < count) {
      val end = min(count, s + run)
      for (i in s + 1 until end) {
        val item = list[i]
        var j = i - 1
        while (j >= s && before(item, list[j])) {
          list[j + 1] = list[j]
          j--
        }
        list[j + 1] = item
      }
      s += run
    }
    var from = list
    var to = spare
    var width = run
    while (width < count) {
      var start = 0
      while (start < count) {
        val mid = min(count, start + width)
        val end = min(count, start + 2 * width)
        var i = start
        var j = mid
        var k = start
        while (i < mid && j < end) {
          to[k++] = if (before(from[j], from[i])) from[j++] else from[i++]
        }
        while (i < mid) to[k++] = from[i++]
        while (j < end) to[k++] = from[j++]
        start += 2 * width
      }
      val t = from
      from = to
      to = t
      width *= 2
    }
    if (from !== list) {
      for (i in 0 until count) list[i] = from[i]
    }
  }

  fun sideEnds(
    g: LayeredGraph,
    v: Int,
    side: Int,
    span: Double,
    kinds: IntArray,
    ids: MutableList<Int>,
    room: MutableList<Double>,
  ): Double {
    val start = if (side == 0) g.predStart else g.succStart
    val list = if (side == 0) g.predE else g.succE
    val other = if (side == 0) g.EF else g.ET
    val pos = g.pos
    for (k in start[v] until start[v + 1]) {
      if (kinds[list[k]] != EndKind.Held) ids.add(list[k])
    }
    if (ids.size < 2) return 0.0
    ids.sortWith { a, b ->
      val d = pos[other[a]] - pos[other[b]]
      if (d != 0) d else a - b
    }
    while (room.size < ids.size) room.add(0.0)
    fun fill(share: (leaves: Boolean, same: Boolean) -> Double): Double {
      var total = 0.0
      room[0] = 0.0
      for (k in 1 until ids.size) {
        val same = kinds[ids[k]] == kinds[ids[k - 1]]
        room[k] = share(same && kinds[ids[k]] == EndKind.Leaves, same)
        total += room[k]
      }
      return total
    }
    var total = fill { _, _ -> 1.0 }
    if (span / total < MIN_PITCH) total = fill { leaves, _ -> if (leaves) 0.5 else 1.0 }
    if (span / total < MIN_PITCH) total = fill { _, same -> if (same) 0.0 else 1.0 }
    if (total == 0.0) return 0.0
    val pitch = min(PORT_PITCH, span / total)
    for (k in 1 until ids.size) room[k] *= pitch
    return total * pitch
  }

  fun spread(g: LayeredGraph, nodes: List<LNode>, EFK: IntArray, ETK: IntArray) {
    val real = g.real
    val W = g.W
    val EFD = g.EFD
    val ETD = g.ETD
    for (v in 0 until real) {
      val span = min(nodes[v].span, W[v])
      if (span <= 0.0 || nodes[v].kind != Kind.Node) continue
      for (side in 0 until 2) {
        val ids = ArrayList<Int>()
        val room = ArrayList<Double>()
        val total = sideEnds(g, v, side, span, if (side == 0) ETK else EFK, ids, room)
        if (total == 0.0) continue
        val dx = if (side == 0) ETD else EFD
        var at = -total / 2.0
        for (k in ids.indices) {
          at += room[k]
          dx[ids[k]] = at
        }
      }
    }
  }

  private fun follow(g: LayeredGraph, empty: BooleanArray?, eStart: Int, side: Int): Int {
    if (empty == null) return eStart
    var e = eStart
    val KIND = g.KIND
    val RANK = g.RANK
    val EF = g.EF
    val ET = g.ET
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    for (hops in 0 until 100000) {
      val u = if (side == 0) EF[e] else ET[e]
      if (KIND[u] != Kind.Dummy || !empty[RANK[u]]) break
      e = if (side == 0) predE[predStart[u]] else succE[succStart[u]]
    }
    return e
  }

  fun alignPorts(g: LayeredGraph, xs: DoubleArray, empty: BooleanArray?) {
    val maxRank = g.maxRank
    val KIND = g.KIND
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order

    val pairs = arrayOf(0 to Kind.StartPort, maxRank to Kind.EndPort)
    for ((r, kind) in pairs) {
      val s = layerStart[r]
      val end = layerStart[r + 1]
      val to = ArrayList<Double>()
      val start = kind == Kind.StartPort
      for (i in s until end) {
        val v = order[i]
        val deg = if (start) succStart[v + 1] - succStart[v] else predStart[v + 1] - predStart[v]
        if (KIND[v] != kind || deg != 1) break
        val e = follow(g, empty, if (start) succE[succStart[v]] else predE[predStart[v]], if (start) 1 else 0)
        val at = if (start) xs[ET[e]] + ETD[e] else xs[EF[e]] + EFD[e]
        if (to.isNotEmpty() && at < to[to.size - 1] + TWIN) break
        to.add(at)
      }
      if (to.isEmpty() || to.size != end - s) continue
      for (i in s until end) xs[order[i]] = to[i - s]
    }
  }

  fun freeEnds(g: LayeredGraph, EFK: IntArray, ETK: IntArray): Pair<IntArray, IntArray> {
    val free0 = IntArray(g.n)
    val free1 = IntArray(g.n)
    for (e in g.EF.indices) {
      if (ETK[e] != EndKind.Held) free0[g.ET[e]]++
      if (EFK[e] != EndKind.Held) free1[g.EF[e]]++
    }
    return free0 to free1
  }

  fun alignLabels(
    g: LayeredGraph,
    nodes: List<LNode>,
    xs: DoubleArray,
    free: Pair<IntArray, IntArray>,
    opt: LayeredOptions,
    empty: BooleanArray?,
  ) {
    val sep = opt.edgeSep
    val n = g.n
    val real = g.real
    val maxRank = g.maxRank
    val KIND = g.KIND
    val RANK = g.RANK
    val W = g.W
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order
    val pos = g.pos
    val freeArr = arrayOf(free.first, free.second)

    fun placed(v: Int): Boolean =
      KIND[v] == Kind.Label || (KIND[v] == Kind.Dummy && !(empty != null && empty[RANK[v]]))

    fun end(e: Int, side: Int): Pair<Double, Int> {
      val u = if (side == 0) EF[e] else ET[e]
      val x = if (side == 0) xs[u] + EFD[e] else xs[u] + ETD[e]
      val count = if (u < real && nodes[u].kind == Kind.Node) freeArr[1 - side][u] else 0
      return x to count
    }

    fun room(v: Int): Pair<Double, Double> {
      val s = layerStart[RANK[v]]
      val i = s + pos[v]
      fun clear(other: Int): Double =
        W[other] / 2.0 + W[v] / 2.0 + when {
          KIND[other] == Kind.Node -> opt.nodeSep / 2.0 + sep / 2.0
          KIND[other] == KIND[v] -> sep
          else -> sep / 2.0
        }
      val lo = if (i > s) xs[order[i - 1]] + clear(order[i - 1]) else Double.NEGATIVE_INFINITY
      val hi = if (i + 1 < layerStart[RANK[v] + 1]) xs[order[i + 1]] - clear(order[i + 1]) else Double.POSITIVE_INFINITY
      return lo to hi
    }

    fun choose(x: Double, up: Pair<Double, Int>, down: Pair<Double, Int>, lo: Double, hi: Double): Double {
      val upFirst = if (up.second != down.second) up.second < down.second else abs(up.first - x) <= abs(down.first - x)
      val c0 = if (upFirst) up.first else down.first
      val c1 = if (upFirst) down.first else up.first
      if (c0 >= lo && c0 <= hi) return c0
      if (c1 >= lo && c1 <= hi) return c1
      return max(lo, min(hi, c0))
    }

    val done = BooleanArray(n)
    val chain = ArrayList<Int>()
    for (r in 1 until maxRank) {
      for (i in layerStart[r] until layerStart[r + 1]) {
        val v0 = order[i]
        if (!placed(v0) || done[v0]) continue
        var top = v0
        while (isDummy(KIND[EF[predE[predStart[top]]]])) top = EF[predE[predStart[top]]]
        var bottom = top
        var lo = Double.NEGATIVE_INFINITY
        var hi = Double.POSITIVE_INFINITY
        chain.clear()
        var d = top
        while (isDummy(KIND[d])) {
          bottom = d
          if (placed(d)) {
            done[d] = true
            chain.add(d)
            val (least, most) = room(d)
            if (least > lo) lo = least
            if (most < hi) hi = most
          }
          d = ET[succE[succStart[d]]]
        }
        if (lo <= hi) {
          val x = choose(xs[chain[0]], end(predE[predStart[top]], 0), end(succE[succStart[bottom]], 1), lo, hi)
          for (item in chain) xs[item] = x
          continue
        }
        for (item in chain) {
          val (least, most) = room(item)
          if (least > most) continue
          xs[item] = choose(
            xs[item],
            end(follow(g, empty, predE[predStart[item]], 0), 0),
            end(follow(g, empty, succE[succStart[item]], 1), 1),
            least,
            most,
          )
        }
      }
    }
  }

  private class SideRun(
    val v: Int,
    val side: Int,
    val span: Double,
    val ids: List<Int>,
    val room: List<Double>,
    val all: List<Int>,
  )

  fun settle(
    g: LayeredGraph,
    nodes: List<LNode>,
    xs: DoubleArray,
    EFK: IntArray,
    ETK: IntArray,
    free: Pair<IntArray, IntArray>,
    empty: BooleanArray?,
  ) {
    val real = g.real
    val W = g.W
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val pos = g.pos
    val freeArr = arrayOf(free.first, free.second)

    fun wanted(eStart: Int, side: Int, v: Int, span: Double, again: Boolean): Double {
      if (freeArr[side][v] < 2) return 0.0
      val e = follow(g, empty, eStart, side)
      val u = if (side == 0) EF[e] else ET[e]
      val point = if (side == 0) xs[u] + EFD[e] else xs[u] + ETD[e]
      if (again && abs(point - xs[v]) <= span / 2.0 + IN_LINE) {
        return max(-span / 2.0, min(span / 2.0, point - xs[v]))
      }
      var middle = point
      var width = 0.0
      if (u < real && nodes[u].kind == Kind.Node && (if (side == 0) EFK else ETK)[e] != EndKind.Held && freeArr[1 - side][u] >= 2) {
        width = max(0.0, min(nodes[u].span, W[u]))
        if (width > 0.0) middle = xs[u]
      }
      val lo = max(xs[v] - span / 2.0, middle - width / 2.0)
      val hi = min(xs[v] + span / 2.0, middle + width / 2.0)
      if (lo > hi + IN_LINE) {
        val lean = max(0.0, span / 2.0 - LEAN_CLEAR)
        return max(-lean, min(lean, point - xs[v]))
      }
      val place = (xs[v] * width + middle * span) / (width + span)
      return max(lo, min(hi, place)) - xs[v]
    }

    val sides = ArrayList<SideRun>()
    for (v in 0 until real) {
      val span = min(nodes[v].span, W[v])
      if (span <= 0.0 || nodes[v].kind != Kind.Node) continue
      for (side in 0 until 2) {
        val other = if (side == 0) EF else ET
        val start = if (side == 0) predStart else succStart
        val list = if (side == 0) predE else succE
        val ids = ArrayList<Int>()
        val room = ArrayList<Double>()
        sideEnds(g, v, side, span, if (side == 0) ETK else EFK, ids, room)
        if (ids.isEmpty()) continue
        if (ids.size == 1) {
          if (room.isEmpty()) room.add(0.0) else room[0] = 0.0
        }
        val all = ArrayList<Int>(start[v + 1] - start[v])
        for (k in start[v] until start[v + 1]) all.add(list[k])
        all.sortWith { a, b ->
          val d = pos[other[a]] - pos[other[b]]
          if (d != 0) d else a - b
        }
        sides.add(SideRun(v, side, span, ids, room, all))
      }
    }

    var pass = 0
    var moved = true
    while (moved && pass < 6) {
      moved = false
      for (sr in sides) {
        val kinds = if (sr.side == 0) ETK else EFK
        val dx = if (sr.side == 0) ETD else EFD
        var k = 0
        var lo = -sr.span / 2.0
        for (i in 0..sr.all.size) {
          val held = i < sr.all.size && kinds[sr.all[i]] == EndKind.Held
          if (i < sr.all.size && !held) continue
          var size = 0
          var jIdx = i - 1
          while (jIdx >= 0 && kinds[sr.all[jIdx]] != EndKind.Held) {
            size++
            jIdx--
          }
          val hi = if (held) dx[sr.all[i]] - PORT_PITCH else sr.span / 2.0
          if (size > 0) {
            val sum = ArrayList<Double>()
            val count = ArrayList<Int>()
            var before = 0.0
            for (j in 0 until size) {
              if (j > 0) before += sr.room[k + j]
              sum.add(wanted(sr.ids[k + j], sr.side, sr.v, sr.span, pass > 0) - before)
              count.add(1)
              var together = j > 0 && sr.room[k + j] == 0.0
              while (sum.size > 1 && (together || sum[sum.size - 2] / count[count.size - 2] > sum[sum.size - 1] / count[count.size - 1])) {
                together = false
                val top = sum.removeAt(sum.size - 1)
                val pooled = count.removeAt(count.size - 1)
                sum[sum.size - 1] += top
                count[count.size - 1] += pooled
              }
            }
            val total = before
            var j = 0
            before = 0.0
            for (b in sum.indices) {
              val level = if (hi - total < lo) {
                (lo + hi - total) / 2.0
              } else {
                max(lo, min(hi - total, sum[b] / count[b]))
              }
              for (c in 0 until count[b]) {
                if (j > 0) before += sr.room[k + j]
                if (abs(dx[sr.ids[k + j]] - level - before) > 0.01) moved = true
                dx[sr.ids[k + j]] = level + before
                j++
              }
            }
            k += size
          }
          if (held) lo = dx[sr.all[i]] + PORT_PITCH
        }
      }
      pass++
    }
  }

  fun snap(g: LayeredGraph, xs: DoubleArray, empty: BooleanArray?, opt: LayeredOptions) {
    val n = g.n
    val KIND = g.KIND
    val RANK = g.RANK
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val layerStart = g.layerStart
    val order = g.order
    val pos = g.pos

    fun passed(u: Int): Boolean = empty != null && KIND[u] == Kind.Dummy && empty[RANK[u]]
    val a = ArrayList<Int>()
    val b = ArrayList<Int>()
    val da = ArrayList<Double>()
    val db = ArrayList<Double>()
    for (e in EF.indices) {
      if (passed(EF[e])) continue
      val f = follow(g, empty, e, 1)
      a.add(EF[e])
      b.add(ET[f])
      da.add(EFD[e])
      db.add(ETD[f])
    }
    fun off(k: Int): Double = xs[b[k]] + db[k] - xs[a[k]] - da[k]

    val block = IntArray(n) { it }
    val members = Array(n) { i -> mutableListOf(i) }
    fun join(x: Int, y: Int) {
      var keep = block[x]
      var drop = block[y]
      if (keep == drop) return
      if (members[keep].size < members[drop].size) {
        val tmp = keep
        keep = drop
        drop = tmp
      }
      for (v in members[drop]) {
        block[v] = keep
        members[keep].add(v)
      }
      members[drop].clear()
    }

    val near = ArrayList<Int>()
    for (k in a.indices) {
      val d = abs(off(k))
      if (d < 0.01) join(a[k], b[k])
      else if (d <= BEND_SNAP) near.add(k)
    }
    if (near.isEmpty()) return
    near.sortWith { x, y ->
      val cmp = jsCmp(abs(off(x)) - abs(off(y)))
      if (cmp != 0) cmp else x - y
    }

    fun gap(v: Int): Double = halfRoom(g, opt, v)
    fun free(id: Int, shift: Double): Boolean {
      for (v in members[id]) {
        val s = layerStart[RANK[v]]
        val end = layerStart[RANK[v] + 1]
        val i = s + pos[v]
        if (i > s && block[order[i - 1]] != id && xs[v] + shift - xs[order[i - 1]] < gap(v) + gap(order[i - 1]) - 0.01) return false
        if (i + 1 < end && block[order[i + 1]] != id && xs[order[i + 1]] - xs[v] - shift < gap(v) + gap(order[i + 1]) - 0.01) return false
      }
      return true
    }

    for (k in near) {
      val d = off(k)
      if (abs(d) < 0.01) {
        join(a[k], b[k])
        continue
      }
      if (abs(d) > BEND_SNAP || block[a[k]] == block[b[k]]) continue
      val upper = block[a[k]]
      val lower = block[b[k]]
      val first = if (members[upper].size <= members[lower].size) upper else lower
      val second = if (first == upper) lower else upper
      for (id in intArrayOf(first, second)) {
        val shift = if (id == upper) d else -d
        if (abs(d) > SNAP && !members[id].all { KIND[it] == Kind.Dummy }) continue
        if (!free(id, shift)) continue
        for (v in members[id]) xs[v] += shift
        join(a[k], b[k])
        break
      }
    }
  }

  fun emptyRanks(g: LayeredGraph): BooleanArray? {
    val maxRank = g.maxRank
    val KIND = g.KIND
    val layerStart = g.layerStart
    val order = g.order
    val empty = BooleanArray(maxRank + 1)
    var any = false
    for (r in 1 until maxRank) {
      var only = layerStart[r + 1] > layerStart[r]
      var i = layerStart[r]
      while (only && i < layerStart[r + 1]) {
        if (KIND[order[i]] != Kind.Dummy) only = false
        i++
      }
      if (only) {
        empty[r] = true
        any = true
      }
    }
    return if (any) empty else null
  }

  fun assignTracks(
    pieces: Pieces,
    trackCount: IntArray,
    curved: Boolean,
    room: DoubleArray,
    tall: DoubleArray,
  ) {
    val from = pieces.from
    val to = pieces.to
    val rank = pieces.rank
    val track = pieces.track
    val levels = pieces.levels
    val wide = pieces.wide
    val total = from.size
    val byRank = LinkedHashMap<Int, MutableList<Int>>()
    for (k in 0 until total) {
      track.add(-1)
      levels.add(0)
      if (abs(from[k] - to[k]) < IN_LINE) continue
      byRank.getOrPut(rank[k]) { ArrayList() }.add(k)
    }
    if (byRank.isEmpty()) return

    val LO = DoubleArray(total) { k -> min(from[k], to[k]) }
    val HI = DoubleArray(total) { k -> max(from[k], to[k]) }
    fun within(x: Double, k: Int): Int = if (x >= LO[k] - IN_LINE && x <= HI[k] + IN_LINE) 1 else 0
    fun mates(a: Int, b: Int): Boolean = abs(from[a] - from[b]) < IN_LINE || abs(to[a] - to[b]) < IN_LINE
    fun overlap(a: Int, b: Int): Boolean = LO[a] < HI[b] - IN_LINE && LO[b] < HI[a] - IN_LINE
    fun clash(a: Int, b: Int): Boolean = overlap(a, b) && !mates(a, b)
    fun meet(a: Int, b: Int): Boolean =
      overlap(a, b) || within(to[a], b) + within(from[b], a) + within(to[b], a) + within(from[a], b) > 0
    fun crossings(a: Int, b: Int): Int = within(to[a], b) + within(from[b], a)

    fun nearPairs(list: List<Int>): List<Int> {
      val byLo = MutableList(list.size) { it }
      byLo.sortWith { a, b -> jsCmp(LO[list[a]] - LO[list[b]]) }
      val pairs = ArrayList<Int>()
      for (x in byLo.indices) {
        val i = byLo[x]
        val reach = HI[list[i]] + 4.0 * IN_LINE
        var y = x + 1
        while (y < byLo.size && LO[list[byLo[y]]] <= reach) {
          val j = byLo[y]
          pairs.add(min(i, j))
          pairs.add(max(i, j))
          y++
        }
      }
      return pairs
    }

    fun lay(list: MutableList<Int>): Int {
      list.sortWith { a, b ->
        var cmp = jsCmp((HI[b] - LO[b]) - (HI[a] - LO[a]))
        if (cmp == 0) cmp = jsCmp(LO[a] - LO[b])
        if (cmp == 0) cmp = a - b
        cmp
      }
      val count = list.size
      val above = ArrayList<MutableList<Int>>()
      val group = IntArray(count) { it }
      fun find(start: Int): Int {
        var i = start
        while (group[i] != i) {
          group[i] = group[group[i]]
          i = group[i]
        }
        return i
      }
      val weighed = count <= MAX_WEIGHED
      val pairs = if (weighed) nearPairs(list) else emptyList()
      val clashes = if (weighed) Array(count) { ArrayList<Int>() } else emptyArray()
      var pIdx = 0
      while (pIdx < pairs.size) {
        val i = pairs[pIdx]
        val j = pairs[pIdx + 1]
        if (clash(list[i], list[j])) {
          clashes[i].add(j)
          clashes[j].add(i)
        }
        pIdx += 2
      }
      var sequence: List<Int> = List(count) { it }
      if (weighed) {
        val waiting = IntArray(count)
        val after = Array(count) { ArrayList<Int>() }
        for (i in 0 until count) above.add(ArrayList())
        var p = 0
        while (p < pairs.size) {
          val i = pairs[p]
          val j = pairs[p + 1]
          val a = list[i]
          val b = list[j]
          if (meet(a, b)) {
            group[find(i)] = find(j)
            val ab = crossings(a, b)
            val ba = crossings(b, a)
            if (ab != ba) {
              val first = if (ab < ba) i else j
              val second = if (ab < ba) j else i
              above[second].add(first)
              after[first].add(second)
              waiting[second]++
            }
          }
          p += 2
        }
        val placed = BooleanArray(count)
        val seq = ArrayList<Int>(count)
        for (done in 0 until count) {
          var pick = -1
          for (i in 0 until count) {
            if (placed[i]) continue
            if (pick < 0 || waiting[i] < waiting[pick]) pick = i
            if (waiting[i] == 0) break
          }
          placed[pick] = true
          seq.add(pick)
          for (j in after[pick]) waiting[j]--
        }
        sequence = seq
      }

      val taken = HashSet<Int>()
      val onTrack = ArrayList<MutableList<Int>>()
      var rows = 0
      for (at in sequence) {
        val k = list[at]
        var t = 0
        if (at < above.size) {
          for (i in above[at]) {
            if (track[list[i]] >= t) t = track[list[i]] + 1
          }
        }
        if (weighed) {
          taken.clear()
          for (i in clashes[at]) taken.add(track[list[i]])
          while (t in taken) t++
        } else {
          while (t < onTrack.size && onTrack[t].any { other -> clash(k, other) }) t++
          while (onTrack.size <= t) onTrack.add(ArrayList())
          onTrack[t].add(k)
        }
        track[k] = t
        if (t >= rows) rows = t + 1
      }

      val first = IntArray(count) { rows }
      val last = IntArray(count) { -1 }
      for (i in 0 until count) {
        val root = find(i)
        first[root] = min(first[root], track[list[i]])
        last[root] = max(last[root], track[list[i]])
      }
      for (i in 0 until count) {
        val root = find(i)
        levels[list[i]] = last[root] - first[root] + 1
        if (curved) track[list[i]] -= first[root]
      }
      return rows
    }

    val lineA = DoubleArray(2 * SAMPLES + 2)
    val lineB = DoubleArray(2 * SAMPLES + 2)
    fun sample(k: Int, h: Double, out: DoubleArray) {
      val c = ease(to[k] - from[k], h)
      for (i in 0..SAMPLES) {
        val t = i.toDouble() / SAMPLES
        val u = 1.0 - t
        out[2 * i] = from[k] + (to[k] - from[k]) * t * t * (3.0 - 2.0 * t)
        out[2 * i + 1] = h * (3.0 * c * t * u * u + 3.0 * (1.0 - c) * t * t * u + t * t * t)
      }
    }

    fun reaches(points: DoubleArray, line: DoubleArray, limit: Double): Boolean {
      val bound = limit * limit * (1.0 + 1e-9)
      for (i in 0..SAMPLES) {
        val px = points[2 * i]
        val py = points[2 * i + 1]
        for (j in 0 until SAMPLES) {
          val dx = line[2 * j + 2] - line[2 * j]
          val dy = line[2 * j + 3] - line[2 * j + 1]
          val denom = dx * dx + dy * dy
          val t = max(0.0, min(1.0, ((px - line[2 * j]) * dx + (py - line[2 * j + 1]) * dy) / (if (denom == 0.0) 1.0 else denom)))
          val ex = px - line[2 * j] - t * dx
          val ey = py - line[2 * j + 1] - t * dy
          if (ex * ex + ey * ey < bound && hypot(ex, ey) < limit) return true
        }
      }
      return false
    }

    fun near(a: Int, b: Int, height: Double, limit: Double): Boolean {
      val h = max(height / 2.0, height - 2.0 * LEVEL_LEAD)
      sample(a, h, lineA)
      sample(b, h, lineB)
      return reaches(lineA, lineB, limit) || reaches(lineB, lineA, limit)
    }

    for ((r, all) in byRank) {
      if (!curved) {
        trackCount[r] = lay(all)
        continue
      }
      if (all.size > MAX_WEIGHED) continue
      val far = all.filter { wide[it] == 1 }.toMutableList()
      lay(far)
      val level = HashSet<Int>()
      for (k in far) if (levels[k] > 1) level.add(k)
      val pairs = nearPairs(all)
      var p = 0
      while (p < pairs.size) {
        val a = all[pairs[p]]
        val b = all[pairs[p + 1]]
        p += 2
        if ((a in level && b in level) || !clash(a, b) || (from[a] < to[a]) != (from[b] < to[b])) continue
        if (near(a, b, room[r], if (wide[a] == 1 || wide[b] == 1) LEVEL_CLEAR else LEVEL_TOUCH)) {
          level.add(a)
          level.add(b)
        }
      }
      for (k in far) {
        track[k] = -1
        levels[k] = 0
      }
      if (level.isEmpty()) continue
      var crossing = 0
      var alongside = 0
      val beside = HashSet<Int>()
      p = 0
      while (p < pairs.size) {
        val a = all[pairs[p]]
        val b = all[pairs[p + 1]]
        p += 2
        if (a in level && b in level) {
          if (!overlap(a, b)) continue
          if ((from[a] < to[a]) != (from[b] < to[b])) crossing++
          else if (!mates(a, b)) alongside++
        } else if ((a in level || b in level) && meet(a, b)) {
          beside.add(a)
          beside.add(b)
        }
      }
      if (crossing > alongside) {
        for (k in all) {
          val cand = (HI[k] - LO[k]) * CROSSED_SLOPE
          if (cand > tall[r]) tall[r] = cand
        }
        continue
      }
      val members = all.filter { it in level || (wide[it] != 1 && it in beside) }.toMutableList()
      lay(members)
      var most = 0
      for (k in members) if (levels[k] > most) most = levels[k]
      trackCount[r] = most
    }
  }

  fun straighten(
    g: LayeredGraph,
    xs: DoubleArray,
    empty: BooleanArray,
    firstDummy: IntArray,
    span: IntArray,
    sep: Double,
    onLine: BooleanArray,
  ) {
    val maxRank = g.maxRank
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order
    val want = DoubleArray(xs.size)
    val from = DoubleArray(xs.size)
    val to = DoubleArray(xs.size)

    for (ei in firstDummy.indices) {
      val d0 = firstDummy[ei]
      if (d0 < 0) continue
      val end = d0 + span[ei] - 1
      val base = g.RANK[d0]
      var d = d0
      while (d < end) {
        if (!empty[base + d - d0]) {
          d++
          continue
        }
        var last = d
        while (last + 1 < end && empty[base + last + 1 - d0]) last++
        val above = predE[predStart[d]]
        val below = succE[succStart[last]]
        val x0 = xs[EF[above]] + EFD[above]
        val x1 = xs[ET[below]] + ETD[below]
        val steps = last - d + 2
        for (k in d..last) {
          want[k] = x0 + ((x1 - x0) * (k - d + 1)) / steps
          from[k] = x0
          to[k] = x1
        }
        d = last + 1
      }
    }

    val twins = ArrayList<Int>()
    for (r in 1 until maxRank) {
      if (!empty[r]) continue
      val s = layerStart[r]
      val end = layerStart[r + 1]
      val row = MutableList(end - s) { idx -> order[s + idx] }
      row.sortWith { a, b ->
        var cmp = jsCmp(from[a] - from[b])
        if (cmp == 0) cmp = jsCmp(to[a] - to[b])
        if (cmp == 0) cmp = a - b
        cmp
      }
      var i = 0
      while (i < row.size) {
        twins.clear()
        var j = i
        while (j < row.size && abs(from[row[j]] - from[row[i]]) < TWIN && abs(to[row[j]] - to[row[i]]) < TWIN) {
          twins.add(row[j])
          j++
        }
        twins.sortWith { a, b -> g.pos[a] - g.pos[b] }
        for (k in twins.indices) {
          val d = twins[k]
          xs[d] = want[d] + (k - (twins.size - 1) / 2.0) * sep
          if (twins.size == 1 || sep == 0.0) onLine[d] = true
        }
        i = j
      }
    }
  }

  fun pastLabels(
    g: LayeredGraph,
    xs: DoubleArray,
    firstDummy: IntArray,
    span: IntArray,
    clear: Double,
    onLine: BooleanArray,
  ) {
    val maxRank = g.maxRank
    val W = g.W
    val KIND = g.KIND
    val RANK = g.RANK
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order
    val labelled = BooleanArray(maxRank + 1)
    var any = false
    for (r in 1 until maxRank) {
      var labels = false
      var others = false
      for (i in layerStart[r] until layerStart[r + 1]) {
        val kind = KIND[order[i]]
        if (kind == Kind.Label) labels = true
        else if (kind != Kind.Dummy) others = true
      }
      if (labels && !others) {
        labelled[r] = true
        any = true
      }
    }
    if (!any) return

    for (ei in firstDummy.indices) {
      val d0 = firstDummy[ei]
      if (d0 < 0) continue
      val end = d0 + span[ei] - 1
      for (d in d0 until end) {
        if (KIND[d] != Kind.Dummy || !labelled[RANK[d]]) continue
        var first = d
        var last = d
        while (first > d0 && onLine[first - 1]) first--
        while (last + 1 < end && onLine[last + 1]) last++
        val above = predE[predStart[first]]
        val below = succE[succStart[last]]
        val from = xs[EF[above]] + EFD[above]
        val to = xs[ET[below]] + ETD[below]
        val lo = min(from, to) - clear
        val hi = max(from, to) + clear
        var free = true
        val r = RANK[d]
        var i = layerStart[r]
        while (free && i < layerStart[r + 1]) {
          val label = order[i]
          if (KIND[label] == Kind.Label && xs[label] + W[label] / 2.0 > lo && xs[label] - W[label] / 2.0 < hi) {
            free = false
          }
          i++
        }
        if (!free) continue
        onLine[d] = true
        val steps = last - first + 2
        for (k in first..last) xs[k] = from + ((to - from) * (k - first + 1)) / steps
      }
    }
  }

  fun reduceCrossings(g: LayeredGraph, nodes: List<LNode>): Pair<Int, Int> {
    val n = g.n
    val real = g.real
    val maxRank = g.maxRank
    val W = g.W
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order
    val pos = g.pos
    val offsets = g.offsets
    val fixed = g.fixed
    val GRP = g.GRP
    val groupParent = g.groupParent

    var widest = 0
    for (r in 0..maxRank) widest = max(widest, layerStart[r + 1] - layerStart[r])
    if (widest < 2) return 0 to 0

    val place = if (offsets) IntArray(EF.size) else null
    val placeIn = IntArray(if (place != null) EF.size else 0)
    val places = IntArray(if (place != null) n else 0)
    val leaving = if (place != null) succE.copyOf() else succE
    val mixed = BooleanArray(if (place != null) n else 0)

    if (place != null) {
      val arriving = predE.copyOf()
      fun byOffset(list: IntArray, from: Int, to: Int, dx: DoubleArray): Boolean {
        for (k in from + 1 until to) {
          if (dx[list[k]] == dx[list[from]]) continue
          sortIntSlice(list, from, to) { a, b -> jsCmp(dx[a] - dx[b]) }
          return true
        }
        return false
      }
      for (v in 0 until n) {
        places[v] = 1
        if (byOffset(arriving, predStart[v], predStart[v + 1], ETD)) {
          for (k in predStart[v] + 1 until predStart[v + 1]) {
            if (ETD[arriving[k]] != ETD[arriving[k - 1]]) places[v]++
            placeIn[arriving[k]] = places[v] - 1
          }
        }
        if (byOffset(leaving, succStart[v], succStart[v + 1], EFD)) mixed[v] = true
      }
    }

    var size = 1
    val targetLimit = if (place != null) widest + EF.size else widest
    while (size < targetLimit) size = size shl 1
    val tree = IntArray(2 * size)
    val targets = IntArray(EF.size)

    fun count(): Int {
      var total = 0
      for (r in 0 until maxRank) {
        var southLen = layerStart[r + 2] - layerStart[r + 1]
        if (place != null) {
          var next = 0
          for (i in layerStart[r + 1] until layerStart[r + 2]) {
            val v = order[i]
            for (k in predStart[v] until predStart[v + 1]) {
              place[predE[k]] = next + placeIn[predE[k]]
            }
            next += places[v]
          }
          southLen = next
        }
        if (southLen < 2) continue
        var t = 0
        for (i in layerStart[r] until layerStart[r + 1]) {
          val v = order[i]
          val from = succStart[v]
          val to = succStart[v + 1]
          val t0 = t
          for (k in from until to) {
            targets[t++] = if (place != null) place[leaving[k]] else pos[ET[succE[k]]]
          }
          val d = t - t0
          if (d < 2) continue
          if (place != null && mixed[v]) {
            for (a in t0 + 1 until t) {
              val item = targets[a]
              val dx = EFD[leaving[from + a - t0]]
              var b = a - 1
              while (b >= t0 && EFD[leaving[from + b - t0]] == dx && targets[b] > item) {
                targets[b + 1] = targets[b]
                b--
              }
              targets[b + 1] = item
            }
          } else if (d <= 12) {
            for (a in t0 + 1 until t) {
              val item = targets[a]
              var b = a - 1
              while (b >= t0 && targets[b] > item) {
                targets[b + 1] = targets[b]
                b--
              }
              targets[b + 1] = item
            }
          } else {
            targets.sort(t0, t)
          }
        }
        if (t < 2) continue
        var leaves = 1
        while (leaves < southLen) leaves = leaves shl 1
        tree.fill(0, 0, 2 * leaves)
        for (k in 0 until t) {
          var i = targets[k] + leaves
          tree[i]++
          while (i > 1) {
            if ((i and 1) == 0) total += tree[i + 1]
            i = i shr 1
            tree[i]++
          }
        }
      }
      return total
    }

    val declared = count()
    val bary = DoubleArray(n)
    val moving = IntArray(widest)
    val spare = IntArray(widest)

    val groups = groupParent?.size ?: 0
    val depth = IntArray(groups)
    for (gr in 0 until groups) {
      var p = gr
      while (p >= 0) {
        depth[gr]++
        p = groupParent!![p]
      }
    }
    val groupSum = DoubleArray(groups)
    val groupCount = IntArray(groups)
    val groupFirst = IntArray(groups)

    fun arrange(r: Int, key: DoubleArray) {
      val gp = groupParent!!
      val grp = GRP!!
      val s = layerStart[r]
      val e = layerStart[r + 1]
      for (i in s until e) {
        var gr = grp[order[i]]
        while (gr >= 0) {
          groupSum[gr] = 0.0
          groupCount[gr] = 0
          gr = gp[gr]
        }
      }
      for (i in s until e) {
        val v = order[i]
        var gr = grp[v]
        while (gr >= 0) {
          if (groupCount[gr] == 0) groupFirst[gr] = i
          groupSum[gr] += key[v]
          groupCount[gr]++
          gr = gp[gr]
        }
      }
      fun value(item: Int): Double =
        if (item >= n) groupSum[item - n] / groupCount[item - n] else key[item]
      fun first(item: Int): Int =
        if (item >= n) groupFirst[item - n] else s + pos[item]
      fun compare(a: Int, b: Int): Int {
        var ia = a
        var ib = b
        var ca = grp[a]
        var cb = grp[b]
        var da = if (ca < 0) 0 else depth[ca]
        var db = if (cb < 0) 0 else depth[cb]
        while (da > db) {
          ia = n + ca
          ca = gp[ca]
          da--
        }
        while (db > da) {
          ib = n + cb
          cb = gp[cb]
          db--
        }
        while (ca != cb) {
          ia = n + ca
          ca = gp[ca]
          ib = n + cb
          cb = gp[cb]
        }
        val d = jsCmp(value(ia) - value(ib))
        return if (d != 0) d else first(ia) - first(ib)
      }
      sortIntSlice(order, s, e, ::compare)
      for (i in s until e) pos[order[i]] = i - s
    }

    if (GRP != null) {
      val at = DoubleArray(n)
      for (r in 0..maxRank) {
        for (i in layerStart[r] until layerStart[r + 1]) at[order[i]] = (i - layerStart[r]).toDouble()
        arrange(r, at)
      }
    }

    var best = if (GRP != null) count() else declared
    if (best == 0) return 0 to declared
    val bestOrder = order.copyOf()
    val start = min(best, declared)

    fun sweep(down: Boolean, biasRight: Boolean) {
      val sArr = if (down) predStart else succStart
      val list = if (down) predE else succE
      val other = if (down) EF else ET
      val otherDx = if (down) EFD else ETD
      for (step in 1..maxRank) {
        val r = if (down) step else maxRank - step
        if (fixed[r]) continue
        val s = layerStart[r]
        val e = layerStart[r + 1]
        var movable = 0
        for (i in s until e) {
          val v = order[i]
          val pin = if (v < real) nodes[v].pin else 0
          if (pin != 0) {
            bary[v] = pin * 1e9
            moving[movable++] = v
            continue
          }
          val from = sArr[v]
          val to = sArr[v + 1]
          if (from == to) {
            if (GRP != null) {
              val across = if (down) layerStart[r] - layerStart[r - 1] else layerStart[r + 2] - layerStart[r + 1]
              bary[v] = ((i - s).toDouble() * across) / (e - s)
              continue
            }
            bary[v] = -1.0
            continue
          }
          var sum = 0.0
          for (k in from until to) {
            val u = other[list[k]]
            sum += pos[u]
            if (offsets && W[u] > 0.0) sum += otherDx[list[k]] / W[u]
          }
          bary[v] = sum / (to - from)
          moving[movable++] = v
        }
        if (GRP != null) {
          arrange(r, bary)
          continue
        }
        if (movable < 2) continue
        sortByBary(moving, movable, bary, pos, biasRight, spare)
        var k = 0
        for (i in s until e) {
          if (bary[order[i]] != -1.0) order[i] = moving[k++]
        }
        for (i in s until e) pos[order[i]] = i - s
      }
    }

    fun outOfOrder(): Int {
      var total = 0
      for (r in 0..maxRank) {
        for (i in layerStart[r] until layerStart[r + 1]) {
          if (order[i] >= real) continue
          for (j in i + 1 until layerStart[r + 1]) {
            if (order[j] < order[i]) total++
          }
        }
      }
      return total
    }

    fun settlePositions() {
      for (r in 0..maxRank) {
        for (i in layerStart[r] until layerStart[r + 1]) pos[order[i]] = i - layerStart[r]
      }
    }

    fun pinOf(v: Int): Int = if (v < real) nodes[v].pin else 0
    fun at(e: Int, up: Boolean): Double {
      val u = if (up) EF[e] else ET[e]
      return if (offsets && W[u] > 0.0) pos[u] + (if (up) EFD[e] else ETD[e]) / W[u] else pos[u].toDouble()
    }
    fun between(a: Int, b: Int): Int {
      var c = 0
      for (k in predStart[a] until predStart[a + 1]) {
        val x = at(predE[k], true)
        for (j in predStart[b] until predStart[b + 1]) if (x > at(predE[j], true)) c++
      }
      for (k in succStart[a] until succStart[a + 1]) {
        val x = at(succE[k], false)
        for (j in succStart[b] until succStart[b + 1]) if (x > at(succE[j], false)) c++
      }
      return c
    }

    fun transpose() {
      for (pass in 0 until 8) {
        var improved = false
        for (r in 0..maxRank) {
          if (fixed[r]) continue
          val s = layerStart[r]
          for (i in s until layerStart[r + 1] - 1) {
            val a = order[i]
            val b = order[i + 1]
            if (pinOf(a) != pinOf(b) || (GRP != null && GRP[a] != GRP[b])) continue
            if (between(b, a) >= between(a, b)) continue
            order[i] = b
            order[i + 1] = a
            pos[b] = i - s
            pos[a] = i + 1 - s
            improved = true
          }
        }
        if (!improved) break
      }
    }

    val initial = order.copyOf()
    val small = n <= 600
    var chosen = bestOrder
    var chosenOut = Int.MAX_VALUE
    val attempts = if (small) 2 else 1
    for (attempt in 0 until attempts) {
      if (attempt > 0) {
        initial.copyInto(order)
        settlePositions()
      }
      var found = start
      val foundOrder = initial.copyOf()
      var i = 0
      var stale = 0
      while (stale < 4 && i < MAX_SWEEPS) {
        sweep((i + attempt) % 2 == 0, i % 4 >= 2)
        val c = count()
        if (c < found) {
          found = c
          order.copyInto(foundOrder)
          stale = 0
          if (c == 0) break
        }
        i++
        stale++
      }
      foundOrder.copyInto(order)
      if (small && found > 0) {
        settlePositions()
        transpose()
        val c = count()
        if (c < found) {
          found = c
          order.copyInto(foundOrder)
        }
      }
      val out = if (small) outOfOrder() else 0
      if (attempt == 0 || found < best || (found == best && out < chosenOut)) {
        best = found
        chosen = foundOrder
        chosenOut = out
      }
    }
    chosen.copyInto(order)
    settlePositions()
    chosen.copyInto(bestOrder)
    if (GRP != null) best = count()
    if (!small) return best to declared
    for (i in 0 until real) if (nodes[i].pin != 0) return best to declared
    if (chosenOut == 0 || fixed[0] || fixed[maxRank]) return best to declared
    for (r in 0..maxRank) {
      var l = layerStart[r]
      var hi = layerStart[r + 1] - 1
      while (l < hi) {
        val t = order[l]
        order[l] = order[hi]
        order[hi] = t
        l++
        hi--
      }
    }
    settlePositions()
    if (count() > best || outOfOrder() >= chosenOut) bestOrder.copyInto(order)
    return best to declared
  }

  fun position(g: LayeredGraph, opt: LayeredOptions): DoubleArray {
    val n = g.n
    val maxRank = g.maxRank
    val W = g.W
    val KIND = g.KIND
    val EF = g.EF
    val ET = g.ET
    val EFD = g.EFD
    val ETD = g.ETD
    val succStart = g.succStart
    val succE = g.succE
    val predStart = g.predStart
    val predE = g.predE
    val layerStart = g.layerStart
    val order = g.order
    val pos = g.pos

    val segments = EF.size
    val gap = DoubleArray(n) { i -> halfRoom(g, opt, i) }

    val key = IntArray(segments)
    for (e in 0 until segments) key[e] = pos[ET[e]]
    for (v in 0 until n) if (succStart[v + 1] - succStart[v] > 1) sortRange(succE, succStart[v], succStart[v + 1], key)
    for (e in 0 until segments) key[e] = pos[EF[e]]
    for (v in 0 until n) if (predStart[v + 1] - predStart[v] > 1) sortRange(predE, predStart[v], predStart[v + 1], key)

    val conflict = BooleanArray(segments)
    for (r in 1..maxRank) {
      val prevLen = layerStart[r] - layerStart[r - 1]
      val s = layerStart[r]
      val end = layerStart[r + 1]
      var k0 = 0
      var scan = s
      for (i in s until end) {
        val v = order[i]
        var inner = -1
        if (isDummy(KIND[v])) {
          val u = EF[predE[predStart[v]]]
          if (isDummy(KIND[u])) inner = u
        }
        val k1 = if (inner >= 0) pos[inner] else prevLen
        if (inner >= 0 || i == end - 1) {
          for (j in scan..i) {
            val w = order[j]
            val wDummy = isDummy(KIND[w])
            for (k in predStart[w] until predStart[w + 1]) {
              val e = predE[k]
              val up = pos[EF[e]]
              if ((up < k0 || k1 < up) && !(wDummy && isDummy(KIND[EF[e]]))) conflict[e] = true
            }
          }
          scan = i + 1
          k0 = k1
        }
      }
    }

    val results = ArrayList<DoubleArray>(4)
    val root = IntArray(n)
    val align = IntArray(n)
    val shift = DoubleArray(n)
    val eFrom = IntArray(n)
    val eTo = IntArray(n)
    val eW = DoubleArray(n)
    val indeg = IntArray(n)
    val outStart = IntArray(n + 1)
    val outE = IntArray(n)
    val fill = IntArray(n)
    val topo = IntArray(n)
    val x = DoubleArray(n)

    for (variant in 0 until 4) {
      val up = variant < 2
      val right = (variant and 1) == 1
      val start = if (up) predStart else succStart
      val list = if (up) predE else succE
      val other = if (up) EF else ET
      val ownDx = if (up) ETD else EFD
      val otherDx = if (up) EFD else ETD
      for (i in 0 until n) {
        root[i] = i
        align[i] = i
        shift[i] = 0.0
        indeg[i] = 0
        outStart[i + 1] = 0
        x[i] = 0.0
      }
      for (step in 0..maxRank) {
        val r = if (up) step else maxRank - step
        val s = layerStart[r]
        val end = layerStart[r + 1]
        val adjacent = if (up) r - 1 else r + 1
        val adjacentLast = if (adjacent in 0..maxRank) layerStart[adjacent + 1] - layerStart[adjacent] - 1 else 0
        var prevIdx = -1
        var i = if (right) end - 1 else s
        while (if (right) i >= s else i < end) {
          val v = order[i]
          val from = start[v]
          val d = start[v + 1] - from
          if (d != 0) {
            val lo = from + ((d - 1) shr 1)
            val hi = from + (d shr 1)
            for (pass in 0 until 2) {
              if (pass == 1 && lo == hi) break
              val e = list[if ((pass == 0) != right) lo else hi]
              val w = other[e]
              val idx = if (right) adjacentLast - pos[w] else pos[w]
              if (align[v] == v && prevIdx < idx && !conflict[e]) {
                align[w] = v
                root[v] = root[w]
                align[v] = root[w]
                shift[v] = shift[w] + otherDx[e] - ownDx[e]
                prevIdx = idx
              }
            }
          }
          if (right) i-- else i++
        }
      }

      var blockEdges = 0
      for (r in 0..maxRank) {
        val s = layerStart[r]
        val end = layerStart[r + 1]
        for (i in s + 1 until end) {
          val a = if (right) order[i] else order[i - 1]
          val b = if (right) order[i - 1] else order[i]
          val sep = gap[a] + gap[b]
          eFrom[blockEdges] = root[a]
          eTo[blockEdges] = root[b]
          eW[blockEdges] = if (right) sep - shift[a] + shift[b] else sep + shift[a] - shift[b]
          indeg[root[b]]++
          outStart[root[a] + 1]++
          blockEdges++
        }
      }
      for (i in 0 until n) outStart[i + 1] += outStart[i]
      for (i in 0 until n) fill[i] = outStart[i]
      for (e in 0 until blockEdges) outE[fill[eFrom[e]]++] = e

      var count = 0
      for (i in 0 until n) if (root[i] == i && indeg[i] == 0) topo[count++] = i
      var q = 0
      while (q < count) {
        val v = topo[q]
        for (k in outStart[v] until outStart[v + 1]) {
          val e = outE[k]
          val w = eTo[e]
          if (x[v] + eW[e] > x[w]) x[w] = x[v] + eW[e]
          if (--indeg[w] == 0) topo[count++] = w
        }
        q++
      }
      for (qi in count - 1 downTo 0) {
        val v = topo[qi]
        var minVal = Double.POSITIVE_INFINITY
        for (k in outStart[v] until outStart[v + 1]) {
          val e = outE[k]
          val cand = x[eTo[e]] - eW[e]
          if (cand < minVal) minVal = cand
        }
        if (minVal != Double.POSITIVE_INFINITY && minVal > x[v]) x[v] = minVal
      }
      val xs = DoubleArray(n) { i -> (if (right) -x[root[i]] else x[root[i]]) + shift[i] }
      results.add(xs)
    }

    var narrowest = 0
    var bestWidth = Double.POSITIVE_INFINITY
    val mins = DoubleArray(4)
    val maxs = DoubleArray(4)
    for (k in 0 until 4) {
      var lo = Double.POSITIVE_INFINITY
      var hi = Double.NEGATIVE_INFINITY
      val xs = results[k]
      for (i in 0 until n) {
        val half = W[i] / 2.0
        if (xs[i] - half < lo) lo = xs[i] - half
        if (xs[i] + half > hi) hi = xs[i] + half
      }
      mins[k] = lo
      maxs[k] = hi
      if (hi - lo < bestWidth) {
        bestWidth = hi - lo
        narrowest = k
      }
    }
    for (k in 0 until 4) {
      val delta = if ((k and 1) == 0) mins[narrowest] - mins[k] else maxs[narrowest] - maxs[k]
      if (delta != 0.0) {
        val xs = results[k]
        for (i in 0 until n) xs[i] += delta
      }
    }

    val out = DoubleArray(n)
    for (i in 0 until n) {
      var a = results[0][i]
      var b = results[1][i]
      var c = results[2][i]
      var d = results[3][i]
      if (a > b) { val t = a; a = b; b = t }
      if (c > d) { val t = c; c = d; d = t }
      if (a > c) { val t = a; a = c; c = t }
      if (b > d) { val t = b; b = d; d = t }
      if (b > c) { val t = b; b = c; c = t }
      out[i] = (b + c) / 2.0
    }
    return out
  }
}
