package io.pele.diagrams.quadrant

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Caseless
import io.pele.diagrams.common.FitWidth
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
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
import kotlin.math.max
import kotlin.math.min

internal class QuadrantText(var text: String, val markdown: Boolean)

internal class PointStyle(
  var radius: Double? = null,
  var color: String? = null,
  var strokeColor: String? = null,
  var strokeWidth: String? = null,
)

internal class QuadrantPoint(
  val x: Double,
  val y: Double,
  val text: QuadrantText,
  val className: String,
  val radius: Double?,
  val color: String?,
  val strokeColor: String?,
  val strokeWidth: String?,
)

internal class QuadrantModel(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val quadrants: Array<QuadrantText?> = arrayOfNulls(4),
  var xAxisLeft: QuadrantText? = null,
  var xAxisRight: QuadrantText? = null,
  var yAxisBottom: QuadrantText? = null,
  var yAxisTop: QuadrantText? = null,
  val points: MutableList<QuadrantPoint> = ArrayList(),
  val classes: MutableMap<String, PointStyle> = HashMap(),
)

private object QuadrantTokens {
  const val END = 0
  const val ERROR = 1
  const val NEWLINE = 2
  const val TITLE = 3
  const val TITLE_VALUE = 4
  const val ACC_TITLE = 5
  const val ACC_TITLE_VALUE = 6
  const val ACC_DESCR = 7
  const val ACC_DESCR_VALUE = 8
  const val ACC_DESCR_MULTILINE_VALUE = 9
  const val X_AXIS = 10
  const val Y_AXIS = 11
  const val DELIMITER = 12
  const val QUADRANT_1 = 13
  const val QUADRANT_2 = 14
  const val QUADRANT_3 = 15
  const val QUADRANT_4 = 16
  const val CLASSDEF = 17
  const val MD_STR = 18
  const val STR = 19
  const val CLASS_NAME = 20
  const val POINT_START = 21
  const val POINT_X = 22
  const val POINT_Y = 23
  const val QUADRANT = 24
  const val ALPHA = 25
  const val UNICODE_TEXT = 26
  const val COLON = 27
  const val PLUS = 28
  const val COMMA = 29
  const val EQUALS = 30
  const val MULT = 31
  const val BRKT = 32
  const val UNDERSCORE = 33
  const val DOT = 34
  const val AMP = 35
  const val MINUS = 36
  const val NUM = 37
  const val SPACE = 38
  const val SEMI = 39
  const val PUNCTUATION = 40
  const val EOF = 41

  val NAMES = arrayOf(
    "\$end",
    "INVALID",
    "NEWLINE",
    "title",
    "title_value",
    "acc_title",
    "acc_title_value",
    "acc_descr",
    "acc_descr_value",
    "acc_descr_multiline_value",
    "X-AXIS",
    "Y-AXIS",
    "AXIS-TEXT-DELIMITER",
    "QUADRANT_1",
    "QUADRANT_2",
    "QUADRANT_3",
    "QUADRANT_4",
    "CLASSDEF",
    "MD_STR",
    "STR",
    "class_name",
    "point_start",
    "point_x",
    "point_y",
    "QUADRANT",
    "ALPHA",
    "UNICODE_TEXT",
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
    "SPACE",
    "SEMI",
    "PUNCTUATION",
    "EOF",
  )

  private const val S_INITIAL = 0
  private const val S_TITLE = 1
  private const val S_ACC_TITLE = 2
  private const val S_ACC_DESCR = 3
  private const val S_ACC_DESCR_MULTILINE = 4
  private const val S_STRING = 5
  private const val S_MD_STRING = 6
  private const val S_CLASS_NAME = 7
  private const val S_POINT_START = 8
  private const val S_POINT_X = 9
  private const val S_POINT_Y = 10

  private val AT_END = intArrayOf(EOF, TITLE_VALUE, ACC_TITLE_VALUE, ACC_DESCR_VALUE, ACC_DESCR_MULTILINE_VALUE, STR)

  private val SINGLE = IntArray(128).apply {
    val entries = listOf(
      ":" to COLON,
      "+" to PLUS,
      "," to COMMA,
      "=" to EQUALS,
      "*" to MULT,
      "#" to BRKT,
      "_" to UNDERSCORE,
      "." to DOT,
      "&" to AMP,
      "-" to MINUS,
      " \t\u000b\u000c" to SPACE,
      ";" to SEMI,
      "!\$%'`?\\/" to PUNCTUATION,
    )
    for ((chars, type) in entries) {
      for (ch in chars) this[ch.code] = type
    }
  }

