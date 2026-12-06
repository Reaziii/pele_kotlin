package io.pele.diagrams.architecture

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.Span
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.IconResolver
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal class ArchitectureModel {
  val type: DiagramType = DiagramType.ARCHITECTURE
  var title: String? = null
  var accTitle: String? = null
  var accDescr: String? = null
  val nodes = LinkedHashMap<String, ArchNode>()
  val groups = LinkedHashMap<String, ArchGroup>()
  val edges = ArrayList<ArchEdge>()
  val layoutHints = ArrayList<ArchLayoutHint>()

  private val registered = HashMap<String, String>()

  private fun fail(message: String): Nothing {
    throw PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "architecture"))
  }

  private fun register(kind: String, id: String, parent: String?) {
    registered[id]?.let { existing ->
      fail("The $kind id [$id] is already in use by another $existing")
    }
    if (parent != null) {
      if (id == parent) fail("The $kind [$id] cannot be placed within itself")
      val pKind = registered[parent]
        ?: fail("The $kind [$id]'s parent does not exist. Please make sure the parent is created before this $kind")
      if (pKind == "node") fail("The $kind [$id]'s parent is not a group")
    }
    registered[id] = if (kind == "group") "group" else "node"
  }

  fun addService(id: String, icon: String?, iconText: String?, title: String?, inGroup: String?) {
    register("service", id, inGroup)
    nodes[id] = ArchService(id, icon, iconText, title, inGroup)
  }

  fun addJunction(id: String, inGroup: String?) {
    register("junction", id, inGroup)
    nodes[id] = ArchJunction(id, inGroup)
  }

  fun addGroup(id: String, icon: String?, title: String?, inGroup: String?) {
    register("group", id, inGroup)
    groups[id] = ArchGroup(id, icon, title, inGroup)
  }

  fun addEdge(edge: ArchEdge) {
    val ends = listOf(
      Triple("left", edge.lhsId, edge.lhsGroup),
      Triple("right", edge.rhsId, edge.rhsGroup),
    )
    for ((side, id, _) in ends) {
      if (!registered.containsKey(id)) {
        fail("The $side-hand id [$id] does not yet exist. Please create the service/group before declaring an edge to it.")
      }
    }
    for ((side, id, _) in ends) {
      if (!nodes.containsKey(id)) {
        fail("The $side-hand id [$id] is a group. Add {group} to a service inside it instead.")
      }
    }
    val parent = nodes[edge.lhsId]!!.inGroup
    if (parent != null && parent == nodes[edge.rhsId]!!.inGroup) {
      for ((side, id, crosses) in ends) {
        if (crosses) {
          fail("The $side-hand id [$id] is modified to traverse the group boundary, but the edge does not pass through two groups.")
        }
      }
    }
    edges.add(edge)
  }

  fun addLayoutHint(hint: ArchLayoutHint) {
    if (hint.members.size < 2) fail("An align directive requires at least two members; got ${hint.members.size}")
    val seen = HashSet<String>()
    for (id in hint.members) {
      if (registered[id] != "node") fail("align ${hint.direction} references [$id], which is not a service or junction")
      if (!seen.add(id)) fail("align ${hint.direction} lists [$id] more than once")
    }
    layoutHints.add(hint)
  }
}

private object ArchitectureParser {
  private const val T_HEADER = 0
  private const val T_JUNCTION = 1
  private const val T_SERVICE = 2
  private const val T_COLUMN = 3
  private const val T_GROUP = 4
  private const val T_ALIGN = 5
  private const val T_ROW = 6
  private const val T_DASHES = 7
  private const val T_IN = 8
  private const val T_COLON = 9
  private const val T_DASH = 10
  private const val T_DIRECTION = 11
  private const val T_ARROW_GROUP = 12
  private const val T_INTO = 13
  private const val T_ACC_DESCR = 14
  private const val T_ACC_TITLE = 15
  private const val T_TITLE = 16
  private const val T_STRING = 17
  private const val T_ID = 18
  private const val T_NEWLINE = 19
  private const val T_ICON = 24
  private const val T_LABEL = 25

  private val ID = TokenType("ID", pattern = Pattern.compile("[\\w]([-\\w]*\\w)?"))

  private fun word(text: String) = TokenType(text, literal = text, longer = listOf(ID))

  private val TOKENS: List<TokenType> = listOf(
    word("architecture-beta"),
    word("junction"),
    word("service"),
    word("column"),
    word("group"),
    word("align"),
    word("row"),
    TokenType("--", literal = "--", longer = listOf(TokenScanner.YAML)),
    word("in"),
    TokenType(":", literal = ":"),
    TokenType("-", literal = "-", longer = listOf(TokenScanner.YAML)),
    TokenType("ARROW_DIRECTION", pattern = Pattern.compile("L|R|T|B")),
    TokenType("ARROW_GROUP", pattern = Pattern.compile("\\{group\\}")),
    TokenType("ARROW_INTO", pattern = Pattern.compile("<|>")),
    TokenScanner.ACC_DESCR,
    TokenScanner.ACC_TITLE,
    TokenScanner.titleBefore("[-\\w]*\\w"),
    TokenScanner.STRING,
    ID,
    TokenScanner.NEWLINE,
    TokenScanner.WHITESPACE,
    TokenScanner.YAML,
    TokenScanner.DIRECTIVE,
    TokenScanner.SINGLE_LINE_COMMENT,
    TokenType("ARCH_ICON", pattern = Pattern.compile("\\([\\w-:]+\\)")),
    TokenType("ARCH_TITLE", pattern = Pattern.compile("\\[(?:\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'|[^\\[\\]\\r\\n]+)\\]")),
  )

