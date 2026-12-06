package io.pele.text

import io.pele.types.MathMarkup
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.ceil

internal data class Span(
  var text: String,
  val style: Int,
  var width: Double,
  val icon: String? = null,
  val math: MathMarkup? = null,
)

internal data class Label(
  val lines: List<List<Span>>,
  val widths: List<Double>,
  val width: Double,
  val height: Double,
  val size: Double,
  val lineHeight: Double,
  var heights: MutableList<Double>? = null,
)

internal object LabelLayout {
  const val LINE_HEIGHT = 1.5
  const val WRAPPED_LINE_HEIGHT = 1.3

  private val RE_BREAK = Pattern.compile("<br\\s*/?>|\\\\n|\\n", Pattern.CASE_INSENSITIVE)
  private val RE_TAG = Pattern.compile("</?([a-zA-Z][\\w-]*)(?:\\s[^<>]*)?/?>")
  private val RE_ICON = Pattern.compile("(fa[bklrs]?):fa-([\\w-]+)")
  private val RE_MARKUP = Pattern.compile("[<\\\\\\n*_]|fa[bklrs]?:fa-")

  private val TAG_STYLES = mapOf(
    "b" to TextStyle.BOLD,
    "strong" to TextStyle.BOLD,
    "i" to TextStyle.ITALIC,
    "em" to TextStyle.ITALIC,
    "cite" to TextStyle.ITALIC,
    "dfn" to TextStyle.ITALIC,
    "var" to TextStyle.ITALIC,
    "code" to TextStyle.MONO,
    "kbd" to TextStyle.MONO,
    "samp" to TextStyle.MONO,
    "tt" to TextStyle.MONO,
    "sub" to TextStyle.SUB,
    "sup" to TextStyle.SUP,
    "u" to TextStyle.UNDERLINE,
    "ins" to TextStyle.UNDERLINE,
  )

  private const val SHIFT = TextStyle.SUB or TextStyle.SUP

  private val HTML_TAGS = (
    "a abbr address article aside audio b bdi bdo big blockquote body br button caption center cite code col " +
      "colgroup data dd del details dfn dialog div dl dt em embed fieldset figcaption figure font footer form h1 h2 " +
      "h3 h4 h5 h6 head header hr html i iframe img input ins kbd label legend li link main map mark meta meter nav " +
      "noscript object ol optgroup option output p picture pre progress q rp rt ruby s samp script section select " +
      "small source span strike strong style sub summary sup table tbody td template textarea tfoot th thead time " +
      "title tr track tt u ul var video wbr"
    ).split(' ').toHashSet()

  private const val CJK = "\\u2e80-\\u9fff\\uf900-\\ufaff\\uff00-\\uff60"
  private const val CLOSE = "、。，．：；！？）］｝」』】〕〉》〙〗ー…‥・ゝゞぁぃぅぇぉっゃゅょゎァィゥェォッャュョヮ,.:;!?)\\]}"
  private const val OPEN = "（［｛「『【〔〈《〘〖(\\[\\{"
  private val RE_CJK = Pattern.compile("[$CJK]")
  private const val HINT = "\\u200b\\u00ad"
  private val RE_HINT = Pattern.compile("[$HINT]")
  private val RE_PIECE = Pattern.compile(
    "[ \\t\\n\\r\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*(?:[$OPEN]*[$CJK][$CLOSE]*|[^ \\t\\n\\r\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff$CJK$HINT]+[$HINT]*[$CLOSE]*|[$HINT]+)[ \\t\\n\\r\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*|[ \\t\\n\\r\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+",
  )

  private const val MARK = 0xe000
  private const val MAX_MARKS = 0x1900
  private val RE_MATH = Pattern.compile("\\$\\$(.+?)\\$\\$")
  private val RE_MARK = Pattern.compile("[\\ue000-\\uf8ff]")
  private val RE_WORD = Pattern.compile("\\w")
  private val RE_CR = Pattern.compile("\\r\\n?")

  private class Marks(val tex: MutableList<String> = ArrayList(), val math: MutableList<MathMarkup?> = ArrayList())

  private val marksLocal = ThreadLocal<Marks?>()

  val EMPTY = Label(emptyList(), emptyList(), 0.0, 0.0, 0.0, 0.0)

  private fun dedent(text: String): String {
    val lines = text.split('\n')
    var min = Int.MAX_VALUE
    for (line in lines) {
      if (JsHelpers.jsTrim(line).isEmpty()) continue
      val indent = line.length - JsHelpers.jsTrimStart(line).length
      if (indent < min) min = indent
    }
    if (min == Int.MAX_VALUE || min == 0) return text
    return lines.joinToString("\n") { line ->
      val cut = minOf(min, line.length - JsHelpers.jsTrimStart(line).length)
      line.substring(cut)
    }
  }

