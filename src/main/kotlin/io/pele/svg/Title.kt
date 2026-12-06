package io.pele.svg

import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.MathContext
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import kotlin.math.ceil
import kotlin.math.max

internal data class Titled(val width: Double, val height: Double, val content: String)

internal object TitleSvg {
  fun titleLabel(title: String?, measurer: TextMeasurer, size: Double, maxWidth: Double): Label {
    return MathContext.withoutMath {
      LabelLayout.layoutLabel(title, false, measurer, size, maxWidth, TextStyle.BOLD)
    }
  }

  fun withTitle(
    title: String?,
    measurer: TextMeasurer,
    size: Double,
    pad: Double,
    width: Double,
    height: Double,
    content: String,
  ): Titled {
    val label = titleLabel(title, measurer, size, 4000.0)
    if (label.height == 0.0) return Titled(width, height, content)
    val shift = label.height + 12.0
    val full = max(width, ceil(label.width + 2.0 * pad))
    return Titled(
      width = full,
      height = ceil(height + shift),
      content = SvgBuilder.labelSvg(label, full / 2.0, pad + label.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${SvgBuilder.num((full - width) / 2.0)},${SvgBuilder.num(shift)})\">$content</g>",
    )
  }
}
