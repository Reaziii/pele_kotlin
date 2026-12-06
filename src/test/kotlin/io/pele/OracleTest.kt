package io.pele

import io.pele.detect.DiagramType
import io.pele.text.PeleMetricsMeasurer
import io.pele.types.LinkInfo
import io.pele.types.PelePalette
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode
import io.pele.util.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OracleTest {
  private data class OracleCase(
    val id: String,
    val type: DiagramType,
    val mermaidType: String,
    val width: Int,
    val height: Int,
    val links: List<LinkInfo>,
    val src: String,
    val svg: String,
  )

  private companion object {
    const val FIXED_NOW_EPOCH_MS = 1768478400000L // Date.UTC(2026, 0, 15, 12)
  }

  @Before
  fun setUp() {
    Pele.registerAll()
  }

  private fun loadCases(resourcePath: String): List<OracleCase> {
    val stream = javaClass.getResourceAsStream(resourcePath)
      ?: error("Missing oracle resource: $resourcePath")
    val out = ArrayList<OracleCase>()
    stream.bufferedReader().useLines { lines ->
      for (line in lines) {
        if (line.isBlank()) continue
        val parts = line.split('\t')
        require(parts.size == 8) { "Malformed oracle row in $resourcePath: ${parts.size} cols" }
        val id = parts[0]
        val type = DiagramType.fromId(parts[1]) ?: error("Unknown DiagramType id: ${parts[1]}")
        val mermaidType = parts[2]
        val width = parts[3].toInt()
        val height = parts[4].toInt()
        @Suppress("UNCHECKED_CAST")
        val rawLinks = JsonParser.parse(parts[5]) as List<Map<String, Any?>>
        val links = rawLinks.map { m ->
          LinkInfo(
            id = m["id"] as String,
            href = m["href"] as String,
            internal = m["internal"] as Boolean,
          )
        }
        val src = JsonParser.parse(parts[6]) as String
        val svg = JsonParser.parse(parts[7]) as String
        out.add(OracleCase(id, type, mermaidType, width, height, links, src, svg))
      }
    }
    return out
  }

  private fun verifyOracleSuite(resourcePath: String, maxWidth: Double? = null) {
    val cases = loadCases(resourcePath)
    val registered = DiagramType.entries.filterTo(HashSet()) { Pele.registered(it) }
    if (registered.isEmpty()) return

    val opts = RenderOptions(
      measurer = PeleMetricsMeasurer,
      maxWidth = maxWidth,
      nowEpochMs = FIXED_NOW_EPOCH_MS,
      outputMode = SvgOutputMode.CSS_VARIABLES,
    )
    var tested = 0
    for ((idx, c) in cases.withIndex()) {
      if (c.type !in registered) continue
      tested++
      val res = try {
        Pele.render(c.src, opts)
      } catch (t: Throwable) {
        throw AssertionError("Failed rendering $resourcePath[$idx] id=${c.id} type=${c.type.id}: ${t.message}", t)
      }
      assertEquals("$resourcePath[$idx] id=${c.id} type", c.type, res.type)
      assertEquals("$resourcePath[$idx] id=${c.id} mermaidType", c.mermaidType, res.mermaidType)
      assertEquals("$resourcePath[$idx] id=${c.id} width", c.width, res.width)
      assertEquals("$resourcePath[$idx] id=${c.id} height", c.height, res.height)
      assertEquals("$resourcePath[$idx] id=${c.id} links", c.links, res.links)
      if (res.svg != c.svg) {
        val diffPos = res.svg.zip(c.svg).indexOfFirst { (a, b) -> a != b }.let {
          if (it >= 0) it else minOf(res.svg.length, c.svg.length)
        }
        val expSlice = c.svg.substring(maxOf(0, diffPos - 60), minOf(c.svg.length, diffPos + 120))
        val actSlice = res.svg.substring(maxOf(0, diffPos - 60), minOf(res.svg.length, diffPos + 120))
        assertEquals(
          "SVG mismatch at $resourcePath[$idx] id=${c.id} (type=${c.type.id}) offset=$diffPos\nEXP: ...$expSlice...\nACT: ...$actSlice...",
          c.svg,
          res.svg,
        )
      }
    }
    assertTrue("Expected >0 oracle cases for registered diagrams in $resourcePath", tested > 0)
  }

  @Test
  fun corpusDocsMatchesNodeOracleByteForByte() {
    verifyOracleSuite("/oracle/corpus_docs.tsv")
  }

  @Test
  fun corpusMobileMatchesNodeOracleByteForByte() {
    verifyOracleSuite("/oracle/corpus_mobile.tsv", maxWidth = 320.0)
  }

  @Test
  fun compatSuiteMatchesNodeOracleByteForByte() {
    verifyOracleSuite("/oracle/compat_render.tsv")
  }

  @Test
  fun extraTestsAndReferenceCorpusMatchesNodeOracleByteForByte() {
    verifyOracleSuite("/oracle/extra_render.tsv")
  }

  @Test
  fun flattenedModeProducesStaticSvgAcrossPalettes() {
    val registered = DiagramType.entries.filterTo(HashSet()) { Pele.registered(it) }
    if (registered.isEmpty()) return

    val customPalette = PelePalette(
      bg = "#faf5ff",
      fg = "#2e1065",
      muted = "#6b21a8",
      line = "#3b0764",
      surface = "#f3e8ff",
      surfaceAlt = "#e9d5ff",
      border = "#9333ea",
      accent = "#7e22ce",
      critical = "#be123c",
      radius = 8.0,
      colors = listOf("#7e22ce", "#0284c7", "#059669", "#d97706", "#be123c"),
    )
    val palettes = listOf(PelePalette.LIGHT, PelePalette.DARK, customPalette)
    val firstByType = loadCases("/oracle/corpus_docs.tsv")
      .filter { it.type in registered }
      .distinctBy { it.type }

    assertTrue(firstByType.isNotEmpty())
    for (c in firstByType) {
      for (palette in palettes) {
        val res = Pele.render(
          c.src,
          RenderOptions(
            measurer = PeleMetricsMeasurer,
            nowEpochMs = FIXED_NOW_EPOCH_MS,
            outputMode = SvgOutputMode.FLATTENED,
            palette = palette,
          ),
        )
        assertTrue("${c.type.id} flattened starts with <svg", res.svg.startsWith("<svg "))
        assertTrue("${c.type.id} flattened ends with </svg>", res.svg.endsWith("</svg>"))
        assertFalse("${c.type.id} unresolved var(--", res.svg.contains("var(--"))
        assertFalse("${c.type.id} unresolved color-mix(", res.svg.contains("color-mix("))
        assertFalse("${c.type.id} unresolved calc(", res.svg.contains("calc("))
        assertFalse("${c.type.id} unresolved currentColor", res.svg.contains("currentColor"))
        assertFalse("${c.type.id} unresolved baseline-shift", res.svg.contains("baseline-shift"))
      }
    }
  }
}
