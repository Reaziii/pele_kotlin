package io.pele.diagrams.sankey

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.errors.Edit
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.inputOffset
import io.pele.errors.replacements
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Entities
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal class SankeyNode(
  val id: String,
  val index: Int,
)

internal class SankeyLink(
  val source: SankeyNode,
  val target: SankeyNode,
  val value: Double,
)

internal class SankeyModel(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
) {
  val nodes = ArrayList<SankeyNode>()
  val links = ArrayList<SankeyLink>()
  private val lookup = HashMap<String, SankeyNode>()

  fun findOrCreateNode(id: String): SankeyNode {
    return lookup.getOrPut(id) {
      SankeyNode(id, nodes.size).also { nodes.add(it) }
    }
  }

  fun addLink(source: SankeyNode, target: SankeyNode, value: Double) {
    links.add(SankeyLink(source, target, value))
  }
}

private object SankeyTokens {
  const val END = 0
  const val STUCK = 1
  const val SANKEY = 2
  const val NEWLINE = 3
  const val COMMA = 4
  const val DQUOTE = 5
  const val NON_ESCAPED_TEXT = 6
  const val ESCAPED_TEXT = 7
  const val EOF = 8

  val NAMES = arrayOf(
    "\$end",
    "STUCK",
    "SANKEY",
    "NEWLINE",
    "COMMA",
    "DQUOTE",
    "NON_ESCAPED_TEXT",
    "ESCAPED_TEXT",
    "EOF",
  )

  private const val S_INITIAL = 0
  private const val S_CSV = 1
  private const val S_ESCAPED_TEXT = 2

  class Result(
    val types: IntArray,
    val texts: List<String>,
    val starts: IntArray,
  )

  private fun isTextData(c: Int): Boolean {
    return (c in 32..126 && c != 34 && c != 44) ||
      (c in 0xa0..0xd7ff) ||
      (c in 0xe000..0xfffd) ||
      (c in 0x10000..0x10ffff)
  }

  private fun isWordCode(c: Int): Boolean =
    (c in 48..57) || (c in 65..90) || (c in 97..122) || c == 95

  fun tokenize(src: String): Result {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val stack = IntArray(n + 4)
    var sp = 0
    var state = S_INITIAL
    var p = 0

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun keyword(word: String): Boolean {
      if (p + word.length > n) return false
      if (!src.regionMatches(p, word, 0, word.length, ignoreCase = true)) return false
      val next = if (p + word.length < n) src[p + word.length].code else -1
      return !isWordCode(next)
    }

    while (p < n) {
      val c = src[p].code
      val start = p
      var q = p
      if (state == S_ESCAPED_TEXT) {
        if (c == 34 && JsHelpers.charCodeAt(src, p + 1) != 34) {
          if (sp > 0) state = stack[--sp]
          emit(DQUOTE, p, p + 1)
          continue
        }
        while (q < n) {
          val d = src.codePointAt(q)
          if (isTextData(d) || d == 44 || d == 13 || d == 10) {
            q += if (d > 0xffff) 2 else 1
          } else if (d == 34 && JsHelpers.charCodeAt(src, q + 1) == 34) {
            q += 2
          } else {
            break
          }
        }
        emit(ESCAPED_TEXT, p, q)
      } else {
        if (state == S_INITIAL && (c or 32) == 115) {
          val len = when {
            keyword("sankey-beta") -> 11
            keyword("sankey") -> 6
            else -> 0
          }
          if (len > 0) {
            stack[sp++] = state
            state = S_CSV
            emit(SANKEY, p, p + len)
            continue
          }
        }
        if (c == 10 || (c == 13 && JsHelpers.charCodeAt(src, p + 1) == 10)) {
          emit(NEWLINE, p, if (c == 10) p + 1 else p + 2)
          continue
        }
        if (c == 44) {
          emit(COMMA, p, p + 1)
          continue
        }
        if (c == 34) {
          stack[sp++] = state
          state = S_ESCAPED_TEXT
          emit(DQUOTE, p, p + 1)
          continue
        }
        while (q < n) {
          val d = src.codePointAt(q)
          if (!isTextData(d)) break
          q += if (d > 0xffff) 2 else 1
        }
        emit(NON_ESCAPED_TEXT, p, q)
      }
      if (q == start) {
        emit(STUCK, p, p)
        return Result(types.toIntArray(), texts, starts.toIntArray())
      }
    }

    emit(if (state == S_ESCAPED_TEXT) ESCAPED_TEXT else EOF, n, n)
    emit(END, n, n)
    return Result(types.toIntArray(), texts, starts.toIntArray())
  }
}

