package io.pele

import io.pele.detect.DiagramType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.text.PeleMetricsMeasurer
import io.pele.types.Config
import io.pele.types.IconResolver
import io.pele.types.MathMarkup
import io.pele.types.MathResolver
import io.pele.types.ParseOptions
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode
import io.pele.util.JsonParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

class SecurityAndApiTest {
  private companion object {
    const val NOW = 1768478400000L

    val ELEMENTS = setOf("svg", "g", "rect", "circle", "ellipse", "polygon", "path", "text", "tspan", "a", "title", "desc", "image")
    val ATTRIBUTES = setOf(
      "xmlns", "class", "viewBox", "width", "height", "style", "font-family", "font-size", "font-weight", "font-style",
      "fill", "fill-opacity", "opacity", "stroke", "stroke-width", "stroke-dasharray", "stroke-linecap", "stroke-linejoin",
      "role", "aria-roledescription", "aria-labelledby", "aria-describedby", "id", "data-id", "data-icon", "data-href",
      "transform", "x", "y", "rx", "ry", "r", "cx", "cy", "d", "points", "text-anchor", "xml:space",
      "href", "target", "rel", "preserveAspectRatio", "pointer-events",
    )
    val STYLE_PROPS = setOf(
      "fill", "fill-opacity", "stroke", "stroke-width", "stroke-dasharray", "stroke-dashoffset", "stroke-linecap",
      "stroke-linejoin", "stroke-opacity", "opacity", "rx", "ry", "font-size", "font-family", "font-weight", "font-style",
      "text-decoration", "letter-spacing", "word-spacing", "max-width",
    )
    val ROOT_STYLES = setOf("height:auto", "color:var(--_fg)", "text-transform:none", "direction:ltr")
    val RE_ROOT_SERIES = Regex("""^--pele-series-[1-8]$""")
    val RE_ROOT_FONT = Regex("""^font:\d+(?:\.\d+)?(?:e[-+]?\d+)?px sans-serif$""")
    val RE_NUMBER = Regex("""^(?:-?\d+(?:\.\d+)?(?:e[-+]?\d+)?|100%)$""")
    val RE_SCRIPT_URL = Regex("""^[\s\u0000-\u001f]*(?:javascript|vbscript|data)\s*:""", RegexOption.IGNORE_CASE)
    val RE_ALLOWED_URL = Regex("""^(?:(?:https?|mailto|tel):|(?![\\/]{2}|[a-z][a-z0-9+.-]*:))""", RegexOption.IGNORE_CASE)
    val RE_TARGET = Regex("""^_(?:self|blank|parent|top)$""")
    val RE_UNSAFE_STYLE = Regex("""url\s*\(|expression|@import|javascript:|[<>{}\\]""", RegexOption.IGNORE_CASE)
    val RE_UNSAFE_PAINT = Regex("""url\s*\(|javascript:""", RegexOption.IGNORE_CASE)
    val RE_HREF_ATTR = Regex(""" href="([^"]*)"""")

    val PAYLOADS = listOf(
      "<script>alert(1)</script>",
      "\"><script>alert(1)</script>",
      "<img src=x onerror=alert(1)>",
      "<svg onload=alert(1)>",
      "javascript:alert(1)",
      "jav&#x09;ascript:alert(1)",
      "data:text/html,<script>alert(1)</script>",
      "vbscript:msgbox(1)",
      "' onload='alert(1)",
      "\" onmouseover=\"alert(1)",
      "#60;script#62;alert(1)#60;/script#62;",
      "#106;avascript:alert(1)",
    )
  }

  private val opts = RenderOptions(measurer = PeleMetricsMeasurer, nowEpochMs = NOW, outputMode = SvgOutputMode.CSS_VARIABLES)

  @Before
  fun setUp() {
    Pele.registerAll()
  }

  @After
  fun tearDown() {
    Pele.registerAll()
  }

  private fun assertInert(svg: String, where: String) {
    assertFalse("$where: contains NaN", svg.contains("NaN"))
    assertFalse("$where: contains Infinity", svg.contains("Infinity"))
    val factory = DocumentBuilderFactory.newInstance().apply {
      isNamespaceAware = false
      setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }
    val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(svg)))
    val nodes = doc.getElementsByTagName("*")
    for (idx in 0 until nodes.length) {
      val el = nodes.item(idx)
      val name = el.nodeName
      assertTrue("$where: disallowed element <$name>", name in ELEMENTS)
      val attrs = el.attributes
      for (aIdx in 0 until attrs.length) {
        val attr = attrs.item(aIdx)
        val aName = attr.nodeName
        val aVal = attr.nodeValue
        assertTrue("$where: disallowed attr $aName on <$name>", aName in ATTRIBUTES)
        if (aName in setOf("x", "y", "width", "height", "r", "cx", "cy", "rx", "ry")) {
          assertTrue("$where: non-numeric $aName=\"$aVal\"", RE_NUMBER.matches(aVal))
        }
        when (aName) {
          "href" -> {
            assertTrue("$where: href on <$name>", name == "a" || name == "image")
            assertFalse("$where: script href=\"$aVal\"", RE_SCRIPT_URL.containsMatchIn(aVal))
            val seen = aVal.replace(Regex("[\\t\\n\\r]"), "").replace(Regex("^[\\u0000-\\u0020]+"), "")
            assertTrue("$where: disallowed scheme in href=\"$aVal\"", RE_ALLOWED_URL.containsMatchIn(seen))
          }
          "target" -> assertTrue("$where: bad target=\"$aVal\"", RE_TARGET.matches(aVal))
          "style" -> {
            assertFalse("$where: unsafe style=\"$aVal\"", RE_UNSAFE_STYLE.containsMatchIn(aVal))
            for (decl in aVal.split(';')) {
              val trimmed = decl.trim()
              if (trimmed.isEmpty()) continue
              val prop = decl.substringBefore(':').trim()
              val root = name == "svg" && (trimmed in ROOT_STYLES || RE_ROOT_FONT.matches(trimmed) || RE_ROOT_SERIES.matches(prop))
              assertTrue("$where: disallowed style property '$prop' in $aVal", root || prop in STYLE_PROPS || prop.startsWith("--_"))
            }
          }
          "fill", "stroke", "font-family", "rx" -> {
            assertFalse("$where: unsafe $aName=\"$aVal\"", RE_UNSAFE_PAINT.containsMatchIn(aVal))
          }
        }
      }
    }
  }

  private fun loadCorpusSampleByType(): Map<DiagramType, List<String>> {
    val stream = javaClass.getResourceAsStream("/oracle/corpus_docs.tsv")!!
    val byType = LinkedHashMap<DiagramType, MutableList<String>>()
    stream.bufferedReader().useLines { lines ->
      for (line in lines) {
        if (line.isBlank()) continue
        val parts = line.split('\t')
        val type = DiagramType.fromId(parts[1])!!
        val src = JsonParser.parse(parts[6]) as String
        byType.getOrPut(type) { mutableListOf() }.add(src)
      }
    }
    return byType
  }

  @Test
  fun selectiveRegistrationAndRegistryLifecycleWork() {
    val flow = "flowchart LR\n  A --> B"
    val pie = "pie\n  \"a\": 1\n  \"b\": 2"

    Pele.clearRegistry()
    assertEquals(DiagramType.FLOWCHART, Pele.detectType(flow))
    assertFalse(Pele.supports(flow))
    assertFalse(Pele.registered(DiagramType.FLOWCHART))

    try {
      Pele.render(flow, opts)
      fail("Expected PeleError")
    } catch (e: PeleError) {
      assertEquals(PeleErrorCode.UNSUPPORTED_DIAGRAM, e.code)
      assertEquals("flowchart", e.type)
      assertEquals("flowchart-v2", e.mermaidType)
    }

    Pele.register(DiagramType.FLOWCHART)
    assertTrue(Pele.registered(DiagramType.FLOWCHART))
    assertTrue(Pele.supports(flow))
    assertFalse(Pele.supports(pie))
    assertEquals(DiagramType.FLOWCHART, Pele.render(flow, opts).type)
  }

  @Test
  fun mermaidTypeAndParseReuseWorkAcrossTypes() {
    val cases = listOf(
      Triple("graph TD\n  A --> B", DiagramType.FLOWCHART, "flowchart-v2"),
      Triple("flowchart LR\n  A --> B", DiagramType.FLOWCHART, "flowchart-v2"),
      Triple("flowchart-elk TD\n  A --> B", DiagramType.FLOWCHART, "flowchart-elk"),
      Triple("classDiagram\n  class A", DiagramType.CLASS, "classDiagram"),
      Triple("classDiagram-v2\n  class A", DiagramType.CLASS, "classDiagram"),
      Triple("stateDiagram\n  [*] --> A", DiagramType.STATE, "stateDiagram"),
      Triple("stateDiagram-v2\n  [*] --> A", DiagramType.STATE, "stateDiagram"),
      Triple("sequenceDiagram\n  A->>B: Hi", DiagramType.SEQUENCE, "sequence"),
      Triple("pie\n  \"a\": 1", DiagramType.PIE, "pie"),
      Triple("usecase-beta\n  actor U", DiagramType.USECASE, "usecase"),
      Triple("agentflow-beta\n  A --> B", DiagramType.AGENTFLOW, "agentflow"),
    )
    for ((src, type, mermaidType) in cases) {
      assertEquals(type, Pele.detectType(src))
      val rendered = Pele.render(src, opts)
      assertEquals(type, rendered.type)
      assertEquals(mermaidType, rendered.mermaidType)

      val model = Pele.parse(src)
      assertEquals(mermaidType, model.mermaidType)
      assertEquals(rendered.svg, Pele.render(model, opts).svg)
      assertEquals(Pele.render(src, opts.copy(maxWidth = 320.0)).svg, Pele.render(model, opts.copy(maxWidth = 320.0)).svg)
    }
  }

  @Test
  fun idPrefixAndConfigIsolationAndTitleWork() {
    val sample = loadCorpusSampleByType()
    assertEquals(DiagramType.entries.toSet(), sample.keys)

    for ((type, sources) in sample) {
      val first = sources.first()
      assertInert(Pele.render(first, opts).svg, "${type.id} default")
      val prefixed = Pele.render(first, opts.copy(idPrefix = "one"))
      for (m in Regex(""" id="([^"]*)"""").findAll(prefixed.svg)) {
        assertTrue("${type.id} bad id ${m.groupValues[1]}", m.groupValues[1].startsWith("one"))
      }
      for (m in Regex("""url\(#([^)]*)\)|href="#([^"]*)"""").findAll(prefixed.svg)) {
        val ref = m.groupValues[1].ifEmpty { m.groupValues[2] }
        assertTrue("${type.id} bad ref $ref", ref.startsWith("one"))
      }
    }

    val src = "flowchart LR\n  A --> B --> C"
    val config: Config = mapOf("flowchart" to mapOf("useMaxWidth" to false))
    assertEquals(Pele.render(src, opts.copy(config = config)).svg, Pele.render(Pele.parse(src, ParseOptions(config = config)), opts).svg)
    assertNotEquals(Pele.render(src, opts).svg, Pele.render(Pele.parse(src, ParseOptions(config = config)), opts).svg)
  }

  @Test
  fun urlSanitizationEntitiesLinksOptionsAndHostilePayloadsAreInert() {
    val templates = listOf(
      "flowchart" to "flowchart LR\n  A --> B\n  click A \"URL\"",
      "flowchart image" to "flowchart LR\n  A@{ img: \"URL\" }",
      "flowchart note" to "flowchart LR\n  A[\"URL\"]:::internal-link",
      "agentflow" to "agentflow-beta\n  A --> B\n  click A \"URL\"",
      "agentflow note" to "agentflow-beta\n  A[\"URL\"]:::internal-link --> B",
      "class" to "classDiagram\n  class A\n  click A href \"URL\"",
      "state" to "stateDiagram-v2\n  A --> B\n  click A href \"URL\"",
      "gantt" to "gantt\n  dateFormat YYYY-MM-DD\n  Task :a, 2024-01-01, 1d\n  click a href \"URL\"",
      "kanban" to "---\nconfig:\n  kanban:\n    ticketBaseUrl: 'URL'\n---\nkanban\n  todo\n    a[Card]@{ ticket: T1 }",
      "c4" to "C4Context\n  Person(a, \"A\", \$link=\"URL\")",
      "er" to "erDiagram\n  A[\"URL\"]:::internal-link",
    )
    val blocked = listOf(
      "file:///etc/passwd",
      "FILE:///etc/passwd",
      "fi%6ce:///etc/passwd",
      "//evil.example/share",
      "smb://evil.example/share",
      "obsidian://open?vault=x",
      "javascript:alert(1)",
      "vbscript:msgbox(1)",
      "data:text/html,<script>alert(1)</script>",
    )

    val entityLinkTemplates = listOf(
      "flowchart" to "flowchart LR\n  A --> B\n  click A \"URL\"",
      "flowchart image" to "flowchart LR\n  A@{ img: \"URL\" }",
      "agentflow" to "agentflow-beta\n  A --> B\n  click A \"URL\"",
      "class" to "classDiagram\n  class A\n  click A href \"URL\"",
      "state" to "stateDiagram-v2\n  A --> B\n  click A href \"URL\"",
      "gantt" to "gantt\n  dateFormat YYYY-MM-DD\n  Task :a, 2024-01-01, 1d\n  click a href \"URL\"",
      "c4" to "C4Context\n  Person(a, \"A\", \$link=\"URL\")",
    )
    for ((name, template) in entityLinkTemplates) {
      for (hidden in listOf("#106;avascript:alert(1)", "&#106;avascript:alert(1)", "java#9;script:alert(1)", "#32;javascript:alert(1)")) {
        val rendered = Pele.render(template.replace("URL", hidden), opts)
        val hrefs = RE_HREF_ATTR.findAll(rendered.svg).map { it.groupValues[1] }.toList()
        assertFalse(
          "$name leaked script href $hrefs",
          hrefs.any { Regex("""^[^#]*script""", RegexOption.IGNORE_CASE).containsMatchIn(it) },
        )
        assertInert(rendered.svg, "$name: $hidden")
      }
    }

    for ((name, template) in templates) {
      for (url in blocked) {
        if (name == "er" && (url.contains('%') || url.contains('\\'))) continue
        val rendered = Pele.render(template.replace("URL", url), opts)
        val hrefs = RE_HREF_ATTR.findAll(rendered.svg).map { it.groupValues[1] }.toList()
        assertTrue("$name leaked blocked href $hrefs for $url", hrefs.isEmpty())
        assertInert(rendered.svg, "$name: $url")
      }
      if (!name.endsWith("image")) {
        val withLink = Pele.render(template.replace("URL", "https://example.com/a"), opts)
        assertTrue("$name missing rel=noopener", withLink.svg.contains(" rel=\"noopener\""))
        val noFollow = Pele.render(template.replace("URL", "https://example.com/a"), opts.copy(linkRel = "noopener nofollow"))
        assertTrue("$name missing custom rel", noFollow.svg.contains(" rel=\"noopener nofollow\""))
        val escapedRel = Pele.render(template.replace("URL", "https://example.com/a"), opts.copy(linkRel = "a\"><script>"))
        assertTrue("$name unescaped rel", escapedRel.svg.contains(" rel=\"a&quot;&gt;&lt;script&gt;\""))
        assertInert(escapedRel.svg, "$name escapedRel")
      }
      val noLinks = Pele.render(template.replace("URL", "https://example.com/a"), opts.copy(links = false, images = false))
      assertFalse("$name should suppress <a", noLinks.svg.contains("<a "))
      assertFalse("$name should suppress <image", noLinks.svg.contains("<image "))
      assertEquals(emptyList<Any>(), noLinks.links)
    }

    // Custom allowed schemes
    val obsidian = Pele.render("flowchart LR\n  A --> B\n  click A \"obsidian://open?vault=x\"", opts.copy(linkSchemes = listOf("obsidian")))
    assertEquals(listOf("obsidian://open?vault=x"), RE_HREF_ATTR.findAll(obsidian.svg).map { it.groupValues[1] }.toList())

    // Disallowed script schemes even if listed in linkSchemes
    for (scheme in listOf("javascript", "data", "vbscript")) {
      val s = Pele.render("flowchart LR\n  A --> B\n  click A \"$scheme:alert(1)\"", opts.copy(linkSchemes = listOf(scheme)))
      assertTrue(RE_HREF_ATTR.findAll(s.svg).toList().isEmpty())
    }

    // Hostile payloads across corpus sample
    val sample = loadCorpusSampleByType()
    for ((type, sources) in sample) {
      val src = sources.first()
      for (payload in PAYLOADS) {
        val variant = src.replace(Regex("\"[^\"\\n]*\"")) { "\"$payload\"" }
        if (variant == src) continue
        try {
          val res = Pele.render(variant, opts)
          assertInert(res.svg, "${type.id}: $payload")
        } catch (_: PeleError) {
          // Syntax/semantic errors on pathological replacements are expected
        }
      }
    }
  }

  @Test
  fun iconsAndMathResolversWork() {
    val withIcon = "flowchart LR\n  A[fa:fa-car Car] --> B[Stop]"
    val plain = Pele.render(withIcon, opts)
    assertFalse(plain.svg.contains("pele-icon"))
    assertEquals(plain.svg, Pele.render(withIcon, opts.copy(icons = IconResolver { null })).svg)
    val drawn = Pele.render(withIcon, opts.copy(icons = IconResolver { """<path d="M1,1H9"/>""" }))
    assertTrue(drawn.svg.contains("<svg class=\"pele-icon\" data-icon=\"fa:fa-car\""))
    assertTrue(drawn.svg.contains("""<path d="M1,1H9"/>"""))

    val mathSrc = "flowchart LR\n  A[\$\$x^2\$\$] --> B[\$\$y\$\$]"
    val withMath = Pele.render(
      mathSrc,
      opts.copy(math = MathResolver { tex, _ -> MathMarkup.Svg("""<path d="M0,0H8" data-tex="$tex"/>""", 12.0, 12.0) }),
    )
    assertTrue(withMath.svg.contains("pele-math"))
    assertNull(Pele.detectType("not a valid diagram header at all"))
  }
}
