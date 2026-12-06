package io.pele.diagrams.radar

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.Scanner
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.diagrams.common.Tokens
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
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
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private object RadarTokens {
  const val RADAR_COLON = 0
  const val RADAR = 1
  const val SHOW_LEGEND = 2
  const val GRATICULE = 3
  const val CURVE = 4
  const val TICKS = 5
  const val AXIS = 6
  const val MAX = 7
  const val MIN = 8
  const val COLON = 9
  const val COMMA = 10
  const val OPEN = 11
  const val CLOSE = 12
  const val OPEN_BRACE = 13
  const val CLOSE_BRACE = 14
  const val GRATICULE_VALUE = 15
  const val BOOLEAN = 16
  const val ACC_DESCR = 17
  const val ACC_TITLE = 18
  const val TITLE = 19
  const val NUMBER = 20
  const val STRING = 21
  const val ID = 22
  const val NEWLINE = 23

  private val RE_ACC_DESCR: Pattern = TokenScanner.ACC_DESCR.pattern!!
  private val RE_BLOCK: Pattern = Pattern.compile("[\\t ]*accDescr\\s*\\{")
  private val RE_NAME_REST: Pattern = Pattern.compile("[-\\w]*\\w")
  private val RE_GRATICULE: Pattern = Pattern.compile("circle|polygon")
  private val RE_BOOLEAN: Pattern = Pattern.compile("true|false")

  private fun digits(src: String, at: Int): Int {
    var end = at
    while (end < src.length) {
      val c = src[end].code
      if (c in 48..57) end++ else break
    }
    return end
  }

  private fun numberScanner(): Scanner {
    var runFrom = 0
    var runEnd = 0
    return { src, at, _ ->
      if (at < runFrom || at >= runEnd) {
        runFrom = at
        runEnd = digits(src, at)
      }
      val whole = runEnd
      if (whole == at) {
        -1
      } else {
        val dot = JsHelpers.charCodeAt(src, whole) == 46
        if (dot) {
          val fraction = digits(src, whole + 1)
          val length = fraction - whole - 1
          if (length > 0 && JsHelpers.charCodeAt(src, fraction) != 46) {
            fraction
          } else if (length > 1) {
            fraction - 1
          } else if (JsHelpers.charCodeAt(src, at) == 48) {
            at + 1
          } else if (whole - 1 > at) {
            whole - 1
          } else {
            -1
          }
        } else if (JsHelpers.charCodeAt(src, at) == 48) {
          at + 1
        } else {
          whole
        }
      }
    }
  }

  private fun accDescrScanner(): Scanner {
    var lastBrace = -2
    return { src, at, _ ->
      val bm = JsHelpers.matchSticky(RE_BLOCK, src, at)
      if (bm != null) {
        if (lastBrace == -2) lastBrace = src.lastIndexOf('}')
        if (bm.end() > lastBrace) {
          -1
        } else {
          JsHelpers.matchStickyEnd(RE_ACC_DESCR, src, at)
        }
      } else {
        JsHelpers.matchStickyEnd(RE_ACC_DESCR, src, at)
      }
    }
  }

  private fun optionValue(pattern: Pattern, option: Int): Scanner = { src, at, previous ->
    val end = JsHelpers.matchStickyEnd(pattern, src, at)
    if (end < 0) {
      -1
    } else if (previous == option) {
      end
    } else if (JsHelpers.matchStickyEnd(RE_NAME_REST, src, end) >= 0) {
      -1
    } else {
      end
    }
  }

  private val ID_TYPE = TokenType("ID", pattern = Pattern.compile("[\\w](?:[-\\w]*\\w)?"))

  private fun word(text: String): TokenType =
    TokenType(text, literal = text, first = text.substring(0, 1), longer = listOf(ID_TYPE))

  private fun mark(text: String): TokenType =
    TokenType(text, literal = text, first = text.substring(0, 1))

  val TOKENS: List<TokenType> = listOf(
    mark("radar-beta:"),
    TokenScanner.keyword("radar-beta").copy(longer = listOf(ID_TYPE)),
    word("showLegend"),
    word("graticule"),
    word("curve"),
    word("ticks"),
    word("axis"),
    word("max"),
    word("min"),
    mark(":"),
    mark(","),
    mark("["),
    mark("]"),
    mark("{"),
    mark("}"),
    TokenType("GRATICULE", pattern = RE_GRATICULE, match = optionValue(RE_GRATICULE, GRATICULE), first = "cp"),
    TokenType("BOOLEAN", pattern = RE_BOOLEAN, match = optionValue(RE_BOOLEAN, SHOW_LEGEND), first = "tf"),
    TokenScanner.ACC_DESCR.copy(scanner = ::accDescrScanner),
    TokenScanner.ACC_TITLE,
    TokenScanner.titleBefore("[-\\w]*\\w"),
    TokenType(
      "NUMBER",
      pattern = Pattern.compile("(?:[0-9]+\\.[0-9]+(?!\\.))|(?:0|[1-9][0-9]*(?!\\.))"),
      scanner = ::numberScanner,
      first = "0123456789",
    ),
    TokenScanner.STRING,
    ID_TYPE,
    TokenScanner.NEWLINE,
    TokenScanner.WHITESPACE,
    TokenScanner.YAML,
    TokenScanner.DIRECTIVE,
    TokenScanner.SINGLE_LINE_COMMENT,
  )

  fun lex(src: String): Tokens = TokenScanner.tokenize(src, TOKENS, "radar")
}

