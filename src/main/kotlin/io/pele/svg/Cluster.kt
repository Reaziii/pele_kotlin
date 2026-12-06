package io.pele.svg

import io.pele.layout.CNode
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.text.Label
import io.pele.types.IconResolver
import io.pele.util.JsHelpers.jsRound
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

internal typealias Crossings = MutableMap<Long, MutableList<Double>>

internal object ClusterSvg {
  fun markCrossings(crossings: Crossings, route: List<Double>) {
    var k = 0
    while (k < route.size) {
      val key = jsRound(route[k + 1]).toLong()
      val list = crossings[key]
      if (list != null) {
        list.add(route[k])
      } else {
        crossings[key] = mutableListOf(route[k])
      }
      k += 3
    }
  }

  fun clusterTitleX(c: CNode, width: Double, crossings: Crossings, pad: Double): Double {
    if (width == 0.0) return c.x
    val top = c.y - c.h / 2.0
    val left = c.x - c.w / 2.0
    val half = width / 2.0
    val candidates = doubleArrayOf(left + pad - 6.0 + half, c.x, left + c.w - pad + 6.0 - half)
    val xs = crossings[jsRound(top).toLong()] ?: return candidates[0]
    var best = candidates[0]
    var bestGap = -1.0
    for (x in candidates) {
      var gap = Double.POSITIVE_INFINITY
      for (cx in xs) {
        if (cx > left && cx < left + c.w) {
          gap = min(gap, abs(cx - x) - half)
        }
      }
      if (gap >= 6.0) return x
      if (gap > bestGap + 0.5) {
        bestGap = gap
        best = x
      }
    }
    return best
  }

  fun titleCrossed(c: CNode, width: Double, x: Double, crossings: Crossings): Boolean {
    val xs = if (width > 0.0) crossings[jsRound(c.y - c.h / 2.0).toLong()] else null
    if (xs == null) return false
    val left = c.x - c.w / 2.0
    for (cx in xs) {
      if (cx > left && cx < left + c.w && abs(cx - x) < width / 2.0 + 4.0) return true
    }
    return false
  }

  fun struckTitle(
    label: Label,
    x: Double,
    y: Double,
    attrs: String,
    id: String,
    nodes: List<CNode>,
    index: Int,
    icons: IconResolver? = null,
  ): String {
    var depth = 1
    var p = nodes[index].parent
    while (p >= 0 && depth < 8) {
      depth++
      p = nodes[p].parent
    }
    val fill = "color-mix(in srgb,var(--_a) ${num(100.0 * (1.0 - 0.5.pow(depth)))}%,var(--_bg))"
    return (
      "<g class=\"pele-cluster-title\" data-id=\"$id\">" +
        labelSvg(label, x, y, " fill=\"none\" stroke=\"$fill\" stroke-width=\"5\" stroke-linejoin=\"round\"", icons) +
        labelSvg(label, x, y, attrs, icons) +
        "</g>"
      )
  }
}
