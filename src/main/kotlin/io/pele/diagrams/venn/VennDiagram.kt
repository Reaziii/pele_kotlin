package io.pele.diagrams.venn

import io.pele.detect.DiagramType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Ink
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal class VennSubset(
  val sets: List<String>,
  val size: Double,
  val label: String?,
)

internal class VennText(
  val sets: List<String>,
  val id: String,
  val label: String?,
)

internal class VennStyle(
  val targets: List<String>,
  val styles: List<Pair<String, String>>,
)

internal class VennModel(
  var title: String? = null,
) {
  val subsets = ArrayList<VennSubset>()
  val textNodes = ArrayList<VennText>()
  val styles = ArrayList<VennStyle>()

  private val known = HashSet<String>()
  private var current: List<String>? = null
  var indentMode = false

  fun normalizeText(text: String): String {
    val trimmed = JsHelpers.jsTrim(text)
    return if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
      trimmed.substring(1, trimmed.length - 1)
    } else {
      trimmed
    }
  }

  private fun normalizeIds(ids: List<String>): List<String> =
    ids.map { normalizeText(it) }.sorted()

  fun addSubsetData(ids: List<String>, label: String?, size: Double?) {
    val sets = normalizeIds(ids)
    current = sets
    if (sets.size == 1) known.add(sets[0])
    subsets.add(VennSubset(sets, size ?: (10.0 / (ids.size * ids.size)), label?.let { normalizeText(it) }))
  }

  fun addTextData(ids: List<String>, id: String, label: String?) {
    textNodes.add(VennText(normalizeIds(ids), normalizeText(id), label?.let { normalizeText(it) }))
  }

  fun addStyleData(ids: List<String>, data: List<Pair<String, String>>) {
    val normalized = data.map { (k, v) -> Pair(k, if (v.isNotEmpty()) normalizeText(v) else v) }
    styles.add(VennStyle(normalizeIds(ids), normalized))
  }

  fun validateUnionIdentifiers(ids: List<String>) {
    val unknown = ids.map { normalizeText(it) }.filter { it !in known }
    if (unknown.isNotEmpty()) {
      throw PeleError("unknown set identifier: ${unknown.joinToString(", ")}", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "venn"))
    }
  }

  fun getCurrentSets(): List<String>? = current
}

private object VennTokens {
  const val END = 0
  const val ERROR = 1
  const val EOF = 2
  const val NEWLINE = 3
  const val VENN = 4
  const val TITLE = 5
  const val SET = 6
  const val UNION = 7
  const val TEXT = 8
  const val INDENT_TEXT = 9
  const val STYLE = 10
  const val BRACKET_LABEL = 11
  const val NUMERIC = 12
  const val HEXCOLOR = 13
  const val RGBCOLOR = 14
  const val RGBACOLOR = 15
  const val IDENTIFIER = 16
  const val STRING = 17
  const val COMMA = 18
  const val COLON = 19

  val NAMES = arrayOf(
    "\$end",
    "INVALID",
    "EOF",
    "NEWLINE",
    "VENN",
    "TITLE",
    "SET",
    "UNION",
    "TEXT",
    "INDENT_TEXT",
    "STYLE",
    "BRACKET_LABEL",
    "NUMERIC",
    "HEXCOLOR",
    "RGBCOLOR",
    "RGBACOLOR",
    "IDENTIFIER",
    "STRING",
    "COMMA",
    "COLON",
  )

  private val KEYWORDS = arrayOf(
    "venn-beta" to VENN,
    "set" to SET,
    "union" to UNION,
    "text" to TEXT,
    "style" to STYLE,
  )

  class Lexer(private val src: String, private val db: VennModel) {
    var text = ""
    var start = 0
    private var at = 0
    private var lineStart = false
    private var ended = false
    private val n = src.length

    private fun ch(idx: Int): Int = JsHelpers.charCodeAt(src, idx)

    private fun word(at: Int, w: String): Boolean {
      for (k in w.indices) {
        val c = ch(at + k)
        val wc = w[k].code
        if (c != wc && (c + 32 != wc || c < 65 || c > 90)) return false
      }
      return true
    }

    private fun keyword(at: Int, w: String): Boolean =
      word(at, w) && !Chars.isWord(ch(at + w.length))

