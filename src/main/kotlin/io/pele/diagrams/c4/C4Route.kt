package io.pele.diagrams.c4

import io.pele.svg.SvgBuilder.num
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

internal open class C4Box(
  var x: Double = 0.0,
  var y: Double = 0.0,
  var w: Double = 0.0,
  var h: Double = 0.0,
  var form: String = "rect",
)

internal class C4Route(
  val d: String,
  val sx: Double,
  val sy: Double,
  val sdx: Double,
  val sdy: Double,
  val ex: Double,
  val ey: Double,
  val edx: Double,
  val edy: Double,
  val x0: Double,
  val y0: Double,
  val x1: Double,
  val y1: Double,
  val nx: Double,
  val ny: Double,
  val lean: Double,
  val room: Double,
  val points: DoubleArray,
)

internal object C4Router {
  const val LOOP = 28.0
  const val LANE = 20.0
  private const val LANE_STEP = 7.0
  private const val CORNER = 8.0
  private const val LEAN = 30.0
  const val NARROW = 88.0
  const val WIDE = 160.0
  const val LABEL_PAD = 8.0
  const val HEAD = 26.0
  private const val NEAR = 6.0
  private const val FRAME_NEAR = 3.0
  private const val PORT_STEP = 12.0

  fun cylRy(w: Double): Double = min(12.0, max(6.0, w / 14.0))

  fun queueRx(h: Double): Double = min(12.0, h / 4.0)

  private fun hitRect(
    x0: Double,
    y0: Double,
    x1: Double,
    y1: Double,
    px: Double,
    py: Double,
    dx: Double,
    dy: Double,
  ): Double {
    var enter = 0.0
    var leave = 1.0
    if (dx == 0.0) {
      if (px < x0 || px > x1) return Double.POSITIVE_INFINITY
    } else {
      val a = (x0 - px) / dx
      val b = (x1 - px) / dx
      enter = max(enter, min(a, b))
      leave = min(leave, max(a, b))
    }
    if (dy == 0.0) {
      if (py < y0 || py > y1) return Double.POSITIVE_INFINITY
    } else {
      val a = (y0 - py) / dy
      val b = (y1 - py) / dy
      enter = max(enter, min(a, b))
      leave = min(leave, max(a, b))
    }
    return if (enter <= leave) enter else Double.POSITIVE_INFINITY
  }

  private fun hitEllipse(
    cx: Double,
    cy: Double,
    rx: Double,
    ry: Double,
    px: Double,
    py: Double,
    dx: Double,
    dy: Double,
  ): Double {
    val ux = dx / rx
    val uy = dy / ry
    val vx = (px - cx) / rx
    val vy = (py - cy) / ry
    val a = ux * ux + uy * uy
    val b = 2.0 * (ux * vx + uy * vy)
    val c = vx * vx + vy * vy - 1.0
    val disc = b * b - 4.0 * a * c
    if (a == 0.0 || disc < 0.0) return Double.POSITIVE_INFINITY
    val t = (-b - sqrt(disc)) / (2.0 * a)
    return if (t in 0.0..1.0) t else if (c <= 0.0) 0.0 else Double.POSITIVE_INFINITY
  }

  private fun hit(box: C4Box, px: Double, py: Double, qx: Double, qy: Double): Double {
    val x = box.x
    val y = box.y
    val w = box.w
    val h = box.h
    val dx = qx - px
    val dy = qy - py
    return when (box.form) {
      "person" -> min(
        hitRect(x, y + HEAD, x + w, y + h, px, py, dx, dy),
        hitEllipse(x + w / 2.0, y + 14.0, 13.0, 13.0, px, py, dx, dy),
      )
      "cyl" -> {
        val ry = cylRy(w)
        min(
          hitRect(x, y + ry, x + w, y + h - ry, px, py, dx, dy),
          min(
            hitEllipse(x + w / 2.0, y + ry, w / 2.0, ry, px, py, dx, dy),
            hitEllipse(x + w / 2.0, y + h - ry, w / 2.0, ry, px, py, dx, dy),
          ),
        )
      }
      "h-cyl" -> {
        val rx = queueRx(h)
        min(
          hitRect(x + rx, y, x + w - rx, y + h, px, py, dx, dy),
          min(
            hitEllipse(x + rx, y + h / 2.0, rx, h / 2.0, px, py, dx, dy),
            hitEllipse(x + w - rx, y + h / 2.0, rx, h / 2.0, px, py, dx, dy),
          ),
        )
      }
      else -> hitRect(x, y, x + w, y + h, px, py, dx, dy)
    }
  }

