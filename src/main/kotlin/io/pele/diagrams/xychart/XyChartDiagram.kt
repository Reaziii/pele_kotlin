package io.pele.diagrams.xychart

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Caseless
import io.pele.diagrams.common.FitWidth
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal data class XyText(val text: String, val type: String = "text")

internal data class DataPoint(val value: Double, val label: String)

internal sealed interface XyAxis {
  val title: String
}

internal data class BandAxis(override val title: String, val categories: List<String>) : XyAxis

internal data class LinearAxis(override val title: String, val min: Double, val max: Double) : XyAxis

internal data class PlotPoint(val category: String, val value: Double?)

internal data class Plot(
  val type: String,
  val title: String,
  val data: List<PlotPoint>,
  val pointLabels: List<String>? = null,
)

internal class XyChartModel(var title: String? = null) {
  var accTitle: String? = null
    private set
  var accDescr: String? = null
  var orientation: String? = null
    private set
  var xAxis: XyAxis = BandAxis("", emptyList())
  var yAxis: LinearAxis = LinearAxis("", Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
  var hasSetXAxis: Boolean = false
  var hasSetYAxis: Boolean = false
  val plots = ArrayList<Plot>()

  fun setOrientation(orientation: String) {
    this.orientation = if (orientation == "horizontal") "horizontal" else "vertical"
  }

  fun setXAxisTitle(title: XyText) {
    val trimmed = JsHelpers.jsTrim(title.text)
    xAxis = when (val cur = xAxis) {
      is BandAxis -> cur.copy(title = trimmed)
      is LinearAxis -> cur.copy(title = trimmed)
    }
  }

  fun setXAxisRangeData(min: Double, max: Double) {
    xAxis = LinearAxis(xAxis.title, min, max)
    hasSetXAxis = true
  }

  fun setXAxisBand(categories: List<XyText>) {
    xAxis = BandAxis(xAxis.title, categories.map { JsHelpers.jsTrim(it.text) })
    hasSetXAxis = true
  }

  fun setYAxisTitle(title: XyText) {
    yAxis = yAxis.copy(title = JsHelpers.jsTrim(title.text))
  }

  fun setYAxisRangeData(min: Double, max: Double) {
    yAxis = LinearAxis(yAxis.title, min, max)
    hasSetYAxis = true
  }

  private fun plotData(rawValues: List<Double>): List<PlotPoint> {
    if (rawValues.isEmpty()) return emptyList()
    if (!hasSetXAxis) setXAxisRangeData(1.0, rawValues.size.toDouble())
    val x = xAxis
    val values = if (x is BandAxis && rawValues.size > x.categories.size) {
      rawValues.subList(0, x.categories.size)
    } else {
      rawValues
    }
    if (!hasSetYAxis) {
      var minVal = yAxis.min
      var maxVal = yAxis.max
      for (v in values) {
        if (v < minVal) minVal = v
        if (v > maxVal) maxVal = v
      }
      yAxis = LinearAxis(yAxis.title, minVal, maxVal)
    }
    if (x is BandAxis) {
      return x.categories.mapIndexed { i, category ->
        PlotPoint(category, if (i < values.size) values[i] else null)
      }
    }
    val lx = x as LinearAxis
    if (values.size == 1) return listOf(PlotPoint(JsHelpers.jsNumberString(lx.min), values[0]))
    val step = (lx.max - lx.min) / (values.size - 1)
    return values.mapIndexed { i, v -> PlotPoint(JsHelpers.jsNumberString(lx.min + i * step), v) }
  }

  private fun addPlot(type: String, title: XyText, data: List<DataPoint>) {
    val pointLabels = if (type == "line" && data.any { JsHelpers.jsTrim(it.label).isNotEmpty() }) {
      data.map { JsHelpers.jsTrim(it.label) }
    } else {
      null
    }
    plots.add(
      Plot(
        type = type,
        title = JsHelpers.jsTrim(title.text),
        data = plotData(data.map { it.value }),
        pointLabels = pointLabels,
      ),
    )
  }

  fun setLineData(title: XyText, data: List<DataPoint>) = addPlot("line", title, data)
  fun setBarData(title: XyText, data: List<DataPoint>) = addPlot("bar", title, data)
  fun setDiagramTitle(text: String) {
    title = text
  }

  fun setAccTitle(text: String) {
    accTitle = text.replace(Regex("^\\s+"), "")
  }

  fun setAccDescription(text: String) {
    accDescr = text.replace(Regex("\\n\\s+"), "\n")
  }
}

private object XyTicks {
  fun tickStep(span: Double, count: Int): Double {
    val raw = span / max(count, 1)
    val power = floor(log10(raw))
    val unit = raw / 10.0.pow(power)
    val factor = when {
      unit >= 7.07 -> 10.0
      unit >= 3.16 -> 5.0
      unit >= 1.41 -> 2.0
      else -> 1.0
    }
    return if (power < 0.0) -(10.0.pow(-power)) / factor else factor * 10.0.pow(power)
  }

  fun tickIndex(step: Double, value: Double): Double = if (step > 0.0) value / step else value * -step

