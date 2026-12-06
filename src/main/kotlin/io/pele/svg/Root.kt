package io.pele.svg

import io.pele.types.RenderOptions
import java.util.regex.Pattern

internal data class Accessible(val accTitle: String? = null, val accDescr: String? = null)

internal object Root {
  private val WEIGHTS = arrayOf("tw" to "title", "hw" to "heading", "w" to "bold")
  private val RE_USED = Pattern.compile("var\\(--_(r|tw|hw|w)\\)")

  fun svgDocument(
    type: String,
    width: Int,
    height: Int,
    fontSize: Double,
    options: RenderOptions,
    acc: Accessible,
    content: String,
  ): String {
    val prefix = SvgBuilder.esc(options.idPrefix ?: "pele")
    val head = StringBuilder()
    val aria = StringBuilder()
    if (!acc.accTitle.isNullOrEmpty()) {
      head.append("<title id=\"$prefix-title\">${SvgBuilder.escText(acc.accTitle)}</title>")
      aria.append(" aria-labelledby=\"$prefix-title\"")
    }
    if (!acc.accDescr.isNullOrEmpty()) {
      head.append("<desc id=\"$prefix-desc\">${SvgBuilder.escText(acc.accDescr)}</desc>")
      aria.append(" aria-describedby=\"$prefix-desc\"")
    }
    val fit = if (options.responsive == false) "" else "max-width:100%;height:auto;"
    val used = HashSet<String>()
    val m = RE_USED.matcher(content)
    while (m.find()) {
      used.add(m.group(1))
      if (used.size == 4) break
    }
    val weights = StringBuilder()
    if ("r" in used) weights.append(";--_r:${Theme.RADIUS}")
    for ((alias, name) in WEIGHTS) {
      if (alias in used) weights.append(";--_$alias:var(--pele-$name-weight,bold)")
    }
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" class=\"pele pele-$type\" viewBox=\"0 0 $width $height\" width=\"$width\" height=\"$height\" style=\"$fit${Theme.ROOT_STYLE}$weights${SvgBuilder.esc(Theme.fontStyle(fontSize, options.fontFamily, options.fontFamilyMono))}${PaletteContext.paletteStyle()}\" fill=\"var(--_fg)\" role=\"graphics-document document\" aria-roledescription=\"$type\"$aria>$head$content</svg>"
  }
}