    private fun color(open: Int, parts: Int): Int {
      var i = open + 1
      for (part in 0 until parts) {
        while (Chars.isSpace(ch(i))) i++
        val from = i
        while (Chars.isDigit(ch(i)) || ch(i) == 46) i++
        if (i == from) return -1
        while (Chars.isSpace(ch(i))) i++
        if (ch(i) != (if (part == parts - 1) 41 else 44)) return -1
        i++
      }
      return i
    }

    private fun afterLineFeed(at: Int): Boolean {
      var k = at - 1
      while (ch(k) == 32 || ch(k) == 9) k--
      return ch(k) == 10
    }

    private fun lineEnd(from: Int): Int {
      val end = src.indexOf('\n', from)
      return if (end == -1) n else end
    }

    private fun token(type: Int, end: Int): Int {
      text = src.substring(at, end)
      at = end
      return type
    }

    fun next(): Int {
      while (true) {
        var i = at
        start = i
        text = ""
        if (i >= n) {
          if (ended) return END
          ended = true
          return EOF
        }
        val c = ch(i)
        if (c == 37 && ch(i + 1) == 37 && ch(i + 2) != 123) {
          at = lineEnd(i + 2)
          continue
        }
        if (lineStart && word(i, "title") && afterLineFeed(i) &&
          JsHelpers.jsTrim(src.substring(i + 5, lineEnd(i + 5))).isEmpty()
        ) {
          var j = lineEnd(i + 5)
          while (ch(j) == 10 || ch(j) == 13) j++
          at = j
          continue
        }
        if (lineStart) {
          if (c == 32 || c == 9) {
            var j = i + 1
            while (ch(j) == 32 || ch(j) == 9) j++
            at = j
            if (keyword(j, "text") && db.indentMode) {
              at = j + 4
              lineStart = false
              text = src.substring(i, j)
              return INDENT_TEXT
            }
            continue
          }
          if (c != 10 && c != 13) {
            db.indentMode = false
            lineStart = false
          }
        }
        if (c == 10 || c == 13) {
          i++
          while (ch(i) == 10 || ch(i) == 13) i++
          lineStart = true
          return token(NEWLINE, i)
        }
        if (c == 37 && ch(i + 1) == 37) {
          at = lineEnd(i)
          continue
        }
        if (c == 32 || c == 9) {
          i++
          while (ch(i) == 32 || ch(i) == 9) i++
          at = i
          continue
        }
        if (((c or 32) in 97..122) || c == 95) {
          val sep = ch(i + 5)
          if (word(i, "title") && Chars.isSpace(sep) && sep != 10 && sep != 13) {
            var end = i + 6
            while (end < n) {
              val d = ch(end)
              if (d == 35 || d == 10 || d == 59) break
              end++
            }
            if (end > i + 6) return token(TITLE, end)
          }
          for ((w, type) in KEYWORDS) {
            if (keyword(i, w) && ch(i + w.length) != 45) return token(type, i + w.length)
          }
          if (word(i, "rgb")) {
            val alpha = (ch(i + 3) or 32) == 97
            val open = i + (if (alpha) 4 else 3)
            val end = if (ch(open) == 40) color(open, if (alpha) 4 else 3) else -1
            if (end != -1) return token(if (alpha) RGBACOLOR else RGBCOLOR, end)
          }
          i++
          while (Chars.isWord(ch(i)) || ch(i) == 45) i++
          return token(IDENTIFIER, i)
        }
        if (c == 91) {
          if (ch(i + 1) == 34) {
            val quote = src.indexOf('"', i + 2)
            if (quote == -1 || ch(quote + 1) != 93) return ERROR
            at = quote + 2
            text = src.substring(i + 2, quote)
            return BRACKET_LABEL
          }
          var end = i + 1
          while (end < n && ch(end) != 93 && ch(end) != 34) end++
          if (end == i + 1 || ch(end) != 93) return ERROR
          at = end + 1
          text = JsHelpers.jsTrim(src.substring(i + 1, end))
          return BRACKET_LABEL
        }
        if (Chars.isDigit(c) || c == 46 || c == 43 || c == 45) {
          if (c == 43 || c == 45) i++
          val from = i
          while (Chars.isDigit(ch(i))) i++
          if (i > from) {
            if (ch(i) == 46 && Chars.isDigit(ch(i + 1))) {
              i += 2
              while (Chars.isDigit(ch(i))) i++
            }
          } else if (ch(i) == 46 && Chars.isDigit(ch(i + 1))) {
            i += 2
            while (Chars.isDigit(ch(i))) i++
          } else {
            return ERROR
          }
          return token(NUMERIC, i)
        }
        if (c == 35) {
          var end = i + 1
          while (end < i + 9 && Chars.isHex(ch(end))) end++
          return if (end >= i + 4) token(HEXCOLOR, end) else ERROR
        }
        if (c == 34) {
          val quote = src.indexOf('"', i + 1)
          return if (quote == -1) ERROR else token(STRING, quote + 1)
        }
        if (c == 44) return token(COMMA, i + 1)
        if (c == 58) return token(COLON, i + 1)
        return ERROR
      }
    }
  }
}

