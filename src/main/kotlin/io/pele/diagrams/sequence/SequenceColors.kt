package io.pele.diagrams.sequence

import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal object SequenceColors {
  private val KEYWORDS = (
    "aliceblue antiquewhite aqua aquamarine azure beige bisque black blanchedalmond blue blueviolet brown burlywood " +
      "cadetblue chartreuse chocolate coral cornflowerblue cornsilk crimson cyan darkblue darkcyan darkgoldenrod darkgray " +
      "darkgreen darkgrey darkkhaki darkmagenta darkolivegreen darkorange darkorchid darkred darksalmon darkseagreen " +
      "darkslateblue darkslategray darkslategrey darkturquoise darkviolet deeppink deepskyblue dimgray dimgrey dodgerblue " +
      "firebrick floralwhite forestgreen fuchsia gainsboro ghostwhite gold goldenrod gray green greenyellow grey honeydew " +
      "hotpink indianred indigo ivory khaki lavender lavenderblush lawngreen lemonchiffon lightblue lightcoral lightcyan " +
      "lightgoldenrodyellow lightgray lightgreen lightgrey lightpink lightsalmon lightseagreen lightskyblue lightslategray " +
      "lightslategrey lightsteelblue lightyellow lime limegreen linen magenta maroon mediumaquamarine mediumblue " +
      "mediumorchid mediumpurple mediumseagreen mediumslateblue mediumspringgreen mediumturquoise mediumvioletred " +
      "midnightblue mintcream mistyrose moccasin navajowhite navy oldlace olive olivedrab orange orangered orchid " +
      "palegoldenrod palegreen paleturquoise palevioletred papayawhip peachpuff peru pink plum powderblue purple " +
      "rebeccapurple red rosybrown royalblue saddlebrown salmon sandybrown seagreen seashell sienna silver skyblue " +
      "slateblue slategray slategrey snow springgreen steelblue tan teal thistle tomato turquoise violet wheat white " +
      "whitesmoke yellow yellowgreen transparent currentcolor inherit initial unset revert " +
      "accentcolor accentcolortext activetext buttonborder buttonface buttontext canvas canvastext field fieldtext " +
      "graytext highlight highlighttext linktext mark marktext selecteditem selecteditemtext visitedtext " +
      "activeborder activecaption appworkspace background buttonhighlight buttonshadow captiontext inactiveborder " +
      "inactivecaption inactivecaptiontext infobackground infotext menu menutext scrollbar threeddarkshadow threedface " +
      "threedhighlight threedlightshadow threedshadow window windowframe windowtext"
    ).split(' ').toHashSet()

  private val RE_TERM = Pattern.compile("^[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:e[+-]?\\d+)?(%|deg|grad|rad|turn)?$", Pattern.CASE_INSENSITIVE)
  private val RE_WS_SPLIT = Pattern.compile("[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")

  private object K {
    const val Bad = 0
    const val Number = 1
    const val Percent = 2
    const val Angle = 3
    const val None = 4
  }

  private fun kind(term: String): Int {
    if (term.lowercase() == "none") return K.None
    val m = RE_TERM.matcher(term)
    if (!m.matches()) return K.Bad
    val unit = m.group(1)
    return when (unit) {
      null -> K.Number
      "%" -> K.Percent
      else -> K.Angle
    }
  }

  private fun isAlpha(term: String, modern: Boolean): Boolean {
    val k = kind(term)
    return k == K.Number || k == K.Percent || (modern && k == K.None)
  }

  private fun isFunction(color: String): Boolean {
    val hsl = color.startsWith("hsl")
    val open = color.indexOf('(')
    if (open < 0) return false
    val name = color.substring(0, open)
    if (name != "rgb" && name != "rgba" && name != "hsl" && name != "hsla") return false
    if (color.length > 120 || color.indexOf(')') != color.length - 1) return false
    val inner = JsHelpers.jsTrim(color.substring(open + 1, color.length - 1))
    val parts: MutableList<String>
    var alpha: String? = null
    val legacy = inner.contains(',')
    if (legacy) {
      parts = inner.split(',').mapTo(ArrayList()) { JsHelpers.jsTrim(it) }
      if (parts.size == 4) alpha = parts.removeAt(parts.size - 1)
    } else {
      val slash = inner.split('/')
      if (slash.size > 2) return false
      parts = JsHelpers.jsTrim(slash[0]).split(RE_WS_SPLIT).toMutableList()
      if (slash.size == 2) alpha = JsHelpers.jsTrim(slash[1])
    }
    if (parts.size != 3 || (alpha != null && !isAlpha(alpha, !legacy))) return false
    val kinds = parts.map { kind(it) }
    if (legacy) {
      if (hsl) return (kinds[0] == K.Number || kinds[0] == K.Angle) && kinds[1] == K.Percent && kinds[2] == K.Percent
      return (kinds[0] == K.Number || kinds[0] == K.Percent) && kinds[1] == kinds[0] && kinds[2] == kinds[0]
    }
    for (i in 0 until 3) {
      val k = kinds[i]
      val ok = k == K.Number || k == K.None || (if (hsl && i == 0) k == K.Angle else k == K.Percent)
      if (!ok) return false
    }
    return true
  }

  fun isCssColor(color: String): Boolean {
    if (color.contains('(')) return isFunction(color)
    return color.lowercase() in KEYWORDS
  }
}
