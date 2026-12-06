package io.pele

import io.pele.svg.Flattener
import io.pele.text.PeleMetricsMeasurer
import io.pele.types.PelePalette
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FlattenerTest {
  @Before
  fun setUp() {
    Pele.registerAll()
  }

  @Test
  fun flattenerResolvesVariablesMixesCalcBaselineShiftAndNestedSvgs() {
    val raw = """
      <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 100" width="200" height="100" style="--_bg:var(--pele-bg,#ffffff);--_fg:var(--pele-fg,#1f2328);--pele-series-1:#ff0000;font:16px sans-serif" fill="var(--_fg)">
        <g fill-opacity="0.5" font-size="14">
          <rect x="0" y="0" width="50" height="30" rx="var(--_r)" style="fill:color-mix(in srgb,var(--_bg) 70%,var(--pele-accent));stroke:currentColor;stroke-width:calc(2px + 3px);"/>
          <path d="M0,0H10" stroke="var(--pele-series-1,#000)" stroke-opacity="0.5"/>
          <text x="10" y="20">H<tspan baseline-shift="sub" font-size="smaller">2</tspan><tspan baseline-shift="super" font-size="smaller">+</tspan></text>
          <svg class="pele-icon" x="10" y="10" width="20" height="20" viewBox="0 0 24 24" stroke="currentColor"><path d="M1,1H9"/></svg>
        </g>
      </svg>
    """.trimIndent()

    val flat = Flattener.flatten(raw, PelePalette.DARK)
    assertFalse(flat.contains("var(--"))
    assertFalse(flat.contains("color-mix("))
    assertFalse(flat.contains("calc("))
    assertFalse(flat.contains("currentColor"))
    assertFalse(flat.contains("baseline-shift"))
    assertTrue("Expected resolved calc(2px + 3px) -> stroke-width=\"5\"", flat.contains("stroke-width=\"5\""))
    assertTrue("Expected custom root --pele-series-1 resolved to #ff0000", flat.contains("stroke=\"#ff0000\""))
    assertTrue("Expected nested icon <svg> transformed into <g>", flat.contains("<g class=\"pele-icon\""))
  }

  @Test
  fun defaultRenderUsesFlattenedModeCleanly() {
    val res = Pele.render(
      "agentflow-beta LR\n  A[Start] --> B[End]",
      RenderOptions(measurer = PeleMetricsMeasurer, outputMode = SvgOutputMode.FLATTENED, palette = PelePalette.DARK),
    )
    assertFalse(res.svg.contains("var(--"))
    assertFalse(res.svg.contains("color-mix("))
    assertFalse(res.svg.contains("calc("))
    assertTrue(res.svg.contains(PelePalette.DARK.bg) || res.svg.contains(PelePalette.DARK.fg))
  }
}
