package io.pele

import io.pele.detect.DiagramType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.preprocess.Preprocess
import io.pele.svg.Edges
import io.pele.svg.Flattener
import io.pele.svg.Shapes
import io.pele.svg.SvgBuilder
import io.pele.text.Entities
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.ParseOptions
import io.pele.types.PelePalette
import io.pele.types.RenderOptions
import io.pele.util.UrlSanitizer
import io.pele.util.Yaml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoreUtilsTest {
  @Test
  fun preprocessMatchesReferenceEntityEncodingAndFrontMatter() {
    assertEquals("style A fill:#f9f,stroke:#333", Preprocess.encodeEntities("style A fill:#f9f,stroke:#333;"))
    assertEquals("style A fill:ﬂ°f9f¶ßstroke:#333\nB --> C;", Preprocess.encodeEntities("style A fill:#f9f;stroke:#333;\nB --> C;"))
    assertEquals("A[\"a ﬂ°°35¶ß b ﬂ°quot¶ßcﬂ°quot¶ß\"]", Preprocess.encodeEntities("A[\"a #35; b #quot;c#quot;\"]"))

    val pre = Preprocess.preprocess(
      "---\ntitle: My chart\nconfig:\n  flowchart:\n    curve: linear\n    rankSpacing: 10\n---\n%%{init: {'flowchart': {'rankSpacing': 99}}}%%\ngraph TD\n  A",
    )
    assertEquals("My chart", pre.title)
    assertEquals("graph TD\n  A", pre.text)
    @Suppress("UNCHECKED_CAST")
    val fc = pre.config["flowchart"] as Map<String, Any?>
    assertEquals("linear", fc["curve"])
    assertEquals(99L, (fc["rankSpacing"] as Number).toLong())

    assertEquals(
      "graph TD\nA[\"<span class='x'>hi</span>\"]\n",
      Preprocess.preprocess("graph TD\r\nA[\"<span class=\"x\">hi</span>\"]\r").text,
    )
  }

  @Test
  fun urlSanitizerMatchesUpstreamSecurityRules() {
    assertEquals("https://example.com/", UrlSanitizer.sanitizeUrl("https://example.com"))
    assertEquals("obsidian://open?vault=Notes&file=Idea", UrlSanitizer.sanitizeUrl("obsidian://open?vault=Notes&file=Idea"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("javascript:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("JaVaScRiPt:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("  javascript:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("java\nscript:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("jav&#x09;ascript:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("%6A%61%76%61%73%63%72%69%70%74:alert(1)"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("data:text/html,<script>alert(1)</script>"))
    assertEquals("about:blank", UrlSanitizer.sanitizeUrl("vbscript:msgbox(1)"))
    assertEquals("obsidian://open?vault=V&file=A%26B%23C", UrlSanitizer.sanitizeUrl("obsidian://open?vault=V&file=A%26B%23C"))

    assertNull(UrlSanitizer.linkUrl(UrlSanitizer.sanitizeUrl("fi%6ce:///etc/passwd"), RenderOptions()))
    assertNull(UrlSanitizer.linkUrl(UrlSanitizer.sanitizeUrl("%2F%2Fevil.example/share"), RenderOptions()))
    assertNull(UrlSanitizer.linkUrl(UrlSanitizer.sanitizeUrl("obs%69dian://open"), RenderOptions()))

    for (name in listOf("Note", "Folder\\note", "Note%23heading", "Note#heading", "  Note  ")) {
      assertTrue(name, UrlSanitizer.internalLink(name, RenderOptions()))
    }
    for (name in listOf("javascript:alert(1)", "java\ufffescript:alert(1)", "\\\\nevil.example", "\t/\\nevil.example")) {
      assertFalse(name, UrlSanitizer.internalLink(name, RenderOptions(linkSchemes = listOf("about"))))
    }
  }

  @Test
  fun yamlHandlesNodeMetaFrontMatterAndGuardsDepth() {
    @Suppress("UNCHECKED_CAST")
    val m1 = Yaml.parseYaml("{\nshape: rounded , label: \"DD\"\n}") as Map<String, Any?>
    assertEquals("rounded", m1["shape"])
    assertEquals("DD", m1["label"])

    @Suppress("UNCHECKED_CAST")
    val m2 = Yaml.parseYaml("title: \"Quoted: title\"\ndisplayMode: compact\n") as Map<String, Any?>
    assertEquals("Quoted: title", m2["title"])
    assertEquals("compact", m2["displayMode"])

    try {
      Yaml.parseYaml("{ a: " + "[".repeat(20000) + " }")
      fail("Expected too deep YAML error")
    } catch (e: IllegalArgumentException) {
      assertTrue(e.message!!.contains("too deep", ignoreCase = true))
    }
  }

  @Test
  fun entitiesMeasurerAndBuilderFormatAccurately() {
    assertEquals("a & b \"c\"", Entities.decodeEntities("a &amp; b &quot;c&quot;"))
    assertEquals("a #35; b", Entities.writtenCodes("a ﬂ°°35¶ß b"))
    assertEquals("0", SvgBuilder.num(-0.001))
    assertEquals("12.35", SvgBuilder.num(12.345))
    assertEquals("-1.5", SvgBuilder.num(-1.5))

    val monoW = PeleMetricsMeasurer.width("abc", 16.0, TextStyle.MONO)
    assertEquals(3 * 600 * 16.0 / 1000.0, monoW, 1e-6)
    val label = LabelLayout.layoutLabel("Hello<br/><b>World</b>", markdown = false, measurer = PeleMetricsMeasurer, size = 16.0, maxWidth = 400.0)
    assertEquals(2, label.lines.size)
    assertTrue(label.width > 0.0 && label.height > 0.0)
  }

  @Test
  fun shapesAndEdgesProduceValidGeometry() {
    val sz = Shapes.shapeSize("rect", 80.0, 20.0)
    assertTrue(sz.w >= 80.0 + 2 * Shapes.PAD_X)
    assertEquals(20.0 + 2 * Shapes.PAD_Y, sz.h, 1e-6)
    val path = Edges.routePath(listOf(0.0, 0.0, 0.0, 0.0, 50.0, 0.0, 100.0, 100.0, 0.0), null, 0.0, 7.0)
    assertTrue(path.d.startsWith("M0,0"))
  }

  @Test
  fun flattenerResolvesVariablesColorMixCalcAndInlineStyles() {
    val raw = """
      <svg xmlns="http://www.w3.org/2000/svg" class="pele" viewBox="0 0 100 50" width="100" height="50" style="--_bg:var(--pele-bg,#fff);--_fg:var(--pele-fg,#1f1f1f);--_a:var(--pele-surface-alt,#e6e6e6);--pele-series-1:#123456;font:16px sans-serif;font-family:var(--pele-font,sans-serif)">
        <g fill-opacity="0.5" stroke-opacity="0.8">
          <rect x="0" y="0" width="40" height="20" style="rx:var(--_r);fill:color-mix(in srgb,var(--_a) 50%,var(--_bg));stroke:currentColor;stroke-width:calc(var(--pele-stroke-width) + 2px);"/>
          <text x="20" y="10" style="color:var(--_fg);font-family:var(--_fm)">Hi<tspan baseline-shift="sub" font-size="smaller">2</tspan></text>
        </g>
        <svg class="pele-icon" data-icon="home" x="50" y="10" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor"><path d="M0 0h24"/></svg>
      </svg>
    """.trimIndent()

    val flatLight = Flattener.flatten(raw, PelePalette.LIGHT)
    assertFalse(flatLight.contains("var(--"))
    assertFalse(flatLight.contains("color-mix("))
    assertFalse(flatLight.contains("calc("))
    assertFalse(flatLight.contains("currentColor"))
    assertFalse(flatLight.contains("baseline-shift"))
    assertFalse(flatLight.contains("<svg class=\"pele-icon\""))
    assertTrue(flatLight.contains("fill-opacity=\"0.5\""))
    assertTrue(flatLight.contains("stroke-opacity=\"0.8\""))
    assertTrue(flatLight.contains("font-family=\"Helvetica\""))
    assertTrue(flatLight.contains("font-family=\"Menlo\""))

    val flatDark = Flattener.flatten(raw, PelePalette.DARK)
    assertTrue(flatDark.contains("#dadada"))
  }

  @Test
  fun peleDetectsAndEnforcesLimits() {
    assertEquals(DiagramType.FLOWCHART, Pele.detectType("flowchart LR\n  A --> B"))
    assertEquals(DiagramType.PIE, Pele.detectType("pie\n  \"A\" : 10"))
    try {
      Pele.parse("flowchart LR\n  A --> B", ParseOptions(limit = 5))
      fail("Expected limit PeleError")
    } catch (e: PeleError) {
      assertEquals(PeleErrorCode.LIMIT, e.code)
    }
    try {
      Pele.render("unknown diagram type xyz", RenderOptions())
      fail("Expected unsupported diagram PeleError")
    } catch (e: PeleError) {
      assertEquals(PeleErrorCode.UNSUPPORTED_DIAGRAM, e.code)
    }
  }
}