private class AxisAst(val name: String, var label: String? = null)
private class EntryAst(val axisRef: String? = null, val value: Double)
private class CurveAst(val name: String, var label: String? = null, val entries: MutableList<EntryAst> = ArrayList())
private class OptionAst(val name: String, val boolVal: Boolean = false, val numVal: Double = 0.0, val strVal: String = "")

private class RadarAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val axes: MutableList<AxisAst> = ArrayList(),
  val curves: MutableList<CurveAst> = ArrayList(),
  val options: MutableList<OptionAst> = ArrayList(),
)

private object RadarParser {
  fun parse(src: String): RadarAst {
    val r = Reader(RadarTokens.lex(src), RadarTokens.TOKENS, "radar")
    val ast = RadarAst()

    fun newlines() {
      while (r.kind == RadarTokens.NEWLINE) r.i++
    }

    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != RadarTokens.NEWLINE) r.fail("a line break or the end of input")
      newlines()
    }

    fun label(): String? {
      if (!r.accept(RadarTokens.OPEN)) return null
      val text = TokenScanner.stringValue(r.expect(RadarTokens.STRING))
      r.expect(RadarTokens.CLOSE)
      return text
    }

    fun entry(detailed: Boolean): EntryAst {
      if (!detailed) return EntryAst(value = JsHelpers.jsNumber(r.expect(RadarTokens.NUMBER)))
      val axis = r.expect(RadarTokens.ID)
      r.accept(RadarTokens.COLON)
      return EntryAst(axisRef = axis, value = JsHelpers.jsNumber(r.expect(RadarTokens.NUMBER)))
    }

    fun curve(): CurveAst {
      val name = r.expect(RadarTokens.ID)
      val text = label()
      val node = CurveAst(name = name, label = text)
      r.expect(RadarTokens.OPEN_BRACE)
      newlines()
      if (r.kind != RadarTokens.NUMBER && r.kind != RadarTokens.ID) r.fail("a number or an axis name")
      val detailed = r.kind == RadarTokens.ID
      node.entries.add(entry(detailed))
      while (r.accept(RadarTokens.COMMA)) {
        newlines()
        node.entries.add(entry(detailed))
      }
      newlines()
      r.expect(RadarTokens.CLOSE_BRACE)
      return node
    }

    fun axis(): AxisAst = AxisAst(name = r.expect(RadarTokens.ID), label = label())

    fun option(): OptionAst {
      val kind = r.kind
      val name = r.take()
      return when (kind) {
        RadarTokens.SHOW_LEGEND -> OptionAst(name, boolVal = r.expect(RadarTokens.BOOLEAN) == "true")
        RadarTokens.GRATICULE -> OptionAst(name, strVal = r.expect(RadarTokens.GRATICULE_VALUE))
        else -> OptionAst(name, numVal = JsHelpers.jsNumber(r.expect(RadarTokens.NUMBER)))
      }
    }

    fun isOption(): Boolean =
      r.kind == RadarTokens.SHOW_LEGEND ||
        r.kind == RadarTokens.TICKS ||
        r.kind == RadarTokens.MAX ||
        r.kind == RadarTokens.MIN ||
        r.kind == RadarTokens.GRATICULE

    newlines()
    if (!r.accept(RadarTokens.RADAR_COLON)) {
      r.expect(RadarTokens.RADAR)
      r.accept(RadarTokens.COLON)
    }
    newlines()
    while (r.kind != -1) {
      when (r.kind) {
        RadarTokens.NEWLINE -> r.i++
        RadarTokens.ACC_DESCR -> {
          ast.accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        RadarTokens.ACC_TITLE -> {
          ast.accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        RadarTokens.TITLE -> {
          ast.title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        RadarTokens.AXIS -> {
          r.i++
          do ast.axes.add(axis()) while (r.accept(RadarTokens.COMMA))
        }
        RadarTokens.CURVE -> {
          r.i++
          do ast.curves.add(curve()) while (r.accept(RadarTokens.COMMA))
        }
        else -> {
          if (!isOption()) r.fail("an axis, a curve, an option, a title, or a line break")
          ast.options.add(option())
          while (r.accept(RadarTokens.COMMA)) {
            if (!isOption()) r.fail("an option")
            ast.options.add(option())
          }
        }
      }
    }
    return ast
  }
}

internal class RadarAxis(val name: String, val label: String)
internal class RadarCurve(val name: String, val label: String, val entries: DoubleArray)
internal class RadarOptions(
  var showLegend: Boolean = true,
  var ticks: Double = 5.0,
  var max: Double? = null,
  var min: Double = 0.0,
  var graticule: String = "circle",
)

internal class RadarModel(
  val title: String?,
  val accTitle: String?,
  val accDescr: String?,
  val axes: List<RadarAxis>,
  val curves: List<RadarCurve>,
  val options: RadarOptions,
)

private object RadarBuilder {
  private const val MAX_TICKS = 32.0
  private val RE_LEAD_SPACE = Pattern.compile("^\\s+")
  private val RE_NL_SPACE = Pattern.compile("\\n\\s+")

  private fun invalid(message: String): PeleError =
    PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "radar"))

  fun build(ast: RadarAst, title: String?): RadarModel {
    val axes = ast.axes.map { RadarAxis(it.name, it.label ?: it.name) }
    val curves = ast.curves.map { curve ->
      val entries = if (curve.entries[0].axisRef == null) {
        DoubleArray(curve.entries.size) { i -> curve.entries[i].value }
      } else {
        if (axes.isEmpty()) throw invalid("Axes must be populated before curves for reference entries")
        val byAxis = HashMap<String, Double>()
        for (entry in curve.entries) {
          val ref = entry.axisRef
          if (ref != null && !byAxis.containsKey(ref)) byAxis[ref] = entry.value
        }
        DoubleArray(axes.size) { i ->
          val axis = axes[i]
          byAxis[axis.name] ?: throw invalid("Missing entry for axis ${axis.label}")
        }
      }
      RadarCurve(curve.name, curve.label ?: curve.name, entries)
    }

    val options = RadarOptions()
    for (option in ast.options) {
      when (option.name) {
        "showLegend" -> options.showLegend = option.boolVal
        "graticule" -> options.graticule = option.strVal
        "ticks" -> options.ticks = option.numVal
        "max" -> options.max = option.numVal
        "min" -> options.min = option.numVal
      }
    }
    if (options.ticks > MAX_TICKS) options.ticks = MAX_TICKS

    val finalTitle = if (!ast.title.isNullOrEmpty()) ast.title else title
    return RadarModel(
      title = finalTitle,
      accTitle = ast.accTitle?.let { RE_LEAD_SPACE.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_SPACE.matcher(it).replaceAll("\n") },
      axes = axes,
      curves = curves,
      options = options,
    )
  }
}