private object VennParser {
  private const val STATEMENT = "'EOF', 'NEWLINE', 'TITLE', 'SET', 'UNION', 'TEXT', 'INDENT_TEXT', 'STYLE'"
  private const val VALUE = "'NUMERIC', 'IDENTIFIER', 'STRING', 'HEXCOLOR', 'RGBCOLOR', 'RGBACOLOR'"

  fun parse(src: String, db: VennModel) {
    val lexer = VennTokens.Lexer(src, db)
    var type = -1

    fun peek(): Int {
      if (type == -1) type = lexer.next()
      return type
    }

    fun fail(expected: String): Nothing {
      if (peek() == VennTokens.ERROR) throw syntaxError("venn", src, lexer.start, "", lexical = true)
      throw syntaxError("venn", src, lexer.start, "Expecting $expected, got '${VennTokens.NAMES[type]}'")
    }

    fun take(): String {
      type = -1
      return lexer.text
    }

    fun expect(wanted: Int): String {
      if (peek() != wanted) fail("'${VennTokens.NAMES[wanted]}'")
      return take()
    }

    fun identifier(): String {
      if (peek() != VennTokens.IDENTIFIER && type != VennTokens.STRING) fail("'IDENTIFIER', 'STRING'")
      return take()
    }

    fun identifiers(): List<String> {
      val list = ArrayList<String>()
      list.add(identifier())
      while (peek() == VennTokens.COMMA) {
        take()
        list.add(identifier())
      }
      return list
    }

    fun subset(ids: List<String>, union: Boolean) {
      val label = if (peek() == VennTokens.BRACKET_LABEL) take() else null
      var size: Double? = null
      if (peek() == VennTokens.COLON) {
        take()
        size = JsHelpers.jsParseFloat(expect(VennTokens.NUMERIC))
      }
      if (union) {
        if (ids.size < 2) throw PeleError("union requires multiple identifiers", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "venn"))
        db.validateUnionIdentifiers(ids)
      }
      db.addSubsetData(ids, label, size)
      db.indentMode = true
    }

    fun text(sets: () -> List<String>) {
      val kind = peek()
      if (kind != VennTokens.IDENTIFIER && kind != VennTokens.STRING && kind != VennTokens.NUMERIC) {
        fail("'NUMERIC', 'IDENTIFIER', 'STRING'")
      }
      val id = take()
      val label = if (kind != VennTokens.NUMERIC && peek() == VennTokens.BRACKET_LABEL) take() else null
      db.addTextData(sets(), id, label)
    }

    fun style() {
      val ids = identifiers()
      val styles = ArrayList<Pair<String, String>>()
      while (true) {
        val key = expect(VennTokens.IDENTIFIER)
        expect(VennTokens.COLON)
        val value = if (peek() == VennTokens.STRING) {
          take()
        } else {
          val parts = ArrayList<String>()
          while (peek() == VennTokens.IDENTIFIER || (type in VennTokens.NUMERIC..VennTokens.RGBACOLOR)) {
            parts.add(take())
          }
          if (parts.isEmpty()) fail(VALUE)
          parts.joinToString(" ")
        }
        styles.add(Pair(key, value))
        if (peek() != VennTokens.COMMA) break
        take()
      }
      db.addStyleData(ids, styles)
    }

    while (peek() == VennTokens.NEWLINE) take()
    expect(VennTokens.VENN)
    while (true) {
      val statement = peek()
      if (statement == VennTokens.EOF) return
      if (statement < VennTokens.NEWLINE || statement > VennTokens.STYLE || statement == VennTokens.VENN) fail(STATEMENT)
      take()
      when (statement) {
        VennTokens.TITLE -> db.title = lexer.text.substring(6)
        VennTokens.SET -> subset(listOf(identifier()), false)
        VennTokens.UNION -> subset(identifiers(), true)
        VennTokens.TEXT -> {
          val ids = identifiers()
          text { ids }
        }
        VennTokens.INDENT_TEXT -> text {
          db.getCurrentSets() ?: throw PeleError("text requires set", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "venn"))
        }
        VennTokens.STYLE -> style()
      }
    }
  }
}

