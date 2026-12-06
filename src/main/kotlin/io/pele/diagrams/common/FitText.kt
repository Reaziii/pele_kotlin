package io.pele.diagrams.common

import io.pele.text.TextMeasurer
import io.pele.util.JsHelpers
import kotlin.math.floor
import kotlin.math.max

internal data class FittedText(
  val text: String,
  val size: Double,
  val width: Double,
)

internal object FitText {
  fun fitText(
    text: String,
    max: Double,
    size: Double,
    min: Double,
    measurer: TextMeasurer,
    style: Int = 0,
  ): FittedText? {
    if (text.isEmpty() || max <= 0.0) return null
    var width = measurer.width(text, size, style)
    if (width <= max) return FittedText(text, size, width)
    var fitted = max(min, floor((size * max) / width))
    while (fitted >= min) {
      width = measurer.width(text, fitted, style)
      if (width <= max) return FittedText(text, fitted, width)
      fitted--
    }
    val chars = ArrayList<String>(text.length)
    var i = 0
    while (i < text.length) {
      val cp = text.codePointAt(i)
      val count = Character.charCount(cp)
      chars.add(text.substring(i, i + count))
      i += count
    }
    var low = 0
    var high = chars.size - 1
    while (low < high) {
      val mid = (low + high + 1) ushr 1
      val prefix = JsHelpers.jsTrimEnd(chars.subList(0, mid).joinToString("")) + "…"
      if (measurer.width(prefix, min, style) <= max) low = mid
      else high = mid - 1
    }
    if (low == 0) return null
    val cut = JsHelpers.jsTrimEnd(chars.subList(0, low).joinToString("")) + "…"
    width = measurer.width(cut, min, style)
    return if (width <= max) FittedText(cut, min, width) else null
  }
}