  fun tickValue(step: Double, index: Double): Double = if (step > 0.0) index * step else index / -step

  fun ticksBetween(lo: Double, hi: Double, step: Double): List<Double> {
    var first = JsHelpers.jsRound(tickIndex(step, lo))
    if (tickValue(step, first) < lo) first += 1.0
    var last = JsHelpers.jsRound(tickIndex(step, hi))
    if (tickValue(step, last) > hi) last -= 1.0
    val out = ArrayList<Double>()
    var i = first
    while (i <= last && out.size < 100) {
      out.add(tickValue(step, i))
      i += 1.0
    }
    return out
  }
}

private object XyTokens {
  const val END = 0
  const val ERROR = 1
  const val NEWLINE = 2
  const val title = 3
  const val acc_title = 4
  const val acc_title_value = 5
  const val acc_descr = 6
  const val acc_descr_value = 7
  const val acc_descr_multiline_value = 8
  const val XYCHART = 9
  const val CHART_ORIENTATION = 10
  const val X_AXIS = 11
  const val Y_AXIS = 12
  const val ARROW_DELIMITER = 13
  const val LINE = 14
  const val BAR = 15
  const val NUMBER_WITH_DECIMAL = 16
  const val SQUARE_BRACES_START = 17
  const val SQUARE_BRACES_END = 18
  const val STR = 19
  const val ALPHA = 20
  const val COLON = 21
  const val PLUS = 22
  const val COMMA = 23
  const val EQUALS = 24
  const val MULT = 25
  const val BRKT = 26
  const val UNDERSCORE = 27
  const val DOT = 28
  const val AMP = 29
  const val MINUS = 30
  const val NUM = 31
  const val SEMI = 32
  const val EOF = 33

  val NAMES = arrayOf(
    "\$end",
    "INVALID",
    "NEWLINE",
    "title",
    "acc_title",
    "acc_title_value",
    "acc_descr",
    "acc_descr_value",
    "acc_descr_multiline_value",
    "XYCHART",
    "CHART_ORIENTATION",
    "X_AXIS",
    "Y_AXIS",
    "ARROW_DELIMITER",
    "LINE",
    "BAR",
    "NUMBER_WITH_DECIMAL",
    "SQUARE_BRACES_START",
    "SQUARE_BRACES_END",
    "STR",
    "ALPHA",
    "COLON",
    "PLUS",
    "COMMA",
    "EQUALS",
    "MULT",
    "BRKT",
    "UNDERSCORE",
    "DOT",
    "AMP",
    "MINUS",
    "NUM",
    "SEMI",
    "EOF",
  )

  private const val S_INITIAL = 0
  private const val S_AXIS_DATA = 1
  private const val S_AXIS_BAND_DATA = 2
  private const val S_DATA = 3
  private const val S_DATA_INNER = 4
  private const val S_STRING = 5
  private const val S_ACC_TITLE = 6
  private const val S_ACC_DESCR = 7
  private const val S_ACC_DESCR_ML = 8

  private val AT_END = intArrayOf(
    EOF,
    EOF,
    EOF,
    EOF,
    EOF,
    STR,
    acc_title_value,
    acc_descr_value,
    acc_descr_multiline_value,
  )

  private val BROKEN_RULE =
    "`)" + " ".repeat(36) +
      "{ this.pushstate(md_string); }\n<md_string>(?:(?!`\").)+" +
      " ".repeat(18) +
      "{ return md_str; }\n<md_string>(?:`"

  private val SINGLE = IntArray(128).apply {
    this[':'.code] = COLON
    this['+'.code] = PLUS
    this[','.code] = COMMA
    this['='.code] = EQUALS
    this['*'.code] = MULT
    this['#'.code] = BRKT
    this['_'.code] = UNDERSCORE
    this['.'.code] = DOT
    this['&'.code] = AMP
    this['-'.code] = MINUS
    this[';'.code] = SEMI
  }

  class TokenStream(val types: IntArray, val texts: Array<String>, val starts: IntArray)