private object VennLayout {
  private const val TAU = PI * 2.0

  class Circle(val id: String, var x: Double, var y: Double, val r: Double)
  class Spot(val x: Double, val y: Double, val margin: Double)
  private class Corner(val x: Double, val y: Double, val a: Circle, val b: Circle)

  private fun ensurePairwiseSubsets(subsets: List<VennSubset>): List<VennSubset> {
    val present = HashSet<List<String>>()
    val sizes = HashMap<String, Double>()
    for (subset in subsets) {
      present.add(subset.sets.sorted())
      if (subset.sets.size == 1) sizes[subset.sets[0]] = subset.size
    }
    val added = ArrayList<VennSubset>()
    for (subset in subsets) {
      if (subset.sets.size < 3) continue
      val members = subset.sets.sorted()
      for (i in 0 until members.size - 1) {
        for (j in i + 1 until members.size) {
          val pair = listOf(members[i], members[j])
          if (!present.add(pair)) continue
          val a = sizes[pair[0]]
          val b = sizes[pair[1]]
          added.add(VennSubset(pair, if (a != null && b != null) min(a, b) / 4.0 else 2.5, ""))
        }
      }
    }
    return if (added.isNotEmpty()) subsets + added else subsets
  }

  private fun lensArea(r1: Double, r2: Double, d: Double): Double {
    if (d >= r1 + r2) return 0.0
    val small = min(r1, r2)
    if (d <= abs(r1 - r2)) return PI * small * small
    val a1 = r1 * r1 * acos((d * d + r1 * r1 - r2 * r2) / (2.0 * d * r1))
    val a2 = r2 * r2 * acos((d * d + r2 * r2 - r1 * r1) / (2.0 * d * r2))
    val a3 = 0.5 * sqrt(max((-d + r1 + r2) * (d + r1 - r2) * (d - r1 + r2) * (d + r1 + r2), 0.0))
    return a1 + a2 - a3
  }

  private fun distanceForOverlap(r1: Double, r2: Double, area: Double): Double {
    var low = abs(r1 - r2)
    var high = r1 + r2
    if (!(area > 0.0)) return high
    val small = min(r1, r2)
    if (area >= PI * small * small) return low
    for (i in 0 until 48) {
      val mid = (low + high) / 2.0
      if (lensArea(r1, r2, mid) > area) low = mid else high = mid
    }
    return (low + high) / 2.0
  }

  private fun margin(circles: List<Circle>, inside: List<Int>, outside: List<Int>, x: Double, y: Double, floorVal: Double): Double {
    var best = Double.POSITIVE_INFINITY
    for (i in inside) {
      val c = circles[i]
      val dx = x - c.x
      val dy = y - c.y
      val room = c.r - sqrt(dx * dx + dy * dy)
      if (room < best) {
        if (room < floorVal) return room
        best = room
      }
    }
    for (i in outside) {
      val c = circles[i]
      val dx = x - c.x
      val dy = y - c.y
      val room = sqrt(dx * dx + dy * dy) - c.r
      if (room < best) {
        if (room < floorVal) return room
        best = room
      }
    }
    return best
  }

  fun findSpot(circles: List<Circle>, inside: List<Int>, outside: List<Int>): Spot {
    var cx = 0.0
    var cy = 0.0
    var smallest = circles[inside[0]]
    for (i in inside) {
      val c = circles[i]
      cx += c.x / inside.size
      cy += c.y / inside.size
      if (c.r < smallest.r) smallest = c
    }
    val r = smallest.r
    var x = cx
    var y = cy
    var best = margin(circles, inside, outside, x, y, Double.NEGATIVE_INFINITY)
    var off = 0.0
    fun consider(px: Double, py: Double): Boolean {
      val m = margin(circles, inside, outside, px, py, best - r * 1e-9)
      if (!(m > best - r * 1e-9)) return false
      val dist = hypot(px - cx, py - cy)
      if (m > best + r * 1e-9 || dist < off - r * 1e-9) {
        best = m
        off = dist
        x = px
        y = py
        return true
      }
      return false
    }
    val grid = 10
    for (gy in -grid..grid) {
      for (gx in -grid..grid) {
        if (gx * gx + gy * gy <= grid * grid) consider(smallest.x + (gx * r) / grid, smallest.y + (gy * r) / grid)
      }
    }
    var step = r / grid
    var round = 0
    while (round < 40 && step > r * 1e-6) {
      var moved = false
      for (k in 0 until 8) {
        val angle = (k * TAU) / 8.0
        if (consider(x + cos(angle) * step, y + sin(angle) * step)) moved = true
      }
      if (!moved) step /= 2.0
      round++
    }
    return Spot(x, y, best)
  }