  class Result(val types: IntArray, val texts: List<String>, val starts: IntArray)

  fun tokenize(src: String): Result {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val stack = IntArray(n + 8)
    var sp = 0
    var state = S_INITIAL
    var p = 0

    var spaceFrom = 0
    var spaceTo = 0
    var dashFrom = 0
    var dashTo = 0
    var wsFrom = 0
    var wsTo = 0
    var gapFrom = 0
    var gapTo = 0

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun push(s: Int) {
      stack[sp++] = state
      state = s
    }

    fun pop() {
      if (sp > 0) state = stack[--sp]
    }

    fun lineEnd(q: Int): Int {
      val e = src.indexOf('\n', q)
      return if (e == -1) n else e
    }

    fun spaces(q0: Int): Int {
      var q = q0
      while (q < n && src[q].code == 32) q++
      return q
    }

    fun run(q0: Int): Int {
      var q = q0
      while (q < n && Chars.isSpace(src[q].code)) q++
      return q
    }

    fun coordinate(q: Int): Int {
      val c = JsHelpers.charCodeAt(src, q)
      if (c == 49) return q + 1
      if (c != 48) return -1
      var e = q + 1
      if (e < n && !Chars.isLineEnd(src[e].code) && Chars.isDigit(JsHelpers.charCodeAt(src, e + 1))) {
        e += 2
        while (Chars.isDigit(JsHelpers.charCodeAt(src, e))) e++
      }
      return e
    }

    lexing@ while (p < n) {
      val c = src[p].code
      val next = JsHelpers.charCodeAt(src, p + 1)

      when (state) {
        S_INITIAL -> Unit
        S_TITLE, S_ACC_TITLE, S_ACC_DESCR -> {
          emit(AT_END[state], p, lineEnd(p))
          pop()
          continue@lexing
        }
        S_ACC_DESCR_MULTILINE -> {
          if (c == 125) {
            p++
            pop()
          } else {
            val e = src.indexOf('}', p)
            emit(ACC_DESCR_MULTILINE_VALUE, p, if (e == -1) n else e)
          }
          continue@lexing
        }
        S_STRING -> {
          if (c == 34) {
            p++
            pop()
          } else {
            val e = src.indexOf('"', p)
            emit(STR, p, if (e == -1) n else e)
          }
          continue@lexing
        }
        S_MD_STRING -> {
          if (c == 96 && next == 34) {
            p += 2
            pop()
            continue@lexing
          }
          if (c != 96 && c != 34) {
            var e = p + 1
            while (e < n) {
              val d = src[e].code
              if (d == 96 || d == 34) break
              e++
            }
            emit(MD_STR, p, e)
            continue@lexing
          }
          break@lexing
        }
        S_CLASS_NAME -> {
          if (Chars.isWord(c)) {
            var e = p + 1
            while (Chars.isWord(JsHelpers.charCodeAt(src, e))) e++
            emit(CLASS_NAME, p, e)
            pop()
            continue@lexing
          }
          break@lexing
        }
        S_POINT_START -> {
          val e = coordinate(p)
          if (e != -1) {
            emit(POINT_X, p, e)
            push(S_POINT_X)
            continue@lexing
          }
          val k = run(p)
          if (JsHelpers.charCodeAt(src, k) == 93) {
            p = spaces(k + 1)
            pop()
            continue@lexing
          }
          break@lexing
        }
        S_POINT_X -> {
          val k = run(p)
          if (JsHelpers.charCodeAt(src, k) == 44) {
            p = run(k + 1)
            state = S_POINT_Y
            continue@lexing
          }
          break@lexing
        }
        S_POINT_Y -> {
          val e = coordinate(p)
          if (e != -1) {
            emit(POINT_Y, p, e)
            pop()
            continue@lexing
          }
          break@lexing
        }
      }

      if (c == 37 && next == 37) {
        p = lineEnd(p + 2)
        continue
      }
      if (c == 10 || c == 13) {
        var e = p + 1
        while (e < n && (src[e].code == 10 || src[e].code == 13)) e++
        emit(NEWLINE, p, e)
        continue
      }

      val lower = c or 32
      if (lower == 116 && Caseless.wordAt(src, p, "title") && !Chars.isWord(JsHelpers.charCodeAt(src, p + 5))) {
        emit(TITLE, p, p + 5)
        push(S_TITLE)
        continue
      }
      if (lower == 97 && Caseless.wordAt(src, p, "acc")) {
        val descr = Caseless.wordAt(src, p + 3, "descr")
        if (descr || Caseless.wordAt(src, p + 3, "title")) {
          val k = run(p + 8)
          val d = JsHelpers.charCodeAt(src, k)
          if (d == 58) {
            emit(if (descr) ACC_DESCR else ACC_TITLE, p, run(k + 1))
            push(if (descr) S_ACC_DESCR else S_ACC_TITLE)
            continue
          }
          if (d == 123 && descr) {
            p = run(k + 1)
            push(S_ACC_DESCR_MULTILINE)
            continue
          }
        }
      }

      var j = p
      if (c == 32) {
        if (p < spaceFrom || p >= spaceTo) {
          spaceFrom = p
          spaceTo = spaces(p)
        }
        j = spaceTo
      }
      val d = JsHelpers.charCodeAt(src, j)
      val dl = if (d >= 0) d or 32 else -1
      var type = 0
      var end = 0
      if (dl == 120 && Caseless.wordAt(src, j, "x-axis")) {
        type = X_AXIS
        end = j + 6
      } else if (dl == 121 && Caseless.wordAt(src, j, "y-axis")) {
        type = Y_AXIS
        end = j + 6
      } else if (d == 45) {
        if (j < dashFrom || j >= dashTo) {
          dashFrom = j
          dashTo = j
          while (JsHelpers.charCodeAt(src, dashTo) == 45) dashTo++
        }
        if (dashTo - j >= 2 && JsHelpers.charCodeAt(src, dashTo) == 62) {
          type = DELIMITER
          end = dashTo + 1
        }
      } else if (dl == 113 && Caseless.wordAt(src, j, "quadrant")) {
        val q = JsHelpers.charCodeAt(src, j + 9)
        if (JsHelpers.charCodeAt(src, j + 8) == 45 && q in 49..52) {
          type = QUADRANT_1 + q - 49
          end = j + 10
        } else if (Caseless.wordAt(src, j + 8, "chart")) {
          type = QUADRANT
          end = j + 13
        }
      }
      if (type != 0) {
        emit(type, p, spaces(end))
        continue
      }

      if (lower == 99 && Caseless.wordAt(src, p, "classdef") && !Chars.isWord(JsHelpers.charCodeAt(src, p + 8))) {
        emit(CLASSDEF, p, p + 8)
        continue
      }
      if (c == 34) {
        if (next == 96) {
          p += 2
          push(S_MD_STRING)
        } else {
          p++
          push(S_STRING)
        }
        continue
      }
      if (c == 58 && next == 58 && JsHelpers.charCodeAt(src, p + 2) == 58) {
        p += 3
        push(S_CLASS_NAME)
        continue
      }
      if (c == 58 || Chars.isSpace(c)) {
        var k = p
        if (c != 58) {
          if (p < wsFrom || p >= wsTo) {
            wsFrom = p
            wsTo = run(p)
          }
          k = wsTo
        }
        if (JsHelpers.charCodeAt(src, k) == 58) {
          if (k + 1 < gapFrom || k + 1 >= gapTo) {
            gapFrom = k + 1
            gapTo = run(k + 1)
          }
          if (JsHelpers.charCodeAt(src, gapTo) == 91) {
            emit(POINT_START, p, run(gapTo + 1))
            push(S_POINT_START)
            continue
          }
        }
      }

      if (Chars.isLetter(c)) {
        var e = p + 1
        while (Chars.isLetter(JsHelpers.charCodeAt(src, e))) e++
        emit(ALPHA, p, e)
        continue
      }
      if (c >= 128) {
        var e = p + 1
        while (JsHelpers.charCodeAt(src, e) >= 128) e++
        emit(UNICODE_TEXT, p, e)
        continue
      }
      if (Chars.isDigit(c)) {
        var e = p + 1
        while (Chars.isDigit(JsHelpers.charCodeAt(src, e))) e++
        emit(NUM, p, e)
        continue
      }
      if (c < 128 && SINGLE[c] != 0) {
        emit(SINGLE[c], p, p + 1)
        continue
      }
      break
    }

    if (p < n) {
      types.add(ERROR)
      texts.add("")
      starts.add(p)
      return Result(types.toIntArray(), texts, starts.toIntArray())
    }
    if (state < AT_END.size) {
      types.add(AT_END[state])
      texts.add("")
      starts.add(n)
    }
    types.add(END)
    texts.add("")
    starts.add(n)
    return Result(types.toIntArray(), texts, starts.toIntArray())
  }
}