internal object RadarDiagram : Diagram<RadarModel> {
  override val type: DiagramType = DiagramType.RADAR

  private const val SWATCH = 12
  private const val ROW = 26.0
  private const val GAP = 24.0

  private class Point(val x: Double, val y: Double)

  private fun option(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val value = (config["radar"] as? Map<*, *>)?.get(key) as? Number ?: return fallback
    val d = value.toDouble()
    return if (d >= minVal) min(d, maxVal) else fallback
  }

  private fun relativeRadius(value: Double, minVal: Double, maxVal: Double, radius: Double): Double {
    val clipped = min(max(value, minVal), maxVal)
    val scaled = radius * (clipped - minVal)
    return if (scaled.isFinite()) scaled / (maxVal - minVal) else radius * ((clipped - minVal) / (maxVal - minVal))
  }

  private fun closedRoundCurve(points: List<Point>, tension: Double): String {
    val n = points.size
    val d = StringBuilder("M${num(points[0].x)},${num(points[0].y)}")
    for (i in 0 until n) {
      val p0 = points[(i - 1 + n) % n]
      val p1 = points[i]
      val p2 = points[(i + 1) % n]
      val p3 = points[(i + 2) % n]
      d.append(" C${num(p1.x + (p2.x - p0.x) * tension)},${num(p1.y + (p2.y - p0.y) * tension)}")
        .append(" ${num(p2.x - (p3.x - p1.x) * tension)},${num(p2.y - (p3.y - p1.y) * tension)} ${num(p2.x)},${num(p2.y)}")
    }
    return d.append(" Z").toString()
  }

