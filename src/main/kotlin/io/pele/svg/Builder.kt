package io.pele.svg

import io.pele.text.Entities
import io.pele.text.Label
import io.pele.text.MathContext
import io.pele.text.TextStyle
import io.pele.types.IconResolver
import io.pele.types.MathMarkup
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.floor

internal object SvgBuilder {
  fun isInvalidXmlChar(cp: Int): Boolean {
    return (cp in 0x00..0x08) ||
      cp == 0x0b ||
      cp == 0x0c ||
      (cp in 0x0e..0x1f) ||
      cp == 0x7f ||
      cp == 0xfffe ||
      cp == 0xffff
  }

  /** Strips invalid XML characters, DEL, and lone UTF-16 surrogates (preserving valid surrogate pairs). */
  fun stripInvalidXml(text: String): String {
    var sb: StringBuilder? = null
    var i = 0
    val n = text.length
    while (i < n) {
      val ch = text[i]
      val code = ch.code
      if (Character.isHighSurrogate(ch)) {
        if (i + 1 < n && Character.isLowSurrogate(text[i + 1])) {
          sb?.append(ch)?.append(text[i + 1])
          i += 2
          continue
        }
        // lone high surrogate
        if (sb == null) {
          sb = StringBuilder(n)
          sb.append(text, 0, i)
        }
        i++
        continue
      }
      if (Character.isLowSurrogate(ch) || isInvalidXmlChar(code)) {
        if (sb == null) {
          sb = StringBuilder(n)
          sb.append(text, 0, i)
        }
        i++
        continue
      }
      sb?.append(ch)
      i++
    }
    return sb?.toString() ?: text
  }

  /** Escapes text for XML and drops invalid XML characters, lone surrogates, and DEL. */
  fun esc(text: String): String {
    var sb: StringBuilder? = null
    var i = 0
    val n = text.length
    while (i < n) {
      val ch = text[i]
      val code = ch.code
      if (Character.isHighSurrogate(ch)) {
        if (i + 1 < n && Character.isLowSurrogate(text[i + 1])) {
          sb?.append(ch)?.append(text[i + 1])
          i += 2
          continue
        }
        if (sb == null) {
          sb = StringBuilder(n)
          sb.append(text, 0, i)
        }
        i++
        continue
      }
      val rep: String? = when {
        ch == '&' -> "&amp;"
        ch == '<' -> "&lt;"
        ch == '>' -> "&gt;"
        ch == '"' -> "&quot;"
        Character.isLowSurrogate(ch) || isInvalidXmlChar(code) -> ""
        else -> null
      }
      if (rep != null) {
        if (sb == null) {
          sb = StringBuilder(n)
          sb.append(text, 0, i)
        }
        sb.append(rep)
      } else {
        sb?.append(ch)
      }
      i++
    }
    return sb?.toString() ?: text
  }

  fun escText(text: String): String = esc(Entities.decodeEntities(text))

  private val FRACTION: Array<String> = Array(100) { i ->
    when {
      i == 0 -> ""
      i % 10 == 0 -> ".${i / 10}"
      i < 10 -> ".0$i"
      else -> ".$i"
    }
  }

  fun num(value: Double): String {
    val n = floor(value * 100.0 + 0.5).toLong()
    if (n == 0L) return "0"
    if (n > 0L) {
      if (n < 100_000_000_000L) {
        val q = n / 100L
        return "$q${FRACTION[(n - q * 100L).toInt()]}"
      }
    } else if (n > -100_000_000_000L) {
      val m = -n
      val q = m / 100L
      return "-$q${FRACTION[(m - q * 100L).toInt()]}"
    }
    return JsHelpers.jsNumberString(n / 100.0)
  }

  private const val BOLD = " font-weight=\"var(--_w)\""
  private const val ITALIC = " font-style=\"italic\""
  private const val UNDERLINE = " text-decoration=\"underline\""
  private const val MONO = " font-family=\"var(--_fm)\""
  private const val SUB = " baseline-shift=\"sub\" font-size=\"smaller\""
  private const val SUP = " baseline-shift=\"super\" font-size=\"smaller\""

  fun spanStyle(style: Int): String {
    val sb = StringBuilder()
    if ((style and TextStyle.BOLD) != 0) sb.append(BOLD)
    if ((style and TextStyle.ITALIC) != 0) sb.append(ITALIC)
    if ((style and TextStyle.MONO) != 0) sb.append(MONO)
    if ((style and TextStyle.UNDERLINE) != 0) sb.append(UNDERLINE)
    if ((style and TextStyle.SUB) != 0) sb.append(SUB)
    else if ((style and TextStyle.SUP) != 0) sb.append(SUP)
    return sb.toString()
  }

  fun sharedStyle(label: Label): Int {
    var shared = TextStyle.BOLD or TextStyle.ITALIC or TextStyle.MONO
    var any = false
    for (line in label.lines) {
      for (span in line) {
        if (span.icon != null || span.text.isEmpty()) continue
        shared = shared and span.style
        any = true
      }
    }
    return if (any) shared else 0
  }

  fun textStyle(attrs: String, shared: Int): String {
    val sb = StringBuilder(attrs)
    if ((shared and TextStyle.BOLD) != 0 && !attrs.contains(" font-weight=\"")) sb.append(BOLD)
    if ((shared and TextStyle.ITALIC) != 0 && !attrs.contains(" font-style=\"")) sb.append(ITALIC)
    if ((shared and TextStyle.MONO) != 0 && !attrs.contains(" font-family=\"")) sb.append(MONO)
    return sb.toString()
  }

