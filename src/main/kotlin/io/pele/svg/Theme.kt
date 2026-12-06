package io.pele.svg

import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal data class ResolvedStyle(
  val shape: String,
  val line: String,
  val text: String,
  val stroke: String?,
  val bold: Boolean,
  val italic: Boolean,
  val fontSize: Double?,
)

internal object Theme {
  const val ROOT_STYLE =
    "--_bg:var(--pele-bg,#fff);--_fg:var(--pele-fg,#1f1f1f);--_m:var(--pele-muted,#6e6e6e);" +
      "--_l:var(--pele-line,#1f1f1f);--_s:var(--pele-surface,#f3f3f3);--_a:var(--pele-surface-alt,#e6e6e6);" +
      "--_b:var(--pele-border,#8a8a8a);--_c:var(--pele-accent,#5b7bd5);color:var(--_fg)"

  const val FONT_MONO = "var(--_fm)"
  const val RADIUS = "var(--pele-radius,4px)"
  const val ROUNDED = " style=\"rx:var(--_r)\""
  const val CRITICAL = "var(--pele-critical,#e45756)"

  private val RE_FILL = Pattern.compile("[\";]fill:")

  fun setsFill(shape: String): Boolean = RE_FILL.matcher(shape).find()

  fun rounded(attrs: String): String {
    val at = attrs.indexOf(" style=\"")
    return if (at < 0) attrs + ROUNDED else "${attrs.substring(0, at + 8)}rx:var(--_r);${attrs.substring(at + 8)}"
  }

  private const val FAMILY =
    "(?:\"[^\"'\\\\\\n<>{}();:@]*\"|'[^\"'\\\\\\n<>{}();:@]*'|[\\p{L}\\p{N}_-][\\p{L}\\p{N}_ .-]*)"
  private val RE_FAMILIES = Pattern.compile("^\\s*$FAMILY(?:\\s*,\\s*$FAMILY)*\\s*$")

  private fun families(list: String?, generic: String): String {
    return if (!list.isNullOrEmpty() && RE_FAMILIES.matcher(list).matches()) list else generic
  }

  fun fontStyle(size: Double, family: String?, mono: String?): String {
    return ";--_fm:var(--pele-font-mono,${families(mono, "monospace")});font:${JsHelpers.jsNumberString(size)}px sans-serif;" +
      "letter-spacing:normal;word-spacing:normal;text-transform:none;direction:ltr;" +
      "font-family:var(--pele-font,${families(family, "sans-serif")})"
  }

  private val SHAPE_PROPS = setOf(
    "fill", "fill-opacity", "stroke", "stroke-width", "stroke-dasharray", "stroke-dashoffset",
    "stroke-linecap", "stroke-linejoin", "stroke-opacity", "opacity", "rx", "ry",
  )
  private val TEXT_PROPS = setOf(
    "color", "font-size", "font-family", "font-weight", "font-style", "text-decoration",
    "letter-spacing", "word-spacing", "opacity",
  )
  private val RE_UNSAFE = Pattern.compile(
    "url\\s*\\(|expression\\s*\\(|javascript:|[<>{};\\\\]|@import|image-set|/\\*",
    Pattern.CASE_INSENSITIVE,
  )
  private val RE_IMPORTANT = Pattern.compile("!important", Pattern.CASE_INSENSITIVE)
  private val RE_PX = Pattern.compile("^[\\d.]+(?:px)?$")
  private val RE_CLASS = Pattern.compile("[^\\w-]+")

  val NONE = ResolvedStyle("", "", "", null, bold = false, italic = false, fontSize = null)

  fun resolveStyle(declarations: List<String>): ResolvedStyle {
    if (declarations.isEmpty()) return NONE
    val shape = LinkedHashMap<String, String>()
    val text = LinkedHashMap<String, String>()
    for (decl in declarations) {
      val at = decl.indexOf(':')
      if (at <= 0) continue
      val prop = decl.substring(0, at).trim().lowercase()
      val value = RE_IMPORTANT.matcher(decl.substring(at + 1)).replaceAll("").trim()
      if (value.isEmpty() || RE_UNSAFE.matcher(value).find() || SvgBuilder.stripInvalidXml(value) != value) {
        continue
      }
      if (prop in SHAPE_PROPS) shape[prop] = value
      if (prop in TEXT_PROPS) text[if (prop == "color") "fill" else prop] = value
    }
    if (shape.isEmpty() && text.isEmpty()) return NONE
    val shapeCss = StringBuilder()
    val lineCss = StringBuilder()
    for ((prop, value) in shape) {
      shapeCss.append(prop).append(':').append(value).append(';')
      if (prop != "fill" && prop != "fill-opacity") {
        lineCss.append(prop).append(':').append(value).append(';')
      }
    }
    val textCss = StringBuilder()
    for ((prop, value) in text) {
      textCss.append(prop).append(':').append(value).append(';')
    }
    val weight = text["font-weight"]
    val size = text["font-size"]
    val px = if (size != null && RE_PX.matcher(size).matches()) JsHelpers.jsParseFloat(size) else null
    val weightNum = weight?.let { JsHelpers.jsNumber(it) } ?: Double.NaN
    return ResolvedStyle(
      shape = if (shapeCss.isNotEmpty()) " style=\"${SvgBuilder.esc(shapeCss.toString())}\"" else "",
      line = if (lineCss.isNotEmpty()) " style=\"${SvgBuilder.esc(lineCss.toString())}\"" else "",
      text = if (textCss.isNotEmpty()) " style=\"${SvgBuilder.esc(textCss.toString())}\"" else "",
      stroke = shape["stroke"],
      bold = weight == "bold" || weight == "bolder" || weightNum >= 600.0,
      italic = text["font-style"] == "italic",
      fontSize = if (px != null && px > 0.0 && px <= 200.0) px else null,
    )
  }

  fun classNames(raw: String): String {
    val cleaned = RE_CLASS.matcher(raw).replaceAll(" ").trim()
    return if (cleaned.isEmpty()) "" else " $cleaned"
  }

  private val SERIES = arrayOf(
    "#4c78a8", "#f58518", "#54a24b", "#e45756", "#72b7b2", "#eeca3b", "#b279a2", "#9d755d",
  )

  fun seriesColor(index: Int): String {
    val k = ((index % 8) + 8) % 8
    return "var(--pele-series-${k + 1},${SERIES[k]})"
  }
}
