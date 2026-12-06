package io.pele.diagrams.pie

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.Scanner
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.PaletteContext
import io.pele.svg.Root
import io.pele.svg.SvgBuilder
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
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal data class PieSectionAst(val label: String, val value: Double)

internal data class PieAst(
  var showData: Boolean = false,
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val sections: MutableList<PieSectionAst> = ArrayList(),
)

internal data class PieModel(
  override val type: DiagramType = DiagramType.PIE,
  val title: String? = null,
  val accTitle: String? = null,
  val accDescr: String? = null,
  val showData: Boolean = false,
  val sections: Map<String, Double> = emptyMap(),
) : DiagramModel

private object PieT {
  const val SHOW_DATA = 0
  const val PIE = 1
  const val COLON = 2
  const val NUMBER = 3
  const val ACC_DESCR = 4
  const val ACC_TITLE = 5
  const val TITLE = 6
  const val STRING = 7
  const val NEWLINE = 8
}

private fun digits(src: String, from: Int): Int {
  var i = from
  while (true) {
    val c = JsHelpers.charCodeAt(src, i)
    if (c < 48 || c > 57) break
    i++
  }
  return i
}

private fun numberScanner(): Scanner {
  var from = 0
  var end = 0
  var fraction = -1
  return { src, p, _ ->
    val at = if (JsHelpers.charCodeAt(src, p) == 45) p + 1 else p
    if (at < from || at >= end) {
      from = at
      end = digits(src, at)
      fraction = -1
      if (end > at && JsHelpers.charCodeAt(src, end) == 46) {
        val stop = digits(src, end + 1)
        val length = stop - end - 1
        if (length > 0 && JsHelpers.charCodeAt(src, stop) != 46) fraction = stop
        else if (length > 1) fraction = stop - 1
      }
    }
    when {
      end == at -> -1
      fraction >= 0 -> fraction
      JsHelpers.charCodeAt(src, at) == 48 -> if (JsHelpers.charCodeAt(src, at + 1) == 46) -1 else at + 1
      JsHelpers.charCodeAt(src, end) != 46 -> end
      else -> if (end - 1 > at) end - 1 else -1
    }
  }
}