  fun tokenize(src: String): TokenStream {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val stack = ArrayList<Int>()
    var state = S_INITIAL
    var p = 0

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun ch(idx: Int): Int = JsHelpers.charCodeAt(src, idx)

    fun lineEnd(q: Int): Int {
      val e = src.indexOf('\n', q)
      return if (e == -1) n else e
    }

    fun run(qIn: Int): Int {
      var q = qIn
      while (q < n && Chars.isSpace(ch(q))) q++
      return q
    }

    fun digits(qIn: Int): Int {
      var q = qIn
      while (Chars.isDigit(ch(q))) q++
      return q
    }

    fun keyword(word: String): Boolean =
      Caseless.wordAt(src, p, word) && !Chars.isWord(ch(p + word.length))

    while (p < n) {
      val c = ch(p)
      if (state == S_STRING) {
        if (c == 34) {
          p++
          pop()
        } else {
          val e = src.indexOf('"', p)
          emit(STR, p, if (e == -1) n else e)
        }
        continue
      }
      if (state == S_ACC_TITLE || state == S_ACC_DESCR) {
        emit(AT_END[state], p, lineEnd(p))
        pop()
        continue
      }
      if (state == S_ACC_DESCR_ML) {
        if (c == 125) {
          p++
          pop()
        } else {
          val e = src.indexOf('}', p)
          emit(acc_descr_multiline_value, p, if (e == -1) n else e)
        }
        continue
      }

      val next = ch(p + 1)
      if (c == 37 && next == 37) {
        p = lineEnd(p + 2)
        continue
      }
      if (c == 10 || c == 13) {
        if ((state == S_AXIS_DATA || state == S_DATA) && (c == 10 || next == 10)) {
          emit(NEWLINE, p, if (c == 10) p + 1 else p + 2)
          pop()
          continue
        }
        var e = p + 1
        while (true) {
          val d = ch(e)
          if (d == 10 || d == 13) e++ else break
        }
        emit(NEWLINE, p, e)
        continue
      }

      when (c or 32) {
        116 -> if (keyword("title")) {
          emit(title, p, p + 5)
          continue
        }
        97 -> if (Caseless.wordAt(src, p, "acc")) {
          val descr = Caseless.wordAt(src, p + 3, "descr")
          if (descr || Caseless.wordAt(src, p + 3, "title")) {
            val k = run(p + 8)
            val d = ch(k)
            if (d == 58) {
              emit(if (descr) acc_descr else acc_title, p, run(k + 1))
              push(if (descr) S_ACC_DESCR else S_ACC_TITLE)
              continue
            }
            if (d == 123 && descr) {
              p = run(k + 1)
              push(S_ACC_DESCR_ML)
              continue
            }
          }
        }
        120 -> {
          if (keyword("xychart-beta")) {
            emit(XYCHART, p, p + 12)
            continue
          }
          if (keyword("xychart")) {
            emit(XYCHART, p, p + 7)
            continue
          }
          if (keyword("x-axis")) {
            emit(X_AXIS, p, p + 6)
            push(S_AXIS_DATA)
            continue
          }
        }
        121 -> if (keyword("y-axis")) {
          emit(Y_AXIS, p, p + 6)
          push(S_AXIS_DATA)
          continue
        }
        118 -> if (Caseless.wordAt(src, p, "vertical")) {
          emit(CHART_ORIENTATION, p, p + 8)
          continue
        }
        104 -> if (Caseless.wordAt(src, p, "horizontal")) {
          emit(CHART_ORIENTATION, p, p + 10)
          continue
        }
        108 -> if (keyword("line")) {
          emit(LINE, p, p + 4)
          push(S_DATA)
          continue
        }
        98 -> if (keyword("bar")) {
          emit(BAR, p, p + 3)
          push(S_DATA)
          continue
        }
      }

      if (c == 91) {
        if (state == S_AXIS_DATA) push(S_AXIS_BAND_DATA)
        else if (state == S_DATA) push(S_DATA_INNER)
        emit(SQUARE_BRACES_START, p, p + 1)
        continue
      }
      if (c == 93) {
        if (state == S_DATA_INNER || state == S_AXIS_BAND_DATA) pop()
        emit(SQUARE_BRACES_END, p, p + 1)
        continue
      }
      if (state == S_AXIS_DATA && c == 45 && next == 45 && ch(p + 2) == 62) {
        emit(ARROW_DELIMITER, p, p + 3)
        continue
      }
      if (state == S_AXIS_DATA || state == S_DATA_INNER) {
        val q = if (c == 43 || c == 45) p + 1 else p
        val d = ch(q)
        var e = -1
        if (Chars.isDigit(d)) {
          e = digits(q + 1)
          if (ch(e) == 46 && Chars.isDigit(ch(e + 1))) e = digits(e + 2)
        } else if (d == 46 && Chars.isDigit(ch(q + 1))) {
          e = digits(q + 2)
        }
        if (e != -1) {
          emit(NUMBER_WITH_DECIMAL, p, e)
          continue
        }
      }
      if (c == 96 && Caseless.wordAt(src, p, BROKEN_RULE)) {
        p += BROKEN_RULE.length
        pop()
        continue
      }
      if (c == 34) {
        p++
        push(S_STRING)
        continue
      }
      if (Chars.isLetter(c)) {
        var e = p + 1
        while (Chars.isLetter(ch(e))) e++
        emit(ALPHA, p, e)
        continue
      }
      if (Chars.isDigit(c)) {
        emit(NUM, p, digits(p + 1))
        continue
      }
      if (Chars.isSpace(c)) {
        p = run(p + 1)
        continue
      }
      if (c in 0 until 128 && SINGLE[c] != 0) {
        emit(SINGLE[c], p, p + 1)
        continue
      }
      break
    }

    if (p < n) {
      types.add(ERROR)
      texts.add("")
      starts.add(p)
      return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
    }
    types.add(AT_END[state])
    texts.add("")
    starts.add(n)
    types.add(END)
    texts.add("")
    starts.add(n)
    return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}

private object XyParser {
  private fun flags(vararg tokens: Int): BooleanArray {
    val out = BooleanArray(XyTokens.EOF + 1)
    for (t in tokens) out[t] = true
    return out
  }

