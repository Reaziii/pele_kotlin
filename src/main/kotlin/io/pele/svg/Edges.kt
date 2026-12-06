package io.pele.svg

import io.pele.layout.LayeredLayout.ease
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.text.Label
import io.pele.types.IconResolver
import io.pele.util.JsHelpers.jsParseFloat
import io.pele.util.JsHelpers.jsRound
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

internal class EdgePath(
  val d: String,
  val tokens: DoubleArray? = null,
  val sx: Double,
  val sy: Double,
  val sdx: Double,
  val sdy: Double,
  val ex: Double,
  val ey: Double,
  val edx: Double,
  val edy: Double,
)

internal class FillRegion(
  val box: DoubleArray,
  val shape: String,
)

internal class SideReach {
  private val reach = HashMap<Long, Double>()

  fun add(node: Int, side: Int, type: String) {
    val trim = Edges.markerTrim(type)
    if (side >= 0 && trim > 0.0) {
      val key = node.toLong() * 4L + side.toLong()
      val prev = reach[key] ?: 0.0
      if (trim + Edges.LEAD > prev) reach[key] = trim + Edges.LEAD
    }
  }

  fun of(node: Int, side: Int): Double =
    if (side >= 0) (reach[node.toLong() * 4L + side.toLong()] ?: 0.0) else 0.0
}

internal interface LoopEdgeTarget {
  val labelW: Double
  val labelH: Double
  var labelX: Double
  var labelY: Double
}

internal object Edges {
  const val ARROW = 8.0
  private const val CORNER = 12.0
  private const val HANDLE = 0.62
  const val LEAD = 6.0
  private const val CASE = 4.0

  private val TENS = DoubleArray(23) { i -> 10.0.pow(i) }

  private val RE_STROKE_DECL = Pattern.compile("[\";]stroke:")
  private val RE_FILL_DECL = Pattern.compile("[\";]fill:([^;\"]*)")
  private val RE_WIDTH_PX = Pattern.compile("^[\\d.]+(?:px)?$")
  private val RE_DECL_CACHE = java.util.concurrent.ConcurrentHashMap<String, Pattern>()

  fun sideReach(): SideReach = SideReach()