private object SankeyParser {
  private val RE_LINE_BREAKS = Pattern.compile("[\\n\\r]+")

  private fun isBlank(c: Int): Boolean {
    if (c < 0 || c == 10 || c == 13) return false
    if (c < 128) return c == 32 || c == 9 || c == 11 || c == 12
    return c == 0xa0 ||
      c == 0x1680 ||
      (c in 0x2000..0x200a) ||
      c == 0x2028 ||
      c == 0x2029 ||
      c == 0x202f ||
      c == 0x205f ||
      c == 0x3000 ||
      c == 0xfeff
  }

  private fun hasInvalidXmlChar(s: String): Boolean {
    var i = 0
    val n = s.length
    while (i < n) {
      val ch = s[i]
      val c = ch.code
      if (Character.isHighSurrogate(ch)) {
        if (i + 1 < n && Character.isLowSurrogate(s[i + 1])) {
          i += 2
          continue
        }
        return true
      }
      if (Character.isLowSurrogate(ch)) return true
      if ((c in 0x00..0x08) || c == 0x0b || c == 0x0c || (c in 0x0e..0x1f) || c == 0xfffe || c == 0xffff) {
        return true
      }
      i++
    }
    return false
  }

  private fun trimRows(text: String, edits: MutableList<Edit>): String {
    var end = text.length
    while (end > 0 && isBlank(text[end - 1].code)) end--
    val out = StringBuilder()
    var kept = 0
    var quoted = false
    var i = 0
    while (i < end) {
      val c = text[i].code
      if (quoted) {
        if (c == 34) {
          if (i + 1 < text.length && text[i + 1].code == 34) i++
          else quoted = false
        }
        i++
      } else if (c == 34) {
        quoted = true
        i++
      } else if (isBlank(c)) {
        var j = i + 1
        while (j < text.length && isBlank(text[j].code)) j++
        val p = if (i > 0) text[i - 1].code else -1
        val q = if (j < text.length) text[j].code else -1
        if (i == 0 || q == 10 || q == 13 || ((p == 10 || p == 13) && q != 44)) {
          out.append(text, kept, i)
          edits.add(Edit(i, j, 0))
          kept = j
        }
        i = j
      } else {
        i++
      }
    }
    if (end < text.length) edits.add(Edit(end, text.length, 0))
    return out.append(text, kept, text.length.coerceAtMost(end)).toString()
  }

  fun prepareTextForParsing(text: String, steps: MutableList<List<Edit>>? = null): String {
    val edits = ArrayList<Edit>()
    val rows = trimRows(text, edits)
    val collapsed = RE_LINE_BREAKS.matcher(rows).replaceAll("\n")
    val trimmed = JsHelpers.jsTrim(collapsed)
    if (steps != null) {
      val lead = collapsed.length - JsHelpers.jsTrimStart(collapsed).length
      steps.add(edits)
      steps.add(replacements(rows, RE_LINE_BREAKS, 1))
      steps.add(listOf(Edit(0, lead, 0), Edit(lead + trimmed.length, collapsed.length, 0)))
    }
    return trimmed
  }