private object QuadrantParser {
  private fun flags(vararg tokens: Int): BooleanArray {
    val out = BooleanArray(QuadrantTokens.EOF + 1)
    for (t in tokens) out[t] = true
    return out
  }

  private val WORD = flags(
    QuadrantTokens.PUNCTUATION,
    QuadrantTokens.AMP,
    QuadrantTokens.NUM,
    QuadrantTokens.ALPHA,
    QuadrantTokens.COMMA,
    QuadrantTokens.PLUS,
    QuadrantTokens.EQUALS,
    QuadrantTokens.MULT,
    QuadrantTokens.DOT,
    QuadrantTokens.BRKT,
    QuadrantTokens.UNDERSCORE,
    QuadrantTokens.UNICODE_TEXT,
  )
  private val ID = flags(
    QuadrantTokens.ALPHA,
    QuadrantTokens.NUM,
    QuadrantTokens.MINUS,
    QuadrantTokens.COMMA,
    QuadrantTokens.COLON,
    QuadrantTokens.AMP,
    QuadrantTokens.BRKT,
    QuadrantTokens.MULT,
    QuadrantTokens.UNICODE_TEXT,
  )
  private val STYLE = flags(
    QuadrantTokens.ALPHA,
    QuadrantTokens.NUM,
    QuadrantTokens.COLON,
    QuadrantTokens.SPACE,
    QuadrantTokens.BRKT,
    QuadrantTokens.MINUS,
  )
  private val EOL = flags(QuadrantTokens.NEWLINE, QuadrantTokens.SEMI, QuadrantTokens.EOF)
  private const val TEXT_TOKENS = "'STR', 'MD_STR', 'ALPHA', 'NUM', 'UNICODE_TEXT', 'PUNCTUATION'"