  private fun plain(span: Span?): Boolean = span != null && span.icon == null && span.math == null

  private fun pushText(line: MutableList<Span>, text: String, style: Int) {
    if (text.isEmpty()) return
    val found = marksLocal.get()
    if (found != null && RE_MARK.matcher(text).find()) {
      var last = 0
      val m = RE_MARK.matcher(text)
      while (m.find()) {
        if (m.start() > last) {
          pushPlain(line, text.substring(last, m.start()), style)
        }
        val at = text[m.start()].code - MARK
        val math = found.math[at]
        if (math != null) {
          line.add(Span("", style, math.width, math = math))
        } else {
          pushPlain(line, "$$${found.tex[at]}$$", style)
        }
        last = m.end()
      }
      if (last < text.length) pushPlain(line, text.substring(last), style)
      return
    }
    pushPlain(line, text, style)
  }

  private fun pushPlain(line: MutableList<Span>, text: String, style: Int) {
    val decoded = Entities.decodeEntities(text)
    val last = line.lastOrNull()
    if (plain(last) && last!!.style == style) {
      last.text += decoded
    } else {
      line.add(Span(decoded, style, 0.0))
    }
  }

  private fun pushIcons(line: MutableList<Span>, text: String, style: Int) {
    if (!text.contains(":fa-")) {
      pushText(line, text, style)
      return
    }
    var last = 0
    val m = RE_ICON.matcher(text)
    while (m.find()) {
      val icon = "${m.group(1)}:fa-${m.group(2)}"
      pushText(line, text.substring(last, m.start()), style)
      last = m.end()
      if (Icons.iconMarkup(icon).isNotEmpty()) {
        line.add(Span("", style, 0.0, icon = icon))
      } else if (last < text.length && text[last] == ' ') {
        last++
      } else if (last == text.length) {
        val before = line.lastOrNull()
        if (plain(before)) before!!.text = JsHelpers.jsTrimEnd(before.text)
      }
    }
    pushText(line, text.substring(last), style)
  }

  private class OpenState(var style: Int, val shifts: MutableList<Int> = ArrayList())

  private fun inline(line: MutableList<Span>, source: String, markdown: Boolean, base: Int, open: OpenState) {
    var style = open.style
    var marked = 0
    val text = StringBuilder()
    var i = 0
    val n = source.length
    fun flush() {
      val shift = open.shifts.lastOrNull() ?: 0
      pushIcons(line, text.toString(), style or shift)
      text.setLength(0)
    }
    while (i < n) {
      val ch = source[i]
      if (ch == '<') {
        val m = JsHelpers.matchSticky(RE_TAG, source, i)
        if (m != null) {
          val tag = m.group(1).lowercase()
          val closing = i + 1 < n && source[i + 1] == '/'
          val bit = TAG_STYLES[tag] ?: 0
          if ((bit and SHIFT) != 0) {
            flush()
            val at = open.shifts.lastIndexOf(bit)
            if (!closing) open.shifts.add(bit)
            else if (at != -1) open.shifts.removeAt(at)
          } else if (bit != 0) {
            flush()
            open.style = if (closing) (open.style and bit.inv()) or (base and bit) else open.style or bit
            style = if (closing) (style and bit.inv()) or (base and bit) else style or bit
          }
          if (bit != 0 || tag in HTML_TAGS) {
            i = m.end()
            continue
          }
        }
      } else if (markdown && (ch == '*' || ch == '_')) {
        val isDouble = i + 1 < n && source[i + 1] == ch
        val bit = if (isDouble) TextStyle.BOLD else TextStyle.ITALIC
        val len = if (isDouble) 2 else 1
        val isOpen = (marked and bit) == 0
        val prev = if (i > 0) source[i - 1].toString() else " "
        val next = if (i + len < n) source[i + len].toString() else " "
        val needle = if (isDouble) "$ch$ch" else ch.toString()
        val canOpen = isOpen && JsHelpers.jsTrim(next).isNotEmpty() && source.indexOf(needle, i + len) != -1
        val canClose = !isOpen && JsHelpers.jsTrim(prev).isNotEmpty()
        val wordy = ch == '_' && RE_WORD.matcher(prev).matches() && RE_WORD.matcher(next).matches()
        if ((canOpen || canClose) && !wordy) {
          flush()
          marked = if (canOpen) marked or bit else marked and bit.inv()
          style = if (canOpen) style or bit else (style and bit.inv()) or (base and bit)
          i += len
          continue
        }
      }
      text.append(ch)
      i++
    }
    flush()
  }