  fun crosses(points: DoubleArray, x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
    var i = 2
    while (i < points.size) {
      val px = points[i - 2]
      val py = points[i - 1]
      if (hitRect(x0, y0, x1, y1, px, py, points[i] - px, points[i + 1] - py) <= 1.0) return true
      i += 2
    }
    return false
  }

  private fun contains(outer: C4Box, inner: C4Box): Boolean =
    outer.x <= inner.x &&
      outer.y <= inner.y &&
      outer.x + outer.w >= inner.x + inner.w &&
      outer.y + outer.h >= inner.y + inner.h

  private fun connect(a: C4Box, b: C4Box, shift: Double): DoubleArray {
    val ax = a.x + a.w / 2.0
    val ay = a.y + a.h / 2.0
    val bx = b.x + b.w / 2.0
    val by = b.y + b.h / 2.0
    val down = contains(a, b)
    if (down || contains(b, a)) {
      val outer = if (down) a else b
      val inner = if (down) b else a
      val ix = inner.x + inner.w / 2.0
      val iy = inner.y + inner.h / 2.0
      val left = inner.x - outer.x
      val right = outer.x + outer.w - inner.x - inner.w
      val top = inner.y - outer.y
      val bottom = outer.y + outer.h - inner.y - inner.h
      val least = min(min(left, right), min(top, bottom))
      val ox = if (least == left) outer.x else if (least == right) outer.x + outer.w else ix
      val oy = if (least == left || least == right) iy else if (least == bottom) outer.y + outer.h else outer.y
      val t = min(hit(inner, ox, oy, ix, iy), 1.0)
      val mx = ox + (ix - ox) * t
      val my = oy + (iy - oy) * t
      return if (down) doubleArrayOf(ox, oy, mx, my) else doubleArrayOf(mx, my, ox, oy)
    }
    var px = ax
    var py = ay
    var qx = bx
    var qy = by
    val x0 = max(a.x, b.x)
    val x1 = min(a.x + a.w, b.x + b.w)
    val y0 = max(a.y, b.y)
    val y1 = min(a.y + a.h, b.y + b.h)
    if (x0 < x1) {
      px = (x0 + x1) / 2.0
      qx = px
    } else if (y0 < y1) {
      py = (y0 + y1) / 2.0
      qy = py
    }
    val rawLen = hypot(qx - px, qy - py)
    val len = if (rawLen == 0.0 || rawLen.isNaN()) 1.0 else rawLen
    val nx = (-(qy - py) / len) * shift
    val ny = ((qx - px) / len) * shift
    var ta = hit(a, qx + nx, qy + ny, px + nx, py + ny)
    var tb = hit(b, px + nx, py + ny, qx + nx, qy + ny)
    if (ta <= 1.0 && tb <= 1.0) {
      px += nx
      py += ny
      qx += nx
      qy += ny
    } else {
      px = ax
      py = ay
      qx = bx
      qy = by
      ta = min(hit(a, qx, qy, px, py), 1.0)
      tb = min(hit(b, px, py, qx, qy), 1.0)
    }
    return doubleArrayOf(qx + (px - qx) * ta, qy + (py - qy) * ta, px + (qx - px) * tb, py + (qy - py) * tb)
  }

  class Lanes {
    private val upright = ArrayList<Double>()
    private val level = ArrayList<Double>()
    private val frames = arrayOf(ArrayList<Double>(), ArrayList<Double>())
    private val taken = IdentityHashMap<C4Box, MutableList<Double>>()
    var squeezed = 0

    fun free(isUpright: Boolean, at: Double, a0: Double, a1: Double): Boolean {
      val lo = min(a0, a1)
      val hi = max(a0, a1)
      fun near(list: List<Double>, gap: Double): Boolean {
        var i = 0
        while (i < list.size) {
          if (abs(list[i] - at) < gap && list[i + 1] < hi && list[i + 2] > lo) return true
          i += 3
        }
        return false
      }
      return !near(if (isUpright) upright else level, NEAR) && !near(frames[if (isUpright) 0 else 1], FRAME_NEAR)
    }