  fun layoutCircles(subsets: List<VennSubset>): List<Circle> {
    val sizes = LinkedHashMap<String, Double>()
    for (subset in subsets) for (id in subset.sets) if (!sizes.containsKey(id)) sizes[id] = 10.0
    for (subset in subsets) if (subset.sets.size == 1) sizes[subset.sets[0]] = subset.size

    val index = HashMap<String, Int>(sizes.size)
    val circles = ArrayList<Circle>(sizes.size)
    var largest = 0.0
    for (sz in sizes.values) if (sz.isFinite() && sz > largest) largest = sz
    if (largest == 0.0) largest = 10.0
    val widest = sqrt(largest / PI)
    for ((id, sz) in sizes) {
      index[id] = circles.size
      val r = if (sz.isFinite() && sz > 0.0) sqrt(sz / PI) else 0.0
      circles.add(Circle(id, 0.0, 0.0, max(r, widest * 0.3)))
    }
    val n = circles.size
    if (n < 2) return circles

    val overlaps = LinkedHashMap<Long, Double>()
    for (subset in ensurePairwiseSubsets(subsets)) {
      if (subset.sets.size != 2) continue
      val a = index[subset.sets[0]]!!
      val b = index[subset.sets[1]]!!
      if (a != b) overlaps[min(a, b).toLong() * n + max(a, b)] = subset.size
    }
    val wanted = HashMap<Long, Double>()
    for ((key, area) in overlaps) {
      val a = (key / n).toInt()
      val b = (key % n).toInt()
      wanted[key] = distanceForOverlap(circles[a].r, circles[b].r, area)
    }
    val gap = widest * 0.15
    fun distance(a: Int, b: Int): Double = wanted[a.toLong() * n + b] ?: (circles[a].r + circles[b].r + gap)

    if (n == 2) {
      circles[1].x = distance(0, 1)
      return circles
    }
    if (n == 3) {
      var ab = distance(0, 1)
      var ac = distance(0, 2)
      var bc = distance(1, 2)
      val triple = subsets.any { it.sets.toHashSet().size == 3 }
      for (attempt in 0 until 40) {
        val x = if (ab > 0.0) (ab * ab + ac * ac - bc * bc) / (2.0 * ab) else 0.0
        circles[1].x = ab
        circles[2].x = max(-ac, min(ac, x))
        circles[2].y = sqrt(max(ac * ac - x * x, 0.0))
        if (!triple || findSpot(circles, listOf(0, 1, 2), emptyList()).margin > widest * 0.12) break
        ab *= 0.94
        ac *= 0.94
        bc *= 0.94
      }
      return circles
    }

    var total = 0.0
    for (c in circles) total += 2.0 * c.r + gap
    val rounds = min(300, floor(3e6 / (n.toDouble() * n.toDouble())).toInt())
    if (n <= 64) {
      val ring = total / TAU
      circles.forEachIndexed { i, c ->
        val angle = (i * TAU) / n - PI / 2.0
        c.x = cos(angle) * ring
        c.y = sin(angle) * ring
      }
    } else {
      val columns = ceil(sqrt(n.toDouble())).toInt()
      val cell = 2.0 * widest + gap
      circles.forEachIndexed { i, c ->
        c.x = (i % columns) * cell
        c.y = (i / columns) * cell
      }
    }
    val dx = DoubleArray(n)
    val dy = DoubleArray(n)
    val pulls = IntArray(n)
    for (round in 0 until rounds) {
      dx.fill(0.0)
      dy.fill(0.0)
      pulls.fill(0)
      for (a in 0 until n) {
        for (b in a + 1 until n) {
          val overlap = wanted[a.toLong() * n + b]
          val apart = circles[a].r + circles[b].r + gap
          var ux = circles[b].x - circles[a].x
          var uy = circles[b].y - circles[a].y
          var length = hypot(ux, uy)
          if (overlap == null && length >= apart) continue
          if (length < 1e-9) {
            ux = cos((a + b).toDouble())
            uy = sin((a + b).toDouble())
            length = 1.0
          }
          val move = (length - (overlap ?: apart)) / 2.0 / length
          dx[a] += ux * move
          dy[a] += uy * move
          dx[b] -= ux * move
          dy[b] -= uy * move
          pulls[a]++
          pulls[b]++
        }
      }
      for (i in 0 until n) {
        if (pulls[i] == 0) continue
        circles[i].x += dx[i] / pulls[i]
        circles[i].y += dy[i] / pulls[i]
      }
    }
    return circles
  }

