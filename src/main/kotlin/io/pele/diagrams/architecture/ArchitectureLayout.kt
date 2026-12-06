package io.pele.diagrams.architecture

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class ArchService(
  val id: String,
  val icon: String? = null,
  val iconText: String? = null,
  val title: String? = null,
  override val inGroup: String? = null,
) : ArchNode

internal class ArchJunction(
  val id: String,
  override val inGroup: String? = null,
) : ArchNode

internal sealed interface ArchNode {
  val inGroup: String?
}

internal val ArchNode.nodeId: String
  get() = when (this) {
    is ArchService -> id
    is ArchJunction -> id
  }

internal class ArchGroup(
  val id: String,
  val icon: String? = null,
  val title: String? = null,
  val inGroup: String? = null,
)

internal class ArchEdge(
  val lhsId: String,
  val lhsDir: String,
  val lhsInto: Boolean = false,
  val lhsGroup: Boolean = false,
  val rhsId: String,
  val rhsDir: String,
  val rhsInto: Boolean = false,
  val rhsGroup: Boolean = false,
  val title: String? = null,
)

internal class ArchLayoutHint(
  val direction: String,
  val members: List<String>,
)

internal class ArchGrid(
  val col: IntArray,
  val row: IntArray,
  val groupCol: IntArray,
  val groupRow: IntArray,
  val groupCols: IntArray,
  val groupRows: IntArray,
  val groupParent: IntArray,
  val groupEmpty: BooleanArray,
  val nodeParent: IntArray,
)

internal object ArchitectureLayout {
  private val DX = intArrayOf(-1, 1, 0, 0)
  private val DY = intArrayOf(0, 0, -1, 1)
  private const val SMALL = 64
  private const val OFFSET = 1L shl 25
  private const val SPAN = 1L shl 26

  fun sideIndex(side: String): Int = when (side) {
    "L" -> 0
    "R" -> 1
    "T" -> 2
    else -> 3
  }