  private val RE_FILL = Pattern.compile(" fill=\"([^\"]*)\"")
  private val RE_STROKE = Pattern.compile(" stroke=\"([^\"]*)\"")
  private val RE_STYLE = Pattern.compile(" style=\"([^\"]*)\"")
  private val RE_STYLE_FILL = Pattern.compile("(?:^|;)\\s*fill:([^;]*)")
  private val RE_STYLE_OPACITY = Pattern.compile("(?:^|;)\\s*opacity:([^;]*)")

  private data class MathLook(val attrs: String, val halo: String? = null)

  private fun mathLook(attrs: String): MathLook {
    val sm = RE_STYLE.matcher(attrs)
    val style = if (sm.find()) sm.group(1) else ""
    val sfm = RE_STYLE_FILL.matcher(style)
    val fm = RE_FILL.matcher(attrs)
    val fill = (if (sfm.find()) sfm.group(1) else if (fm.find()) fm.group(1) else "").trim()
    if (fill == "none") {
      val stm = RE_STROKE.matcher(attrs)
      return MathLook("", if (stm.find()) stm.group(1) else "none")
    }
    val opm = RE_STYLE_OPACITY.matcher(style)
    val opacity = if (opm.find()) opm.group(1).trim() else ""
    val a = (if (fill.isEmpty()) "" else " color=\"$fill\"") +
      (if (opacity.isNotEmpty()) " opacity=\"$opacity\"" else "")
    return MathLook(a)
  }

  private fun mathSvg(math: MathMarkup, box: String, size: Double, attrs: String): String {
    return when (math) {
      is MathMarkup.Svg -> "<svg class=\"pele-math\" $box overflow=\"visible\"$attrs>${math.svg}</svg>"
      is MathMarkup.Html ->
        "<foreignObject class=\"pele-math\" $box overflow=\"visible\"$attrs>" +
          "<div xmlns=\"http://www.w3.org/1999/xhtml\" style=\"display:flex;align-items:center;justify-content:center;width:100%;height:100%;font-size:${num(size)}px;line-height:normal;white-space:nowrap\">${math.html}</div>" +
          "</foreignObject>"
    }
  }

  fun labelSvg(label: Label, cx: Double, cy: Double, attrsIn: String, icons: IconResolver? = null): String {
    val lines = label.lines
    if (lines.isEmpty()) return ""
    val lh = label.lineHeight
    val heights = label.heights
    val shift = label.size * 0.35
    var top = cy - label.height / 2.0
    val only = if (lines.size == 1 && lines[0].size == 1) lines[0][0] else null
    if (only != null && only.icon == null && only.math == null && only.style == 0) {
      return "<text$attrsIn x=\"${num(cx)}\" y=\"${num(top + lh / 2.0 + shift)}\" text-anchor=\"middle\">${esc(only.text)}</text>"
    }
    val shared = sharedStyle(label)
    val given = attrsIn
    var math: MathLook? = null
    val attrs = textStyle(attrsIn, shared)
    val body = StringBuilder()
    val extra = StringBuilder()
    for (i in lines.indices) {
      val line = lines[i]
      val h = heights?.get(i) ?: lh
      val mid = top + h / 2.0
      val y = mid + shift
      var placed = false
      for (span in line) {
        if (span.icon != null || span.math != null) {
          placed = true
          break
        }
      }
      if (placed) {
        var x = cx - label.widths[i] / 2.0
        for (span in line) {
          if (span.math != null) {
            val box = "x=\"${num(x)}\" y=\"${num(mid - span.math.height / 2.0)}\" width=\"${num(span.math.width)}\" height=\"${num(span.math.height)}\""
            if (math == null) math = mathLook(given)
            if (math.halo == null) {
              extra.append(mathSvg(span.math, box, label.size, math.attrs))
            } else {
              extra.append("<rect $box rx=\"2\" fill=\"${math.halo}\"/>")
            }
          } else if (span.icon != null) {
            val side = label.size * 1.1
            val inner = icons?.resolve(span.icon) ?: ""
            extra.append(
              "<svg class=\"pele-icon\" data-icon=\"${escText(span.icon)}\" x=\"${num(x)}\" y=\"${num(mid - side / 2.0)}\" width=\"${num(side)}\" height=\"${num(side)}\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$inner</svg>",
            )
          } else if (span.text.isNotEmpty()) {
            body.append(
              "<tspan x=\"${num(x)}\" y=\"${num(y)}\" text-anchor=\"start\"${spanStyle(span.style and shared.inv())}>${esc(span.text)}</tspan>",
            )
          }
          x += span.width
        }
      } else {
        for (j in line.indices) {
          val span = line[j]
          val pos = if (j == 0) " x=\"${num(cx)}\" y=\"${num(y)}\"" else ""
          body.append("<tspan$pos${spanStyle(span.style and shared.inv())}>${esc(span.text)}</tspan>")
        }
        if (line.isEmpty()) body.append("<tspan x=\"${num(cx)}\" y=\"${num(y)}\"> </tspan>")
      }
      top += h
    }
    return "<text$attrs text-anchor=\"middle\" xml:space=\"preserve\">$body</text>$extra"
  }
}