  private fun labelValue(text: String): String {
    var result = JsHelpers.jsTrim(text.substring(1, text.length - 1))
    if ((result.startsWith('"') && result.endsWith('"')) || (result.startsWith('\'') && result.endsWith('\''))) {
      result = result.substring(1, result.length - 1).replace("\\\"", "\"").replace("\\'", "'")
    }
    return JsHelpers.jsTrim(result)
  }

  fun parseInto(src: String, db: ArchitectureModel) {
    val r = Reader(TokenScanner.tokenize(src, TOKENS, "architecture"), TOKENS, "architecture")
    val groups = ArrayList<ArchGroup>()
    val services = ArrayList<ArchService>()
    val junctions = ArrayList<ArchJunction>()
    val edges = ArrayList<ArchEdge>()
    val alignments = ArrayList<ArchLayoutHint>()
    var accDescr: String? = null
    var accTitle: String? = null
    var parsedTitle: String? = null

    fun isKind(kind: Int): Boolean = r.kinds[r.i] == kind
    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != T_NEWLINE) r.fail("a line break or the end of input")
      while (r.kind == T_NEWLINE) r.i++
    }

    while (r.kind == T_NEWLINE) r.i++
    r.expect(T_HEADER)
    while (r.kind != -1) {
      when (r.kind) {
        T_NEWLINE -> {
          r.i++
          continue
        }
        T_ACC_DESCR -> accDescr = TokenScanner.accDescrValue(r.take())
        T_ACC_TITLE -> accTitle = TokenScanner.accTitleValue(r.take())
        T_TITLE -> parsedTitle = TokenScanner.titleValue(r.take())
        T_GROUP -> {
          r.i++
          val id = r.expect(T_ID)
          val icon = if (isKind(T_ICON)) r.take().let { it.substring(1, it.length - 1) } else null
          val lbl = if (isKind(T_LABEL)) labelValue(r.take()) else null
          val inGrp = if (r.accept(T_IN)) r.expect(T_ID) else null
          groups.add(ArchGroup(id, icon, lbl, inGrp))
        }
        T_SERVICE -> {
          r.i++
          val id = r.expect(T_ID)
          var iconText: String? = null
          var icon: String? = null
          if (isKind(T_STRING)) iconText = TokenScanner.stringValue(r.take())
          else if (isKind(T_ICON)) icon = r.take().let { it.substring(1, it.length - 1) }
          val lbl = if (isKind(T_LABEL)) labelValue(r.take()) else null
          val inGrp = if (r.accept(T_IN)) r.expect(T_ID) else null
          services.add(ArchService(id, icon, iconText, lbl, inGrp))
        }
        T_JUNCTION -> {
          r.i++
          val id = r.expect(T_ID)
          val inGrp = if (r.accept(T_IN)) r.expect(T_ID) else null
          junctions.add(ArchJunction(id, inGrp))
        }
        T_ID -> {
          val lhsId = r.take()
          val lhsGroup = r.accept(T_ARROW_GROUP)
          r.expect(T_COLON)
          val lhsDir = r.expect(T_DIRECTION)
          val lhsInto = r.accept(T_INTO)
          var edgeTitle: String? = null
          if (!r.accept(T_DASHES)) {
            if (!isKind(T_DASH)) r.fail("'--' or '-'")
            r.i++
            edgeTitle = labelValue(r.expect(T_LABEL))
            r.expect(T_DASH)
          }
          val rhsInto = r.accept(T_INTO)
          val rhsDir = r.expect(T_DIRECTION)
          r.expect(T_COLON)
          val rhsId = r.expect(T_ID)
          val rhsGroup = r.accept(T_ARROW_GROUP)
          edges.add(ArchEdge(lhsId, lhsDir, lhsInto, lhsGroup, rhsId, rhsDir, rhsInto, rhsGroup, edgeTitle))
        }
        T_ALIGN -> {
          r.i++
          if (!isKind(T_ROW) && !isKind(T_COLUMN)) r.fail("'row' or 'column'")
          val direction = r.take()
          val members = ArrayList<String>()
          members.add(r.expect(T_ID))
          members.add(r.expect(T_ID))
          while (isKind(T_ID)) members.add(r.take())
          alignments.add(ArchLayoutHint(direction, members))
        }
        else -> r.fail("a group, a service, a junction, an edge, an alignment, a title, or a line break")
      }
      endOfLine()
    }

    if (accDescr != null) db.accDescr = accDescr.replace(Regex("\\n\\s+"), "\n")
    if (accTitle != null) db.accTitle = accTitle.replace(Regex("^\\s+"), "")
    if (parsedTitle != null) db.title = parsedTitle
    for (g in groups) db.addGroup(g.id, g.icon, g.title, g.inGroup)
    for (s in services) db.addService(s.id, s.icon, s.iconText, s.title, s.inGroup)
    for (j in junctions) db.addJunction(j.id, j.inGroup)
    for (e in edges) db.addEdge(e)
    for (a in alignments) db.addLayoutHint(a)
  }
}