  private val WORD = flags(
    XyTokens.AMP,
    XyTokens.NUM,
    XyTokens.ALPHA,
    XyTokens.PLUS,
    XyTokens.EQUALS,
    XyTokens.MULT,
    XyTokens.DOT,
    XyTokens.BRKT,
    XyTokens.MINUS,
    XyTokens.UNDERSCORE,
  )

  private val EOL = flags(XyTokens.NEWLINE, XyTokens.SEMI, XyTokens.EOF)

  fun parse(src: String, db: XyChartModel) {
    val stream = XyTokens.tokenize(src)
    val types = stream.types
    val texts = stream.texts
    val starts = stream.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == XyTokens.ERROR) throw syntaxError("xychart", src, starts[i], "", lexical = true)
      throw syntaxError("xychart", src, starts[i], "Expecting $expected, got '${XyTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${XyTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun isText(t: Int): Boolean = t == XyTokens.STR || WORD[t]

    fun text(): XyText {
      if (!isText(types[i])) fail("'STR', 'ALPHA', 'NUM'")
      val firstType = types[i]
      var s = texts[i++]
      if (firstType != XyTokens.STR) {
        while (WORD[types[i]]) s += texts[i++]
      }
      return XyText(s, "text")
    }

    fun range(): Pair<Double, Double> {
      val minVal = JsHelpers.jsNumber(expect(XyTokens.NUMBER_WITH_DECIMAL))
      expect(XyTokens.ARROW_DELIMITER)
      val maxVal = JsHelpers.jsNumber(expect(XyTokens.NUMBER_WITH_DECIMAL))
      return minVal to maxVal
    }

    fun points(): List<DataPoint> {
      val out = ArrayList<DataPoint>()
      expect(XyTokens.SQUARE_BRACES_START)
      while (true) {
        val value = JsHelpers.jsNumber(expect(XyTokens.NUMBER_WITH_DECIMAL))
        val label = if (types[i] == XyTokens.STR) texts[i++] else ""
        out.add(DataPoint(value, label))
        if (types[i] != XyTokens.COMMA) break
        i++
      }
      expect(XyTokens.SQUARE_BRACES_END)
      return out
    }

    while (true) {
      if (EOL[types[i]]) i++
      else if (types[i] != XyTokens.XYCHART) break
      else {
        i++
        if (types[i] == XyTokens.CHART_ORIENTATION) db.setOrientation(texts[i++])
      }
    }

    while (types[i] != XyTokens.END) {
      val t = types[i++]
      when (t) {
        XyTokens.title -> db.setDiagramTitle(JsHelpers.jsTrim(text().text))
        XyTokens.X_AXIS, XyTokens.Y_AXIS -> {
          val title = if (isText(types[i])) text() else null
          if (t == XyTokens.X_AXIS && types[i] == XyTokens.SQUARE_BRACES_START) {
            val categories = ArrayList<XyText>()
            do {
              i++
              categories.add(text())
            } while (types[i] == XyTokens.COMMA)
            expect(XyTokens.SQUARE_BRACES_END)
            db.setXAxisBand(categories)
          } else if (types[i] == XyTokens.NUMBER_WITH_DECIMAL || title == null) {
            val (minVal, maxVal) = range()
            if (t == XyTokens.X_AXIS) db.setXAxisRangeData(minVal, maxVal)
            else db.setYAxisRangeData(minVal, maxVal)
          }
          if (t == XyTokens.X_AXIS) db.setXAxisTitle(title ?: XyText(""))
          else db.setYAxisTitle(title ?: XyText(""))
        }
        XyTokens.LINE, XyTokens.BAR -> {
          val title = if (types[i] == XyTokens.SQUARE_BRACES_START) XyText("") else text()
          val data = points()
          if (t == XyTokens.LINE) db.setLineData(title, data) else db.setBarData(title, data)
        }
        XyTokens.acc_title -> db.setAccTitle(JsHelpers.jsTrim(expect(XyTokens.acc_title_value)))
        XyTokens.acc_descr -> db.setAccDescription(JsHelpers.jsTrim(expect(XyTokens.acc_descr_value)))
        XyTokens.acc_descr_multiline_value -> db.setAccDescription(JsHelpers.jsTrim(texts[i - 1]))
        else -> {
          i--
          fail("'title', 'X_AXIS', 'Y_AXIS', 'LINE', 'BAR', 'acc_title', 'acc_descr', 'acc_descr_multiline_value'")
        }
      }
      while (EOL[types[i]]) i++
    }
  }
}

internal object XyChartDiagram : Diagram<XyChartModel> {
  override val type = DiagramType.XYCHART
  override val section = "xyChart"

  private const val TICK = 4.0
  private const val SWATCH = 12.0
  private const val ROW = 26.0
  private const val LEGEND_GAP = 24.0
  private const val LIMIT = 1e300

  private class Mark(val at: Double, val label: Label)

  private fun record(value: Any?): Map<*, *> = value as? Map<*, *> ?: emptyMap<Any, Any>()

  private fun on(config: Map<*, *>, key: String, fallback: Boolean = true): Boolean =
    config[key] as? Boolean ?: fallback