  fun routePath(
    route: List<Double>,
    curve: String?,
    startTrim: Double,
    endTrim: Double,
    startReach: Double = if (startTrim > 0.0) startTrim + LEAD else 0.0,
    endReach: Double = if (endTrim > 0.0) endTrim + LEAD else 0.0,
  ): EdgePath {
    val linear = curve == "linear"
    val stepped = curve == "step" || curve == "stepBefore" || curve == "stepAfter"
    val xs = ArrayList<Double>()
    val ys = ArrayList<Double>()
    val axes = ArrayList<Int>()
    fun near(ax: Double, ay: Double, bx: Double, by: Double): Boolean =
      abs(ax - bx) < 0.01 && abs(ay - by) < 0.01

    var ri = 0
    while (ri < route.size) {
      val x = route[ri]
      val y = route[ri + 1]
      val axis = route[ri + 2].toInt()
      val lastIdx = xs.size - 1
      if (stepped && lastIdx >= 0 && abs(x - xs[lastIdx]) >= 0.01 && abs(y - ys[lastIdx]) >= 0.01) {
        val px = xs[lastIdx]
        val py = ys[lastIdx]
        val my = when (curve) {
          "stepBefore" -> py
          "stepAfter" -> y
          else -> (py + y) / 2.0
        }
        val mx = when (curve) {
          "stepBefore" -> px
          "stepAfter" -> x
          else -> (px + x) / 2.0
        }
        val turns = if (axis == 0) {
          doubleArrayOf(px, my, x, my)
        } else {
          doubleArrayOf(mx, py, mx, y)
        }
        var k = 0
        while (k < 4) {
          val tx = turns[k]
          val ty = turns[k + 1]
          if (!near(tx, ty, px, py) && !near(tx, ty, x, y)) {
            xs.add(tx)
            ys.add(ty)
            axes.add(axis)
          }
          k += 2
        }
      }
      xs.add(x)
      ys.add(y)
      axes.add(axis)
      ri += 3
    }

    var last = xs.size - 1
    fun aligned(i: Int): Boolean =
      abs(xs[i] - xs[i - 1]) < 0.01 || abs(ys[i] - ys[i - 1]) < 0.01

    fun straight(i: Int): Boolean = linear || aligned(i)

    fun unit(i: Int, j: Int, axis: Int): Pair<Double, Double> {
      if (!straight(max(i, j))) {
        return if (axis == 0) {
          val s = sign(ys[j] - ys[i])
          Pair(0.0, if (s == 0.0 || s.isNaN()) 1.0 else s)
        } else {
          val s = sign(xs[j] - xs[i])
          Pair(if (s == 0.0 || s.isNaN()) 1.0 else s, 0.0)
        }
      }
      val dx = xs[j] - xs[i]
      val dy = ys[j] - ys[i]
      val h = hypot(dx, dy)
      val len = if (h == 0.0 || h.isNaN()) 1.0 else h
      return Pair(dx / len, dy / len)
    }

    val (sdx, sdy) = unit(0, 1, axes[1])
    val (edx, edy) = unit(last - 1, last, axes[last])
    val sx = xs[0]
    val sy = ys[0]
    val ex = xs[last]
    val ey = ys[last]
    xs[0] += sdx * startTrim
    ys[0] += sdy * startTrim
    xs[last] -= edx * endTrim
    ys[last] -= edy * endTrim

    fun length(i: Int): Double = abs(xs[i] - xs[i - 1]) + abs(ys[i] - ys[i - 1])

    fun turns(i: Int): Boolean =
      !linear &&
        i > 0 &&
        i < last &&
        aligned(i) &&
        aligned(i + 1) &&
        length(i) >= 0.01 &&
        length(i + 1) >= 0.01 &&
        (abs(xs[i] - xs[i - 1]) < 0.01) != (abs(xs[i + 1] - xs[i]) < 0.01)

    fun along(i: Int, ux: Double, uy: Double): Double =
      abs(xs[i] - xs[i - 1]) * abs(ux) + abs(ys[i] - ys[i - 1]) * abs(uy)

    fun lead(reach: Double, trim: Double, run: Double): Double {
      val room = min(max(0.0, reach - LEAD - trim), run / 4.0)
      return room + min(reach - trim - room, (run - room) / 4.0)
    }

    val arrives = if (endReach > endTrim && (!straight(last) || turns(last - 1))) {
      lead(endReach, endTrim, along(last, edx, edy))
    } else 0.0
    val leaves = if (startReach > startTrim && (!straight(1) || turns(1))) {
      lead(startReach, startTrim, along(1, sdx, sdy))
    } else 0.0

    if (arrives >= 1.0) {
      xs.add(last, xs[last] - edx * arrives)
      ys.add(last, ys[last] - edy * arrives)
      axes.add(last, axes[last])
      last++
    }
    if (leaves >= 1.0) {
      xs.add(1, xs[0] + sdx * leaves)
      ys.add(1, ys[0] + sdy * leaves)
      axes.add(1, axes[1])
      last++
    }

    val tokens = ArrayList<Double>()
    fun tok(v: Double): String {
      tokens.add(written(v))
      return num(v)
    }
    tokens.add(77.0)
    tokens.add(2.0)
    val d = StringBuilder("M").append(tok(xs[0])).append(',').append(tok(ys[0]))
    var atX = xs[0]
    var atY = ys[0]
    fun lineTo(x: Double, y: Double) {
      if (near(x, y, atX, atY)) return
      tokens.add(76.0)
      tokens.add(2.0)
      d.append('L').append(tok(x)).append(',').append(tok(y))
      atX = x
      atY = y
    }

    var i = 1
    while (i <= last) {
      val x = xs[i]
      val y = ys[i]
      if (!straight(i)) {
        val down = axes[i] == 0
        val alongDist = if (down) y - atY else x - atX
        val k = abs(alongDist) * ease(if (down) x - atX else y - atY, alongDist)
        val sAlong = sign(alongDist)
        val ux = if (down) 0.0 else sAlong * k
        val uy = if (down) sAlong * k else 0.0
        tokens.add(67.0)
        tokens.add(6.0)
        d.append('C')
          .append(tok(atX + ux)).append(',').append(tok(atY + uy)).append(' ')
          .append(tok(x - ux)).append(',').append(tok(y - uy)).append(' ')
          .append(tok(x)).append(',').append(tok(y))
        atX = x
        atY = y
        i++
        continue
      }
      if (!turns(i)) {
        if (i < last && aligned(i) && aligned(i + 1) && (x - xs[i - 1]) * (xs[i + 1] - x) + (y - ys[i - 1]) * (ys[i + 1] - y) > 0.0) {
          i++
          continue
        }
        lineTo(x, y)
        i++
        continue
      }
      var before = if (turns(i - 1)) length(i) / 2.0 else length(i)
      var after = if (turns(i + 1)) length(i + 1) / 2.0 else length(i + 1)
      if (stepped) {
        val c = min(CORNER, min(before, after))
        before = c
        after = c
      }
      val (ux, uy) = unit(i - 1, i, axes[i])
      val (vx, vy) = unit(i, i + 1, axes[i + 1])
      lineTo(x - ux * before, y - uy * before)
      atX = x + vx * after
      atY = y + vy * after
      if (stepped) {
        tokens.add(81.0)
        tokens.add(4.0)
        d.append('Q').append(tok(x)).append(',').append(tok(y)).append(' ')
          .append(tok(atX)).append(',').append(tok(atY))
      } else {
        tokens.add(67.0)
        tokens.add(6.0)
        d.append('C')
          .append(tok(x - ux * before * (1.0 - HANDLE))).append(',').append(tok(y - uy * before * (1.0 - HANDLE))).append(' ')
          .append(tok(x + vx * after * (1.0 - HANDLE))).append(',').append(tok(y + vy * after * (1.0 - HANDLE))).append(' ')
          .append(tok(atX)).append(',').append(tok(atY))
      }
      i++
    }

    return EdgePath(
      d = d.toString(),
      tokens = tokens.toDoubleArray(),
      sx = sx,
      sy = sy,
      sdx = -sdx,
      sdy = -sdy,
      ex = ex,
      ey = ey,
      edx = edx,
      edy = edy,
    )
  }

