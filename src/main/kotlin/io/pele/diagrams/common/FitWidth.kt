package io.pele.diagrams.common

import io.pele.types.RenderOptions
import io.pele.types.Rendered
import kotlin.math.max
import kotlin.math.min

internal object FitWidth {
  private const val BREAKPOINT = 640.0

  fun fitWidth(
    options: RenderOptions,
    natural: Double,
    least: Double,
    draw: (plot: Double, narrow: Boolean) -> Rendered,
  ): Rendered {
    var result = draw(natural, false)
    val available = options.maxWidth
    if (available == null || !(available > 0.0) || result.width <= available) return result
    val floorVal = min(least, natural)
    var plot = natural
    result = draw(plot, true)
    var round = 0
    while (round < 3 && result.width > available && plot > floorVal) {
      plot = max(floorVal, plot - (result.width - available))
      result = draw(plot, true)
      round++
    }
    return result
  }

  fun titleRoom(options: RenderOptions): Double {
    val available = options.maxWidth
    return if (available != null && available > 0.0) max(80.0, available - 2.0 * (options.padding ?: 8.0)) else 4000.0
  }

  fun capWidth(options: RenderOptions, natural: Double, least: Double, around: Double = 0.0): Double {
    val available = options.maxWidth
    if (available == null || !(available > 0.0)) return natural
    return max(min(least, natural), min(natural, available - around))
  }

  fun turnToFit(options: RenderOptions, draw: (down: Boolean) -> Rendered): Rendered {
    val across = draw(false)
    val available = options.maxWidth
    if (options.autoDirection == false || available == null || !(available > 0.0) || across.width <= available) {
      return across
    }
    val breakpoint = options.directionBreakpoint
    val bp = if (breakpoint != null && breakpoint > 0.0) breakpoint else BREAKPOINT
    if (available >= bp) return across
    val down = draw(true)
    return if (down.width < across.width) down else across
  }

  fun runsAcross(direction: String?): Boolean = direction == "LR" || direction == "RL"

  fun tighten(options: RenderOptions, draw: (tight: Boolean) -> Rendered): Rendered {
    val loose = draw(false)
    val available = options.maxWidth
    if (available == null || !(available > 0.0) || loose.width <= available) return loose
    val tight = draw(true)
    return if (tight.width < loose.width) tight else loose
  }
}