  fun regionPath(circles: List<Circle>): String {
    fun whole(c: Circle): String =
      "M${num(c.x - c.r)},${num(c.y)}A${num(c.r)},${num(c.r)} 0 1 1 ${num(c.x + c.r)},${num(c.y)}A${num(c.r)},${num(c.r)} 0 1 1 ${num(c.x - c.r)},${num(c.y)}Z"
    if (circles.size == 1) return whole(circles[0])
    fun within(x: Double, y: Double, skip: Circle, other: Circle): Boolean {
      for (c in circles) {
        if (c !== skip && c !== other && hypot(x - c.x, y - c.y) > c.r * (1.0 + 1e-9)) return false
      }
      return true
    }
    val corners = ArrayList<Corner>()
    val signs = doubleArrayOf(1.0, -1.0)
    for (i in circles.indices) {
      for (j in i + 1 until circles.size) {
        val a = circles[i]
        val b = circles[j]
        val d = hypot(b.x - a.x, b.y - a.y)
        if (d >= a.r + b.r || d <= abs(a.r - b.r) || d == 0.0) continue
        val along = (a.r * a.r - b.r * b.r + d * d) / (2.0 * d)
        val up = sqrt(max(a.r * a.r - along * along, 0.0))
        val mx = a.x + ((b.x - a.x) * along) / d
        val my = a.y + ((b.y - a.y) * along) / d
        for (sign in signs) {
          val x = mx + (sign * up * (b.y - a.y)) / d
          val y = my - (sign * up * (b.x - a.x)) / d
          if (within(x, y, a, b)) corners.add(Corner(x, y, a, b))
        }
      }
    }
    if (corners.size < 2) {
      var smallest = circles[0]
      for (c in circles) if (c.r < smallest.r) smallest = c
      for (c in circles) {
        if (c !== smallest && hypot(c.x - smallest.x, c.y - smallest.y) + smallest.r > c.r * (1.0 + 1e-9)) return ""
      }
      return whole(smallest)
    }
    var cx = 0.0
    var cy = 0.0
    for (p in corners) {
      cx += p.x / corners.size
      cy += p.y / corners.size
    }
    corners.sortWith(compareBy { atan2(it.y - cy, it.x - cx) })
    val d = StringBuilder()
    for (i in corners.indices) {
      val from = corners[i]
      val to = corners[(i + 1) % corners.size]
      if (i == 0) d.append("M${num(from.x)},${num(from.y)}")
      var arc: Circle? = null
      var large = 0
      var narrowest = Double.POSITIVE_INFINITY
      val candidates = arrayOf(from.a, from.b)
      for (c in candidates) {
        if (c !== to.a && c !== to.b) continue
        val start = atan2(from.y - c.y, from.x - c.x)
        var sweep = atan2(to.y - c.y, to.x - c.x) - start
        if (sweep <= 0.0) sweep += TAU
        val mx = c.x + c.r * cos(start + sweep / 2.0)
        val my = c.y + c.r * sin(start + sweep / 2.0)
        val w = hypot(mx - (from.x + to.x) / 2.0, my - (from.y + to.y) / 2.0)
        if (w < narrowest) {
          narrowest = w
          arc = c
          large = if (sweep > PI) 1 else 0
        }
      }
      if (arc == null) {
        d.append("L${num(to.x)},${num(to.y)}")
      } else {
        d.append("A${num(arc.r)},${num(arc.r)} 0 $large 1 ${num(to.x)},${num(to.y)}")
      }
    }
    return d.append('Z').toString()
  }
}

internal object VennDiagram : Diagram<VennModel> {
  override val type = DiagramType.VENN