internal object ArchitectureDiagram : Diagram<ArchitectureModel> {
  override val type = DiagramType.ARCHITECTURE

  private const val STUB = 12.0
  private const val CORNER = 6.0
  private const val LABEL_GAP = 4.0
  private const val DOT = 3.0
  private val DX = intArrayOf(-1, 1, 0, 0)
  private val DY = intArrayOf(0, 0, -1, 1)

  private val GLYPHS = mapOf(
    "database" to "M4 6a8 3 0 1 0 16 0a8 3 0 1 0-16 0M4 6v12a8 3 0 0 0 16 0V6M4 12a8 3 0 0 0 16 0",
    "server" to "M3 4h18v7H3zM3 13h18v7H3zM7 7.5h.01M7 16.5h.01M11 7.5h6M11 16.5h6",
    "disk" to "M5 3h14v18H5zM12 6.5a4 4 0 1 0 0 8a4 4 0 1 0 0-8M12 10.5h.01M8 18h3",
    "internet" to "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M3 12h18M12 3a13 13 0 0 0 0 18M12 3a13 13 0 0 1 0 18",
    "cloud" to "M7 18a4 4 0 0 1-.5-7.97A6 6 0 0 1 18 9.5a4.25 4.25 0 0 1-.5 8.5z",
  )

  private fun builtinIcon(name: String): String {
    val d = GLYPHS[name] ?: return ""
    return "<path d=\"$d\" stroke=\"var(--_fg)\" stroke-width=\"1.5\"/>"
  }

  private fun iconSlot(name: String, x: Double, y: Double, side: Double, icons: IconResolver?): String {
    val inner = icons?.resolve(name) ?: builtinIcon(name)
    return "<svg class=\"pele-icon\" data-icon=\"${escText(name)}\" x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(side)}\" height=\"${num(side)}\" " +
      "viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$inner</svg>"
  }

  private fun setting(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val section = config["architecture"] as? Map<*, *>
    val v = (section?.get(key) as? Number)?.toDouble()
    return if (v != null && v.isFinite()) min(maxVal, max(minVal, v)) else fallback
  }

  private fun rank(values: MutableList<Int>): Map<Int, Int> {
    values.sort()
    val out = HashMap<Int, Int>()
    for (v in values) if (!out.containsKey(v)) out[v] = out.size
    return out
  }

  private fun fit(label: Label, maxWidth: Double, maxLines: Int, measurer: TextMeasurer): Label {
    val cut = label.lines.size > maxLines
    if (!cut && label.width <= maxWidth) return label
    val dots = measurer.width("…", label.size, 0)
    val lines = ArrayList<List<Span>>()
    val widths = ArrayList<Double>()
    var widest = 0.0
    val count = min(maxLines, label.lines.size)
    for (i in 0 until count) {
      val line = label.lines[i].map { it.copy() }.toMutableList()
      var width = label.widths[i]
      if (width > maxWidth || (cut && i == maxLines - 1)) {
        while (true) {
          val span = line.lastOrNull()
          if (span == null) {
            line.add(Span("…", 0, dots))
            width = dots
            break
          }
          val rest = width - span.width
          if (span.icon == null && rest + dots < maxWidth) {
            var lo = 0
            var hi = span.text.length
            while (lo < hi) {
              val mid = (lo + hi + 1) shr 1
              if (rest + measurer.width(span.text.substring(0, mid), label.size, span.style) + dots <= maxWidth) lo = mid
              else hi = mid - 1
            }
            val code = if (lo > 0) span.text[lo - 1].code else 0
            if (code in 0xd800..0xdbff) lo--
            span.text = JsHelpers.jsTrimEnd(span.text.substring(0, lo)) + "…"
            span.width = measurer.width(span.text, label.size, span.style)
            width = rest + span.width
            break
          }
          line.removeAt(line.size - 1)
          width = rest
        }
      }
      lines.add(line)
      widths.add(width)
      widest = max(widest, width)
    }
    return label.copy(lines = lines, widths = widths, width = widest, height = lines.size * label.lineHeight)
  }

  private class Port(
    var x: Double,
    var y: Double,
    val dx: Double,
    val dy: Double,
    var x0: Double,
    var y0: Double,
    var x1: Double,
    var y1: Double,
    var gap: Double,
    var wire: Boolean,
  )