  private val RE_NUMBER = Pattern.compile("^\\d+$")
  private val RE_HEX = Pattern.compile("^#?([\\dA-Fa-f]{6}|[\\dA-Fa-f]{3})$")
  private val RE_PIXELS = Pattern.compile("^\\d+px$")
  private val RE_LEAD_WS = Pattern.compile("^\\s+")
  private val RE_LINE_LEAD_WS = Pattern.compile("\\n\\s+")

  private fun invalid(style: String, value: String, kind: String): PeleError =
    PeleError("value for $style $value is invalid, please use a valid $kind", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "quadrantChart"))

  private fun keyValue(style: String): Pair<String, String> {
    val s = JsHelpers.jsTrim(style)
    val colon = s.indexOf(':')
    if (colon == -1) return Pair(s, "undefined")
    val rest = JsHelpers.jsTrimStart(s.substring(colon + 1))
    val next = rest.indexOf(':')
    return Pair(
      JsHelpers.jsTrimEnd(s.substring(0, colon)),
      if (next == -1) rest else JsHelpers.jsTrimEnd(rest.substring(0, next)),
    )
  }

  private fun parseStyles(styles: List<String>): PointStyle {
    val out = PointStyle()
    for (style in styles) {
      val (key, value) = keyValue(style)
      when (key) {
        "radius" -> {
          if (!RE_NUMBER.matcher(value).matches()) throw invalid(key, value, "number")
          out.radius = JsHelpers.jsParseInt(value, 10)
        }
        "color" -> {
          if (!RE_HEX.matcher(value).matches()) throw invalid(key, value, "hex code")
          out.color = value
        }
        "stroke-color" -> {
          if (!RE_HEX.matcher(value).matches()) throw invalid(key, value, "hex code")
          out.strokeColor = value
        }
        "stroke-width" -> {
          if (!RE_PIXELS.matcher(value).matches()) throw invalid(key, value, "number of pixels (eg. 10px)")
          out.strokeWidth = value
        }
        else -> throw PeleError("style named $key is not supported.", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "quadrantChart"))
      }
    }
    return out
  }

  private fun trimmed(label: QuadrantText): QuadrantText =
    QuadrantText(JsHelpers.jsTrim(label.text), label.markdown)

  fun parse(src: String, db: QuadrantModel) {
    val tokens = QuadrantTokens.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == QuadrantTokens.ERROR) throw syntaxError("quadrantChart", src, starts[i], "", lexical = true)
      throw syntaxError("quadrantChart", src, starts[i], "Expecting $expected, got '${QuadrantTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${QuadrantTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun isText(t: Int): Boolean =
      t == QuadrantTokens.STR || t == QuadrantTokens.MD_STR || WORD[t]

    fun text(): QuadrantText {
      val first = types[i]
      if (!isText(first)) fail(TEXT_TOKENS)
      val sb = StringBuilder(texts[i++])
      while (WORD[types[i]] || types[i] == QuadrantTokens.SPACE || types[i] == QuadrantTokens.MINUS) {
        sb.append(texts[i++])
      }
      return QuadrantText(sb.toString(), first == QuadrantTokens.MD_STR)
    }

    fun styles(): List<String> {
      val out = ArrayList<String>()
      while (true) {
        if (!STYLE[types[i]]) fail("'ALPHA', 'NUM', 'COLON', 'SPACE', 'BRKT', 'MINUS'")
        val sb = StringBuilder(texts[i++])
        while (STYLE[types[i]]) sb.append(texts[i++])
        out.add(JsHelpers.jsTrim(sb.toString()))
        if (types[i] != QuadrantTokens.COMMA) return out
        i++
      }
    }

    while (EOL[types[i]] || types[i] == QuadrantTokens.SPACE) i++
    expect(QuadrantTokens.QUADRANT)

    while (types[i] != QuadrantTokens.END) {
      while (types[i] == QuadrantTokens.SPACE) i++
      val t = types[i]
      when (t) {
        QuadrantTokens.CLASSDEF -> {
          i++
          expect(QuadrantTokens.SPACE)
          if (!ID[types[i]]) fail("'ALPHA', 'NUM', 'UNICODE_TEXT'")
          val id = StringBuilder(texts[i++])
          while (ID[types[i]]) id.append(texts[i++])
          expect(QuadrantTokens.SPACE)
          db.classes[id.toString()] = parseStyles(styles())
        }
        QuadrantTokens.X_AXIS, QuadrantTokens.Y_AXIS -> {
          i++
          val from = text()
          var to: QuadrantText? = null
          if (types[i] == QuadrantTokens.DELIMITER) {
            i++
            if (isText(types[i])) to = text()
            else from.text += " ⟶ "
          }
          if (t == QuadrantTokens.X_AXIS) {
            db.xAxisLeft = trimmed(from)
            if (to != null) db.xAxisRight = trimmed(to)
          } else {
            db.yAxisBottom = trimmed(from)
            if (to != null) db.yAxisTop = trimmed(to)
          }
        }
        QuadrantTokens.QUADRANT_1, QuadrantTokens.QUADRANT_2, QuadrantTokens.QUADRANT_3, QuadrantTokens.QUADRANT_4 -> {
          i++
          db.quadrants[t - QuadrantTokens.QUADRANT_1] = trimmed(text())
        }
        QuadrantTokens.TITLE -> {
          i++
          db.title = JsHelpers.jsTrim(expect(QuadrantTokens.TITLE_VALUE))
        }
        QuadrantTokens.ACC_TITLE -> {
          i++
          db.accTitle = RE_LEAD_WS.matcher(JsHelpers.jsTrim(expect(QuadrantTokens.ACC_TITLE_VALUE))).replaceAll("")
        }
        QuadrantTokens.ACC_DESCR -> {
          i++
          db.accDescr = RE_LINE_LEAD_WS.matcher(JsHelpers.jsTrim(expect(QuadrantTokens.ACC_DESCR_VALUE))).replaceAll("\n")
        }
        QuadrantTokens.ACC_DESCR_MULTILINE_VALUE -> {
          db.accDescr = RE_LINE_LEAD_WS.matcher(JsHelpers.jsTrim(texts[i++])).replaceAll("\n")
        }
        else -> if (isText(t)) {
          val label = text()
          val className = if (types[i] == QuadrantTokens.CLASS_NAME) texts[i++] else ""
          expect(QuadrantTokens.POINT_START)
          val x = expect(QuadrantTokens.POINT_X)
          val y = expect(QuadrantTokens.POINT_Y)
          val style = parseStyles(if (STYLE[types[i]]) styles() else emptyList())
          db.points.add(
            QuadrantPoint(
              x = JsHelpers.jsNumber(x),
              y = JsHelpers.jsNumber(y),
              text = trimmed(label),
              className = className,
              radius = style.radius,
              color = style.color,
              strokeColor = style.strokeColor,
              strokeWidth = style.strokeWidth,
            ),
          )
        }
      }
      if (!EOL[types[i]]) fail("'NEWLINE', 'SEMI', 'EOF'")
      i++
    }
  }
}

