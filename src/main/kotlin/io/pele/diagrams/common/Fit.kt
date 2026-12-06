package io.pele.diagrams.common

import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.TextMeasurer
import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal object Fit {
  private val RE_TAG_START = Pattern.compile("<(?!br\\s*/?>)", Pattern.CASE_INSENSITIVE)
  private val RE_ICON = Pattern.compile(":fa-")
  private val RE_UNIT = Pattern.compile(
    "<br\\s*/?>|ﬂ°°?\\w+¶ß|&#?\\w+;|[\\ud800-\\udbff][\\udc00-\\udfff]|[\\s\\S]",
    Pattern.CASE_INSENSITIVE,
  )

  fun plainLabel(
    raw: String?,
    measurer: TextMeasurer,
    size: Double,
    max: Double,
    base: Int = 0,
  ): Label {
    var text = raw
    if (text != null) {
      if (text.contains('<')) text = RE_TAG_START.matcher(text).replaceAll("&lt;")
      if (text.contains(":fa-")) text = RE_ICON.matcher(text).replaceAll("&colon;fa-")
    }
    return LabelLayout.layoutLabel(text, false, measurer, size, max, base)
  }

  fun fitLabel(
    raw: String?,
    measurer: TextMeasurer,
    size: Double,
    max: Double,
    base: Int = 0,
  ): Label {
    val label = plainLabel(raw, measurer, size, max, base)
    if (raw == null || label.width <= max) return label
    val out = StringBuilder()
    var width = 0.0
    val m = RE_UNIT.matcher(raw)
    while (m.find()) {
      val unit = m.group()
      if (JsHelpers.jsTrim(unit).isEmpty() || (unit.length > 2 && unit[0] == '<')) {
        width = 0.0
      } else {
        val w = measurer.width(if (unit.length > 2) "x" else unit, size, base)
        if (width > 0.0 && width + w > max) {
          out.append('\n')
          width = 0.0
        }
        width += w
      }
      out.append(unit)
    }
    return plainLabel(out.toString(), measurer, size, max, base)
  }
}