  private fun route(s: Port, e: Port): MutableList<Double> {
    val sx = s.x
    val sy = s.y
    val sdx = s.dx
    val sdy = s.dy
    val ex = e.x
    val ey = e.y
    val edx = e.dx
    val edy = e.dy
    val s1x = sx + sdx * STUB
    val s1y = sy + sdy * STUB
    val e1x = ex + edx * STUB
    val e1y = ey + edy * STUB
    if (sdx * edx + sdy * edy == 0.0) {
      val cx = if (sdx != 0.0) ex else sx
      val cy = if (sdx != 0.0) sy else ey
      if ((cx - sx) * sdx + (cy - sy) * sdy > 0.0 && (cx - ex) * edx + (cy - ey) * edy > 0.0) {
        return mutableListOf(sx, sy, cx, cy, ex, ey)
      }
      return if (sdx != 0.0) {
        mutableListOf(sx, sy, s1x, s1y, s1x, e1y, e1x, e1y, ex, ey)
      } else {
        mutableListOf(sx, sy, s1x, s1y, e1x, s1y, e1x, e1y, ex, ey)
      }
    }
    val sideways = sdx != 0.0
    val offset = if (sideways) ey - sy else ex - sx
    if (sdx == -edx && sdy == -edy) {
      val ahead = (ex - sx) * sdx + (ey - sy) * sdy
      if (ahead > 0.0) {
        if (abs(offset) < 0.5) return mutableListOf(sx, sy, ex, ey)
        if (sideways) {
          val lo = if (sdx > 0.0) s.x1 else e.x1
          val hi = if (sdx > 0.0) e.x0 else s.x0
          val mx = if (lo < hi) (lo + hi) / 2.0 else (sx + ex) / 2.0
          return mutableListOf(sx, sy, mx, sy, mx, ey, ex, ey)
        }
        val lo = if (sdy > 0.0) s.y1 else e.y1
        val hi = if (sdy > 0.0) e.y0 else s.y0
        val my = if (lo < hi) (lo + hi) / 2.0 else (sy + ey) / 2.0
        return mutableListOf(sx, sy, sx, my, ex, my, ex, ey)
      }
    } else if (abs(offset) >= 1.0) {
      if (sideways) {
        val x = if (sdx > 0.0) max(sx, ex) + STUB else min(sx, ex) - STUB
        return mutableListOf(sx, sy, x, sy, x, ey, ex, ey)
      }
      val y = if (sdy > 0.0) max(sy, ey) + STUB else min(sy, ey) - STUB
      return mutableListOf(sx, sy, sx, y, ex, y, ex, ey)
    }
    if (sideways) {
      val lane = when {
        s.y1 + STUB <= e.y0 -> (s.y1 + e.y0) / 2.0
        e.y1 + STUB <= s.y0 -> (e.y1 + s.y0) / 2.0
        else -> max(s.y1, e.y1) + STUB
      }
      return mutableListOf(sx, sy, s1x, sy, s1x, lane, e1x, lane, e1x, ey, ex, ey)
    }
    val lane = when {
      s.x1 + STUB <= e.x0 -> (s.x1 + e.x0) / 2.0
      e.x1 + STUB <= s.x0 -> (e.x1 + s.x0) / 2.0
      else -> max(s.x1, e.x1) + STUB
    }
    return mutableListOf(sx, sy, sx, s1y, lane, s1y, lane, e1y, ex, e1y, ex, ey)
  }

  private fun simplify(p: List<Double>): List<Double> {
    val out = ArrayList<Double>(p.size)
    out.add(p[0])
    out.add(p[1])
    var i = 2
    while (i < p.size) {
      val x = p[i]
      val y = p[i + 1]
      val n = out.size
      val sameX = abs(x - out[n - 2]) < 0.01
      val sameY = abs(y - out[n - 1]) < 0.01
      if (sameX && sameY) {
        i += 2
        continue
      }
      if (n >= 4 && ((sameX && abs(out[n - 4] - out[n - 2]) < 0.01) || (sameY && abs(out[n - 3] - out[n - 1]) < 0.01))) {
        out[n - 2] = x
        out[n - 1] = y
      } else {
        out.add(x)
        out.add(y)
      }
      i += 2
    }
    return out
  }