  private fun dimension(value: Any?, fallback: Double): Double =
    if (value is Number && value.toDouble() > 0.0) {
      JsHelpers.jsRound(min(max(value.toDouble(), 100.0), 4000.0))
    } else {
      fallback
    }

  private fun finite(value: Double?): Double? =
    if (value != null && value.isFinite()) min(max(value, -LIMIT), LIMIT) else null

  private fun widest(marks: List<Mark>): Double {
    var width = 0.0
    for (mark in marks) width = max(width, mark.label.width)
    return width
  }

  private fun aligned(label: Label, x: Double, y: Double, anchor: String): String {
    val line = if (label.lines.size == 1) label.lines[0] else null
    if (line != null && line.size == 1 && line[0].icon == null && line[0].style == 0) {
      return "<text x=\"${num(x)}\" y=\"${num(y + label.size * 0.35)}\" text-anchor=\"$anchor\">${esc(line[0].text)}</text>"
    }
    val offset = when (anchor) {
      "start" -> label.width / 2.0
      "end" -> -label.width / 2.0
      else -> 0.0
    }
    return labelSvg(label, x + offset, y, "")
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): XyChartModel {
    val db = XyChartModel(title = title)
    XyParser.parse(source, db)
    return db
  }

  override fun render(model: XyChartModel, config: Config, options: RenderOptions): Rendered {
    if (model.plots.isEmpty()) {
      throw PeleError("No Plot to render, please provide a plot with some data", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "xychart"))
    }
    val chart = record(config["xyChart"])
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val tiny = JsHelpers.jsRound(size * 0.75)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val natural = dimension(chart["width"], 700.0)
    val width = FitWidth.capWidth(options, natural, 240.0)
    val height = JsHelpers.jsRound(dimension(chart["height"], 500.0) * max(0.6, width / natural))
    val horizontal = (model.orientation ?: chart["chartOrientation"]) == "horizontal"
    val showValues = on(chart, "showDataLabel", false)
    val x = model.xAxis
    val plots = model.plots

    fun text(raw: String?, fontSize: Double, maxW: Double): Label =
      LabelLayout.layoutLabel(raw, false, measurer, fontSize, maxW)

    val lineHeight = text("0", small, 4000.0).height
    val tinyHeight = text("0", tiny, 4000.0).height

    val title = LabelLayout.layoutLabel(
      if (on(chart, "showTitle")) model.title else null,
      false,
      measurer,
      size,
      width - 2.0 * pad,
      TextStyle.BOLD,
    )
    val titleSpace = if (title.height > 0.0) title.height + 12.0 else 0.0

    val legend = ArrayList<Pair<Int, Label>>()
    var legendWidth = 0.0
    if (on(chart, "showLegend")) {
      plots.forEachIndexed { index, plot ->
        if (plot.title.isEmpty()) return@forEachIndexed
        val label = text(plot.title, small, width * 0.3)
        legend.add(index to label)
        legendWidth = max(legendWidth, label.width + SWATCH + 8.0)
      }
    }
    val legendSpace = if (legend.isNotEmpty()) legendWidth + LEGEND_GAP else 0.0

    val bars = plots.count { it.type == "bar" }
    var lo = finite(model.yAxis.min) ?: Double.POSITIVE_INFINITY
    var hi = finite(model.yAxis.max) ?: Double.NEGATIVE_INFINITY
    val exact = model.hasSetYAxis && lo.isFinite() && hi.isFinite() && lo != hi
    if (!exact) {
      lo = Double.POSITIVE_INFINITY
      hi = Double.NEGATIVE_INFINITY
      for (plot in plots) {
        for (pt in plot.data) {
          val value = finite(pt.value) ?: continue
          if (value < lo) lo = value
          if (value > hi) hi = value
        }
      }
      if (lo > hi) {
        lo = 0.0
        hi = 0.0
      }
      if (bars > 0) {
        lo = min(lo, 0.0)
        hi = max(hi, 0.0)
      }
      if (lo == hi) {
        if (lo == 0.0) {
          hi = 1.0
        } else {
          lo -= abs(lo) / 2.0
          hi += abs(hi) / 2.0
        }
      }
    }

    fun valueMarks(length: Double, spacing: Double): List<Mark> {
      val step = XyTicks.tickStep(abs(hi - lo), max(2, min(10, floor(length / spacing).toInt())))
      if (!exact) {
        lo = XyTicks.tickValue(step, floor(XyTicks.tickIndex(step, lo) + 1e-9))
        hi = XyTicks.tickValue(step, ceil(XyTicks.tickIndex(step, hi) - 1e-9))
      }
      return XyTicks.ticksBetween(min(lo, hi), max(lo, hi), step).map { value ->
        Mark((value - lo) / (hi - lo), text(JsHelpers.jsNumberString(value), small, 4000.0))
      }
    }