    fun crossings(points: DoubleArray): Int {
      var count = 0
      var i = 2
      while (i < points.size) {
        val isUpright = points[i] == points[i - 2]
        val at = if (isUpright) points[i] else points[i + 1]
        val lo = min(if (isUpright) points[i - 1] else points[i - 2], if (isUpright) points[i + 1] else points[i])
        val hi = max(if (isUpright) points[i - 1] else points[i - 2], if (isUpright) points[i + 1] else points[i])
        val list = if (isUpright) level else upright
        var j = 0
        while (j < list.size) {
          if (list[j] > lo && list[j] < hi && list[j + 1] < at && list[j + 2] > at) count++
          j += 3
        }
        i += 2
      }
      return count
    }

    fun frame(box: C4Box) {
      frames[0].add(box.x)
      frames[0].add(box.y)
      frames[0].add(box.y + box.h)
      frames[0].add(box.x + box.w)
      frames[0].add(box.y)
      frames[0].add(box.y + box.h)
      frames[1].add(box.y)
      frames[1].add(box.x)
      frames[1].add(box.x + box.w)
      frames[1].add(box.y + box.h)
      frames[1].add(box.x)
      frames[1].add(box.x + box.w)
    }

    fun take(points: DoubleArray) {
      var i = 2
      while (i < points.size) {
        if (points[i] == points[i - 2]) {
          upright.add(points[i])
          upright.add(min(points[i - 1], points[i + 1]))
          upright.add(max(points[i - 1], points[i + 1]))
        } else if (points[i + 1] == points[i - 1]) {
          level.add(points[i + 1])
          level.add(min(points[i - 2], points[i]))
          level.add(max(points[i - 2], points[i]))
        }
        i += 2
      }
    }

    fun ports(box: C4Box, side: Int, want: Double, lo: Double, hi: Double): List<Double> {
      val used = taken[box]
      val out = ArrayList<Double>()
      var k = 0
      while (k < 9 && out.size < 4) {
        val dir = if ((k and 1) != 0) 1.0 else -1.0
        val at = want + dir * ceil(k / 2.0) * PORT_STEP
        if (at in lo..hi) {
          var clear = true
          if (used != null) {
            var i = 0
            while (i < used.size) {
              if (used[i].toInt() == side && abs(used[i + 1] - at) < PORT_STEP) {
                clear = false
                break
              }
              i += 2
            }
          }
          if (clear) out.add(at)
        }
        k++
      }
      return if (out.isNotEmpty()) out else listOf(want)
    }

    fun claim(box: C4Box, side: Int, at: Double) {
      val used = taken.getOrPut(box) { ArrayList() }
      used.add(side.toDouble())
      used.add(at)
    }
  }

  private fun path(points: DoubleArray, startTrim: Double, endTrim: Double): String {
    val n = points.size
    val ux = sign(points[2] - points[0])
    val uy = sign(points[3] - points[1])
    val d = StringBuilder("M${num(points[0] + ux * startTrim)},${num(points[1] + uy * startTrim)}")
    var i = 2
    while (i < n - 2) {
      val x = points[i]
      val y = points[i + 1]
      val ix = sign(x - points[i - 2])
      val iy = sign(y - points[i - 1])
      val ox = sign(points[i + 2] - x)
      val oy = sign(points[i + 3] - y)
      val r = min(
        CORNER,
        min(
          abs(x - points[i - 2] + y - points[i - 1]) / 2.0,
          abs(points[i + 2] - x + points[i + 3] - y) / 2.0,
        ),
      )
      d.append(if (ix != 0.0) "H${num(x - ix * r)}" else "V${num(y - iy * r)}")
        .append("Q${num(x)},${num(y)} ${num(x + ox * r)},${num(y + oy * r)}")
      i += 2
    }
    val lx = sign(points[n - 2] - points[n - 4])
    val ly = sign(points[n - 1] - points[n - 3])
    d.append(if (lx != 0.0) "H${num(points[n - 2] - lx * endTrim)}" else "V${num(points[n - 1] - ly * endTrim)}")
    return d.toString()
  }

  private fun clearOf(points: DoubleArray, others: List<C4Box>, a: C4Box, b: C4Box): Boolean {
    for (other in others) {
      if (other !== a && other !== b && crosses(points, other.x, other.y, other.x + other.w, other.y + other.h)) {
        return false
      }
    }
    return true
  }