  private fun pathData(p: List<Double>, startTrim: Double, endTrim: Double): String {
    val n = p.size / 2
    val xs = DoubleArray(n) { p[it * 2] }
    val ys = DoubleArray(n) { p[it * 2 + 1] }
    fun trim(at: Int, toward: Int, amount: Double) {
      val len = hypot(xs[toward] - xs[at], ys[toward] - ys[at])
      val t = min(amount, max(0.0, len - 1.0))
      if (len > 0.0 && t > 0.0) {
        xs[at] += ((xs[toward] - xs[at]) / len) * t
        ys[at] += ((ys[toward] - ys[at]) / len) * t
      }
    }
    trim(0, 1, startTrim)
    trim(n - 1, n - 2, endTrim)
    val d = StringBuilder("M${num(xs[0])},${num(ys[0])}")
    for (i in 1 until n - 1) {
      val before = hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
      val after = hypot(xs[i + 1] - xs[i], ys[i + 1] - ys[i])
      val r = min(CORNER, min(before / 2.0, after / 2.0))
      if (r < 0.5) {
        d.append("L${num(xs[i])},${num(ys[i])}")
        continue
      }
      val inX = xs[i] - ((xs[i] - xs[i - 1]) / before) * r
      val inY = ys[i] - ((ys[i] - ys[i - 1]) / before) * r
      val outX = xs[i] + ((xs[i + 1] - xs[i]) / after) * r
      val outY = ys[i] + ((ys[i + 1] - ys[i]) / after) * r
      d.append("L${num(inX)},${num(inY)}Q${num(xs[i])},${num(ys[i])} ${num(outX)},${num(outY)}")
    }
    return d.append("L${num(xs[n - 1])},${num(ys[n - 1])}").toString()
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): ArchitectureModel {
    val db = ArchitectureModel()
    if (title != null) db.title = title
    ArchitectureParser.parseInto(source, db)
    return db
  }

  override fun render(model: ArchitectureModel, config: Config, options: RenderOptions): Rendered {
    return FitWidth.tighten(options) { tight -> draw(model, config, options, tight) }
  }