private val PIE_TOKENS = listOf(
  TokenScanner.keyword("showData"),
  TokenScanner.keyword("pie"),
  TokenType(name = ":", literal = ":"),
  TokenType(
    name = "NUMBER_PIE",
    pattern = Pattern.compile("(?:-?[0-9]+\\.[0-9]+(?!\\.))|(?:-?(0|[1-9][0-9]*)(?!\\.))"),
    scanner = ::numberScanner,
    first = "-0123456789",
  ),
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

private val RE_LEAD_WS = Pattern.compile("^\\s+")
private val RE_NL_WS = Pattern.compile("\\n\\s+")

internal object PieDiagram : Diagram<PieModel> {
  override val type: DiagramType = DiagramType.PIE

  private const val RADIUS = 120.0
  private const val SWATCH = 12
  private const val ROW = 26.0
  private const val GAP = 32.0
  private const val OUTSIDE = 28.0

  private fun parsePie(src: String): PieAst {
    val r = Reader(TokenScanner.tokenize(src, PIE_TOKENS, "pie"), PIE_TOKENS, "pie")
    val ast = PieAst()

    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != PieT.NEWLINE) r.fail("a line break or the end of input")
      while (r.kind == PieT.NEWLINE) r.i++
    }

    while (r.kind == PieT.NEWLINE) r.i++
    r.expect(PieT.PIE)
    ast.showData = r.accept(PieT.SHOW_DATA)
    while (r.kind != -1) {
      when (r.kind) {
        PieT.NEWLINE -> r.i++
        PieT.ACC_DESCR -> {
          ast.accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        PieT.ACC_TITLE -> {
          ast.accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        PieT.TITLE -> {
          ast.title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        PieT.STRING -> {
          val label = TokenScanner.stringValue(r.take())
          r.expect(PieT.COLON)
          val value = JsHelpers.jsNumber(r.expect(PieT.NUMBER))
          ast.sections.add(PieSectionAst(label, value))
          endOfLine()
        }
        else -> r.fail("a section, a title, or a line break")
      }
    }
    return ast
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): PieModel {
    val ast = parsePie(source)
    val sections = LinkedHashMap<String, Double>()
    for ((label, value) in ast.sections) {
      if (value < 0.0) {
        throw PeleError(
          "\"$label\" has invalid value: ${JsHelpers.jsNumberString(value)}. Negative values are not allowed in pie charts. All slice values must be >= 0.",
          PeleErrorCode.SEMANTIC,
          PeleErrorInfo(type = "pie"),
        )
      }
      if (!sections.containsKey(label)) sections[label] = value
    }
    return PieModel(
      title = if (!ast.title.isNullOrEmpty()) ast.title else title,
      accTitle = ast.accTitle?.let { RE_LEAD_WS.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_WS.matcher(it).replaceAll("\n") },
      showData = ast.showData,
      sections = sections,
    )
  }

  private fun option(config: Config, key: String): Any? =
    (config["pie"] as? Map<*, *>)?.get(key)

  private fun point(angle: Double, radius: Double): String =
    "${num(sin(angle) * radius)},${num(-cos(angle) * radius)}"

  private fun slice(start: Double, end: Double, outer: Double, inner: Double): String {
    if (end - start >= PI * 2.0 - 1e-9) {
      fun ring(r: Double, sweep: Int): String =
        "M0,${num(-r)}A${num(r)},${num(r)} 0 1 $sweep 0,${num(r)}A${num(r)},${num(r)} 0 1 $sweep 0,${num(-r)}Z"
      return ring(outer, 1) + (if (inner > 0.0) ring(inner, 0) else "")
    }
    val large = if (end - start > PI) 1 else 0
    if (inner <= 0.0) {
      return "M0,0L${point(start, outer)}A${num(outer)},${num(outer)} 0 $large 1 ${point(end, outer)}Z"
    }
    return "M${point(start, outer)}A${num(outer)},${num(outer)} 0 $large 1 ${point(end, outer)}" +
      "L${point(end, inner)}A${num(inner)},${num(inner)} 0 $large 0 ${point(start, inner)}Z"
  }

  private class OutsideLabel(val x: Double, val y: Double, val width: Double)

  private fun toFixed0(x: Double): String = String.format(Locale.US, "%.0f", x)

  override fun render(model: PieModel, config: Config, options: RenderOptions): Rendered {
    return FitWidth.fitWidth(options, RADIUS * 2.0, 140.0) { diameter, tight ->
      draw(model, config, options, diameter / 2.0, tight)
    }
  }

  private fun draw(model: PieModel, config: Config, options: RenderOptions, radius: Double, tight: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val position = option(config, "textPosition")
    val textPosition = if (position is Number && position.toDouble() >= 0.0 && position.toDouble() <= 1.0) {
      position.toDouble()
    } else {
      0.75
    }
    val hole = option(config, "donutHole")
    val inner = if (hole is Number && hole.toDouble() > 0.0 && hole.toDouble() <= 0.9) {
      hole.toDouble() * radius
    } else {
      0.0
    }
    val placed = option(config, "legendPosition")?.toString() ?: "right"
    val legendPosition = if (tight && (placed == "left" || placed == "right")) "bottom" else placed
    val entries = model.sections.entries.toList()
    var sum = 0.0
    for (entry in entries) sum += entry.value
    val legend: List<Label> = entries.map { (label, value) ->
      val text = if (model.showData) "$label [${JsHelpers.jsNumberString(value)}]" else label
      LabelLayout.layoutLabel(text, false, measurer, smallD, 4000.0)
    }
    var legendWidth = 0.0
    for (label in legend) legendWidth = max(legendWidth, label.width)
    if (legend.isNotEmpty()) legendWidth += SWATCH + 8.0
    val legendHeight = legend.size * ROW
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, FitWidth.titleRoom(options), TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0

    val shares = entries.map { entry ->
      val share = if (sum > 0.0) entry.value / sum else 0.0
      if (share * 100.0 >= 1.0 && toFixed0(share * 100.0) != "0") share else 0.0
    }
    val narrow = shares.map { share ->
      if (share == 0.0 || share >= 0.5) false
      else {
        val chord = 2.0 * radius * textPosition * sin(share * PI)
        chord < measurer.width(toFixed0(share * 100.0) + "%", smallD, 0) + 6.0
      }
    }
    val margin = if (narrow.contains(true)) OUTSIDE else 0.0
    val side = if (legendPosition == "left" || legendPosition == "right" || legendPosition == "center") legendPosition else ""
    val stacked = legendPosition == "top" || legendPosition == "bottom"
    val diameter = (radius + margin) * 2.0
    var width = diameter
    var height = diameter
    if (side == "left" || side == "right") {
      width += if (legendWidth > 0.0) GAP + legendWidth else 0.0
      height = max(height, legendHeight)
    } else if (stacked) {
      width = max(width, legendWidth)
      height += if (legendHeight > 0.0) 20.0 + legendHeight else 0.0
    }
    width = max(width, title.width)
    val cx = pad + when (side) {
      "left" -> legendWidth + GAP + diameter / 2.0
      "right" -> diameter / 2.0
      else -> width / 2.0
    }
    val bodyTop = pad + titleHeight
    val cy = bodyTop + when {
      legendPosition == "top" -> legendHeight + 20.0 + diameter / 2.0
      stacked -> diameter / 2.0
      else -> height / 2.0
    }

    val slices = StringBuilder()
    val labels = StringBuilder()
    val outside = StringBuilder()
    var angle = 0.0
    val rim = radius + OUTSIDE / 2.0
    val placedOutside = ArrayList<OutsideLabel>()
    fun clear(x: Double, y: Double, w: Double): Boolean =
      placedOutside.all { other -> abs(x - other.x) >= (w + other.width) / 2.0 + 2.0 || abs(y - other.y) >= smallD + 2.0 }

    for (index in entries.indices) {
      val share = shares[index]
      if (share == 0.0) continue
      val label = entries[index].key
      val end = angle + share * PI * 2.0
      slices.append("<path class=\"pele-slice\" data-id=\"${escText(label)}\" d=\"${slice(angle, end, radius, inner)}\" fill=\"${Theme.seriesColor(index)}\"/>")
      val mid = (angle + end) / 2.0
      val text = toFixed0(share * 100.0) + "%"
      if (narrow[index]) {
        val w = measurer.width(text, smallD, 0)
        var at = mid
        var step = 0
        while (step < 360 && !clear(sin(at) * rim, -cos(at) * rim, w)) {
          at += 2.0 / rim
          step++
        }
        val x = sin(at) * rim
        val y = -cos(at) * rim
        placedOutside.add(OutsideLabel(x, y, w))
        outside.append("<text x=\"${num(x)}\" y=\"${num(y + smallD * 0.35)}\">$text</text>")
      } else {
        val r = radius * textPosition
        labels.append("<text x=\"${num(sin(mid) * r)}\" y=\"${num(-cos(mid) * r + smallD * 0.35)}\"${PaletteContext.seriesInkFill(index)}>$text</text>")
      }
      angle = end
    }
    if (slices.isEmpty()) {
      slices.append("<circle class=\"pele-slice\" r=\"${JsHelpers.jsNumberString(radius)}\" fill=\"none\" stroke=\"var(--_b)\"/>")
    }

    val lx: Double
    val ly: Double
    when (side) {
      "right" -> {
        lx = cx + diameter / 2.0 + GAP
        ly = bodyTop + (height - legendHeight) / 2.0
      }
      "left" -> {
        lx = pad
        ly = bodyTop + (height - legendHeight) / 2.0
      }
      "center" -> {
        lx = cx - legendWidth / 2.0
        ly = cy - legendHeight / 2.0
      }
      else -> {
        lx = pad + (width - legendWidth) / 2.0
        ly = if (legendPosition == "top") bodyTop else bodyTop + diameter + 20.0
      }
    }
    val legendOut = StringBuilder()
    for (index in legend.indices) {
      val label = legend[index]
      val y = ly + index * ROW + ROW / 2.0
      legendOut
        .append("<g class=\"pele-legend-item\" data-id=\"${escText(entries[index].key)}\">")
        .append("<rect x=\"${num(lx)}\" y=\"${num(y - SWATCH / 2.0)}\" width=\"$SWATCH\" height=\"$SWATCH\" rx=\"2\" fill=\"${Theme.seriesColor(index)}\"/>")
        .append(labelSvg(label, lx + SWATCH + 8.0 + label.width / 2.0, y, ""))
        .append("</g>")
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(height + titleHeight + 2.0 * pad).toInt()
    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g class=\"pele-slices\" transform=\"translate(${num(cx)},${num(cy)})\" stroke=\"var(--_bg)\" stroke-width=\"1\" stroke-linejoin=\"round\">$slices</g>" +
        (if (labels.isNotEmpty()) "<g class=\"pele-slice-labels\" transform=\"translate(${num(cx)},${num(cy)})\" font-size=\"$small\" text-anchor=\"middle\" fill=\"var(--_bg)\">$labels</g>" else "") +
        (if (outside.isNotEmpty()) "<g class=\"pele-slice-labels\" transform=\"translate(${num(cx)},${num(cy)})\" font-size=\"$small\" text-anchor=\"middle\">$outside</g>" else "") +
        (if (legendOut.isNotEmpty()) "<g class=\"pele-legend\" font-size=\"$small\">$legendOut</g>" else "")

    val svg = Root.svgDocument(
      type = "pie",
      width = totalWidth,
      height = totalHeight,
      fontSize = size,
      options = options,
      acc = Accessible(model.accTitle, model.accDescr),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = totalHeight, links = mutableListOf())
  }
}
