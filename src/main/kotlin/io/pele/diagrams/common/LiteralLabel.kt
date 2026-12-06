package io.pele.diagrams.common

import io.pele.svg.SvgBuilder
import io.pele.text.Label
import io.pele.text.Span
import io.pele.text.TextMeasurer
import io.pele.util.Chars
import io.pele.util.JsHelpers
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal object LiteralLabel {
  private fun toCodePointStrings(raw: String): List<String> {
    val chars = ArrayList<String>(raw.length)
    var i = 0
    while (i < raw.length) {
      val cp = raw.codePointAt(i)
      val count = Character.charCount(cp)
      chars.add(raw.substring(i, i + count))
      i += count
    }
    return chars
  }

  private fun isSpaceUnit(unit: String): Boolean = unit.length == 1 && Chars.isSpace(unit[0].code)

  fun literalLabel(text: String, measurer: TextMeasurer, size: Double, room: Double, style: Int = 0): Label {
    val lines = ArrayList<String>()
    for (raw in text.split('\n')) {
      val chars = toCodePointStrings(raw)
      if (chars.isEmpty()) lines.add("")
      var from = 0
      while (from < chars.size) {
        fun fits(length: Int): Boolean =
          measurer.width(chars.subList(from, from + length).joinToString(""), size, style) <= room
        var hi = 1
        while (hi < chars.size - from && fits(hi)) hi = min(chars.size - from, hi * 2)
        var lo = 1
        while (lo < hi) {
          val mid = ceil((lo + hi) / 2.0).toInt()
          if (fits(mid)) lo = mid else hi = mid - 1
        }
        var take = lo
        val wraps = from + take < chars.size
        if (wraps && !isSpaceUnit(chars[from + take])) {
          for (i in take - 1 downTo 1) {
            if (isSpaceUnit(chars[from + i])) {
              take = i + 1
              break
            }
          }
        }
        val line = chars.subList(from, from + take).joinToString("")
        lines.add(if (wraps) JsHelpers.jsTrimEnd(line).ifEmpty { line } else line)
        from += take
        while (wraps && from < chars.size && isSpaceUnit(chars[from])) from++
      }
    }
    if (text.isEmpty()) lines.clear()
    val widths = lines.map { measurer.width(it, size, style) }
    var width = 0.0
    for (w in widths) width = max(width, w)
    val lineHeight = JsHelpers.jsRound(size * 1.5)
    return Label(
      lines = lines.mapIndexed { i, line -> listOf(Span(line, style, widths[i])) },
      widths = widths,
      width = width,
      height = lines.size * lineHeight,
      size = size,
      lineHeight = lineHeight,
    )
  }

  fun breakLabel(label: Label, measurer: TextMeasurer, room: Double): Label {
    if (label.width <= room) return label
    val lines = ArrayList<List<Span>>()
    val widths = ArrayList<Double>()
    for (i in label.lines.indices) {
      if (label.widths[i] <= room) {
        lines.add(label.lines[i])
        widths.add(label.widths[i])
        continue
      }
      var current = ArrayList<Span>()
      var width = 0.0
      fun commit() {
        lines.add(current)
        widths.add(width)
        current = ArrayList()
        width = 0.0
      }
      for (span in label.lines[i]) {
        if (span.icon != null || span.math != null) {
          if (current.isNotEmpty() && width + span.width > room) commit()
          current.add(span)
          width += span.width
          continue
        }
        for (ch in toCodePointStrings(span.text)) {
          var last: Span? = current.lastOrNull()
          val prev = if (last != null && last.icon == null && last.math == null && last.style == span.style) last else null
          val nextWidth = measurer.width(if (prev != null) prev.text + ch else ch, label.size, span.style)
          var added = nextWidth - (prev?.width ?: 0.0)
          if (current.isNotEmpty() && width + added > room) {
            commit()
            last = null
            added = measurer.width(ch, label.size, span.style)
          }
          if (last != null && last.icon == null && last.math == null && last.style == span.style) {
            last.text += ch
            last.width += added
          } else {
            current.add(Span(ch, span.style, added))
          }
          width += added
        }
      }
      if (current.isNotEmpty() || label.lines[i].isEmpty()) commit()
    }
    var width = 0.0
    for (w in widths) width = max(width, w)
    val broken = label.copy(lines = lines, widths = widths, width = width, height = lines.size * label.lineHeight)
    return if (label.heights != null) io.pele.text.LabelLayout.withHeights(broken) else broken
  }

  fun leftLabelSvg(label: Label, x: Double, top: Double, attrs: String): String {
    val shared = SvgBuilder.sharedStyle(label)
    val open = "<text" + SvgBuilder.textStyle(attrs, shared)
    val body = StringBuilder()
    for (i in label.lines.indices) {
      val spans = label.lines[i]
      val cy = top + (i + 0.5) * label.lineHeight
      if (spans.any { it.icon != null }) {
        val width = label.widths[i]
        body.append(
          SvgBuilder.labelSvg(
            label.copy(lines = listOf(spans), widths = listOf(width), width = width, height = label.lineHeight),
            x + width / 2.0,
            cy,
            attrs,
          ),
        )
        continue
      }
      val text = StringBuilder()
      for (span in spans) {
        val own = SvgBuilder.spanStyle(span.style and shared.inv())
        if (own.isNotEmpty()) {
          text.append("<tspan$own>${SvgBuilder.esc(span.text)}</tspan>")
        } else {
          text.append(SvgBuilder.esc(span.text))
        }
      }
      if (text.isNotEmpty()) {
        body.append("$open x=\"${SvgBuilder.num(x)}\" y=\"${SvgBuilder.num(cy + label.size * 0.35)}\" text-anchor=\"start\" xml:space=\"preserve\">$text</text>")
      }
    }
    return body.toString()
  }
}