  fun markerTrim(type: String): Double = when (type) {
    "arrow_point" -> ARROW - 1.0
    "arrow_circle" -> ARROW
    "arrow_cross" -> 4.0
    else -> 0.0
  }

  fun marker(
    type: String,
    x: Double,
    y: Double,
    dx: Double,
    dy: Double,
    color: String,
    stroke: String = "none",
  ): String {
    val nx = -dy
    val ny = dx
    if (type == "arrow_point") {
      val bx = x - dx * ARROW
      val by = y - dy * ARROW
      val half = ARROW * 0.42
      return "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L${num(bx + nx * half)},${num(by + ny * half)}L${num(bx - nx * half)},${num(by - ny * half)}Z\" fill=\"$color\" stroke=\"$stroke\"/>"
    }
    if (type == "arrow_circle") {
      return "<circle class=\"pele-marker\" cx=\"${num(x - dx * 4.0)}\" cy=\"${num(y - dy * 4.0)}\" r=\"3.5\" fill=\"$color\" stroke=\"$stroke\"/>"
    }
    if (type == "arrow_cross") {
      val cx = x - dx * 4.0
      val cy = y - dy * 4.0
      val a = 3.5
      val ux = (dx + nx) * a
      val uy = (dy + ny) * a
      val vx = (dx - nx) * a
      val vy = (dy - ny) * a
      return "<path class=\"pele-marker\" d=\"M${num(cx - ux)},${num(cy - uy)}L${num(cx + ux)},${num(cy + uy)}M${num(cx - vx)},${num(cy - vy)}L${num(cx + vx)},${num(cy + vy)}\"/>"
    }
    return ""
  }

