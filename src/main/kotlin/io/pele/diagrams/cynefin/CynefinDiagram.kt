package io.pele.diagrams.cynefin

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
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
import io.pele.text.TextMeasurer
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private object CynefinTokens {
  const val KEYWORD_COLON = 0
  const val KEYWORD = 1
  const val ARROW = 2
  const val COLON = 3
  const val DOMAIN = 4
  const val ACC_DESCR = 5
  const val ACC_TITLE = 6
  const val TITLE = 7
  const val STRING = 8
  const val NEWLINE = 9

  val TOKENS: List<TokenType> = listOf(
    TokenType("cynefin-beta:", literal = "cynefin-beta:", first = "c"),
    TokenScanner.keyword("cynefin-beta"),
    TokenType("-->", literal = "-->", first = "-"),
    TokenType(":", literal = ":", first = ":"),
    TokenType("DOMAIN_NAME", pattern = Pattern.compile("complex|complicated|clear|chaotic|confusion"), first = "c"),
    TokenScanner.ACC_DESCR,
    TokenScanner.ACC_TITLE,
    TokenScanner.TITLE,
    TokenScanner.STRING,
    TokenScanner.NEWLINE,
    TokenScanner.WHITESPACE,
    TokenScanner.YAML,
    TokenScanner.DIRECTIVE,
    TokenScanner.SINGLE_LINE_COMMENT,
  )
}

private class DomainBlockAst(
  val domain: String,
  val items: MutableList<String> = ArrayList(),
)

private class TransitionAst(
  val from: String,
  val to: String,
  var label: String? = null,
)

private class CynefinAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val domains: MutableList<DomainBlockAst> = ArrayList(),
  val transitions: MutableList<TransitionAst> = ArrayList(),
)