  fun parse(src: String, db: SankeyModel, source: String) {
    val tokens = SankeyTokens.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun error(at: Int, detail: String): PeleError {
      val steps = ArrayList<List<Edit>>()
      if (source != src) prepareTextForParsing(source, steps)
      val offset = if (at > 0 && at >= src.length) {
        inputOffset(steps, src.length - 1) + 1
      } else {
        inputOffset(steps, at)
      }
      return syntaxError("sankey", source, offset, detail)
    }

    fun fail(expected: String): Nothing {
      val t = types[i]
      val got = if (t == SankeyTokens.STUCK) SankeyTokens.NAMES[types[i - 1]] else SankeyTokens.NAMES[t]
      throw error(starts[i], "Expecting $expected, got '$got'")
    }

    fun expect(type: Int, also: String = "") {
      if (types[i] != type) fail("'${SankeyTokens.NAMES[type]}'$also")
      i++
    }

    fun field(): String {
      if (types[i] == SankeyTokens.NON_ESCAPED_TEXT) return texts[i++]
      if (types[i] != SankeyTokens.DQUOTE) fail("'DQUOTE', 'NON_ESCAPED_TEXT'")
      i++
      if (types[i] != SankeyTokens.ESCAPED_TEXT) fail("'ESCAPED_TEXT'")
      val text = texts[i++]
      expect(SankeyTokens.DQUOTE)
      return text
    }

    fun name(): String {
      val start = starts[i]
      val text = JsHelpers.jsTrim(field()).replace("\"\"", "\"")
      if (hasInvalidXmlChar(Entities.decodeEntities(text))) {
        throw error(start, "Invalid XML character in node name")
      }
      return text
    }

    expect(SankeyTokens.SANKEY)
    expect(SankeyTokens.NEWLINE)
    while (true) {
      val from = name()
      expect(SankeyTokens.COMMA, ", 'NEWLINE', 'EOF'")
      val to = name()
      expect(SankeyTokens.COMMA, ", 'NEWLINE', 'EOF'")
      val start = starts[i]
      val value = JsHelpers.jsParseFloat(field())
      if (!value.isFinite()) throw error(start, "Expecting a number")
      val sourceNode = db.findOrCreateNode(from)
      val targetNode = db.findOrCreateNode(to)
      db.addLink(sourceNode, targetNode, value)
      if (types[i] != SankeyTokens.NEWLINE) break
      i++
    }
    if (types[i] == SankeyTokens.EOF) i++
    if (types[i] != SankeyTokens.END) fail("'NEWLINE', 'EOF'")
  }
}

private object SankeyLayout {
  private const val PASSES = 6

  class PlacedNode(
    val layer: Int,
    val value: Double,
    val x: Double,
    var y: Double = 0.0,
    var height: Double = 0.0,
  )

  class PlacedLink(
    val source: Int,
    val target: Int,
    val value: Double,
    var thickness: Double = 0.0,
    var sourceY: Double = 0.0,
    var targetY: Double = 0.0,
  )

  class Result(
    val nodes: List<PlacedNode>,
    val links: List<PlacedLink>,
  )

  private fun sortInts(list: MutableList<Int>, compare: (Int, Int) -> Int) {
    if (list.size > 8) {
      list.sortWith { a, b -> compare(a, b) }
      return
    }
    for (i in 1 until list.size) {
      val item = list[i]
      var j = i - 1
      while (j >= 0 && compare(list[j], item) > 0) {
        list[j + 1] = list[j]
        j--
      }
      list[j + 1] = item
    }
  }

  private fun cmpDoubleOrIdx(diff: Double, a: Int, b: Int): Int =
    when {
      diff < 0.0 -> -1
      diff > 0.0 -> 1
      else -> a - b
    }

  fun layout(
    model: SankeyModel,
    width: Double,
    height: Double,
    nodeWidth: Double,
    nodePadding: Double,
    labelHeight: Double,
    alignment: String,
  ): Result {
    val n = model.nodes.size
    val links = model.links.map { link ->
      PlacedLink(
        source = link.source.index,
        target = link.target.index,
        value = if (link.value.isFinite() && link.value > 0.0) link.value else 0.0,
      )
    }
    val outgoing = Array(n) { ArrayList<Int>() }
    val incoming = Array(n) { ArrayList<Int>() }
    for (k in links.indices) {
      outgoing[links[k].source].add(k)
      incoming[links[k].target].add(k)
    }

    val depth = IntArray(n)
    val pending = IntArray(n)
    val order = IntArray(n)
    var orderSize = 0
    for (i in 0 until n) {
      pending[i] = incoming[i].size
      if (pending[i] == 0) order[orderSize++] = i
    }
    var q = 0
    while (q < orderSize) {
      val i = order[q++]
      for (k in outgoing[i]) {
        val t = links[k].target
        if (depth[t] < depth[i] + 1) depth[t] = depth[i] + 1
        if (--pending[t] == 0) order[orderSize++] = t
      }
    }
    if (orderSize < n) {
      var stuck = 0
      while (pending[stuck] == 0) stuck++
      val seen = BooleanArray(n)
      while (!seen[stuck]) {
        seen[stuck] = true
        for (k in incoming[stuck]) {
          if (pending[links[k].source] > 0) {
            stuck = links[k].source
            break
          }
        }
      }
      throw PeleError(
        "Sankey diagrams cannot have circular links, and \"${model.nodes[stuck].id}\" is part of one.",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "sankey"),
      )
    }