internal object QuadrantDiagram : Diagram<QuadrantModel> {
  override val type = DiagramType.QUADRANT_CHART

  private const val GAP = 4.0
  private const val CAREFUL = 300

  private class Dot(
    val cx: Double,
    val cy: Double,
    val reach: Double,
    val text: Label,
  )

  private fun setting(config: Config, key: String): Any? =
    (config["quadrantChart"] as? Map<*, *>)?.get(key)

  private fun length(config: Config, key: String, fallback: Double, maxVal: Double): Double {
    val v = (setting(config, key) as? Number)?.toDouble()
    return if (v != null && v >= 0.0) min(v, maxVal) else fallback
  }

  private fun textSize(config: Config, key: String, fallback: Double): Double {
    val v = (setting(config, key) as? Number)?.toDouble()
    return if (v != null && v.isFinite()) min(72.0, max(4.0, v)) else fallback
  }

  private fun hex(color: String): String =
    if (color.startsWith("#")) color else "#$color"

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): QuadrantModel {
    val db = QuadrantModel(title = title)
    QuadrantParser.parse(source, db)
    return db
  }

  override fun render(model: QuadrantModel, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val titleSize = textSize(config, "titleFontSize", size)
    val quadrantSize = textSize(config, "quadrantLabelFontSize", size)
    val xAxisSize = textSize(config, "xAxisLabelFontSize", JsHelpers.jsRound(size * 0.875))
    val yAxisSize = textSize(config, "yAxisLabelFontSize", JsHelpers.jsRound(size * 0.875))
    val pointSize = textSize(config, "pointLabelFontSize", JsHelpers.jsRound(size * 0.75))
    fun sizeAttr(own: Double, inherited: Double): String =
      if (own == inherited) "" else " font-size=\"${JsHelpers.jsNumberString(own)}\""

    val measurer = options.measurer ?: PeleMetricsMeasurer
    val natural = JsHelpers.jsRound(max(100.0, length(config, "chartWidth", 500.0, 4000.0)))
    val width = JsHelpers.jsRound(FitWidth.capWidth(options, natural, 280.0))
    val height = JsHelpers.jsRound((max(100.0, length(config, "chartHeight", 500.0, 4000.0)) * width) / natural)
    val outer = length(config, "quadrantPadding", options.padding ?: 8.0, 200.0)
    val xPad = length(config, "xAxisLabelPadding", 5.0, 200.0)
    val yPad = length(config, "yAxisLabelPadding", 5.0, 200.0)
    val hasPoints = model.points.isNotEmpty()

    fun label(text: QuadrantText?, fontSize: Double, maxW: Double): Label =
      LabelLayout.layoutLabel(text?.text, text?.markdown == true, measurer, fontSize, max(maxW, 40.0))

    val title = LabelLayout.layoutLabel(model.title, false, measurer, titleSize, max(width - 2.0 * outer, 40.0), TextStyle.BOLD)
    val titlePad = length(config, "titlePadding", 10.0, 200.0)
    val titleSpace = if (title.height > 0.0) title.height + titlePad else 0.0

    val hasX = !(model.xAxisLeft?.text.isNullOrEmpty() && model.xAxisRight?.text.isNullOrEmpty())
    val hasY = !(model.yAxisBottom?.text.isNullOrEmpty() && model.yAxisTop?.text.isNullOrEmpty())
    val xBelow = hasPoints || setting(config, "xAxisPosition") == "bottom"
    val yRight = setting(config, "yAxisPosition") == "right"

    val side = width - 2.0 * outer
    val xLeft = label(model.xAxisLeft, xAxisSize, if (model.xAxisRight != null) side / 2.0 - 16.0 else side)
    val xRight = label(model.xAxisRight, xAxisSize, side / 2.0 - 16.0)
    val xHeight = max(xLeft.height, xRight.height)
    val xSpace = if (hasX) xHeight + xPad else 0.0
    val tall = height - 2.0 * outer - titleSpace - xSpace
    val yBottom = label(model.yAxisBottom, yAxisSize, if (model.yAxisTop != null) tall / 2.0 - 16.0 else tall)
    val yTop = label(model.yAxisTop, yAxisSize, tall / 2.0 - 16.0)
    val yHeight = max(yBottom.height, yTop.height)
    val ySpace = if (hasY) yHeight + yPad else 0.0

    val left = outer + (if (yRight) 0.0 else ySpace)
    val top = outer + titleSpace + (if (xBelow) 0.0 else xSpace)
    val w = max(0.0, side - ySpace)
    val h = max(0.0, tall)
    val tileW = max(0.0, (w - GAP) / 2.0)
    val tileH = max(0.0, (h - GAP) / 2.0)

    val taken = ArrayList<Double>(64)
    taken.addAll(listOf(left + tileW, top, left + w - tileW, top + h, left, top + tileH, left + w, top + h - tileH))
    fun isClear(from: Int, x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
      var k = from
      while (k < taken.size) {
        if (taken[k] < taken[k + 2] && taken[k + 1] < taken[k + 3]) {
          if (x0 < taken[k + 2] && x1 > taken[k] && y0 < taken[k + 3] && y1 > taken[k + 1]) return false
        }
        k += 4
      }
      return true
    }

    val textTop = length(config, "quadrantTextTopPadding", 5.0, 200.0)
    val quadrants = StringBuilder()
    for (k in 0 until 4) {
      val x = if (k == 0 || k == 3) left + w - tileW else left
      val y = if (k < 2) top else top + h - tileH
      val text = label(model.quadrants[k], quadrantSize, tileW - 16.0)
      val cx = x + tileW / 2.0
      val cy = if (hasPoints) y + textTop + text.height / 2.0 else y + tileH / 2.0
      taken.add(cx - text.width / 2.0)
      taken.add(cy - text.height / 2.0)
      taken.add(cx + text.width / 2.0)
      taken.add(cy + text.height / 2.0)
      quadrants.append(
        "<g class=\"pele-quadrant\" data-id=\"${k + 1}\">" +
          "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(tileW)}\" height=\"${num(tileH)}\"${Theme.ROUNDED}/>" +
          labelSvg(text, cx, cy, " class=\"pele-label\"${sizeAttr(quadrantSize, size)} fill=\"var(--_fg)\" stroke=\"none\"") +
          "</g>",
      )
    }

    val axes = StringBuilder()
    if (hasX) {
      val y = if (xBelow) top + h + xPad + xHeight / 2.0 else top - xPad - xHeight / 2.0
      axes.append(labelSvg(xLeft, if (xRight.height > 0.0) left + w / 4.0 else left + xLeft.width / 2.0, y, ""))
      axes.append(labelSvg(xRight, left + (w * 3.0) / 4.0, y, ""))
    }
    if (hasY) {
      val x = if (yRight) left + w + yPad + yHeight / 2.0 else left - yPad - yHeight / 2.0
      fun turned(text: Label, y: Double): String =
        if (text.height > 0.0) {
          "<g transform=\"translate(${num(x)},${num(y)}) rotate(-90)\"${sizeAttr(yAxisSize, xAxisSize)}>${labelSvg(text, 0.0, 0.0, "")}</g>"
        } else {
          ""
        }
      axes.append(turned(yBottom, if (yTop.height > 0.0) top + (h * 3.0) / 4.0 else top + h - yBottom.width / 2.0))
      axes.append(turned(yTop, top + h / 4.0))
    }

    val radius = length(config, "pointRadius", 5.0, 200.0)
    val textPad = length(config, "pointTextPadding", 5.0, 200.0)
    val fill = Theme.seriesColor(0)
    val dots = ArrayList<Dot>()
    val circles = ArrayList<String>()
    for (point in model.points) {
      if (!(point.x >= 0.0 && point.x <= 1.0 && point.y >= 0.0 && point.y <= 1.0)) continue
      val shared = model.classes[point.className]
      val r = min(point.radius ?: shared?.radius ?: radius, 2000.0)
      val color = point.color ?: shared?.color
      val strokeColor = point.strokeColor ?: shared?.strokeColor
      val strokeWidth = point.strokeWidth ?: shared?.strokeWidth
      val styles = ArrayList<String>()
      if (color != null) styles.add("fill:${hex(color)}")
      if (strokeWidth != null) {
        if (strokeColor != null) styles.add("stroke:${hex(strokeColor)}")
        styles.add("stroke-width:$strokeWidth")
      }
      val cx = left + point.x * w
      val cy = top + (1.0 - point.y) * h
      dots.add(
        Dot(
          cx = cx,
          cy = cy,
          reach = r + (if (strokeWidth != null) min(JsHelpers.jsParseInt(strokeWidth, 10), 400.0) / 2.0 else 0.0),
          text = label(point.text, pointSize, w),
        ),
      )
      val strokeFallback = if (strokeWidth != null && strokeColor == null) " stroke=\"$fill\"" else ""
      circles.add(
        "<circle class=\"pele-point${Theme.classNames(point.className)}\" data-id=\"${escText(point.text.text)}\" " +
          "cx=\"${num(cx)}\" cy=\"${num(cy)}\" r=\"${num(r)}\"$strokeFallback${Theme.resolveStyle(styles).shape}/>",
      )
    }

    val careful = dots.size <= CAREFUL
    if (careful) {
      for (dot in dots) {
        taken.add(dot.cx - dot.reach)
        taken.add(dot.cy - dot.reach)
        taken.add(dot.cx + dot.reach)
        taken.add(dot.cy + dot.reach)
      }
    }
    val labels = StringBuilder()
    for (dot in dots) {
      val cx = dot.cx
      val cy = dot.cy
      val reach = dot.reach
      val text = dot.text
      val halfW = text.width / 2.0
      val halfH = text.size * 0.6 + (text.height - text.lineHeight) / 2.0
      val away = reach + textPad
      val inset = min(away, max(0.0, (tileW - text.width) / 2.0))
      val heading = 8 + 4 * (if (cx < left + w / 2.0) (if (cy < top + h / 2.0) 1 else 2) else (if (cy < top + h / 2.0) 0 else 3))
      val below = max(cy + away, taken[heading + 3] + textPad) + halfH
      val spots = doubleArrayOf(cx, cy + away + halfH, cx, cy - away - halfH, cx + away + halfW, cy, cx - away - halfW, cy, cx, below)
      var tx = cx
      var ty = spots[1]
      var found = false
      var k = 0
      while (k < 20) {
        val spot = k % 10
        val margin = if (spot == 8) inset else 0.0
        val x = if ((spot < 4 || spot == 8) && text.width < w) {
          min(max(spots[spot], left + halfW + margin), left + w - halfW - margin)
        } else {
          spots[spot]
        }
        val y = spots[spot + 1]
        if (!(x - halfW < left || x + halfW > left + w || y - halfH < top || y + halfH > top + h)) {
          val free = !careful || isClear(if (k < 10) 0 else 8, x - halfW, y - halfH, x + halfW, y + halfH)
          if (!found || free) {
            tx = x
            ty = y
            found = true
          }
          if (free) break
        }
        k += 2
      }
      if (careful) {
        taken.add(tx - halfW)
        taken.add(ty - halfH)
        taken.add(tx + halfW)
        taken.add(ty + halfH)
      }
      labels.append(labelSvg(text, tx, ty, " class=\"pele-label\""))
    }

    val content =
      labelSvg(title, width / 2.0, titlePad / 2.0 + title.height / 2.0, " class=\"pele-title\"${sizeAttr(titleSize, size)} font-weight=\"var(--_tw)\"") +
        "<g class=\"pele-quadrants\" fill=\"var(--_s)\" stroke=\"var(--_b)\">$quadrants</g>" +
        (if (axes.isNotEmpty()) "<g class=\"pele-axis-labels\" font-size=\"${JsHelpers.jsNumberString(xAxisSize)}\" fill=\"var(--_m)\">$axes</g>" else "") +
        (if (dots.isNotEmpty()) {
          "<g class=\"pele-points\" fill=\"$fill\">${circles.asReversed().joinToString("")}</g>" +
            "<g class=\"pele-point-labels\" font-size=\"${JsHelpers.jsNumberString(pointSize)}\">$labels</g>"
        } else {
          ""
        })

    val outWidth = width.toInt()
    val outHeight = height.toInt()
    return Rendered(
      svg = Root.svgDocument("quadrantChart", outWidth, outHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = outWidth,
      height = outHeight,
      links = ArrayList(),
    )
  }
}