private object CynefinParser {
  fun parse(src: String): CynefinAst {
    val r = Reader(TokenScanner.tokenize(src, CynefinTokens.TOKENS, "cynefin"), CynefinTokens.TOKENS, "cynefin")
    val ast = CynefinAst()

    fun skipLines() {
      while (r.kinds[r.i] == CynefinTokens.NEWLINE) r.i++
    }

    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != CynefinTokens.NEWLINE) r.fail("a line break or the end of input")
      skipLines()
    }

    skipLines()
    if (r.kind != CynefinTokens.KEYWORD && r.kind != CynefinTokens.KEYWORD_COLON) r.fail("'cynefin-beta'")
    r.i++
    while (r.kind != -1) {
      when (r.kind) {
        CynefinTokens.NEWLINE -> r.i++
        CynefinTokens.ACC_DESCR -> {
          ast.accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        CynefinTokens.ACC_TITLE -> {
          ast.accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        CynefinTokens.TITLE -> {
          ast.title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        CynefinTokens.DOMAIN -> {
          val name = r.take()
          if (r.accept(CynefinTokens.ARROW)) {
            val transition = TransitionAst(from = name, to = r.expect(CynefinTokens.DOMAIN))
            if (r.accept(CynefinTokens.COLON)) transition.label = TokenScanner.stringValue(r.expect(CynefinTokens.STRING))
            endOfLine()
            ast.transitions.add(transition)
          } else {
            val block = DomainBlockAst(domain = name)
            skipLines()
            while (r.kinds[r.i] == CynefinTokens.STRING) {
              block.items.add(TokenScanner.stringValue(r.take()))
              skipLines()
            }
            ast.domains.add(block)
          }
        }
        else -> r.fail("a domain, a transition, a title, or a line break")
      }
    }
    return ast
  }
}

internal class CynefinDomain(val name: String, val items: List<String>)

internal class CynefinTransition(val from: String, val to: String, val label: String?)

internal class CynefinModel(
  val title: String?,
  val accTitle: String?,
  val accDescr: String?,
  val domains: Map<String, CynefinDomain>,
  val transitions: List<CynefinTransition>,
)

private object CynefinBuilder {
  private val RE_LEAD_SPACE = Pattern.compile("^\\s+")
  private val RE_NL_SPACE = Pattern.compile("\\n\\s+")

  fun build(ast: CynefinAst, title: String?): CynefinModel {
    val domains = LinkedHashMap<String, CynefinDomain>()
    for (block in ast.domains) {
      domains[block.domain] = CynefinDomain(block.domain, block.items.toList())
    }
    val transitions = ast.transitions
      .filter { it.from != it.to }
      .map { CynefinTransition(it.from, it.to, if (!it.label.isNullOrEmpty()) it.label else null) }
    val finalTitle = if (!ast.title.isNullOrEmpty()) ast.title else title
    return CynefinModel(
      title = finalTitle,
      accTitle = ast.accTitle?.let { RE_LEAD_SPACE.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_SPACE.matcher(it).replaceAll("\n") },
      domains = domains,
      transitions = transitions,
    )
  }
}

private object CynefinBoundaries {
  data class WaveOptions(
    val segments: Int,
    val vertical: Boolean,
    val pointStep: Int,
    val controlStep: Int,
    val controlShift: Int,
    val pinStart: Boolean = false,
    val pinEnd: Boolean = false,
  )

  val FOLD = WaveOptions(segments = 4, vertical = true, pointStep = 17, controlStep = 31, controlShift = 7, pinEnd = true)
  val HORIZON_WEST = WaveOptions(segments = 4, vertical = false, pointStep = 23, controlStep = 37, controlShift = 11, pinEnd = true)
  val HORIZON_EAST = WaveOptions(segments = 4, vertical = false, pointStep = 23, controlStep = 37, controlShift = 11, pinStart = true)

  fun seededRandom(seed: Int): Double {
    var t = seed + 0x6d2b79f5
    t = (t xor (t ushr 15)) * (t or 1)
    t = t xor (t + (t xor (t ushr 7)) * (t or 61))
    return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
  }

  fun hashString(str: String): Int {
    var hash = 0
    for (i in str.indices) {
      hash = (hash shl 5) - hash + str[i].code
    }
    return hash
  }

  fun resolveSeed(configured: Double, id: String): Int {
    if (configured != 0.0 && configured.isFinite()) {
      return configured.toLong().toInt()
    }
    return hashString(id)
  }

  fun wave(from: Double, to: Double, center: Double, seed: Int, amplitude: Double, o: WaveOptions): DoubleArray {
    val step = (to - from) / o.segments
    val along = DoubleArray(o.segments + 1)
    val across = DoubleArray(o.segments + 1)
    for (i in 0..o.segments) {
      val pinned = (i == 0 && o.pinStart) || (i == o.segments && o.pinEnd)
      along[i] = from + i * step
      across[i] = if (pinned) center else center + seededRandom(seed + i * o.pointStep) * amplitude * 2.0 - amplitude
    }
    val out = DoubleArray(2 + o.segments * 6)
    if (o.vertical) {
      out[0] = across[0]
      out[1] = along[0]
    } else {
      out[0] = along[0]
      out[1] = across[0]
    }
    var k = 2
    for (i in 0 until o.segments) {
      val mid = (along[i] + along[i + 1]) / 2.0
      val sign = if (i % 2 == 0) 1.0 else -1.0
      val offset = amplitude * 1.5 * sign * seededRandom(seed + i * o.controlStep + o.controlShift)
      if (o.vertical) {
        out[k++] = across[i] + offset
        out[k++] = mid
        out[k++] = across[i + 1] - offset
        out[k++] = mid
        out[k++] = across[i + 1]
        out[k++] = along[i + 1]
      } else {
        out[k++] = mid
        out[k++] = across[i] + offset
        out[k++] = mid
        out[k++] = across[i + 1] - offset
        out[k++] = along[i + 1]
        out[k++] = across[i + 1]
      }
    }
    return out
  }

  fun cliff(cx: Double, top: Double, bottom: Double, amplitude: Double): DoubleArray {
    val h = bottom - top
    return doubleArrayOf(
      cx, top,
      cx + amplitude, top + h * 0.2, cx - amplitude * 1.5, top + h * 0.55, cx + amplitude * 0.5, top + h * 0.75,
      cx - amplitude, top + h * 0.85, cx + amplitude * 0.3, top + h * 0.95, cx, bottom,
    )
  }

  fun forward(curve: DoubleArray): String {
    val d = StringBuilder()
    var i = 2
    while (i < curve.size) {
      d.append("C${num(curve[i])},${num(curve[i + 1])} ${num(curve[i + 2])},${num(curve[i + 3])} ${num(curve[i + 4])},${num(curve[i + 5])}")
      i += 6
    }
    return d.toString()
  }

  fun backward(curve: DoubleArray): String {
    val d = StringBuilder()
    var i = curve.size - 6
    while (i >= 2) {
      d.append("C${num(curve[i + 2])},${num(curve[i + 3])} ${num(curve[i])},${num(curve[i + 1])} ${num(curve[i - 2])},${num(curve[i - 1])}")
      i -= 6
    }
    return d.toString()
  }

  fun curvePath(curve: DoubleArray): String = "M${num(curve[0])},${num(curve[1])}${forward(curve)}"

  fun ellipsePath(cx: Double, cy: Double, rx: Double, ry: Double): String {
    val r = "${num(rx)},${num(ry)}"
    return "M${num(cx - rx)},${num(cy)}A$r 0 1,1 ${num(cx + rx)},${num(cy)}A$r 0 1,1 ${num(cx - rx)},${num(cy)}Z"
  }
}

internal object CynefinDiagram : Diagram<CynefinModel> {
  override val type: DiagramType = DiagramType.CYNEFIN

  private data class QuadrantSpec(val name: String, val col: Int, val row: Int, val color: Int)

  private val QUADRANTS = listOf(
    QuadrantSpec("complex", 0, 0, 0),
    QuadrantSpec("complicated", 1, 0, 1),
    QuadrantSpec("chaotic", 0, 1, 3),
    QuadrantSpec("clear", 1, 1, 2),
  )
  private const val CONFUSION_COLOR = 4

  private val META = mapOf(
    "complex" to Triple("Complex", "Probe \u2192 Sense \u2192 Respond", "Emergent Practices"),
    "complicated" to Triple("Complicated", "Sense \u2192 Analyse \u2192 Respond", "Good Practices"),
    "clear" to Triple("Clear", "Sense \u2192 Categorise \u2192 Respond", "Best Practices"),
    "chaotic" to Triple("Chaotic", "Act \u2192 Sense \u2192 Respond", "Novel Practices"),
    "confusion" to Triple("Confusion", "", "Disorder"),
  )

  private const val MAX_CONFUSION_ITEMS = 3
  private const val ITEM_MAX_WIDTH = 200.0
  private const val ITEM_PAD_X = 10.0
  private const val ITEM_PAD_Y = 4.0
  private const val ITEM_GAP = 6.0
  private const val HEAD_GAP = 10.0
  private const val MARGIN = 20.0
  private const val CLEARANCE = 10.0

  private class Badge(
    val text: String,
    val label: Label,
    val w: Double,
    val h: Double,
    val overflow: Boolean,
  )

  private class Block(
    val name: String,
    val title: Label,
    val subtitles: List<Label>,
    val badges: List<Badge>,
    val w: Double,
    val h: Double,
  ) {
    var cx = 0.0
    var cy = 0.0
  }

  private fun setting(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val value = (config["cynefin"] as? Map<*, *>)?.get(key) as? Number ?: return fallback
    val d = value.toDouble()
    return if (d >= minVal && d <= maxVal) d else fallback
  }

  override fun parse(source: String, config: Config, title: String?, lineOffset: Int, limits: ParseLimits): CynefinModel =
    CynefinBuilder.build(CynefinParser.parse(source), title)

  override fun render(model: CynefinModel, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.8125)
    val itemSize = JsHelpers.jsRound(size * 0.875)
    val measurer: TextMeasurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val showDescriptions = (config["cynefin"] as? Map<*, *>)?.get("showDomainDescriptions") != false
    val amplitude = setting(config, "boundaryAmplitude", 8.0, 0.0, 50.0)
    val seed = CynefinBoundaries.resolveSeed(setting(config, "seed", 0.0, -1e15, 1e15), options.idPrefix ?: "pele")
    val itemLine = JsHelpers.jsRound(itemSize * 1.5)

    fun badge(text: String, overflow: Boolean): Badge {
      val label = LabelLayout.layoutLabel(text, false, measurer, itemSize, ITEM_MAX_WIDTH)
      return Badge(text, label, label.width + 2.0 * ITEM_PAD_X, max(label.height, itemLine) + 2.0 * ITEM_PAD_Y, overflow)
    }

    fun block(name: String): Block {
      val meta = META[name]!!
      val title = LabelLayout.layoutLabel(meta.first, false, measurer, size, 4000.0, TextStyle.BOLD)
      val subtitles = ArrayList<Label>()
      if (showDescriptions) {
        if (meta.second.isNotEmpty()) subtitles.add(LabelLayout.layoutLabel(meta.second, false, measurer, small, 4000.0, TextStyle.ITALIC))
        if (meta.third.isNotEmpty()) subtitles.add(LabelLayout.layoutLabel(meta.third, false, measurer, small, 4000.0, TextStyle.ITALIC))
      }
      val items = model.domains[name]?.items ?: emptyList()
      val shown = if (name == "confusion" && items.size > MAX_CONFUSION_ITEMS) MAX_CONFUSION_ITEMS else items.size
      val badges = ArrayList<Badge>()
      for (i in 0 until shown) badges.add(badge(items[i], false))
      if (shown < items.size) badges.add(badge("+${items.size - shown} more", true))
      var w = title.width
      var h = title.height
      for (s in subtitles) {
        w = max(w, s.width)
        h += s.height
      }
      if (badges.isNotEmpty()) h += HEAD_GAP - ITEM_GAP
      for (b in badges) {
        w = max(w, b.w)
        h += ITEM_GAP + b.h
      }
      return Block(name, title, subtitles, badges, w, h)
    }

    val quadrants = QUADRANTS.map { q -> block(q.name) }
    val confusion = block("confusion")
    val rx = max(88.0, confusion.w * 0.71 + 8.0)
    val ry = max(64.0, confusion.h * 0.71 + 6.0)

    var quadW = setting(config, "width", 640.0, 100.0, 10000.0) / 2.0
    var quadH = setting(config, "height", 440.0, 100.0, 10000.0) / 2.0
    for (b in quadrants) {
      quadW = max(quadW, b.w + 2.0 * MARGIN)
      quadH = max(quadH, b.h + 2.0 * MARGIN)
    }
    for (b in quadrants) {
      val dx = (quadW - b.w) / 2.0
      val dy = (quadH - b.h) / 2.0
      if ((dx / (rx + CLEARANCE)).pow(2.0) + (dy / (ry + CLEARANCE)).pow(2.0) >= 1.0) continue
      val wider = b.w + 2.0 * (rx + CLEARANCE)
      val taller = b.h + 2.0 * (ry + CLEARANCE)
      if (wider * quadH <= quadW * taller) quadW = max(quadW, wider) else quadH = max(quadH, taller)
    }

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val width = 2.0 * quadW
    val height = 2.0 * quadH
    val x0 = pad
    val y0 = pad + titleHeight
    val cx = x0 + quadW
    val cy = y0 + quadH
    val right = x0 + width
    val bottom = y0 + height

    val fold = CynefinBoundaries.wave(y0, cy, cx, seed, amplitude, CynefinBoundaries.FOLD)
    val west = CynefinBoundaries.wave(x0, cx, cy, seed + 100, amplitude, CynefinBoundaries.HORIZON_WEST)
    val east = CynefinBoundaries.wave(cx, right, cy, seed + 200, amplitude, CynefinBoundaries.HORIZON_EAST)
    val drop = CynefinBoundaries.cliff(cx, cy, bottom, width * 0.03)
    fun at(curve: DoubleArray, end: Boolean): String =
      if (end) "${num(curve[curve.size - 2])},${num(curve[curve.size - 1])}" else "${num(curve[0])},${num(curve[1])}"

    val regions = mapOf(
      "complex" to "M${num(x0)},${num(y0)}L${at(fold, false)}${CynefinBoundaries.forward(fold)}${CynefinBoundaries.backward(west)}Z",
      "complicated" to "M${at(fold, false)}L${num(right)},${num(y0)}L${at(east, true)}${CynefinBoundaries.backward(east)}${CynefinBoundaries.backward(fold)}Z",
      "chaotic" to "M${at(west, false)}${CynefinBoundaries.forward(west)}${CynefinBoundaries.forward(drop)}L${num(x0)},${num(bottom)}Z",
      "clear" to "M${at(east, false)}${CynefinBoundaries.forward(east)}L${num(right)},${num(bottom)}L${at(drop, true)}${CynefinBoundaries.backward(drop)}Z",
    )

    val fills = StringBuilder()
    for (q in QUADRANTS) {
      fills.append("<path class=\"pele-cynefin-region\" data-id=\"${q.name}\" d=\"${regions[q.name]}\" fill=\"${Theme.seriesColor(q.color)}\" fill-opacity=\"0.14\"/>")
    }
    val boundaries =
      "<g class=\"pele-cynefin-boundaries\" fill=\"none\" stroke=\"var(--_b)\" stroke-dasharray=\"6 3\">" +
        "<path d=\"${CynefinBoundaries.curvePath(fold)}\"/><path d=\"${CynefinBoundaries.curvePath(west)}\"/><path d=\"${CynefinBoundaries.curvePath(east)}\"/>" +
        "<path class=\"pele-cynefin-cliff\" d=\"${CynefinBoundaries.curvePath(drop)}\" stroke=\"var(--_l)\" stroke-width=\"2\" stroke-dasharray=\"none\" stroke-linecap=\"round\"/></g>"
    val oval = CynefinBoundaries.ellipsePath(cx, cy, rx, ry)
    val ellipse =
      "<path d=\"$oval\" fill=\"var(--_bg)\"/>" +
        "<path class=\"pele-cynefin-region\" data-id=\"confusion\" d=\"$oval\" fill=\"${Theme.seriesColor(CONFUSION_COLOR)}\" fill-opacity=\"0.18\" stroke=\"var(--_b)\" stroke-dasharray=\"4 2\"/>"

    val smallStr = JsHelpers.jsNumberString(small)
    val itemSizeStr = JsHelpers.jsNumberString(itemSize)

    fun drawBlock(b: Block): String {
      var y = b.cy - b.h / 2.0
      val out = StringBuilder(labelSvg(b.title, b.cx, y + b.title.height / 2.0, " class=\"pele-label\" font-weight=\"var(--_hw)\""))
      y += b.title.height
      for (s in b.subtitles) {
        out.append(labelSvg(s, b.cx, y + s.height / 2.0, " class=\"pele-cynefin-subtitle\" font-size=\"$smallStr\" font-style=\"italic\" fill=\"var(--_m)\""))
        y += s.height
      }
      y += HEAD_GAP - ITEM_GAP
      for (item in b.badges) {
        y += ITEM_GAP
        out.append("<g class=\"pele-node${if (item.overflow) " pele-cynefin-overflow" else ""}\"${if (item.overflow) "" else " data-id=\"${escText(item.text)}\""}>")
          .append("<rect x=\"${num(b.cx - item.w / 2.0)}\" y=\"${num(y)}\" width=\"${num(item.w)}\" height=\"${num(item.h)}\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"${if (item.overflow) " stroke-dasharray=\"3 2\"" else ""}${Theme.ROUNDED}/>")
          .append(labelSvg(item.label, b.cx, y + item.h / 2.0, " class=\"pele-label\" font-size=\"$itemSizeStr\"${if (item.overflow) " fill=\"var(--_m)\"" else ""}", icons))
          .append("</g>")
        y += item.h
      }
      return "<g class=\"pele-cynefin-domain\" data-id=\"${b.name}\">$out</g>"
    }

    val blocks = HashMap<String, Block>()
    val domains = StringBuilder()
    QUADRANTS.forEachIndexed { index, q ->
      val b = quadrants[index]
      b.cx = x0 + quadW * (q.col + 0.5)
      b.cy = y0 + quadH * (q.row + 0.5)
      blocks[q.name] = b
      domains.append(drawBlock(b))
    }
    confusion.cx = cx
    confusion.cy = cy
    blocks["confusion"] = confusion
    domains.append(drawBlock(confusion))

    fun inside(b: Block, x: Double, y: Double): Boolean =
      if (b === confusion) {
        ((x - cx) / (rx + 4.0)).pow(2.0) + ((y - cy) / (ry + 4.0)).pow(2.0) <= 1.0
      } else {
        abs(x - b.cx) <= b.w / 2.0 + 8.0 && abs(y - b.cy) <= b.h / 2.0 + 8.0
      }

    val edges = StringBuilder()
    val seen = HashMap<String, Int>()
    for (transition in model.transitions) {
      val from = blocks[transition.from]
      val to = blocks[transition.to]
      if (from == null || to == null || from === to) continue
      val key = if (transition.from < transition.to) "${transition.from} ${transition.to}" else "${transition.to} ${transition.from}"
      val repeat = seen[key] ?: 0
      seen[key] = repeat + 1

      val dx = to.cx - from.cx
      val dy = to.cy - from.cy
      val len = hypot(dx, dy).let { if (it == 0.0) 1.0 else it }
      val mx = (from.cx + to.cx) / 2.0
      val my = (from.cy + to.cy) / 2.0
      val outward = if (-dy * (mx - cx) + dx * (my - cy) >= 0.0) 1.0 else -1.0
      val nx = (-dy / len) * outward
      val ny = (dx / len) * outward
      val diagonal = from !== confusion && to !== confusion && abs(dx) > 1.0 && abs(dy) > 1.0
      val bow = (if (diagonal) 2.0 * (hypot(rx * nx, ry * ny) + 16.0) else len * 0.15) + repeat * 56.0
      val px = mx + nx * bow
      val py = my + ny * bow

      fun pointX(t: Double): Double {
        val u = 1.0 - t
        return u * u * from.cx + 2.0 * u * t * px + t * t * to.cx
      }

      fun pointY(t: Double): Double {
        val u = 1.0 - t
        return u * u * from.cy + 2.0 * u * t * py + t * t * to.cy
      }

      fun crossing(b: Block, loIn: Double, hiIn: Double, leaving: Boolean): Double {
        var lo = loIn
        var hi = hiIn
        for (k in 0 until 16) {
          val mid = (lo + hi) / 2.0
          if (inside(b, pointX(mid), pointY(mid)) == leaving) lo = mid else hi = mid
        }
        return (lo + hi) / 2.0
      }

      val steps = 48
      var i = 1
      while (i <= steps && inside(from, pointX(i.toDouble() / steps), pointY(i.toDouble() / steps))) i++
      if (i > steps) continue
      val t0 = crossing(from, (i - 1).toDouble() / steps, i.toDouble() / steps, true)
      while (i <= steps && !inside(to, pointX(i.toDouble() / steps), pointY(i.toDouble() / steps))) i++
      val t1 = if (i > steps) 1.0 else crossing(to, (i - 1).toDouble() / steps, i.toDouble() / steps, false)

      val sx = pointX(t0)
      val sy = pointY(t0)
      var ex = pointX(t1)
      var ey = pointY(t1)
      fun blossom(a: Double, b: Double, c: Double): Double =
        (1.0 - t0) * (1.0 - t1) * a + ((1.0 - t0) * t1 + t0 * (1.0 - t1)) * b + t0 * t1 * c

      val qx = blossom(from.cx, px, to.cx)
      val qy = blossom(from.cy, py, to.cy)
      val el = hypot(ex - qx, ey - qy).let { if (it == 0.0) 1.0 else it }
      val ux = (ex - qx) / el
      val uy = (ey - qy) / el
      val head = Edges.marker("arrow_point", ex, ey, ux, uy, "var(--_l)")
      ex -= ux * Edges.markerTrim("arrow_point")
      ey -= uy * Edges.markerTrim("arrow_point")

      var text = ""
      if (!transition.label.isNullOrEmpty()) {
        val label = LabelLayout.layoutLabel(transition.label, false, measurer, small, ITEM_MAX_WIDTH)
        val tMid = (t0 + t1) / 2.0
        val lx = pointX(tMid)
        val ly = pointY(tMid)
        val away = (abs(nx) * label.width) / 2.0 + (abs(ny) * label.height) / 2.0 + 6.0
        val half = label.width / 2.0 + 4.0
        val tx = min(max(lx + nx * away, x0 + half), max(right - half, x0 + half))
        text = labelSvg(label, tx, ly + ny * away, " class=\"pele-edge-label\" font-size=\"$smallStr\"", icons)
      }
      edges.append("<g class=\"pele-edge\" data-id=\"${transition.from}-${transition.to}\">")
        .append("<path d=\"M${num(sx)},${num(sy)}Q${num(qx)},${num(qy)} ${num(ex)},${num(ey)}\" fill=\"none\" stroke=\"var(--_l)\"/>")
        .append(head)
        .append(text)
        .append("</g>")
    }

    val totalWidth = ceil(max(width, title.width) + 2.0 * pad).toInt()
    val totalHeight = ceil(height + titleHeight + 2.0 * pad).toInt()
    val content =
      labelSvg(title, x0 + width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g class=\"pele-cynefin-regions\">$fills</g>" +
        boundaries +
        ellipse +
        domains.toString() +
        (if (edges.isNotEmpty()) "<g class=\"pele-edges\">$edges</g>" else "")

    return Rendered(
      svg = Root.svgDocument("cynefin", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}