  private fun measureSpans(line: List<Span>, measurer: TextMeasurer, size: Double): Double {
    var total = 0.0
    for (span in line) {
      val w = when {
        span.icon != null -> size * 1.25
        span.math != null -> span.math.width
        else -> measurer.width(span.text, size, span.style)
      }
      span.width = w
      total += w
    }
    return total
  }

  private fun wrap(
    line: List<Span>,
    measurer: TextMeasurer,
    size: Double,
    max: Double,
    out: MutableList<List<Span>>,
    widths: MutableList<Double>,
  ) {
    var current = ArrayList<Span>()
    var width = 0.0
    fun commit(hyphen: Boolean = false) {
      val last = current.lastOrNull()
      if (plain(last)) {
        var trimmed = JsHelpers.jsTrimEnd(last!!.text)
        if (hyphen && last.text.endsWith('\u00ad')) trimmed = trimmed.dropLast(1) + "-"
        if (trimmed != last.text) {
          last.text = trimmed
          val w = measurer.width(trimmed, size, last.style)
          width += w - last.width
          last.width = w
        }
      }
      out.add(current)
      widths.add(width)
      current = ArrayList()
      width = 0.0
    }
    for (span in line) {
      if (span.icon != null || span.math != null) {
        val w = if (span.math != null) span.math.width else size * 1.25
        if (width > 0.0 && width + w > max) commit()
        current.add(span.copy(width = w))
        width += w
        continue
      }
      val pieces = ArrayList<String>()
      val pm = RE_PIECE.matcher(span.text)
      while (pm.find()) pieces.add(pm.group())
      val soft = span.text.contains('\u00ad')
      val n = if (soft) pieces.size else 0
      val own = DoubleArray(n)
      val rest = DoubleArray(n + 1)
      for (q in n - 1 downTo 0) {
        val shy = pieces[q].endsWith('\u00ad')
        val end = JsHelpers.jsTrimEnd(pieces[q])
        own[q] = measurer.width(if (shy) end.dropLast(1) else end, size, span.style)
        rest[q] = if (!shy) own[q] else if (q == n - 1) (if (span === line.last()) own[q] else Double.POSITIVE_INFINITY) else own[q] + rest[q + 1]
      }
      for (p in pieces.indices) {
        var part = pieces[p]
        val partWidth = if (soft) own[p] else measurer.width(JsHelpers.jsTrimEnd(part), size, span.style)
        val fits = if (!soft || !part.endsWith('\u00ad')) {
          width + partWidth <= max
        } else {
          width + measurer.width(part.dropLast(1) + "-", size, span.style) <= max || width + rest[p] <= max
        }
        if (width > 0.0 && !fits) {
          commit(JsHelpers.jsTrimStart(part) == part)
          part = JsHelpers.jsTrimStart(part)
        }
        val last = current.lastOrNull()
        if (plain(last) && last!!.style == span.style) {
          last.text += part
          if (partWidth > 0.0 || JsHelpers.jsTrimEnd(part) != part) {
            val before = last.width
            last.width = measurer.width(last.text, size, last.style)
            width += last.width - before
          }
        } else {
          val w = measurer.width(part, size, span.style)
          current.add(Span(part, span.style, w))
          width += w
        }
      }
    }
    if (current.isNotEmpty() || out.isEmpty()) commit()
  }

