package io.pele.diagrams.common

import io.pele.svg.SvgBuilder
import io.pele.types.IconResolver

internal object IconSvg {
  fun iconSvg(name: String, x: Double, y: Double, side: Double, icons: IconResolver?): String {
    val inner = icons?.resolve(name) ?: ""
    return "<svg class=\"pele-icon\" data-icon=\"${SvgBuilder.escText(name)}\" x=\"${SvgBuilder.num(x)}\" y=\"${SvgBuilder.num(y)}\" width=\"${SvgBuilder.num(side)}\" height=\"${SvgBuilder.num(side)}\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$inner</svg>"
  }
}