    var layers = 1
    for (i in 0 until n) if (depth[i] + 1 > layers) layers = depth[i] + 1
    val reach = IntArray(n)
    for (qi in n - 1 downTo 0) {
      val i = order[qi]
      for (k in outgoing[i]) {
        if (reach[i] < reach[links[k].target] + 1) reach[i] = reach[links[k].target] + 1
      }
    }

    var largest = 0.0
    for (link in links) if (link.value > largest) largest = link.value
    val unit = if (largest > 0.0) 1.0 / largest else 0.0

    val nodes = ArrayList<PlacedNode>(n)
    val flow = DoubleArray(n)
    val columns = Array(layers) { ArrayList<Int>() }
    val step = if (layers > 1) (width - nodeWidth) / (layers - 1) else 0.0
    for (i in 0 until n) {
      val layer = when (alignment) {
        "left" -> depth[i]
        "right" -> layers - 1 - reach[i]
        "center" -> {
          var l = depth[i]
          if (incoming[i].isEmpty() && outgoing[i].isNotEmpty()) {
            l = layers
            for (k in outgoing[i]) {
              if (depth[links[k].target] - 1 < l) l = depth[links[k].target] - 1
            }
          }
          l
        }
        else -> if (outgoing[i].isNotEmpty()) depth[i] else layers - 1
      }
      var into = 0.0
      var out = 0.0
      var value = 0.0
      var valueOut = 0.0
      for (k in incoming[i]) {
        into += links[k].value * unit
        value += links[k].value
      }
      for (k in outgoing[i]) {
        out += links[k].value * unit
        valueOut += links[k].value
      }
      flow[i] = max(into, out)
      nodes.add(PlacedNode(layer = layer, value = max(value, valueOut), x = layer * step))
      columns[layer].add(i)
    }

    var tallest = 1
    for (col in columns) if (col.size > tallest) tallest = col.size
    val gap = if (tallest > 1) min(nodePadding, height / (tallest - 1)) else nodePadding
    var scale = Double.POSITIVE_INFINITY
    for (col in columns) {
      var sum = 0.0
      for (i in col) sum += flow[i]
      if (sum > 0.0) scale = min(scale, (height - (col.size - 1) * gap) / sum)
    }
    if (!scale.isFinite() || scale < 0.0) scale = 0.0

    var claim = max(0.0, labelHeight - gap)
    fun fits(s: Double): Boolean {
      for (col in columns) {
        var extent = (col.size - 1) * gap
        for (i in col) extent += max(flow[i] * s, claim)
        if (extent > height + 1e-6) return false
      }
      return true
    }
    if (claim > 0.0 && !fits(scale)) {
      if (fits(0.0)) {
        var low = 0.0
        for (k in 0 until 40) {
          val mid = (low + scale) / 2.0
          if (fits(mid)) low = mid else scale = mid
        }
        scale = low
      } else {
        claim = 0.0
      }
    }

    val margin = DoubleArray(n)
    for (link in links) link.thickness = link.value * unit * scale
    for (col in columns) {
      var y = 0.0
      for (i in col) {
        nodes[i].height = flow[i] * scale
        margin[i] = max(0.0, claim - nodes[i].height) / 2.0
        nodes[i].y = y + margin[i]
        y += nodes[i].height + 2.0 * margin[i] + gap
      }
      val spare = (height - y + gap) / (col.size + 1)
      for (k in col.indices) nodes[col[k]].y += spare * (k + 1)
    }