  private fun pathPoints(d: String): DoubleArray = sample(tokenize(d))

  private fun tokenize(d: String): DoubleArray {
    val out = ArrayList<Double>()
    var at = -1
    var i = 0
    val len = d.length
    while (i < len) {
      val c = d[i].code
      if (c in 65..90 && c != 69) {
        at = out.size + 1
        out.add(c.toDouble())
        out.add(0.0)
        i++
      } else if (c == 45 || c == 46 || c in 48..57) {
        var j = if (c == 45) i + 1 else i
        var m = 0L
        var places = -1
        var overflow = false
        while (j < len) {
          val k = d[j].code
          if (k in 48..57) {
            if (m <= 900719925474099L) {
              m = m * 10L + (k - 48)
              if (m > 9007199254740991L) overflow = true
            } else {
              overflow = true
            }
            if (places >= 0) places++
            j++
          } else if (k == 46 && places < 0) {
            places = 0
            j++
          } else {
            break
          }
        }
        val nextCode = if (j < len) d[j].code else 0
        val v: Double
        if ((nextCode or 32) == 101 || overflow || places > 22) {
          while (j < len) {
            val k = d[j].code
            val prev = if (j > 0) d[j - 1].code else 0
            if (k == 46 || k == 101 || k == 69 || k in 48..57 || ((k == 45 || k == 43) && (prev or 32) == 101)) {
              j++
            } else {
              break
            }
          }
          v = d.substring(i, j).toDoubleOrNull() ?: Double.NaN
        } else {
          var raw = if (places > 0) m.toDouble() / TENS[places] else m.toDouble()
          if (c == 45) raw = -raw
          v = raw
        }
        if (at >= 0) {
          out.add(v)
          out[at] = out[at] + 1.0
        }
        i = j
      } else {
        i++
      }
    }
    return out.toDoubleArray()
  }

  private fun written(v: Double): Double {
    val n = jsRound(v * 100.0)
    return if (n == 0.0) 0.0 else n / 100.0
  }

  private fun sample(tokens: DoubleArray): DoubleArray {
    val out = ArrayList<Double>()
    var x = 0.0
    var y = 0.0
    var i = 0
    while (i < tokens.size) {
      val cmd = tokens[i].toInt()
      val count = tokens[i + 1].toInt()
      val s = i + 2
      val e = s + count
      i = e
      if (cmd == 72 || cmd == 86) {
        for (k in s until e) {
          if (cmd == 72) x = tokens[k] else y = tokens[k]
          out.add(x)
          out.add(y)
        }
      } else if (cmd == 67 || cmd == 81) {
        val cubic = cmd == 67
        val step = if (cubic) 6 else 4
        var k = s
        while (k + step <= e) {
          val x1 = tokens[k]
          val y1 = tokens[k + 1]
          val x2 = tokens[k + 2]
          val y2 = tokens[k + 3]
          val x3 = if (cubic) tokens[k + 4] else x2
          val y3 = if (cubic) tokens[k + 5] else y2
          var t = 0.125
          while (t <= 1.0) {
            var ax = x + (x1 - x) * t
            var ay = y + (y1 - y) * t
            var bx = x1 + (x2 - x1) * t
            var by = y1 + (y2 - y1) * t
            if (cubic) {
              val cx = x2 + (x3 - x2) * t
              val cy = y2 + (y3 - y2) * t
              ax += (bx - ax) * t
              ay += (by - ay) * t
              bx += (cx - bx) * t
              by += (cy - by) * t
            }
            out.add(ax + (bx - ax) * t)
            out.add(ay + (by - ay) * t)
            t += 0.125
          }
          x = x3
          y = y3
          k += step
        }
      } else if (cmd == 65) {
        var k = s
        while (k + 7 <= e) {
          arc(out, x, y, tokens[k], tokens[k + 1], tokens[k + 3], tokens[k + 4], tokens[k + 5], tokens[k + 6])
          x = tokens[k + 5]
          y = tokens[k + 6]
          k += 7
        }
      } else {
        var k = s
        while (k + 2 <= e) {
          if (cmd == 77 && k == s && out.isNotEmpty()) {
            out.add(Double.NaN)
            out.add(Double.NaN)
          }
          x = tokens[k]
          y = tokens[k + 1]
          out.add(x)
          out.add(y)
          k += 2
        }
      }
    }
    return out.toDoubleArray()
  }