  private fun draw(model: ArchitectureModel, config: Config, options: RenderOptions, tight: Boolean): Rendered {
    val iconSize = setting(config, "iconSize", 48.0, 8.0, 512.0)
    val size = setting(config, "fontSize", options.fontSize ?: 16.0, 4.0, 128.0)
    val groupPad = min(setting(config, "padding", 20.0, 0.0, 256.0), if (tight) 12.0 else Double.POSITIVE_INFINITY)
    val small = JsHelpers.jsRound(size * 0.875)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val half = iconSize / 2.0

    val nodes = model.nodes.values.toList()
    val groups = model.groups.values.toList()
    val n = nodes.size
    val gCount = groups.size
    val grid = ArchitectureLayout.placeOnGrid(nodes, groups, model.edges, model.layoutHints)
    val index = HashMap<String, Int>(n)
    nodes.forEachIndexed { i, node -> index[node.nodeId] = i }

    val labels = Array(n) { LabelLayout.EMPTY }
    val boxW = DoubleArray(n)
    val boxH = DoubleArray(n)
    val wrap = if (tight) max(iconSize, 64.0) else max(iconSize * 2.25, 96.0)
    for (i in 0 until n) {
      val node = nodes[i]
      val label = LabelLayout.layoutLabel((node as? ArchService)?.title, true, measurer, size, wrap)
      labels[i] = label
      boxW[i] = max(iconSize, 2.0 * ceil(label.width / 2.0))
      boxH[i] = iconSize + (if (label.height > 0.0) LABEL_GAP + label.height else 0.0)
    }

    val colValues = ArrayList<Int>()
    val rowValues = ArrayList<Int>()
    for (i in 0 until n) {
      colValues.add(grid.col[i])
      rowValues.add(grid.row[i])
    }
    for (g in 0 until gCount) {
      if (!grid.groupEmpty[g]) continue
      colValues.add(grid.groupCol[g])
      rowValues.add(grid.groupRow[g])
    }
    val colOf = rank(colValues)
    val rowOf = rank(rowValues)
    val cCount = colOf.size
    val rCount = rowOf.size
    val colW = DoubleArray(cCount)
    val rowH = DoubleArray(rCount)
    val gap = if (tight) max(24.0, 2.0 * STUB) else max(40.0, JsHelpers.jsRound(iconSize * 0.75))
    val gapX = DoubleArray(cCount) { gap }
    val gapY = DoubleArray(rCount) { gap }
    val nodeCol = IntArray(n)
    val nodeRow = IntArray(n)
    for (i in 0 until n) {
      val c = colOf[grid.col[i]]!!
      val r = rowOf[grid.row[i]]!!
      nodeCol[i] = c
      nodeRow[i] = r
      colW[c] = max(colW[c], boxW[i])
      rowH[r] = max(rowH[r], boxH[i])
    }
    for (g in 0 until gCount) {
      if (!grid.groupEmpty[g]) continue
      val c = colOf[grid.groupCol[g]]!!
      val r = rowOf[grid.groupRow[g]]!!
      colW[c] = max(colW[c], iconSize)
      rowH[r] = max(rowH[r], half)
    }

    val eCount = model.edges.size
    val edgeLabels = Array(eCount) { LabelLayout.EMPTY }
    val ends = IntArray(eCount * 2)
    for (k in 0 until eCount) {
      val edge = model.edges[k]
      val a = index[edge.lhsId] ?: -1
      val b = index[edge.rhsId] ?: -1
      ends[k * 2] = a
      ends[k * 2 + 1] = b
      val label = LabelLayout.layoutLabel(edge.title, true, measurer, small, 160.0)
      edgeLabels[k] = label
      if (label.width == 0.0 || a < 0 || b < 0) continue
      if (nodeCol[a] != nodeCol[b]) {
        val c = min(nodeCol[a], nodeCol[b])
        gapX[c] = max(gapX[c], ceil(label.width) + 28.0)
      } else {
        colW[nodeCol[a]] = max(colW[nodeCol[a]], 2.0 * ceil(label.width / 2.0) + 8.0)
        if (nodeRow[a] != nodeRow[b]) {
          val r = min(nodeRow[a], nodeRow[b])
          gapY[r] = max(gapY[r], ceil(label.height) + 24.0)
        }
      }
    }

    val groupLabels = Array(gCount) { LabelLayout.EMPTY }
    val c0 = IntArray(gCount)
    val c1 = IntArray(gCount)
    val r0 = IntArray(gCount)
    val r1 = IntArray(gCount)
    val insL = DoubleArray(gCount)
    val insR = DoubleArray(gCount)
    val insT = DoubleArray(gCount)
    val insB = DoubleArray(gCount)
    val headW = DoubleArray(gCount)
    val headH = DoubleArray(gCount)
    val colL = DoubleArray(cCount)
    val colR = DoubleArray(cCount)
    val rowT = DoubleArray(rCount)
    val rowB = DoubleArray(rCount)
    val badge = JsHelpers.jsRound(size * 1.25)
    for (g in 0 until gCount) {
      c0[g] = colOf[grid.groupCol[g]]!!
      c1[g] = colOf[grid.groupCol[g] + grid.groupCols[g] - 1]!!
      r0[g] = rowOf[grid.groupRow[g]]!!
      r1[g] = rowOf[grid.groupRow[g] + grid.groupRows[g] - 1]!!
      val label = LabelLayout.layoutLabel(groups[g].title, true, measurer, size, if (tight) max(80.0, FitWidth.titleRoom(options) / 2.0) else 320.0)
      groupLabels[g] = label
      val icon = if (!groups[g].icon.isNullOrEmpty()) badge else 0.0
      headW[g] = label.width + icon + (if (label.width > 0.0 && icon > 0.0) 6.0 else 0.0)
      headH[g] = max(label.height, icon)
    }
    for (g in gCount - 1 downTo 0) {
      val lft = groupPad + insL[g]
      var rgt = groupPad + insR[g]
      val tp = (if (headH[g] > 0.0) max(groupPad, headH[g] + 12.0) else groupPad) + insT[g]
      val btm = groupPad + insB[g]
      if (headW[g] > 0.0) {
        var inner = lft + rgt
        for (c in c0[g]..c1[g]) {
          inner += colW[c] + (if (c < c1[g]) colR[c] + gapX[c] + colL[c + 1] else 0.0)
        }
        if (headW[g] + 20.0 > inner) rgt += ceil(headW[g] + 20.0 - inner)
      }
      insL[g] = lft
      insR[g] = rgt
      insT[g] = tp
      insB[g] = btm
      colL[c0[g]] = max(colL[c0[g]], lft)
      colR[c1[g]] = max(colR[c1[g]], rgt)
      rowT[r0[g]] = max(rowT[r0[g]], tp)
      rowB[r1[g]] = max(rowB[r1[g]], btm)
      val p = grid.groupParent[g]
      if (p < 0) continue
      if (c0[p] == c0[g]) insL[p] = max(insL[p], lft)
      if (c1[p] == c1[g]) insR[p] = max(insR[p], rgt)
      if (r0[p] == r0[g]) insT[p] = max(insT[p], tp)
      if (r1[p] == r1[g]) insB[p] = max(insB[p], btm)
    }

    val X = DoubleArray(cCount)
    val Y = DoubleArray(rCount)
    var innerW = 0.0
    for (c in 0 until cCount) {
      X[c] = innerW + colL[c]
      innerW = X[c] + colW[c] + colR[c] + (if (c < cCount - 1) gapX[c] else 0.0)
    }
    var innerH = 0.0
    for (r in 0 until rCount) {
      Y[r] = innerH + rowT[r]
      innerH = Y[r] + rowH[r] + rowB[r] + (if (r < rCount - 1) gapY[r] else 0.0)
    }

    var minX = 0.0
    var minY = 0.0
    var maxX = innerW
    var maxY = innerH

    fun left(g: Int): Double = X[c0[g]] - insL[g]
    fun right(g: Int): Double = X[c1[g]] + colW[c1[g]] + insR[g]
    fun top(g: Int): Double = Y[r0[g]] - insT[g]
    fun bottom(g: Int): Double = Y[r1[g]] + rowH[r1[g]] + insB[g]
    fun centerX(i: Int): Double = X[nodeCol[i]] + colW[nodeCol[i]] / 2.0

    fun port(i: Int, side: Int, viaGroup: Boolean): Port {
      val dx = DX[side].toDouble()
      val dy = DY[side].toDouble()
      val cx = centerX(i)
      val y = Y[nodeRow[i]]
      val p = Port(cx, y + half, dx, dy, cx - boxW[i] / 2.0, y, cx + boxW[i] / 2.0, y + boxH[i], 0.0, false)
      if (nodes[i] is ArchJunction) {
        p.x0 = cx
        p.x1 = cx
        p.y0 = p.y
        p.y1 = p.y
        p.gap = DOT
      } else if (dx != 0.0) {
        p.x = cx + dx * half
      } else {
        p.y = if (dy < 0.0) y else y + boxH[i] + (if (labels[i].height > 0.0) 2.0 else 0.0)
      }
      val g = if (viaGroup) grid.nodeParent[i] else -1
      if (g >= 0) {
        p.x0 = left(g)
        p.x1 = right(g)
        p.y0 = top(g)
        p.y1 = bottom(g)
        p.gap = 0.0
        p.wire = nodes[i] is ArchJunction
        if (dx != 0.0) p.x = if (dx < 0.0) p.x0 else p.x1
        else p.y = if (dy < 0.0) p.y0 else p.y1
      }
      return p
    }

    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    val runs = ArrayList<Double>()
    val trimLength = Edges.markerTrim("arrow_point")
    for (k in 0 until eCount) {
      val edge = model.edges[k]
      val a = ends[k * 2]
      val b = ends[k * 2 + 1]
      if (a < 0 || b < 0) continue
      val s = port(a, ArchitectureLayout.sideIndex(edge.lhsDir), edge.lhsGroup)
      val e = port(b, ArchitectureLayout.sideIndex(edge.rhsDir), edge.rhsGroup)
      if (s.x == e.x && s.y == e.y && s.dx == e.dx) {
        s.x -= 8.0 * abs(s.dy)
        s.y -= 8.0 * abs(s.dx)
        e.x += 8.0 * abs(s.dy)
        e.y += 8.0 * abs(s.dx)
      }
      val routed = route(s, e)
      if (s.wire) {
        routed.add(0, Y[nodeRow[a]] + half)
        routed.add(0, centerX(a))
      }
      if (e.wire) {
        routed.add(centerX(b))
        routed.add(Y[nodeRow[b]] + half)
      }
      val points = simplify(routed)
      if (points.size < 4) continue
      val id = escText("${edge.lhsId}-${edge.rhsId}")
      edgesOut.append(
        "<g class=\"pele-edge\" data-id=\"$id\">" +
          "<path d=\"${pathData(points, if (edge.lhsInto && !s.wire) trimLength + s.gap else 0.0, if (edge.rhsInto && !e.wire) trimLength + e.gap else 0.0)}\"/>" +
          (if (edge.lhsInto) Edges.marker("arrow_point", s.x + s.dx * s.gap, s.y + s.dy * s.gap, -s.dx, -s.dy, "var(--_l)") else "") +
          (if (edge.rhsInto) Edges.marker("arrow_point", e.x + e.dx * e.gap, e.y + e.dy * e.gap, -e.dx, -e.dy, "var(--_l)") else "") +
          "</g>",
      )
      var best = -1
      var bestLength = -1.0
      var flat = -1
      var flatLength = -1.0
      val label = edgeLabels[k]
      var pi = 0
      while (pi < points.size) {
        minX = min(minX, points[pi] - 4.0)
        maxX = max(maxX, points[pi] + 4.0)
        minY = min(minY, points[pi + 1] - 4.0)
        maxY = max(maxY, points[pi + 1] + 4.0)
        pi += 2
      }
      pi = 0
      while (pi + 3 < points.size) {
        val horizontal = abs(points[pi + 1] - points[pi + 3]) < 0.01
        val length = abs(points[pi] - points[pi + 2]) + abs(points[pi + 1] - points[pi + 3])
        if (!horizontal) {
          runs.add(points[pi])
          runs.add(min(points[pi + 1], points[pi + 3]))
          runs.add(max(points[pi + 1], points[pi + 3]))
        }
        if (length > bestLength) {
          best = pi
          bestLength = length
        }
        if (horizontal && length > flatLength) {
          flat = pi
          flatLength = length
        }
        pi += 2
      }
      if (label.width > 0.0) {
        val at = if (flatLength >= label.width + 8.0) flat else best
        var x = (points[at] + points[at + 2]) / 2.0
        var y = (points[at + 1] + points[at + 3]) / 2.0
        val w = label.width + 8.0
        val upright = abs(points[at] - points[at + 2]) < 0.01
        for (p in arrayOf(s, e)) {
          if (x + w / 2.0 <= p.x0 || x - w / 2.0 >= p.x1 || y + label.height / 2.0 <= p.y0 || y - label.height / 2.0 >= p.y1) continue
          if (upright) x = if (x >= (p.x0 + p.x1) / 2.0) p.x1 + w / 2.0 + 4.0 else p.x0 - w / 2.0 - 4.0
          else y = if (y >= (p.y0 + p.y1) / 2.0) p.y1 + label.height / 2.0 + 4.0 else p.y0 - label.height / 2.0 - 4.0
        }
        minX = min(minX, x - w / 2.0)
        maxX = max(maxX, x + w / 2.0)
        minY = min(minY, y - label.height / 2.0)
        maxY = max(maxY, y + label.height / 2.0)
        labelsOut.append(Edges.edgeLabelSvg("${edge.lhsId}-${edge.rhsId}", label, x, y, "", icons))
      }
    }

    val clusters = StringBuilder()
    for (g in 0 until gCount) {
      val group = groups[g]
      val x = left(g)
      val y = top(g)
      val w = right(g) - x
      val label = groupLabels[g]
      val head = StringBuilder()
      if (headW[g] > 0.0) {
        val band = y + headH[g] + 12.0
        val crossings = ArrayList<Double>()
        var ri = 0
        while (ri < runs.size) {
          if (runs[ri + 1] < band && runs[ri + 2] > y && runs[ri] > x && runs[ri] < x + w) crossings.add(runs[ri])
          ri += 3
        }
        crossings.sort()
        crossings.add(x + w - 4.0)
        var start = x + 10.0
        for (crossing in crossings) {
          if (crossing - 6.0 - start >= headW[g]) break
          start = max(start, crossing + 6.0)
        }
        if (start + headW[g] > x + w - 4.0) start = x + 10.0
        val cy = y + 6.0 + headH[g] / 2.0
        var textX = start
        if (!group.icon.isNullOrEmpty()) {
          head.append(iconSlot(group.icon, start, cy - badge / 2.0, badge, icons))
          textX += badge + 6.0
        }
        head.append(labelSvg(label, textX + label.width / 2.0, cy, " class=\"pele-cluster-label\" fill=\"var(--_m)\"", icons))
      }
      clusters.append(
        "<g class=\"pele-cluster\" data-id=\"${escText(group.id)}\">" +
          "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(bottom(g) - y)}\" fill=\"var(--_a)\" fill-opacity=\"0.5\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          head +
          "</g>",
      )
    }

    val nodesOut = StringBuilder()
    val glyph = iconSize * 0.5
    val textSize = max(6.0, JsHelpers.jsRound(size * 0.75))
    val textSizeStr = JsHelpers.jsNumberString(textSize)
    for (i in 0 until n) {
      val node = nodes[i]
      val at = "data-id=\"${escText(node.nodeId)}\" transform=\"translate(${num(centerX(i))},${num(Y[nodeRow[i]])})\""
      if (node is ArchJunction) {
        nodesOut.append("<g class=\"pele-node pele-junction\" $at><circle cy=\"${num(half)}\" r=\"${DOT.toInt()}\" fill=\"var(--_l)\"/></g>")
        continue
      }
      val svc = node as ArchService
      var inner = ""
      if (!svc.icon.isNullOrEmpty()) {
        inner = iconSlot(svc.icon, -glyph / 2.0, (iconSize - glyph) / 2.0, glyph, icons)
      } else if (svc.iconText != null) {
        val text = LabelLayout.layoutLabel(svc.iconText, false, measurer, textSize, iconSize - 8.0)
        val lines = max(1, kotlin.math.floor((iconSize - 4.0) / (if (text.lineHeight != 0.0) text.lineHeight else 1.0)).toInt())
        inner = labelSvg(fit(text, iconSize - 8.0, lines, measurer), 0.0, half, " class=\"pele-icon-text\" font-size=\"$textSizeStr\"", icons)
      }
      nodesOut.append(
        "<g class=\"pele-node pele-service\" $at>" +
          "<rect x=\"${num(-half)}\" width=\"${num(iconSize)}\" height=\"${num(iconSize)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          inner +
          labelSvg(labels[i], 0.0, iconSize + LABEL_GAP + labels[i].height / 2.0, " class=\"pele-label\"", icons) +
          "</g>",
      )
    }

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, if (tight) FitWidth.titleRoom(options) else 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val width = ceil(max(maxX - minX, title.width) + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val ox = JsHelpers.jsRoundLong((width - (maxX - minX)) / 2.0 - minX)
    val oy = JsHelpers.jsRoundLong(pad + titleHeight - minY)
    val smallStr = JsHelpers.jsNumberString(small)
    val body =
      (if (clusters.isNotEmpty()) "<g class=\"pele-clusters\">$clusters</g>" else "") +
        (if (edgesOut.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$edgesOut</g>" else "") +
        (if (labelsOut.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$smallStr\">$labelsOut</g>" else "") +
        (if (nodesOut.isNotEmpty()) "<g class=\"pele-nodes\">$nodesOut</g>" else "")
    val svg = Root.svgDocument(
      "architecture",
      width,
      height,
      size,
      options,
      Accessible(model.accTitle, model.accDescr),
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (body.isNotEmpty()) "<g transform=\"translate($ox,$oy)\">$body</g>" else ""),
    )
    return Rendered(svg = svg, width = width, height = height, links = ArrayList())
  }
}
