package io.pele.diagrams.classdiagram

import io.pele.svg.Edges.marker
import io.pele.svg.Edges.markerTrim
import io.pele.svg.SvgBuilder.num

internal object ClassMarkers {
  private const val TRIANGLE = 12.0
  private const val DIAMOND = 16.0
  private const val HALF = 6.0
  private const val RING = 5.0

  fun classMarkerTrim(type: String): Double = when (type) {
    "extension" -> TRIANGLE
    "composition", "aggregation" -> DIAMOND
    "lollipop" -> 2.0 * RING
    "dependency" -> markerTrim("arrow_point")
    else -> 0.0
  }

  fun classMarker(type: String, x: Double, y: Double, dx: Double, dy: Double, color: String): String {
    val nx = -dy
    val ny = dx
    return when (type) {
      "extension" -> {
        val bx = x - dx * TRIANGLE
        val by = y - dy * TRIANGLE
        "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L${num(bx + nx * HALF)},${num(by + ny * HALF)}L${num(bx - nx * HALF)},${num(by - ny * HALF)}Z\" stroke-linejoin=\"round\"/>"
      }
      "composition", "aggregation" -> {
        val mx = x - (dx * DIAMOND) / 2.0
        val my = y - (dy * DIAMOND) / 2.0
        val half = HALF - 1.0
        "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L${num(mx + nx * half)},${num(my + ny * half)}L${num(x - dx * DIAMOND)},${num(y - dy * DIAMOND)}L${num(mx - nx * half)},${num(my - ny * half)}Z\" stroke-linejoin=\"round\"${if (type == "composition") " fill=\"$color\"" else ""}/>"
      }
      "lollipop" -> "<circle class=\"pele-marker\" cx=\"${num(x - dx * RING)}\" cy=\"${num(y - dy * RING)}\" r=\"${RING.toInt()}\"/>"
      "dependency" -> marker("arrow_point", x, y, dx, dy, color)
      else -> ""
    }
  }
}