  private fun arc(
    out: MutableList<Double>,
    x1: Double,
    y1: Double,
    rxIn: Double,
    ryIn: Double,
    large: Double,
    sweep: Double,
    x2: Double,
    y2: Double,
  ) {
    var rx = rxIn
    var ry = ryIn
    val hx = (x1 - x2) / 2.0
    val hy = (y1 - y2) / 2.0
    if (rx == 0.0 || ry == 0.0 || (hx == 0.0 && hy == 0.0)) {
      out.add(x2)
      out.add(y2)
      return
    }
    val scale = max(1.0, sqrt((hx * hx) / (rx * rx) + (hy * hy) / (ry * ry)))
    rx *= scale
    ry *= scale
    val numVal = rx * rx * ry * ry - rx * rx * hy * hy - ry * ry * hx * hx
    val denVal = rx * rx * hy * hy + ry * ry * hx * hx
    val k = (if ((large != 0.0) == (sweep != 0.0)) -1.0 else 1.0) * sqrt(max(0.0, numVal / denVal))
    val cx = (k * rx * hy) / ry + (x1 + x2) / 2.0
    val cy = (-k * ry * hx) / rx + (y1 + y2) / 2.0
    val from = atan2((y1 - cy) / ry, (x1 - cx) / rx)
    var turn = atan2((y2 - cy) / ry, (x2 - cx) / rx) - from
    if (sweep != 0.0 && turn < 0.0) turn += 2.0 * PI
    else if (sweep == 0.0 && turn > 0.0) turn -= 2.0 * PI
    for (i in 1..8) {
      out.add(cx + rx * cos(from + (turn * i) / 8.0))
      out.add(cy + ry * sin(from + (turn * i) / 8.0))
    }
  }

  private fun clips(
    x: Double,
    y: Double,
    dx: Double,
    dy: Double,
    l: Double,
    t: Double,
    r: Double,
    b: Double,
  ): Boolean {
    var lo = 0.0
    var hi = 1.0
    for (side in 0 until 4) {
      val p = when (side) {
        0 -> -dx
        1 -> dx
        2 -> -dy
        else -> dy
      }
      val q = when (side) {
        0 -> x - l
        1 -> r - x
        2 -> y - t
        else -> b - y
      }
      if (p == 0.0) {
        if (q < 0.0) hi = -1.0
      } else if (p < 0.0) {
        lo = max(lo, q / p)
      } else {
        hi = min(hi, q / p)
      }
    }
    return lo < hi
  }

  private fun enters(points: DoubleArray, l: Double, t: Double, r: Double, b: Double): Boolean {
    var k = 0
    while (k + 2 < points.size) {
      val x = points[k]
      val y = points[k + 1]
      val x2 = points[k + 2]
      val y2 = points[k + 3]
      if (!((x < l && x2 < l) || (x > r && x2 > r) || (y < t && y2 < t) || (y > b && y2 > b))) {
        if (clips(x, y, x2 - x, y2 - y, l, t, r, b)) return true
      }
      k += 2
    }
    return false
  }