  private fun polygon(points: List<Point>): String {
    val out = StringBuilder()
    for (p in points) {
      if (out.isNotEmpty()) out.append(' ')
      out.append(num(p.x)).append(',').append(num(p.y))
    }
    return out.toString()
  }

  override fun parse(source: String, config: Config, title: String?, lineOffset: Int, limits: ParseLimits): RadarModel =
    RadarBuilder.build(RadarParser.parse(source), title)

  override fun render(model: RadarModel, config: Config, options: RenderOptions): Rendered {
    val natural = option(config, "width", 320.0, 1.0, 4000.0)
    val heightCfg = option(config, "height", 320.0, 1.0, 4000.0)
    return FitWidth.fitWidth(options, natural, 160.0) { width, tight ->
      draw(model, config, options, width, (heightCfg * width) / natural, tight)
    }
  }

  private fun draw(model: RadarModel, config: Config, options: RenderOptions, width: Double, height: Double, tight: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val measurer: TextMeasurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    val axisScale = option(config, "axisScaleFactor", 1.0, 0.0, 10.0)
    val labelFactor = option(config, "axisLabelFactor", 1.05, 0.0, 10.0)
    val tension = option(config, "curveTension", 0.17, 0.0, 1.0)
    val radius = min(width, height) / 2.0

    val axes = model.axes
    val curves = model.curves
    val ticks = model.options.ticks
    val graticule = model.options.graticule
    val minVal = model.options.min
    val count = axes.size
    val unit = axes.indices.map { i ->
      val angle = (2.0 * PI * i) / count - PI / 2.0
      Point(cos(angle), sin(angle))
    }

    var maxVal = model.options.max ?: Double.NEGATIVE_INFINITY
    if (model.options.max == null) {
      for (curve in curves) {
        for (value in curve.entries) {
          if (value > maxVal) maxVal = value
        }
      }
    }

    var x0 = -width / 2.0 - option(config, "marginLeft", 16.0, 0.0, 2000.0)
    var x1 = width / 2.0 + option(config, "marginRight", 16.0, 0.0, 2000.0)
    var y0 = -height / 2.0 - option(config, "marginTop", 16.0, 0.0, 2000.0)
    var y1 = height / 2.0 + option(config, "marginBottom", 16.0, 0.0, 2000.0)

    val grid = StringBuilder()
    var ti = 0
    while (ti < ticks) {
      val r = min(radius, (radius * (ti + 1)) / ticks)
      if (graticule == "circle") {
        grid.append("<circle r=\"${num(r)}\"/>")
      } else {
        grid.append("<polygon points=\"${polygon(unit.map { Point(it.x * r, it.y * r) })}\"/>")
      }
      ti++
    }

    val spokes = StringBuilder()
    val labels = StringBuilder()
    unit.forEachIndexed { i, u ->
      val reach = radius * axisScale
      spokes.append("M0,0L${num(u.x * reach)},${num(u.y * reach)}")
      val label = LabelLayout.layoutLabel(axes[i].label, false, measurer, small, 4000.0)
      val at = radius * labelFactor + 6.0
      val cx = u.x * at + (if (u.x > 0.01) label.width / 2.0 else if (u.x < -0.01) -label.width / 2.0 else 0.0)
      val cy = u.y * at + (if (u.y > 0.01) label.height / 2.0 else if (u.y < -0.01) -label.height / 2.0 else 0.0)
      labels.append("<g class=\"pele-axis-label\" data-id=\"${escText(axes[i].name)}\">${labelSvg(label, cx, cy, "")}</g>")
      x0 = min(x0, cx - label.width / 2.0)
      x1 = max(x1, cx + label.width / 2.0)
      y0 = min(y0, cy - label.height / 2.0)
      y1 = max(y1, cy + label.height / 2.0)
    }

    val shapes = StringBuilder()
    curves.forEachIndexed { index, curve ->
      if (curve.entries.size != count) return@forEachIndexed
      val points = curve.entries.mapIndexed { i, value ->
        val r = relativeRadius(value, minVal, maxVal, radius)
        val safe = if (r.isFinite()) r else 0.0
        Point(unit[i].x * safe, unit[i].y * safe)
      }
      val color = Theme.seriesColor(index)
      val attrs = " class=\"pele-curve\" data-id=\"${escText(curve.name)}\" fill=\"$color\" stroke=\"$color\""
      shapes.append(
        if (graticule == "circle") "<path$attrs d=\"${closedRoundCurve(points, tension)}\"/>"
        else "<polygon$attrs points=\"${polygon(points)}\"/>",
      )
    }

    val legend: List<Label> = if (model.options.showLegend) {
      curves.map { curve -> LabelLayout.layoutLabel(curve.label, false, measurer, small, 4000.0) }
    } else {
      emptyList()
    }
    var legendWidth = 0.0
    for (label in legend) legendWidth = max(legendWidth, label.width)
    val legendHeight = legend.size * ROW
    val legendX = if (tight) -(SWATCH + 8.0 + legendWidth) / 2.0 else x1 + GAP
    val legendTop = if (tight) y1 + GAP / 2.0 else -legendHeight / 2.0
    if (legend.isNotEmpty() && tight) {
      x0 = min(x0, legendX)
      x1 = max(x1, -legendX)
      y1 = legendTop + legendHeight
    } else if (legend.isNotEmpty()) {
      x1 = legendX + SWATCH + 8.0 + legendWidth
      y0 = min(y0, -legendHeight / 2.0)
      y1 = max(y1, legendHeight / 2.0)
    }
    val legendOut = StringBuilder()
    legend.forEachIndexed { index, label ->
      val y = legendTop + index * ROW + ROW / 2.0
      val color = Theme.seriesColor(index)
      legendOut.append("<g class=\"pele-legend-item\" data-id=\"${escText(curves[index].name)}\">")
        .append("<rect x=\"${num(legendX)}\" y=\"${num(y - SWATCH / 2.0)}\" width=\"$SWATCH\" height=\"$SWATCH\" rx=\"2\" fill=\"$color\" fill-opacity=\"0.4\" stroke=\"$color\"/>")
        .append(labelSvg(label, legendX + SWATCH + 8.0 + label.width / 2.0, y, ""))
        .append("</g>")
    }

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, FitWidth.titleRoom(options), TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 8.0 else 0.0
    val bodyWidth = max(x1 - x0, title.width)
    val totalWidth = ceil(bodyWidth + 2.0 * pad).toInt()
    val totalHeight = ceil(y1 - y0 + titleHeight + 2.0 * pad).toInt()
    val origin = "translate(${num(pad + (bodyWidth - (x1 - x0)) / 2.0 - x0)},${num(pad + titleHeight - y0)})"
    val smallStr = JsHelpers.jsNumberString(small)

    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"$origin\">" +
        (if (grid.isNotEmpty()) "<g class=\"pele-graticule\" fill=\"none\" stroke=\"var(--_a)\">$grid</g>" else "") +
        (if (spokes.isNotEmpty()) "<path class=\"pele-axes\" d=\"$spokes\" fill=\"none\" stroke=\"var(--_b)\"/>" else "") +
        (if (shapes.isNotEmpty()) "<g class=\"pele-curves\" fill-opacity=\"0.2\" stroke-width=\"1.5\" stroke-linejoin=\"round\">$shapes</g>" else "") +
        (if (labels.isNotEmpty()) "<g class=\"pele-axis-labels\" font-size=\"$smallStr\">$labels</g>" else "") +
        (if (legendOut.isNotEmpty()) "<g class=\"pele-legend\" font-size=\"$smallStr\">$legendOut</g>" else "") +
        "</g>"

    return Rendered(
      svg = Root.svgDocument("radar", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}