  fun layoutLabel(
    raw: String?,
    markdown: Boolean,
    measurer: TextMeasurer,
    size: Double,
    maxWidth: Double,
    base: Int = 0,
  ): Label {
    if (raw == null || raw.isEmpty()) return EMPTY
    val lineHeight = JsHelpers.jsRound(size * LINE_HEIGHT)

    if (MathContext.mathActive() && raw.contains("$$") && !RE_MARK.matcher(raw).find()) {
      val found = Marks()
      val mm = RE_MATH.matcher(raw)
      val sb = StringBuilder()
      var last = 0
      while (mm.find()) {
        sb.append(raw, last, mm.start())
        if (found.tex.size == MAX_MARKS) {
          sb.append(mm.group())
        } else {
          found.tex.add(mm.group(1))
          sb.append((MARK + found.tex.size - 1).toChar())
        }
        last = mm.end()
      }
      if (found.tex.isNotEmpty()) {
        sb.append(raw, last, raw.length)
        for (tex in found.tex) found.math.add(MathContext.typeset(Entities.decodeEntities(tex), size))
        return layoutMarkup(sb.toString(), markdown, measurer, size, maxWidth, base, lineHeight, found)
      }
    }

    if (!RE_MARKUP.matcher(raw).find() && !raw.contains('&') && !raw.contains('ﬂ')) {
      val text = JsHelpers.jsTrim(raw)
      val width = measurer.width(text, size, base)
      if (width <= maxWidth || !(text.contains(' ') || RE_CJK.matcher(text).find() || RE_HINT.matcher(text).find())) {
        return Label(
          lines = listOf(listOf(Span(text, base, width))),
          widths = listOf(width),
          width = width,
          height = lineHeight,
          size = size,
          lineHeight = lineHeight,
        )
      }
      val lines = ArrayList<List<Span>>()
      val widths = ArrayList<Double>()
      wrap(listOf(Span(text, base, width)), measurer, size, maxWidth, lines, widths)
      var widest = 0.0
      for (w in widths) if (w > widest) widest = w
      val snug = if (lines.size > 1) JsHelpers.jsRound(size * WRAPPED_LINE_HEIGHT) else lineHeight
      return Label(lines, widths, widest, lines.size * snug, size, snug)
    }
    return layoutMarkup(raw, markdown, measurer, size, maxWidth, base, lineHeight)
  }

  private fun layoutMarkup(
    raw: String,
    markdown: Boolean,
    measurer: TextMeasurer,
    size: Double,
    maxWidth: Double,
    base: Int,
    lineHeight: Double,
    found: Marks? = null,
  ): Label {
    val outer = marksLocal.get()
    marksLocal.set(found)
    return try {
      val label = layoutLines(raw, markdown, measurer, size, maxWidth, base, lineHeight)
      if (found != null) withHeights(label) else label
    } finally {
      marksLocal.set(outer)
    }
  }

  private fun layoutLines(
    raw: String,
    markdown: Boolean,
    measurer: TextMeasurer,
    size: Double,
    maxWidth: Double,
    base: Int,
    lineHeight: Double,
  ): Label {
    val source = if (markdown) {
      JsHelpers.jsTrim(dedent(RE_CR.matcher(raw).replaceAll("\n")))
    } else {
      JsHelpers.jsTrim(raw)
    }
    val lines = ArrayList<List<Span>>()
    val widths = ArrayList<Double>()
    var width = 0.0
    val open = OpenState(base)
    val parts = RE_BREAK.split(source, -1)
    for (part in parts) {
      val line = ArrayList<Span>()
      inline(line, JsHelpers.jsTrim(part), markdown, base, open)
      val w = measureSpans(line, measurer, size)
      if (w > maxWidth) {
        wrap(line, measurer, size, maxWidth, lines, widths)
      } else {
        lines.add(line)
        widths.add(w)
      }
    }
    for (w in widths) if (w > width) width = w
    val snug = if (lines.size > 1) JsHelpers.jsRound(size * WRAPPED_LINE_HEIGHT) else lineHeight
    return Label(lines, widths, width, lines.size * snug, size, snug)
  }

  fun withHeights(label: Label): Label {
    var heights: MutableList<Double>? = null
    for (i in label.lines.indices) {
      var h = label.lineHeight
      for (span in label.lines[i]) {
        if (span.math != null) h = maxOf(h, ceil(span.math.height + label.size / 4.0))
      }
      if (h != label.lineHeight && heights == null) {
        heights = MutableList(label.lines.size) { label.lineHeight }
      }
      if (heights != null) heights[i] = h
    }
    if (heights == null) {
      return if (label.heights == null) label else label.copy(heights = null, height = label.lines.size * label.lineHeight)
    }
    var height = 0.0
    for (h in heights) height += h
    return label.copy(heights = heights, height = height)
  }

  fun hasMath(line: List<Span>): Boolean = line.any { it.math != null }

  fun lineMiddle(label: Label, i: Int): Double {
    val heights = label.heights ?: return (i + 0.5) * label.lineHeight
    var top = 0.0
    for (k in 0 until i) top += heights[k]
    return top + heights[i] / 2.0
  }

  fun labelLine(label: Label, i: Int): Label {
    val width = label.widths[i]
    val height = label.heights?.get(i) ?: label.lineHeight
    val line = Label(listOf(label.lines[i]), listOf(width), width, height, label.size, label.lineHeight)
    if (height != label.lineHeight) line.heights = mutableListOf(height)
    return line
  }
}