  fun fillUnder(
    d: String,
    tips: DoubleArray,
    fills: List<FillRegion>,
    tokens: DoubleArray? = null,
    crossedOut: BooleanArray? = null,
  ): FillRegion? {
    if (fills.isEmpty()) return null
    val points = if (tokens != null) sample(tokens) else pathPoints(d)
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    val total = points.size + tips.size
    var k = 0
    while (k < total) {
      val x = if (k < points.size) points[k] else tips[k - points.size]
      val y = if (k < points.size) points[k + 1] else tips[k + 1 - points.size]
      if (x < minX) minX = x
      if (x > maxX) maxX = x
      if (y < minY) minY = y
      if (y > maxY) maxY = y
      k += 2
    }
    var holder: FillRegion? = null
    var least = Double.POSITIVE_INFINITY
    for (fill in fills) {
      val l = fill.box[0]
      val t = fill.box[1]
      val r = fill.box[2]
      val b = fill.box[3]
      if (maxX < l + 0.5 || minX > r - 0.5 || maxY < t + 0.5 || minY > b - 0.5) continue
      var touched = enters(points, l + 0.5, t + 0.5, r - 0.5, b - 0.5)
      var tk = 0
      while (tk < tips.size && !touched) {
        touched = tips[tk] > l + 0.5 && tips[tk] < r - 0.5 && tips[tk + 1] > t + 0.5 && tips[tk + 1] < b - 0.5
        tk += 2
      }
      if (!touched) continue
      if (minX < l || maxX > r || minY < t || maxY > b) {
        if (crossedOut != null) crossedOut[0] = true
        return null
      }
      val area = (r - l) * (b - t)
      if (area < least) {
        least = area
        holder = fill
      }
    }
    return holder
  }

  /**
   * Returns `null` when off fills, `""` when it crosses a border, or the resolved FillRegion.
   * Mirrors `fillUnder` returning `Fill | '' | undefined` cleanly for Kotlin callers.
   */
  sealed interface OverFillsResult {
    data object OffFills : OverFillsResult
    data object CrossesBorder : OverFillsResult
    data class Inside(val ink: String, val fill: FillRegion) : OverFillsResult
  }

  fun edgeInk(fill: FillRegion, line: String = ""): String {
    val resolved = if (RE_STROKE_DECL.matcher(line).find()) null else Ink.ink(fill.shape)
    return resolved ?: ""
  }

  fun hollowOn(markers: String, fill: FillRegion): String {
    val m = RE_FILL_DECL.matcher(fill.shape)
    val color = if (m.find()) m.group(1).trim() else ""
    return if (color.isNotEmpty()) markers.replace(" fill=\"var(--_bg)\"", " fill=\"$color\"") else markers
  }

  fun overFills(
    d: String,
    tips: DoubleArray,
    fills: List<FillRegion>,
    line: String = "",
    tokens: DoubleArray? = null,
  ): String? {
    val crossed = booleanArrayOf(false)
    val fill = fillUnder(d, tips, fills, tokens, crossed)
    if (crossed[0]) return ""
    return if (fill != null) edgeInk(fill, line) else null
  }

  fun casing(d: String, markers: String, line: String = "", thick: Boolean = false): String {
    fun decl(prop: String): String? {
      if (!line.contains(prop)) return null
      val pat = RE_DECL_CACHE.computeIfAbsent(prop) { Pattern.compile("[\";]$it:([^;\"]+);") }
      val m = pat.matcher(line)
      return if (m.find()) m.group(1).trim() else null
    }
    val stroke = decl("stroke")
    if (stroke == "none" || stroke == "transparent") return ""
    val width = if (thick) "2.5" else decl("stroke-width")
    var attrs = ""
    val style = StringBuilder()
    if (width != null && RE_WIDTH_PX.matcher(width).matches()) {
      val parsed = jsParseFloat(width)
      if (parsed != 1.0) attrs = " stroke-width=\"${num(parsed + CASE)}\""
    } else if (width != null) {
      style.append("stroke-width:calc(").append(width).append(" + ").append(CASE.toInt()).append("px);")
    }
    for (prop in arrayOf("opacity", "stroke-opacity")) {
      val value = decl(prop)
      if (value != null) style.append(prop).append(':').append(value).append(';')
    }
    val body = "<path d=\"$d\"/>" + markers.replace(" class=\"pele-marker\"", "")
    return if (attrs.isNotEmpty() || style.isNotEmpty()) {
      val styleAttr = if (style.isNotEmpty()) " style=\"$style\"" else ""
      "<g$attrs$styleAttr>$body</g>"
    } else {
      body
    }
  }