  fun placeOnGrid(
    nodes: List<ArchNode>,
    groups: List<ArchGroup>,
    edges: List<ArchEdge>,
    hints: List<ArchLayoutHint>,
  ): ArchGrid {
    val n = nodes.size
    val gCount = groups.size
    val root = gCount
    val nodeIndex = HashMap<String, Int>(n)
    val groupIndex = HashMap<String, Int>(gCount)
    val parent = IntArray(n + gCount) { root }
    val depth = IntArray(gCount + 1)
    val kids = Array(gCount + 1) { ArrayList<Int>() }

    groups.forEachIndexed { g, group ->
      groupIndex[group.id] = g
      val p = group.inGroup?.let { groupIndex[it] }
      if (p != null && p != g) {
        parent[n + g] = p
        depth[g] = depth[p] + 1
      } else {
        depth[g] = 1
      }
    }
    nodes.forEachIndexed { i, node ->
      nodeIndex[node.nodeId] = i
      val p = node.inGroup?.let { groupIndex[it] }
      if (p != null) parent[i] = p
      kids[parent[i]].add(i)
    }
    for (g in 0 until gCount) kids[parent[n + g]].add(n + g)

    val linkA = ArrayList<Int>()
    val linkB = ArrayList<Int>()
    val sideA = ArrayList<Int>()
    val sideB = ArrayList<Int>()
    val itemA = ArrayList<Int>()
    val itemB = ArrayList<Int>()
    val hintLinks = arrayOfNulls<ArrayList<Int>>(n + gCount)
    val edgeLinks = arrayOfNulls<ArrayList<Int>>(n + gCount)

    fun addLink(a: Int, b: Int, sa: Int, sb: Int, lists: Array<ArrayList<Int>?>) {
      if (a == b) return
      var ia = a
      var ib = b
      var ca = parent[a]
      var cb = parent[b]
      while (ca != cb) {
        if (depth[ca] >= depth[cb]) {
          ia = n + ca
          ca = parent[ia]
        } else {
          ib = n + cb
          cb = parent[ib]
        }
      }
      val k = linkA.size
      linkA.add(a)
      linkB.add(b)
      sideA.add(sa)
      sideB.add(sb)
      itemA.add(ia)
      itemB.add(ib)
      (lists[ia] ?: ArrayList<Int>().also { lists[ia] = it }).add(k)
      (lists[ib] ?: ArrayList<Int>().also { lists[ib] = it }).add(k)
    }

    for (hint in hints) {
      val row = hint.direction == "row"
      for (i in 1 until hint.members.size) {
        val a = nodeIndex[hint.members[i - 1]]
        val b = nodeIndex[hint.members[i]]
        if (a != null && b != null) {
          addLink(a, b, if (row) 1 else 3, if (row) 0 else 2, hintLinks)
        }
      }
    }

    for (likeSides in booleanArrayOf(false, true)) {
      for (edge in edges) {
        if ((edge.lhsDir == edge.rhsDir) != likeSides) continue
        val a = nodeIndex[edge.lhsId]
        val b = nodeIndex[edge.rhsId]
        if (a != null && b != null) {
          addLink(a, b, sideIndex(edge.lhsDir), sideIndex(edge.rhsDir), edgeLinks)
        }
      }
    }

    val x = IntArray(n + gCount)
    val y = IntArray(n + gCount)
    val w = IntArray(n + gCount) { 1 }
    val h = IntArray(n + gCount) { 1 }
    val placed = BooleanArray(n + gCount)

    val order = ArrayList<Int>()
    val cells = HashMap<Long, Int>()
    val large = ArrayList<Int>()
    val reach = HashMap<String, Int>()
    var first = 0
    var ax = 0
    var ay = 0

    fun anchor(node: Int, item: Int) {
      ax = 0
      ay = 0
      var cur = node
      while (cur != item) {
        ax += x[cur]
        ay += y[cur]
        cur = n + parent[cur]
      }
    }

    fun put(item: Int, px: Int, py: Int) {
      x[item] = px
      y[item] = py
      placed[item] = true
      order.add(item)
      if (w[item] * h[item] > SMALL) {
        large.add(item)
        return
      }
      for (cy in py until py + h[item]) {
        for (cx in px until px + w[item]) {
          cells[(cx.toLong() + OFFSET) * SPAN + cy.toLong() + OFFSET] = item
        }
      }
    }

    fun overlaps(item: Int, rx: Int, ry: Int, rw: Int, rh: Int): Boolean =
      x[item] < rx + rw && rx < x[item] + w[item] && y[item] < ry + rh && ry < y[item] + h[item]

    fun collide(rx: Int, ry: Int, rw: Int, rh: Int): Int {
      if (rw * rh > SMALL) {
        for (i in first until order.size) {
          if (overlaps(order[i], rx, ry, rw, rh)) return order[i]
        }
        return -1
      }
      for (cy in ry until ry + rh) {
        for (cx in rx until rx + rw) {
          val hit = cells[(cx.toLong() + OFFSET) * SPAN + cy.toLong() + OFFSET]
          if (hit != null) return hit
        }
      }
      for (item in large) if (overlaps(item, rx, ry, rw, rh)) return item
      return -1
    }

    fun slide(rx: Int, ry: Int, rw: Int, rh: Int, sx: Int, sy: Int): Int {
      val key = "$rx,$ry,$rw,$rh,$sx,$sy"
      var k = reach[key] ?: 0
      while (true) {
        val hit = collide(rx + k * sx, ry + k * sy, rw, rh)
        if (hit < 0) break
        k = when {
          sx > 0 -> x[hit] + w[hit] - rx
          sx < 0 -> rx + rw - x[hit]
          sy > 0 -> y[hit] + h[hit] - ry
          else -> ry + rh - y[hit]
        }
      }
      reach[key] = k
      return k
    }

    fun follow(from: Int, k: Int) {
      val forward = itemA[k] == from
      val to = if (forward) itemB[k] else itemA[k]
      if (placed[to]) return
      val sp = if (forward) sideA[k] else sideB[k]
      val sq = if (forward) sideB[k] else sideA[k]
      anchor(if (forward) linkA[k] else linkB[k], from)
      val pax = ax
      val pay = ay
      anchor(if (forward) linkB[k] else linkA[k], to)
      var dx = DX[sp]
      var dy = DY[sp]
      var shiftX = 0
      var shiftY = 0
      val facing = DX[sp] + DX[sq] == 0 && DY[sp] + DY[sq] == 0
      if (sp == sq) {
        dx = if (DX[sp] == 0) 1 else 0
        dy = 1 - dx
      } else if (!facing) {
        shiftX = -DX[sq]
        shiftY = -DY[sq]
      }
      var bx: Int
      var by: Int
      if (dx != 0) {
        bx = if (dx > 0) x[from] + w[from] else x[from] - w[to]
        by = y[from] + pay + shiftY - ay
      } else {
        by = if (dy > 0) y[from] + h[from] else y[from] - h[to]
        bx = x[from] + pax + shiftX - ax
      }
      if (facing) {
        val list = edgeLinks[to]
        if (list != null && list.size > 1) {
          val wanted = ArrayList<Int>()
          for (j in list) {
            val toIsB = itemB[j] == to
            val other = if (toIsB) itemA[j] else itemB[j]
            if (!placed[other] || (if (toIsB) sideA[j] else sideB[j]) != sp || (if (toIsB) sideB[j] else sideA[j]) != sq) continue
            anchor(if (toIsB) linkA[j] else linkB[j], other)
            val at = if (dx != 0) y[other] + ay else x[other] + ax
            anchor(if (toIsB) linkB[j] else linkA[j], to)
            wanted.add(at - (if (dx != 0) ay else ax))
          }
          if (wanted.size > 1) {
            wanted.sort()
            if (dx != 0) by = wanted[(wanted.size - 1) shr 1]
            else bx = wanted[(wanted.size - 1) shr 1]
          }
        }
        val px = if (dx == 0) 1 else 0
        val py = 1 - px
        val forth = slide(bx, by, w[to], h[to], px, py)
        val back = if (forth == 0) 0 else slide(bx, by, w[to], h[to], -px, -py)
        val near = if (forth <= back) forth else -back
        bx += px * near
        by += py * near
      } else {
        val far = slide(bx, by, w[to], h[to], dx, dy)
        bx += dx * far
        by += dy * far
      }
      put(to, bx, by)
    }

    fun layout(c: Int) {
      val items = kids[c]
      if (items.isEmpty()) return
      order.clear()
      val starts = ArrayList<Int>()
      for (start in items) {
        if (placed[start]) continue
        first = order.size
        starts.add(first)
        cells.clear()
        large.clear()
        reach.clear()
        put(start, 0, 0)
        var hintAt = first
        var edgeAt = first
        var linkAt = 0
        while (true) {
          if (hintAt < order.size) {
            val from = order[hintAt++]
            val list = hintLinks[from]
            if (list != null) for (k in list) follow(from, k)
            continue
          }
          if (edgeAt >= order.size) break
          val list = edgeLinks[order[edgeAt]]
          if (list == null || linkAt >= list.size) {
            edgeAt++
            linkAt = 0
            continue
          }
          follow(order[edgeAt], list[linkAt++])
        }
      }
      starts.add(order.size)

      val count = starts.size - 1
      val minX = IntArray(count)
      val minY = IntArray(count)
      val partW = IntArray(count)
      val partH = IntArray(count)
      var area = 0L
      var widest = 0
      for (p in 0 until count) {
        var x0 = Int.MAX_VALUE
        var y0 = Int.MAX_VALUE
        var x1 = Int.MIN_VALUE
        var y1 = Int.MIN_VALUE
        for (i in starts[p] until starts[p + 1]) {
          val item = order[i]
          x0 = min(x0, x[item])
          y0 = min(y0, y[item])
          x1 = max(x1, x[item] + w[item])
          y1 = max(y1, y[item] + h[item])
        }
        minX[p] = x0
        minY[p] = y0
        partW[p] = x1 - x0
        partH[p] = y1 - y0
        area += partW[p].toLong() * partH[p].toLong()
        widest = max(widest, partW[p])
      }
      val limit = max(widest, ceil(sqrt(area.toDouble() * 2.0)).toInt())
      var cx = 0
      var cy = 0
      var shelf = 0
      var width = 0
      for (p in 0 until count) {
        if (cx > 0 && cx + partW[p] > limit) {
          cy += shelf
          cx = 0
          shelf = 0
        }
        for (i in starts[p] until starts[p + 1]) {
          x[order[i]] += cx - minX[p]
          y[order[i]] += cy - minY[p]
        }
        cx += partW[p]
        shelf = max(shelf, partH[p])
        width = max(width, cx)
      }
      if (c < gCount) {
        w[n + c] = width
        h[n + c] = cy + shelf
      }
    }

    for (c in gCount - 1 downTo 0) layout(c)
    layout(root)

    val groupCol = IntArray(gCount)
    val groupRow = IntArray(gCount)
    val groupParent = IntArray(gCount)
    val groupEmpty = BooleanArray(gCount)
    for (g in 0 until gCount) {
      val p = parent[n + g]
      groupParent[g] = if (p == root) -1 else p
      groupCol[g] = x[n + g] + (if (p == root) 0 else groupCol[p])
      groupRow[g] = y[n + g] + (if (p == root) 0 else groupRow[p])
      if (kids[g].isEmpty()) groupEmpty[g] = true
    }
    val col = IntArray(n)
    val row = IntArray(n)
    val nodeParent = IntArray(n)
    for (i in 0 until n) {
      val p = parent[i]
      nodeParent[i] = if (p == root) -1 else p
      col[i] = x[i] + (if (p == root) 0 else groupCol[p])
      row[i] = y[i] + (if (p == root) 0 else groupRow[p])
    }
    return ArchGrid(
      col = col,
      row = row,
      groupCol = groupCol,
      groupRow = groupRow,
      groupCols = w.copyOfRange(n, w.size),
      groupRows = h.copyOfRange(n, h.size),
      groupParent = groupParent,
      groupEmpty = groupEmpty,
      nodeParent = nodeParent,
    )
  }
}
