package io.pele.layout

import kotlin.math.max
import kotlin.math.min

internal object ComponentsLayout {
  private class Part {
    val nodes = ArrayList<CNode>()
    val edges = ArrayList<CEdge>()
    var left = Double.POSITIVE_INFINITY
    var top = Double.POSITIVE_INFINITY
    var right = Double.NEGATIVE_INFINITY
    var bottom = Double.NEGATIVE_INFINITY
  }

  fun wrapComponents(nodes: List<CNode>, edges: List<CEdge>, width: Double, gap: Double): CompoundResult? {
    val parent = IntArray(nodes.size) { it }
    fun root(start: Int): Int {
      var i = start
      while (parent[i] != i) {
        parent[i] = parent[parent[i]]
        i = parent[i]
      }
      return i
    }
    fun join(a: Int, b: Int) {
      parent[root(a)] = root(b)
    }
    for (i in nodes.indices) if (nodes[i].parent >= 0) join(i, nodes[i].parent)
    for (e in edges) join(e.src, e.dst)

    val parts = LinkedHashMap<Int, Part>()
    fun include(p: Part, x: Double, y: Double, w: Double = 0.0, h: Double = 0.0) {
      p.left = min(p.left, x - w / 2.0)
      p.top = min(p.top, y - h / 2.0)
      p.right = max(p.right, x + w / 2.0)
      p.bottom = max(p.bottom, y + h / 2.0)
    }
    for (i in nodes.indices) {
      val id = root(i)
      val part = parts.getOrPut(id) { Part() }
      val c = nodes[i]
      part.nodes.add(c)
      include(part, c.x, c.y, c.w, c.h)
    }
    if (parts.size < 2) return null

    for (e in edges) {
      val part = parts[root(e.src)]!!
      part.edges.add(e)
      var i = 0
      while (i < e.route.size) {
        include(part, e.route[i], e.route[i + 1])
        i += 3
      }
      if (e.labelW > 0.0) include(part, e.labelX, e.labelY, e.labelW, e.labelH)
    }

    var x = 0.0
    var y = 0.0
    var rowHeight = 0.0
    var right = 0.0
    var from = Double.POSITIVE_INFINITY
    var to = Double.NEGATIVE_INFINITY
    val shifts = ArrayList<Double>(parts.size * 2)
    for (part in parts.values) {
      val w = part.right - part.left
      val h = part.bottom - part.top
      if (x > 0.0 && x + w > width) {
        y += rowHeight + gap
        x = 0.0
        rowHeight = 0.0
      }
      shifts.add(x - part.left)
      shifts.add(y - part.top)
      from = min(from, part.left)
      to = max(to, part.right)
      right = max(right, x + w)
      rowHeight = max(rowHeight, h)
      x += w + gap
    }
    if (right >= to - from) return null

    var k = 0
    for (part in parts.values) {
      CompoundLayout.shiftLayout(part.nodes, part.edges, shifts[k++], shifts[k++])
    }
    return CompoundResult(right, y + rowHeight)
  }
}