  private const val RADIUS = 100.0
  private const val MAX_GROWTH = 1.6
  private val NO_STYLE = Theme.NONE
  private val RE_FILL_OPACITY = Pattern.compile("[\";]fill-opacity:")

  private class RegionLine(
    val id: String?,
    val raw: String,
    val size: Double,
    val base: Int,
    var label: Label,
  )

  private class Region(
    val sets: List<String>,
    val inside: List<Int>,
    val spot: VennLayout.Spot,
    val lines: MutableList<RegionLine>,
    val style: ResolvedStyle,
    val across: Boolean,
  )

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): VennModel {
    val db = VennModel(title = title)
    VennParser.parse(source, db)
    return db
  }

  override fun render(model: VennModel, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val tiny = JsHelpers.jsRound(size * 0.8125)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    val circles = VennLayout.layoutCircles(model.subsets)
    val index = HashMap<String, Int>(circles.size)
    circles.forEachIndexed { i, c -> index[c.id] = i }

    val styles = HashMap<List<String>, LinkedHashMap<String, String>>()
    for (entry in model.styles) {
      val merged = styles.getOrPut(entry.targets) { LinkedHashMap() }
      for ((prop, value) in entry.styles) merged[prop] = value
    }
    fun styleOf(key: List<String>): ResolvedStyle {
      val declared = styles[key] ?: return NO_STYLE
      val list = ArrayList<String>(declared.size)
      for ((prop, value) in declared) list.add("$prop:$value")
      return Theme.resolveStyle(list)
    }

    val neighbors = Array(circles.size) { ArrayList<Int>() }
    for (a in circles.indices) {
      for (b in a + 1 until circles.size) {
        if (hypot(circles[a].x - circles[b].x, circles[a].y - circles[b].y) < circles[a].r + circles[b].r) {
          neighbors[a].add(b)
          neighbors[b].add(a)
        }
      }
    }

    val stated = LinkedHashMap<List<String>, VennSubset>()
    for (subset in model.subsets) stated[subset.sets] = subset
    val regions = LinkedHashMap<List<String>, Region>()
    for ((key, subset) in stated) {
      val sets = subset.sets.distinct()
      val inside = sets.map { index[it]!! }
      val within = inside.toHashSet()
      var smallest = inside[0]
      for (i in inside) if (circles[i].r < circles[smallest].r) smallest = i
      val style = styleOf(key)
      val text = subset.label ?: (if (subset.sets.size == 1) subset.sets[0] else null)
      val base = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val others = neighbors[smallest].filter { it !in within }
      var spot = VennLayout.findSpot(circles, inside, others)
      val across = others.isNotEmpty() && spot.margin < circles[smallest].r * 0.2
      if (across) spot = VennLayout.findSpot(circles, inside, emptyList())
      val region = Region(sets, inside, spot, ArrayList(), style, across)
      if (!text.isNullOrEmpty()) {
        val fontSize = if (sets.size == 1) size else small
        region.lines.add(RegionLine(null, text, fontSize, base, LabelLayout.layoutLabel(text, false, measurer, fontSize, 4000.0, base)))
      }
      regions[key] = region
    }
    for (node in model.textNodes) {
      val raw = node.label ?: node.id
      regions[node.sets]?.lines?.add(
        RegionLine(node.id, raw, tiny, 0, LabelLayout.layoutLabel(raw, false, measurer, tiny, 4000.0)),
      )
    }

    var largest = 0.0
    for (c in circles) if (c.r > largest) largest = c.r
    var scale = if (largest > 0.0) RADIUS / largest else 1.0
    var growth = 1.0
    for (region in regions.values) {
      if (region.spot.margin <= 0.0) continue
      var w = 0.0
      var h = 0.0
      for (line in region.lines) {
        w = max(w, line.label.width)
        h += line.label.height
      }
      val need = hypot(w, h) / 2.0 + 4.0
      growth = max(growth, min(need / (region.spot.margin * scale), MAX_GROWTH))
    }
    scale *= growth

    for (region in regions.values) {
      val room = max(region.spot.margin * scale * 1.8, 72.0)
      for (line in region.lines) {
        if (line.label.width > room) {
          line.label = LabelLayout.layoutLabel(line.raw, false, measurer, line.size, room, line.base)
        }
      }
    }

    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (c in circles) {
      minX = min(minX, (c.x - c.r) * scale)
      minY = min(minY, (c.y - c.r) * scale)
      maxX = max(maxX, (c.x + c.r) * scale)
      maxY = max(maxY, (c.y + c.r) * scale)
    }
    for (region in regions.values) {
      var wide = 0.0
      var tall = 0.0
      for (line in region.lines) {
        wide = max(wide, line.label.width)
        tall += line.label.height
      }
      minX = min(minX, region.spot.x * scale - wide / 2.0)
      maxX = max(maxX, region.spot.x * scale + wide / 2.0)
      minY = min(minY, region.spot.y * scale - tall / 2.0)
      maxY = max(maxY, region.spot.y * scale + tall / 2.0)
    }
    if (circles.isEmpty()) {
      minX = 0.0
      minY = 0.0
      maxX = 0.0
      maxY = 0.0
    }

    val title = LabelLayout.layoutLabel(model.title?.let { model.normalizeText(it) }, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(maxX - minX, title.width)
    val ox = pad + (inner - (maxX - minX)) / 2.0 - minX
    val oy = pad + titleHeight - minY
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val placed = circles.map { VennLayout.Circle(it.id, it.x * scale + ox, it.y * scale + oy, it.r * scale) }

    val setsSvg = StringBuilder()
    placed.forEachIndexed { i, c ->
      val color = Theme.seriesColor(i)
      val style = regions[listOf(c.id)]?.style ?: NO_STYLE
      setsSvg.append(
        "<circle class=\"pele-venn-set\" data-id=\"${escText(c.id)}\" cx=\"${num(c.x)}\" cy=\"${num(c.y)}\" r=\"${num(c.r)}\" " +
          "fill=\"$color\" fill-opacity=\"0.2\" stroke=\"$color\"${style.shape}/>",
      )
    }

    val painted = regions.values.filter { it.sets.size > 1 && it.style.shape.isNotEmpty() }
    fun under(region: Region): String {
      if (region.across) return ""
      var fill = if (region.sets.size == 1 && RE_FILL_OPACITY.matcher(region.style.shape).find()) region.style.shape else ""
      for (other in painted) {
        if (other.sets.all { it in region.sets }) fill = other.style.shape
      }
      return fill
    }

    val overlaps = StringBuilder()
    val labels = StringBuilder()
    for (region in regions.values) {
      val id = escText(region.sets.joinToString("|"))
      if (region.sets.size > 1 && region.style.shape.isNotEmpty()) {
        val d = VennLayout.regionPath(region.inside.map { placed[it] })
        if (d.isNotEmpty()) {
          overlaps.append("<path class=\"pele-venn-overlap\" data-id=\"$id\" d=\"$d\" fill=\"none\"${region.style.shape}/>")
        }
      }
      var total = 0.0
      for (line in region.lines) total += line.label.height
      if (total == 0.0) continue
      val x = region.spot.x * scale + ox
      var y = region.spot.y * scale + oy - total / 2.0
      val fill = under(region)
      val content = StringBuilder()
      for (line in region.lines) {
        val own = if (line.id == null) region.style.text else styleOf(listOf(line.id)).text
        val color = Ink.ink(fill, own)
        val colorAttr = if (color != null) " fill=\"$color\"" else ""
        val attrs = if (line.id == null) {
          val sizeAttr = if (line.size == size) "" else " font-size=\"${JsHelpers.jsNumberString(line.size)}\""
          " class=\"pele-label\"$sizeAttr$colorAttr$own"
        } else {
          " class=\"pele-venn-text\" data-id=\"${escText(line.id)}\" font-size=\"${JsHelpers.jsNumberString(tiny)}\" fill=\"${color ?: "var(--_m)"}\"$own"
        }
        content.append(labelSvg(line.label, x, y + line.label.height / 2.0, attrs))
        y += line.label.height
      }
      labels.append("<g class=\"pele-venn-region\" data-id=\"$id\">$content</g>")
    }

    val svg = Root.svgDocument(
      "venn",
      width,
      height,
      size,
      options,
      io.pele.svg.Accessible(),
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g class=\"pele-venn-sets\">$setsSvg</g>" +
        (if (overlaps.isNotEmpty()) "<g class=\"pele-venn-overlaps\">$overlaps</g>" else "") +
        (if (labels.isNotEmpty()) "<g class=\"pele-venn-labels\">$labels</g>" else ""),
    )
    return Rendered(svg = svg, width = width, height = height, links = ArrayList())
  }
}
