package io.pele.svg

import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal object Ink {
  private val DARK = (
    "black blue blueviolet brown crimson darkblue darkcyan darkgreen darkmagenta darkolivegreen " +
      "darkorchid darkred darkslateblue darkslategray darkviolet dimgray firebrick forestgreen green " +
      "indigo maroon mediumblue mediumslateblue mediumvioletred midnightblue navy olive purple " +
      "rebeccapurple royalblue saddlebrown seagreen sienna slateblue steelblue teal"
    ).split(' ').toHashSet()

  private val LIGHT = (
    "aliceblue antiquewhite aqua aquamarine azure beige bisque blanchedalmond burlywood cadetblue " +
      "chartreuse chocolate coral cornflowerblue cornsilk cyan darkgoldenrod darkgray darkkhaki " +
      "darkorange darksalmon darkseagreen darkturquoise deeppink deepskyblue dodgerblue floralwhite " +
      "fuchsia gainsboro ghostwhite gold goldenrod gray greenyellow honeydew hotpink indianred ivory " +
      "khaki lavender lavenderblush lawngreen lemonchiffon lightblue lightcoral lightcyan " +
      "lightgoldenrodyellow lightgray lightgreen lightpink lightsalmon lightseagreen lightskyblue " +
      "lightslategray lightsteelblue lightyellow lime limegreen linen magenta mediumaquamarine " +
      "mediumorchid mediumpurple mediumseagreen mediumspringgreen mediumturquoise mintcream mistyrose " +
      "moccasin navajowhite oldlace olivedrab orange orangered orchid palegoldenrod palegreen " +
      "paleturquoise palevioletred papayawhip peachpuff peru pink plum powderblue red rosybrown salmon " +
      "sandybrown seashell silver skyblue slategray snow springgreen tan thistle tomato turquoise " +
      "violet wheat white whitesmoke yellow yellowgreen"
    ).split(' ').toHashSet()

  const val ON_LIGHT = "var(--pele-fg-on-light,#1f1f1f)"
  const val ON_DARK = "var(--pele-fg-on-dark,#fff)"

  private val RE_FILL = Pattern.compile("[\";]fill:([^;\"]*)")
  private val RE_OPACITIES = Pattern.compile("[\";](?:fill-)?opacity:([^;\"]*)")
  private val RE_HEX = Pattern.compile("^#(?:[\\da-f]{3,4}|[\\da-f]{6}|[\\da-f]{8})$", Pattern.CASE_INSENSITIVE)
  private val RE_FUNCTION = Pattern.compile("^(rgba?|hsla?)\\(([^()]*)\\)$", Pattern.CASE_INSENSITIVE)
  private val RE_NUMBER = Pattern.compile("^[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:e[+-]?\\d+)?(%|deg|grad|rad|turn)?$", Pattern.CASE_INSENSITIVE)
  private val RE_COMMA_SPLIT = Pattern.compile("\\s*,\\s*")
  private val RE_WS_SPLIT = Pattern.compile("\\s+")

  private fun linear(c: Double): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

  private fun luminance(r: Double, g: Double, b: Double): Double =
    0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)

  private fun clamp(n: Double): Double = min(max(n, 0.0), 1.0)

  private val EVEN = sqrt(1.05 * (luminance(31.0 / 255.0, 31.0 / 255.0, 31.0 / 255.0) + 0.05)) - 0.05

  private fun amount(raw: String, full: Double): Double {
    val m = RE_NUMBER.matcher(raw)
    if (!m.matches() || (m.group(1) != null && m.group(1) != "%")) return Double.NaN
    return clamp(JsHelpers.jsParseFloat(raw) / (if (m.group(1) != null) 100.0 else full))
  }

  private fun hue(raw: String): Double {
    val m = RE_NUMBER.matcher(raw)
    if (!m.matches() || m.group(1) == "%") return Double.NaN
    val unit = m.group(1)?.lowercase()
    val n = JsHelpers.jsParseFloat(raw)
    return when (unit) {
      "turn" -> n * 360.0
      "rad" -> (n * 180.0) / PI
      "grad" -> n * 0.9
      else -> n
    }
  }

  private fun args(body: String, hsl: Boolean): List<String>? {
    val legacy = body.contains(',')
    val parts = if (legacy) listOf(body) else body.split('/')
    if (parts.size > 2) return null
    val main = parts[0]
    val alpha = if (parts.size == 2) parts[1] else null
    val splitRe = if (legacy) RE_COMMA_SPLIT else RE_WS_SPLIT
    val list = main.trim().split(splitRe).toMutableList()
    if (legacy) {
      if (list.size < 3 || list.size > 4) return null
    } else {
      if (list.size != 3) return null
    }
    if (alpha != null) list.add(alpha.trim())
    if (!legacy) return list.map { if (it == "none") "0" else it }
    val slice = list.subList(if (hsl) 1 else 0, 3)
    val percent = slice.count { it.endsWith('%') }
    return if (percent == (if (hsl) 2 else 3) || (!hsl && percent == 0)) list else null
  }

  fun plainColor(raw: String): Boolean {
    val value = raw.trim().lowercase()
    val name = value.replace("grey", "gray")
    return RE_HEX.matcher(value).matches() ||
      name in DARK ||
      name in LIGHT ||
      value == "transparent" ||
      value == "currentcolor"
  }

  private fun color(raw: String): Pair<Double, Double>? {
    val value = raw.trim().lowercase()
    val name = value.replace("grey", "gray")
    if (name in DARK) return Pair(0.0, 1.0)
    if (name in LIGHT) return Pair(1.0, 1.0)
    if (RE_HEX.matcher(value).matches()) {
      val digits = if (value.length < 6) {
        value.substring(1).map { "$it$it" }.joinToString("")
      } else {
        value.substring(1)
      }
      fun ch(i: Int): Double = digits.substring(2 * i, 2 * i + 2).toInt(16) / 255.0
      return Pair(luminance(ch(0), ch(1), ch(2)), if (digits.length == 8) ch(3) else 1.0)
    }
    val fn = RE_FUNCTION.matcher(value)
    if (!fn.matches()) return null
    val hsl = fn.group(1).startsWith("hsl")
    val list = args(fn.group(2), hsl) ?: return null
    val alpha = if (list.size == 4) amount(list[3], 1.0) else 1.0
    val rgb = if (!hsl) {
      DoubleArray(3) { i -> amount(list[i], 255.0) }
    } else {
      val h = (((hue(list[0]) % 360.0) + 360.0) % 360.0) / 30.0
      val s = amount(list[1], 100.0)
      val l = amount(list[2], 100.0)
      val a = s * min(l, 1.0 - l)
      val ks = intArrayOf(0, 8, 4)
      DoubleArray(3) { idx ->
        val t = (ks[idx] + h) % 12.0
        l - a * max(-1.0, min(min(t - 3.0, 9.0 - t), 1.0))
      }
    }
    val lum = luminance(rgb[0], rgb[1], rgb[2])
    return if ((lum + alpha).isNaN()) null else Pair(lum, alpha)
  }

  private fun opacity(shape: String): Double {
    var product = 1.0
    val m = RE_OPACITIES.matcher(shape)
    while (m.find()) {
      product *= amount(m.group(1).trim(), 1.0)
    }
    return product
  }

  private fun pick(shape: String, text: String): String? {
    val fm = RE_FILL.matcher(shape)
    val found = if (fm.find() && !RE_FILL.matcher(text).find()) color(fm.group(1)) else null
    if (found == null) return null
    if (!(found.second * opacity(shape) >= 0.5)) return null
    return if (found.first > EVEN) ON_LIGHT else ON_DARK
  }

  fun ink(shape: String, text: String = ""): String? = pick(shape, text)

  fun paints(shape: String): Boolean {
    val fm = RE_FILL.matcher(shape)
    if (!fm.find()) return false
    val fill = fm.group(1).trim().lowercase()
    if (fill.isEmpty() || fill == "none" || fill == "transparent") return false
    val scale = opacity(shape)
    val a = color(fill)?.second ?: 1.0
    return a * (if (scale.isNaN()) 1.0 else scale) > 0.0
  }

  fun inkFill(shape: String, text: String, fallback: String? = null): String {
    val c = ink(shape, text) ?: fallback
    return if (c != null) " fill=\"$c\"" else ""
  }

  fun inkFill(style: ResolvedStyle, fallback: String? = null): String =
    inkFill(style.shape, style.text, fallback)
}