    fun center(i: Int): Double = nodes[i].y + nodes[i].height / 2.0

    val sourceOffset = DoubleArray(links.size)
    val targetOffset = DoubleArray(links.size)
    val byTarget: (Int, Int) -> Int = { a, b -> cmpDoubleOrIdx(center(links[a].target) - center(links[b].target), a, b) }
    val bySource: (Int, Int) -> Int = { a, b -> cmpDoubleOrIdx(center(links[a].source) - center(links[b].source), a, b) }
    val byCenter: (Int, Int) -> Int = { a, b -> cmpDoubleOrIdx(center(a) - center(b), a, b) }

    fun stackOut(i: Int) {
      var y = 0.0
      sortInts(outgoing[i], byTarget)
      for (k in outgoing[i]) {
        sourceOffset[k] = y + links[k].thickness / 2.0
        y += links[k].thickness
      }
    }

    fun stackIn(i: Int) {
      var y = 0.0
      sortInts(incoming[i], bySource)
      for (k in incoming[i]) {
        targetOffset[k] = y + links[k].thickness / 2.0
        y += links[k].thickness
      }
    }

    fun stackAll() {
      for (i in 0 until n) {
        stackOut(i)
        stackIn(i)
      }
    }

    fun settle(column: MutableList<Int>, pull: Double, forward: Boolean) {
      for (i in column) {
        val list = if (forward) incoming[i] else outgoing[i]
        if (list.isEmpty()) continue
        if (forward) stackIn(i) else stackOut(i)
        var weighted = 0.0
        var weight = 0.0
        var plain = 0.0
        for (k in list) {
          val level = if (forward) {
            nodes[links[k].source].y + sourceOffset[k] - targetOffset[k]
          } else {
            nodes[links[k].target].y + targetOffset[k] - sourceOffset[k]
          }
          weighted += level * links[k].thickness
          weight += links[k].thickness
          plain += center(if (forward) links[k].source else links[k].target) - nodes[i].height / 2.0
        }
        val wanted = if (weight > 0.0) weighted / weight else plain / list.size
        nodes[i].y += (wanted - nodes[i].y) * pull
      }
      sortInts(column, byCenter)
      var y = 0.0
      for (i in column) {
        if (nodes[i].y - margin[i] < y) nodes[i].y = y + margin[i]
        y = nodes[i].y + nodes[i].height + margin[i] + gap
      }
      y = height
      for (k in column.size - 1 downTo 0) {
        val i = column[k]
        if (nodes[i].y + nodes[i].height + margin[i] > y) nodes[i].y = y - nodes[i].height - margin[i]
        y = nodes[i].y - margin[i] - gap
      }
    }

    stackAll()
    for (pass in 0 until PASSES) {
      val pull = 0.99.pow(pass)
      for (l in layers - 2 downTo 0) settle(columns[l], pull, false)
      stackAll()
      for (l in 1 until layers) settle(columns[l], pull, true)
      stackAll()
    }
    for (k in links.indices) {
      links[k].sourceY = nodes[links[k].source].y + sourceOffset[k]
      links[k].targetY = nodes[links[k].target].y + targetOffset[k]
    }
    return Result(nodes, links)
  }
}

internal object SankeyDiagram : Diagram<SankeyModel> {
  override val type = DiagramType.SANKEY

  private const val LABEL_GAP = 6.0
  private const val VALUE_GAP = 15.0
  private const val LABEL_ROOM = 1.8
  private const val CAREFUL = 300

  private val RE_STYLE_FILL = Pattern.compile("^ style=\"fill:(.*);\"$")
  private val RE_PREFIX_OK = Pattern.compile("^[\\w-]+$")

  private class LabelPos(
    val value: String,
    val width: Double,
    var after: Boolean,
    var left: Double,
    var y: Double,
  )