  fun edgeCasing(
    path: EdgePath,
    startType: String,
    endType: String,
    line: String = "",
    thick: Boolean = false,
  ): String = casing(
    path.d,
    marker(startType, path.sx, path.sy, path.sdx, path.sdy, "var(--_bg)", "var(--_bg)") +
      marker(endType, path.ex, path.ey, path.edx, path.edy, "var(--_bg)", "var(--_bg)"),
    line,
    thick,
  )

  fun casingsSvg(casings: String): String =
    if (casings.isNotEmpty()) {
      "<g class=\"pele-casings\" fill=\"none\" stroke=\"var(--_bg)\" stroke-width=\"${(1 + CASE.toInt())}\" stroke-linecap=\"round\" stroke-linejoin=\"round\" pointer-events=\"none\">$casings</g>"
    } else {
      ""
    }

  fun edgeLabelSvg(
    id: String,
    label: Label,
    x: Double,
    y: Double,
    attrs: String,
    icons: IconResolver? = null,
  ): String {
    val w = label.width + 8.0
    val h = label.height
    return (
      "<g class=\"pele-edge-label\" data-id=\"${escText(id)}\">" +
        "<rect x=\"${num(x - w / 2.0)}\" y=\"${num(y - h / 2.0)}\" width=\"${num(w)}\" height=\"${num(h)}\" rx=\"3\" fill=\"var(--_bg)\"/>" +
        labelSvg(label, x, y, attrs, icons) +
        "</g>"
      )
  }

  fun loopPath(
    c: io.pele.layout.CNode,
    w: Double,
    h: Double,
    k: Int,
    sideways: Boolean,
    base: Double,
    trim: Double,
    e: LoopEdgeTarget,
  ): EdgePath = loopPath(c.x, c.y, w, h, k, sideways, base, trim, e)

  fun loopPath(
    cx: Double,
    cy: Double,
    w: Double,
    h: Double,
    k: Int,
    sideways: Boolean,
    base: Double,
    trim: Double,
    e: LoopEdgeTarget,
  ): EdgePath {
    val half = (if (sideways) w else h) / 2.0
    val spread = min(half - 4.0, 8.0 + k * 6.0)
    val reach = base + k * 8.0
    val rawLen = hypot(reach, spread)
    val len = if (rawLen == 0.0 || rawLen.isNaN()) 1.0 else rawLen
    fun at(out: Double, along: Double): String =
      if (sideways) "${num(cx + along)},${num(cy + h / 2.0 + out)}" else "${num(cx + w / 2.0 + out)},${num(cy + along)}"
    val tx = (reach / len) * trim
    val ty = (spread / len) * trim
    if (sideways) {
      e.labelX = cx
      e.labelY = cy + h / 2.0 + reach + 4.0 + e.labelH / 2.0
    } else {
      e.labelX = cx + w / 2.0 + reach + 4.0 + e.labelW / 2.0
      e.labelY = cy
    }
    return EdgePath(
      d = "M${at(0.0, -spread)}C${at(reach, -spread * 2.0)} ${at(reach, spread * 2.0)} ${at(tx, spread + ty)}",
      sx = if (sideways) cx - spread else cx + w / 2.0,
      sy = if (sideways) cy + h / 2.0 else cy - spread,
      sdx = if (sideways) 0.0 else -1.0,
      sdy = if (sideways) -1.0 else 0.0,
      ex = if (sideways) cx + spread else cx + w / 2.0,
      ey = if (sideways) cy + h / 2.0 else cy + spread,
      edx = if (sideways) -spread / len else -reach / len,
      edy = if (sideways) -reach / len else -spread / len,
    )
  }
}