    var count = 1
    if (x is BandAxis) {
      count = max(x.categories.size, 1)
    } else {
      for (plot in plots) count = max(count, plot.data.size)
    }
    val slot = 1.0 / count
    val inset = if (x is BandAxis || bars > 0) slot / 2.0 else 0.0
    val x0 = finite(if (x is LinearAxis) x.min else null)
    val x1 = finite(if (x is LinearAxis) x.max else null)
    val ranged = x0 != null && x1 != null && x0 != x1
    fun place(i: Int, n: Int): Double = if (x is BandAxis) {
      (i + 0.5) * slot
    } else {
      val frac = if (n > 1) i.toDouble() / (n - 1) else if (ranged) 0.0 else 0.5
      inset + frac * (1.0 - 2.0 * inset)
    }

    val categoryConf = record(chart["xAxis"])
    val valueConf = record(chart["yAxis"])
    val leftConf = if (horizontal) categoryConf else valueConf
    val bottomConf = if (horizontal) valueConf else categoryConf
    val leftTitle = text(if (on(leftConf, "showTitle")) (if (horizontal) x.title else model.yAxis.title) else null, small, height * 0.8)
    val bottomTitle = text(if (on(bottomConf, "showTitle")) (if (horizontal) model.yAxis.title else x.title) else null, small, width * 0.8)
    val leftTick = if (on(leftConf, "showTick")) TICK else 0.0
    val bottomTick = if (on(bottomConf, "showTick")) TICK else 0.0
    val leftLabels = on(leftConf, "showLabel")
    val bottomLabels = on(bottomConf, "showLabel")

    val wrapAt = if (horizontal) width * 0.3 else max(48.0, (width - 2.0 * pad - 64.0 - legendSpace) * slot - 8.0)
    val categories = if (x is BandAxis && on(categoryConf, "showLabel")) {
      x.categories.map { text(it, small, wrapAt) }
    } else {
      emptyList()
    }
    var categoryWidth = 0.0
    var categoryHeight = 0.0
    for (label in categories) {
      categoryWidth = max(categoryWidth, label.width)
      categoryHeight = max(categoryHeight, label.height)
    }

    fun categoryMarks(length: Double): List<Mark> {
      val marks = ArrayList<Mark>()
      if (x is BandAxis) {
        val need = if (categories.isEmpty()) 8.0 else if (horizontal) categoryHeight else categoryWidth + 12.0
        val every = max(1, ceil(need / (length * slot)).toInt())
        var i = 0
        while (i < x.categories.size) {
          marks.add(Mark((i + 0.5) * slot, categories.getOrElse(i) { text(null, small, 0.0) }))
          i += every
        }
      } else if (ranged) {
        val step = XyTicks.tickStep(
          abs(x1!! - x0!!),
          max(2, min(10, floor(length / (if (horizontal) 32.0 else 80.0)).toInt())),
        )
        for (value in XyTicks.ticksBetween(min(x0, x1), max(x0, x1), step)) {
          marks.add(Mark(inset + ((value - x0) / (x1 - x0)) * (1.0 - 2.0 * inset), text(JsHelpers.jsNumberString(value), small, 4000.0)))
        }
      } else if (x0 != null) {
        marks.add(Mark(0.5, text(JsHelpers.jsNumberString(x0), small, 4000.0)))
      }
      return marks
    }

    var pointLabelWidth = 0.0
    var valueWidth = 0.0
    for (plot in plots) {
      for (lbl in plot.pointLabels ?: emptyList()) pointLabelWidth = max(pointLabelWidth, measurer.width(lbl, tiny, 0))
      if (showValues && horizontal && plot.type == "bar") {
        for (pt in plot.data) {
          val fv = finite(pt.value)
          val s = if (fv != null) JsHelpers.jsNumberString(fv) else ""
          valueWidth = max(valueWidth, measurer.width(s, tiny, 0))
        }
      }
    }

    val bottomLabelHeight = if (!bottomLabels) 0.0 else if (horizontal || x !is BandAxis) lineHeight else categoryHeight
    val bottomSpace =
      bottomTick + (if (bottomLabelHeight > 0.0) bottomLabelHeight + 4.0 else 0.0) + (if (bottomTitle.height > 0.0) bottomTitle.height + 4.0 else 0.0)
    val headroom = if (horizontal) 0.0 else if (pointLabelWidth > 0.0 || showValues) tinyHeight + 4.0 else if (leftLabels) lineHeight / 2.0 else 0.0
    val top = pad + titleSpace + headroom
    val plotHeight = max(1.0, height - pad - bottomSpace - top)
    val bottom = top + plotHeight

    val leftMarks = if (horizontal) categoryMarks(plotHeight) else valueMarks(plotHeight, 56.0)
    val leftLabelWidth = if (leftLabels) widest(leftMarks) else 0.0
    val left =
      pad + (if (leftTitle.height > 0.0) leftTitle.height + 6.0 else 0.0) + (if (leftLabelWidth > 0.0) leftLabelWidth + 6.0 else 0.0) + leftTick
    val beside = max(if (pointLabelWidth > 0.0) pointLabelWidth + 12.0 else 0.0, if (valueWidth > 0.0) valueWidth + 8.0 else 0.0)
    val reach = if (horizontal) min(width * 0.25, beside) else 0.0
    var plotWidth = max(1.0, width - pad - left - legendSpace - reach)
    val bottomMarks = if (horizontal) valueMarks(plotWidth, 80.0) else categoryMarks(plotWidth)
    if (bottomLabels && legendSpace + reach == 0.0) {
      var over = 0.0
      for (mark in bottomMarks) over = max(over, mark.at * plotWidth + mark.label.width / 2.0 - plotWidth)
      plotWidth = max(1.0, plotWidth - over)
    }
    val right = left + plotWidth