  private fun bent(
    points: DoubleArray,
    along: Int,
    startTrim: Double,
    endTrim: Double,
    nx: Double = 0.0,
    ny: Double = 0.0,
    lean: Double = 0.0,
    room: Double = WIDE,
  ): C4Route {
    val n = points.size
    return C4Route(
      d = path(points, startTrim, endTrim),
      sx = points[0],
      sy = points[1],
      sdx = -sign(points[2] - points[0]),
      sdy = -sign(points[3] - points[1]),
      ex = points[n - 2],
      ey = points[n - 1],
      edx = sign(points[n - 2] - points[n - 4]),
      edy = sign(points[n - 1] - points[n - 3]),
      x0 = points[along],
      y0 = points[along + 1],
      x1 = points[along + 2],
      y1 = points[along + 3],
      nx = nx,
      ny = ny,
      lean = lean,
      room = room,
      points = points,
    )
  }

  private fun across(lo: Double, hi: Double): List<Double> {
    val out = ArrayList<Double>()
    val mid = (lo + hi) / 2.0
    val step = max(LANE_STEP, (hi - lo) / 4.0)
    for (k in 0 until 9) {
      val dir = if ((k and 1) != 0) 1.0 else -1.0
      val at = mid + dir * ceil(k / 2.0) * step
      if (at >= lo + NEAR && at <= hi - NEAR) out.add(at)
    }
    return out
  }

  private class BestElbow(
    val points: DoubleArray,
    val cost: Double,
    val upright: Boolean,
    val side0: Int,
    val side1: Int,
  )

  private fun elbow(
    a: C4Box,
    b: C4Box,
    others: List<C4Box>,
    lanes: Lanes,
    startTrim: Double,
    endTrim: Double,
  ): C4Route? {
    val ax = a.x + a.w / 2.0
    val ay = a.y + a.h / 2.0
    val bx = b.x + b.w / 2.0
    val by = b.y + b.h / 2.0
    var best: BestElbow? = null

    fun consider(points: DoubleArray, upright: Boolean, side0: Int, side1: Int) {
      if (!clearOf(points, others, a, b)) return
      var i = 2
      while (i < points.size) {
        val up = points[i] == points[i - 2]
        if (!lanes.free(up, if (up) points[i] else points[i + 1], if (up) points[i - 1] else points[i - 2], if (up) points[i + 1] else points[i])) return
        i += 2
      }
      var cost = lanes.crossings(points) * 1e6
      i = 2
      while (i < points.size) {
        cost += abs(points[i] - points[i - 2]) + abs(points[i + 1] - points[i - 1])
        i += 2
      }
      val cur = best
      if (cur == null || cost < cur.cost) best = BestElbow(points, cost, upright, side0, side1)
    }

    if (a.x + a.w <= b.x || b.x + b.w <= a.x) {
      val right = bx > ax
      val down = sign(by - ay)
      val side0 = if (right) 1 else 0
      val side1 = if (right) 0 else 1
      val lanesAcross = across(if (right) a.x + a.w else b.x + b.w, if (right) b.x else a.x)
      loop@ for (y0 in lanes.ports(a, side0, ay + (down * a.h) / 4.0, a.y + 8.0, a.y + a.h - 8.0)) {
        for (y1 in lanes.ports(b, side1, by - (down * b.h) / 4.0, b.y + 8.0, b.y + b.h - 8.0)) {
          for (lane in lanesAcross) {
            val x0 = lane + (ax - lane) * min(hit(a, lane, y0, ax, y0), 1.0)
            val x1 = lane + (bx - lane) * min(hit(b, lane, y1, bx, y1), 1.0)
            val before = best
            consider(doubleArrayOf(x0, y0, lane, y0, lane, y1, x1, y1), true, side0, side1)
            if (best !== before) break@loop
          }
        }
      }
    }

    if (a.y + a.h <= b.y || b.y + b.h <= a.y) {
      val below = by > ay
      val sideways = sign(bx - ax)
      val side0 = if (below) 3 else 2
      val side1 = if (below) 2 else 3
      val lanesAcross = across(if (below) a.y + a.h else b.y + b.h, if (below) b.y else a.y)
      loop@ for (x0 in lanes.ports(a, side0, ax + (sideways * a.w) / 4.0, a.x + 8.0, a.x + a.w - 8.0)) {
        for (x1 in lanes.ports(b, side1, bx - (sideways * b.w) / 4.0, b.x + 8.0, b.x + b.w - 8.0)) {
          for (lane in lanesAcross) {
            val y0 = lane + (ay - lane) * min(hit(a, x0, lane, x0, ay), 1.0)
            val y1 = lane + (by - lane) * min(hit(b, x1, lane, x1, by), 1.0)
            val before = best
            consider(doubleArrayOf(x0, y0, x0, lane, x1, lane, x1, y1), false, side0, side1)
            if (best !== before) break@loop
          }
        }
      }
    }

    val chosen = best ?: return null
    val points = chosen.points
    lanes.take(points)
    lanes.claim(a, chosen.side0, if (chosen.upright) points[1] else points[0])
    lanes.claim(b, chosen.side1, if (chosen.upright) points[7] else points[6])
    return bent(points, 2, startTrim, endTrim, room = if (chosen.upright) NARROW else WIDE)
  }