  private fun contentId(text: String): String {
    var a = 0x811c9dc5.toInt()
    var b = 5381
    for (i in text.indices) {
      val c = text[i].code
      a = (a xor c) * 0x01000193
      b = b * 33 + c
    }
    return (a.toLong() and 0xffffffffL).toString(36) + (b.toLong() and 0xffffffffL).toString(36)
  }

  private fun numberOption(conf: Map<*, *>, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val v = (conf[key] as? Number)?.toDouble()
    return if (v != null && v >= minVal) min(v, maxVal) else fallback
  }

  private fun textOption(conf: Map<*, *>, key: String): String {
    val v = conf[key]
    return when {
      v is String -> v
      v is Number && v.toDouble().isFinite() -> JsHelpers.jsNumberString(v.toDouble())
      else -> ""
    }
  }

  private fun rounded(value: Double): Double =
    if (abs(value) < 1e15) JsHelpers.jsRound(value * 100.0) / 100.0 else value

  private fun fillStyle(color: Any?): String =
    if (color is String) Theme.resolveStyle(listOf("fill:$color")).shape else ""

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): SankeyModel {
    val db = SankeyModel(title = title)
    SankeyParser.parse(SankeyParser.prepareTextForParsing(source), db, source)
    return db
  }

  override fun render(model: SankeyModel, config: Config, options: RenderOptions): Rendered {
    val conf = (config["sankey"] as? Map<*, *>) ?: emptyMap<String, Any?>()
    val natural = numberOption(conf, "width", 600.0, 1.0, 10000.0)
    return FitWidth.fitWidth(options, natural, 160.0) { chartWidth, _ ->
      draw(model, conf, options, chartWidth, natural)
    }
  }

  private fun draw(
    model: SankeyModel,
    conf: Map<*, *>,
    options: RenderOptions,
    chartWidth: Double,
    natural: Double,
  ): Rendered {
    val size = options.fontSize ?: 16.0
    val least = JsHelpers.jsRound(size * 0.625)
    var small = max(least, JsHelpers.jsRound(size * 0.875 * min(1.0, chartWidth / natural)))
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    val chartHeight = numberOption(conf, "height", 400.0, 1.0, 10000.0)
    val nodeWidth = min(numberOption(conf, "nodeWidth", 10.0, 1.0, 200.0), chartWidth)
    val showValues = conf["showValues"] != false
    val prefix = Entities.decodeEntities(textOption(conf, "prefix"))
    val suffix = Entities.decodeEntities(textOption(conf, "suffix"))
    val outlined = conf["labelStyle"] == "outlined"
    val alignment = when (conf["nodeAlignment"]) {
      "left", "right", "center" -> conf["nodeAlignment"] as String
      else -> "justify"
    }
    val linkColor = (conf["linkColor"] as? String) ?: "gradient"
    val nodePadding = numberOption(conf, "nodePadding", 12.0, 0.0, 200.0) + (if (showValues) VALUE_GAP else 0.0)

    fun lay(labelSize: Double): SankeyLayout.Result =
      SankeyLayout.layout(model, chartWidth, chartHeight, nodeWidth, nodePadding, labelSize * 1.15, alignment)

    var layout = lay(small)
    val rows = HashMap<Int, Int>()
    var fullest = 1
    for (node in layout.nodes) {
      val count = (rows[node.layer] ?: 0) + 1
      rows[node.layer] = count
      if (count > fullest) fullest = count
    }
    val crowded = max(least, JsHelpers.jsRound(chartHeight / fullest / LABEL_ROOM))
    if (crowded < small) {
      small = crowded
      layout = lay(small)
    }
    val nodes = layout.nodes
    val links = layout.links
    val lineHeight = small * 1.5

    val custom = HashMap<String, String>()
    val rawNodeColors = conf["nodeColors"]
    if (rawNodeColors is Map<*, *>) {
      for ((k, v) in rawNodeColors) {
        if (k is String) {
          val s = fillStyle(v)
          if (s.isNotEmpty()) custom[k] = s
        }
      }
    }
    fun nodeStyle(i: Int): String = custom[model.nodes[i].id] ?: ""
    fun nodeColor(i: Int): String {
      val m = RE_STYLE_FILL.matcher(nodeStyle(i))
      return if (m.find()) m.group(1) else Theme.seriesColor(i)
    }

    var central = 0
    var most = 0.0
    for (node in nodes) {
      if (node.value > most) {
        most = node.value
        central = node.layer
      }
    }
    var minX = 0.0
    var maxX = chartWidth
    var minY = 0.0
    var maxY = chartHeight
    val labels = List(nodes.size) { i ->
      val node = nodes[i]
      val name = Entities.decodeEntities(model.nodes[i].id)
      val value = if (showValues) "$prefix${JsHelpers.jsNumberString(rounded(node.value))}$suffix" else ""
      val w = measurer.width(if (value.isNotEmpty()) "$name $value" else name, small, 0)
      val after = if (outlined) node.layer >= central else node.x < chartWidth / 2.0
      val x = if (after) node.x + nodeWidth + LABEL_GAP else node.x - LABEL_GAP
      val y = node.y + node.height / 2.0
      minX = min(minX, if (after) x else x - w)
      maxX = max(maxX, if (after) x + w else x)
      minY = min(minY, y - small * 0.75)
      maxY = max(maxY, y + small * 0.75)
      LabelPos(value, w, after, if (after) x else x - w, y)
    }

    val bands = HashMap<Double, MutableList<LabelPos>>()
    if (nodes.size <= CAREFUL) {
      for (label in labels) {
        val band = floor(label.y / lineHeight)
        for (d in -2..2) {
          bands.getOrPut(band + d) { ArrayList() }.add(label)
        }
      }
    }

    val labelsOut = StringBuilder()
    val nodesOut = StringBuilder()
    for (i in nodes.indices) {
      val node = nodes[i]
      val id = model.nodes[i].id
      val name = Entities.decodeEntities(id)
      val h = max(node.height, 1.0)
      nodesOut.append(
        "<rect class=\"pele-sankey-node\" data-id=\"${escText(id)}\" x=\"${num(node.x)}\" y=\"${num(node.y)}\" " +
          "width=\"${num(nodeWidth)}\" height=\"${num(h)}\" rx=\"${num(min(2.0, h / 2.0))}\" " +
          "fill=\"${Theme.seriesColor(i)}\"${nodeStyle(i)}/>",
      )

      val label = labels[i]
      fun overlapsLabel(left: Double, y: Double): Boolean {
        val nearby = bands[floor(y / lineHeight)] ?: return false
        for (other in nearby) {
          if (other !== label &&
            abs(other.y - y) < lineHeight &&
            left < other.left + other.width + LABEL_GAP &&
            left + label.width > other.left - LABEL_GAP
          ) {
            return true
          }
        }
        return false
      }

      if (nodes.size <= CAREFUL && overlapsLabel(label.left, label.y)) {
        val dys = doubleArrayOf(0.0, -lineHeight, lineHeight)
        val sides = booleanArrayOf(label.after, !label.after)
        var placedLabel = false
        for (dy in dys) {
          for (after in sides) {
            val left = if (after) node.x + nodeWidth + LABEL_GAP else node.x - LABEL_GAP - label.width
            val y = label.y + dy
            if (overlapsLabel(left, y) || left < minX || left + label.width > maxX || y - small * 0.75 < minY || y + small * 0.75 > maxY) {
              continue
            }
            var hitsBar = false
            for (j in nodes.indices) {
              if (j == i) continue
              val bar = nodes[j]
              if (left < bar.x + nodeWidth + LABEL_GAP &&
                left + label.width > bar.x - LABEL_GAP &&
                y - small * 0.75 < bar.y + bar.height &&
                y + small * 0.75 > bar.y
              ) {
                hitsBar = true
                break
              }
            }
            if (hitsBar) continue
            val own = max(0.0, max(node.y - y, y - node.y - node.height))
            var nearerOther = false
            for (j in nodes.indices) {
              if (j == i) continue
              val bar = nodes[j]
              if (bar.x == node.x && max(0.0, max(bar.y - y, y - bar.y - bar.height)) <= own) {
                nearerOther = true
                break
              }
            }
            if (nearerOther) continue
            label.left = left
            label.y = y
            label.after = after
            placedLabel = true
            break
          }
          if (placedLabel) break
        }
      }

      val x = if (label.after) node.x + nodeWidth + LABEL_GAP else node.x - LABEL_GAP
      val position = " x=\"${num(x)}\" y=\"${num(label.y + small * 0.35)}\" text-anchor=\"${if (label.after) "start" else "end"}\""
      val text = esc(name) + if (label.value.isNotEmpty()) " <tspan class=\"pele-sankey-value\" fill=\"var(--_m)\">${esc(label.value)}</tspan>" else ""
      labelsOut.append("<g class=\"pele-label\" data-id=\"${escText(id)}\">")
      if (outlined) {
        labelsOut.append(
          "<text$position fill=\"none\" stroke=\"var(--_bg)\" stroke-width=\"3\" stroke-linejoin=\"round\">" +
            "${esc(name)}${if (label.value.isNotEmpty()) " ${esc(label.value)}" else ""}</text>",
        )
      }
      labelsOut.append("<text$position>$text</text></g>")
    }

    val fixed = if (linkColor == "gradient" || linkColor == "source" || linkColor == "target") "" else fillStyle(linkColor)
    val idPrefix = options.idPrefix ?: ""
    val gradient = linkColor == "gradient" && RE_PREFIX_OK.matcher(idPrefix).matches()
    val gradients = LinkedHashMap<String, String>()
    val linksOut = StringBuilder()
    for (link in links) {
      val end = if (linkColor == "target") link.target else link.source
      val half = max(link.thickness, 1.0) / 2.0
      val x0 = nodes[link.source].x + nodeWidth
      val x1 = nodes[link.target].x
      var paint = "fill=\"${Theme.seriesColor(end)}\"${fixed.ifEmpty { nodeStyle(end) }}"
      if (gradient) {
        val stops = "x1=\"${num(x0)}\" x2=\"${num(x1)}\"><stop offset=\"0\" stop-color=\"${nodeColor(link.source)}\"/>" +
          "<stop offset=\"1\" stop-color=\"${nodeColor(link.target)}\"/>"
        val id = "$idPrefix-sankey-${contentId(stops)}"
        gradients[id] = "<linearGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" $stops</linearGradient>"
        paint = "fill=\"url(#$id) ${nodeColor(link.source)}\""
      }
      val mid = num((x0 + x1) / 2.0)
      val from = escText(model.nodes[link.source].id)
      val to = escText(model.nodes[link.target].id)
      linksOut.append(
        "<path class=\"pele-sankey-link\" data-id=\"$from-&gt;$to\" " +
          "d=\"M${num(x0)},${num(link.sourceY - half)}C$mid,${num(link.sourceY - half)} " +
          "$mid,${num(link.targetY - half)} ${num(x1)},${num(link.targetY - half)}" +
          "L${num(x1)},${num(link.targetY + half)}C$mid,${num(link.targetY + half)} " +
          "$mid,${num(link.sourceY + half)} ${num(x0)},${num(link.sourceY + half)}Z\" $paint>" +
          "<title>$from → $to: ${esc(prefix)}${JsHelpers.jsNumberString(rounded(link.value))}${esc(suffix)}</title></path>",
      )
    }

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, FitWidth.titleRoom(options), TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(maxX - minX, title.width)
    val ox = pad - minX + (inner - (maxX - minX)) / 2.0
    val oy = pad + titleHeight - minY
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()

    val defs = if (gradients.isNotEmpty()) "<defs>${gradients.values.joinToString("")}</defs>" else ""
    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${num(ox)},${num(oy)})\">" +
        defs +
        "<g class=\"pele-sankey-links\" fill-opacity=\"0.4\">$linksOut</g>" +
        "<g class=\"pele-sankey-nodes\">$nodesOut</g>" +
        "<g class=\"pele-labels\" font-size=\"${JsHelpers.jsNumberString(small)}\">$labelsOut</g>" +
        "</g>"

    return Rendered(
      svg = Root.svgDocument("sankey", width, height, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = width,
      height = height,
      links = ArrayList(),
    )
  }
}