    fun px(c: Double, v: Double): Double = if (horizontal) left + v * plotWidth else left + c * plotWidth
    fun py(c: Double, v: Double): Double = if (horizontal) top + c * plotHeight else bottom - v * plotHeight
    fun scale(value: Double): Double = (value - lo) / (hi - lo)
    fun clamp(v: Double): Double = min(max(v, 0.0), 1.0)
    fun rule(v: Double): String =
      if (horizontal) "M${num(px(0.0, v))},${num(top)}V${num(bottom)}" else "M${num(left)},${num(py(0.0, v))}H${num(right)}"

    val grid = StringBuilder()
    for (mark in if (horizontal) bottomMarks else leftMarks) grid.append(rule(mark.at))

    val axis = StringBuilder()
    val labels = StringBuilder()
    if (on(leftConf, "showAxisLine")) axis.append("M${num(left)},${num(top)}V${num(bottom)}")
    if (on(bottomConf, "showAxisLine")) axis.append("M${num(left)},${num(bottom)}H${num(right)}")
    for (mark in leftMarks) {
      val y = if (horizontal) top + mark.at * plotHeight else bottom - mark.at * plotHeight
      if (leftTick > 0.0) axis.append("M${num(left)},${num(y)}h${JsHelpers.jsNumberString(-leftTick)}")
      if (leftLabels) labels.append(aligned(mark.label, left - leftTick - 6.0, y, "end"))
    }
    for (mark in bottomMarks) {
      val at = left + mark.at * plotWidth
      if (bottomTick > 0.0) axis.append("M${num(at)},${num(bottom)}v${JsHelpers.jsNumberString(bottomTick)}")
      if (bottomLabels) labels.append(aligned(mark.label, at, bottom + bottomTick + 4.0 + mark.label.height / 2.0, "middle"))
    }

    val span = (if (horizontal) plotHeight else plotWidth) * slot
    val group = span * 0.7
    val thickness = group / max(bars, 1)
    val gap = if (bars > 1) min(2.0, thickness * 0.2) else 0.0
    val base = clamp(scale(0.0))
    if (bars > 0 && base > 0.0 && base < 1.0) axis.append(rule(base))

    val series = StringBuilder()
    val lines = StringBuilder()
    val outside = StringBuilder()
    val pointLabels = StringBuilder()
    var bar = 0
    plots.forEachIndexed { index, plot ->
      val color = Theme.seriesColor(index)
      val id = if (plot.title.isNotEmpty()) " data-id=\"${escText(plot.title)}\"" else ""
      val n = if (x is BandAxis) min(plot.data.size, count) else plot.data.size
      if (plot.type == "bar") {
        val offset = (bar++ - (bars - 1) / 2.0) * thickness - (thickness - gap) / 2.0
        val rects = StringBuilder()
        for (i in 0 until n) {
          val value = finite(plot.data[i].value) ?: continue
          val c = place(i, n)
          val v = clamp(scale(value))
          val from = min(base, v)
          val to = max(base, v)
          val bx = if (horizontal) px(c, from) else px(c, 0.0) + offset
          val by = if (horizontal) py(c, 0.0) + offset else py(c, to)
          val bw = if (horizontal) (to - from) * plotWidth else thickness - gap
          val bh = if (horizontal) thickness - gap else (to - from) * plotHeight
          rects.append("<rect x=\"${num(bx)}\" y=\"${num(by)}\" width=\"${num(bw)}\" height=\"${num(bh)}\"/>")
          if (!showValues) continue
          val lbl = JsHelpers.jsNumberString(value)
          val w = measurer.width(lbl, tiny, 0)
          val out = if (v >= base) 1.0 else -1.0
          var tx = bx + bw / 2.0
          var ty = by + bh / 2.0
          var anchor = "middle"
          if (horizontal) {
            if (bh < tiny) continue
            tx = (if (out > 0.0) bx + bw else bx) + out * 6.0
            anchor = if (out > 0.0) "start" else "end"
          } else {
            if (w + 2.0 > span / bars) continue
            ty = (if (out > 0.0) by else by + bh) - out * (tinyHeight / 2.0 + 2.0)
          }
          outside.append("<text x=\"${num(tx)}\" y=\"${num(ty + tiny * 0.35)}\" text-anchor=\"$anchor\">$lbl</text>")
        }
        series.append("<g class=\"pele-series pele-bars\"$id fill=\"$color\">$rects</g>")
        return@forEachIndexed
      }

      val d = StringBuilder()
      val dots = StringBuilder()
      var pen = false
      var pc = 0.0
      var pv = Double.NaN
      for (i in 0 until n) {
        val value = finite(plot.data[i].value)
        if (value == null) {
          pv = Double.NaN
          continue
        }
        val c = place(i, n)
        val v = scale(value)
        val visible = v in 0.0..1.0
        if (pv.isNaN()) {
          if (visible) d.append("M${num(px(c, v))},${num(py(c, v))}")
          pen = visible
        } else {
          val dv = v - pv
          var t0 = 0.0
          var t1 = 1.0
          if (dv != 0.0) {
            val a = -pv / dv
            val b = (1.0 - pv) / dv
            t0 = max(t0, min(a, b))
            t1 = min(t1, max(a, b))
          } else if (!visible) {
            t0 = 2.0
          }
          if (t0 <= t1) {
            val c0 = pc + (c - pc) * t0
            val v0 = pv + dv * t0
            val c1 = pc + (c - pc) * t1
            val v1 = pv + dv * t1
            if (!pen || t0 > 0.0) d.append("M${num(px(c0, v0))},${num(py(c0, v0))}")
            d.append("L${num(px(c1, v1))},${num(py(c1, v1))}")
          }
          pen = visible
        }
        pc = c
        pv = v
        if (!visible) continue
        val cx = px(c, v)
        val cy = py(c, v)
        if (span >= 12.0) dots.append("<circle cx=\"${num(cx)}\" cy=\"${num(cy)}\" r=\"3\"/>")
        val label = text(plot.pointLabels?.getOrNull(i), tiny, 4000.0)
        if (label.height > 0.0) {
          val half = label.width / 2.0
          pointLabels.append(
            if (horizontal) {
              aligned(label, cx + 10.0, cy, "start")
            } else {
              aligned(label, max(min(cx, right - half), left + half), cy - 6.0 - label.height / 2.0, "middle")
            },
          )
        }
      }
      lines.append(
        "<g class=\"pele-series pele-line\"$id fill=\"$color\">" +
          (if (d.isNotEmpty()) "<path d=\"$d\" fill=\"none\" stroke=\"$color\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>" else "") +
          dots +
          "</g>",
      )
    }