  private class AlongCandidate(
    val points: DoubleArray,
    val side: Int,
    val p0: Double,
    val p1: Double,
    val step: Int,
  )

  fun route(
    a: C4Box,
    b: C4Box,
    shift: Double,
    others: List<C4Box>?,
    lanes: Lanes,
    startTrim: Double,
    endTrim: Double,
  ): C4Route {
    if (a === b) {
      val spread = min(a.h / 2.0 - 4.0, 10.0)
      val len = hypot(LOOP, spread)
      val x = a.x + a.w
      val cy = a.y + a.h / 2.0
      val ux = LOOP / len
      val uy = spread / len
      return C4Route(
        d = "M${num(x + ux * startTrim)},${num(cy - spread - uy * startTrim)}C${num(x + LOOP)},${num(cy - spread * 2.0)} " +
          "${num(x + LOOP)},${num(cy + spread * 2.0)} ${num(x + ux * endTrim)},${num(cy + spread + uy * endTrim)}",
        sx = x,
        sy = cy - spread,
        sdx = -ux,
        sdy = uy,
        ex = x,
        ey = cy + spread,
        edx = -ux,
        edy = -uy,
        x0 = x + LOOP + 4.0,
        y0 = cy,
        x1 = x + LOOP + 4.0,
        y1 = cy,
        nx = 1.0,
        ny = 0.0,
        lean = 0.0,
        room = 64.0,
        points = DoubleArray(0),
      )
    }

    val conn = connect(a, b, shift)
    val sx = conn[0]
    val sy = conn[1]
    val ex = conn[2]
    val ey = conn[3]
    val upright = sx == ex
    var blocked = false
    if (others != null && !contains(a, b) && !contains(b, a)) {
      for (other in others) {
        if (other !== a && other !== b && hitRect(other.x, other.y, other.x + other.w, other.y + other.h, sx, sy, ex - sx, ey - sy) <= 1.0) {
          blocked = true
        }
      }
    }
    if (others != null && blocked && !upright && sy != ey) {
      val around = elbow(a, b, others, lanes, startTrim, endTrim)
      if (around != null) return around
      lanes.squeezed++
    }
    if (others != null && blocked && (upright || sy == ey)) {
      fun laneOn(forward: Boolean): Double {
        var lane = if (forward) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        fun widen(box: C4Box) {
          val edge = if (upright) box.x else box.y
          lane = if (forward) max(lane, edge + (if (upright) box.w else box.h)) else min(lane, edge)
        }
        widen(a)
        widen(b)
        for (other in others) {
          if (other !== a && other !== b && hitRect(other.x, other.y, other.x + other.w, other.y + other.h, sx, sy, ex - sx, ey - sy) <= 1.0) {
            widen(other)
          }
        }
        return lane
      }

      val lo = if (upright) min(a.y, b.y) else min(a.x, b.x)
      val hi = if (upright) max(a.y + a.h, b.y + b.h) else max(a.x + a.w, b.x + b.w)

      fun outside(forward: Boolean, lane: Double): Boolean {
        for (other in others) {
          if (other === a || other === b) continue
          val near = if (upright) other.y < hi && other.y + other.h > lo else other.x < hi && other.x + other.w > lo
          val start = if (upright) other.x else other.y
          val end = start + (if (upright) other.w else other.h)
          if (near && (if (forward) end > lane else start < lane)) return false
        }
        return true
      }

      val ax = a.x + a.w / 2.0
      val ay = a.y + a.h / 2.0
      val bx = b.x + b.w / 2.0
      val by = b.y + b.h / 2.0
      val towards = if (upright) sign(by - ay) else sign(bx - ax)

      fun along(forward: Boolean): AlongCandidate {
        val lane = laneOn(forward)
        val signDir = if (forward) 1.0 else -1.0
        val side = if (upright) (if (forward) 1 else 0) else (if (forward) 3 else 2)
        val p0 = if (upright) {
          lanes.ports(a, side, ay + (towards * a.h) / 4.0, a.y + 8.0, a.y + a.h - 8.0)[0]
        } else {
          lanes.ports(a, side, ax + (towards * a.w) / 4.0, a.x + 8.0, a.x + a.w - 8.0)[0]
        }
        val p1 = if (upright) {
          lanes.ports(b, side, by - (towards * b.h) / 4.0, b.y + 8.0, b.y + b.h - 8.0)[0]
        } else {
          lanes.ports(b, side, bx - (towards * b.w) / 4.0, b.x + 8.0, b.x + b.w - 8.0)[0]
        }
        fun pointsAt(at: Double): DoubleArray {
          if (upright) {
            val x0 = at + (ax - at) * min(hit(a, at, p0, ax, p0), 1.0)
            val x1 = at + (bx - at) * min(hit(b, at, p1, bx, p1), 1.0)
            return doubleArrayOf(x0, p0, at, p0, at, p1, x1, p1)
          }
          val y0 = at + (ay - at) * min(hit(a, p0, at, p0, ay), 1.0)
          val y1 = at + (by - at) * min(hit(b, p1, at, p1, by), 1.0)
          return doubleArrayOf(p0, y0, p0, at, p1, at, p1, y1)
        }
        var points = pointsAt(lane + signDir * LANE)
        for (k in 0..4) {
          val at = lane + signDir * (LANE + k * LANE_STEP)
          val tried = pointsAt(at)
          if (!clearOf(tried, others, a, b)) continue
          points = tried
          if (lanes.free(upright, at, p0, p1)) return AlongCandidate(points, side, p0, p1, k)
        }
        return AlongCandidate(points, side, p0, p1, 5)
      }

      val natural = if (upright) ey > sy else ex < sx
      val out = outside(natural, laneOn(natural))
      val back = outside(!natural, laneOn(!natural))
      val first = along(natural)
      val other = if (out == back) along(!natural) else null
      fun cost(way: AlongCandidate): Double = lanes.crossings(way.points) * 8.0 + way.step
      val forward = if (back && !out) !natural else if (other != null && cost(other) < cost(first)) !natural else natural
      val chosen = if (forward == natural) first else (other ?: along(!natural))
      val signDir = if (forward) 1.0 else -1.0
      if (chosen.step > 4) lanes.squeezed++
      lanes.take(chosen.points)
      lanes.claim(a, chosen.side, chosen.p0)
      lanes.claim(b, chosen.side, chosen.p1)
      return if (upright) {
        bent(chosen.points, 2, startTrim, endTrim, nx = signDir, lean = LEAN, room = NARROW)
      } else {
        bent(chosen.points, 2, startTrim, endTrim, room = WIDE)
      }
    }

    val rawLen = hypot(ex - sx, ey - sy)
    val len = if (rawLen == 0.0 || rawLen.isNaN()) 1.0 else rawLen
    val dx = (ex - sx) / len
    val dy = (ey - sy) / len
    if (upright || sy == ey) lanes.take(doubleArrayOf(sx, sy, ex, ey))
    return C4Route(
      d = "M${num(sx + dx * startTrim)},${num(sy + dy * startTrim)}L${num(ex - dx * endTrim)},${num(ey - dy * endTrim)}",
      sx = sx,
      sy = sy,
      sdx = -dx,
      sdy = -dy,
      ex = ex,
      ey = ey,
      edx = dx,
      edy = dy,
      x0 = sx,
      y0 = sy,
      x1 = ex,
      y1 = ey,
      nx = if (shift != 0.0) -dy else 0.0,
      ny = if (shift != 0.0) dx else 0.0,
      lean = 0.0,
      room = if (abs(dx) > abs(dy)) NARROW else WIDE,
      points = doubleArrayOf(sx, sy, ex, ey),
    )
  }
}