    val titles = StringBuilder()
    if (leftTitle.height > 0.0) {
      titles.append(
        "<g transform=\"translate(${num(pad + leftTitle.height / 2.0)},${num(top + plotHeight / 2.0)}) rotate(-90)\">${labelSvg(leftTitle, 0.0, 0.0, "")}</g>",
      )
    }
    titles.append(labelSvg(bottomTitle, left + plotWidth / 2.0, height - pad - bottomTitle.height / 2.0, ""))

    val legendOut = StringBuilder()
    var legendHeight = 0.0
    for ((_, lbl) in legend) legendHeight += max(ROW, lbl.height + 6.0)
    var ly = top + max(0.0, (plotHeight - legendHeight) / 2.0)
    val lx = right + reach + LEGEND_GAP
    for ((index, label) in legend) {
      val row = max(ROW, label.height + 6.0)
      if (ly + row > height) break
      val y = ly + row / 2.0
      val color = Theme.seriesColor(index)
      val swatchInt = SWATCH.toInt()
      legendOut.append(
        "<g class=\"pele-legend-item\" data-id=\"${escText(plots[index].title)}\">" +
          (if (plots[index].type == "bar") {
            "<rect x=\"${num(lx)}\" y=\"${num(y - SWATCH / 2.0)}\" width=\"$swatchInt\" height=\"$swatchInt\" rx=\"2\" fill=\"$color\"/>"
          } else {
            "<path d=\"M${num(lx)},${num(y)}h$swatchInt\" stroke=\"$color\" stroke-width=\"2\" stroke-linecap=\"round\"/>"
          }) +
          labelSvg(label, lx + SWATCH + 8.0 + label.width / 2.0, y, "") +
          "</g>",
      )
      ly += row
    }

    val smallNum = JsHelpers.jsNumberString(small)
    val tinyNum = JsHelpers.jsNumberString(tiny)
    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (grid.isNotEmpty()) "<path class=\"pele-grid\" d=\"$grid\" stroke=\"var(--_a)\"/>" else "") +
        "<g class=\"pele-plot\">$series$lines</g>" +
        (if (axis.isNotEmpty()) "<path class=\"pele-axis\" d=\"$axis\" fill=\"none\" stroke=\"var(--_b)\"/>" else "") +
        (if (labels.isNotEmpty()) "<g class=\"pele-axis-labels\" font-size=\"$smallNum\" fill=\"var(--_m)\">$labels</g>" else "") +
        (if (titles.isNotEmpty()) "<g class=\"pele-axis-titles\" font-size=\"$smallNum\">$titles</g>" else "") +
        (if (outside.isNotEmpty()) "<g class=\"pele-data-labels\" font-size=\"$tinyNum\">$outside</g>" else "") +
        (if (pointLabels.isNotEmpty()) "<g class=\"pele-point-labels\" font-size=\"$tinyNum\">$pointLabels</g>" else "") +
        (if (legendOut.isNotEmpty()) "<g class=\"pele-legend\" font-size=\"$smallNum\">$legendOut</g>" else "")

    val wInt = width.toInt()
    val hInt = height.toInt()
    return Rendered(
      svg = Root.svgDocument("xychart", wInt, hInt, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = wInt,
      height = hInt,
      links = ArrayList(),
    )
  }
}
