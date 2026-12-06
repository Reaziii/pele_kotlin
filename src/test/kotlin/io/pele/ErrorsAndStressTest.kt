package io.pele

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.types.ParseOptions
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ErrorsAndStressTest {
  private val opts = RenderOptions(measurer = PeleMetricsMeasurer, outputMode = SvgOutputMode.CSS_VARIABLES)
  private val big = RenderOptions(
    measurer = PeleMetricsMeasurer,
    limit = Int.MAX_VALUE,
    maxEdges = Int.MAX_VALUE,
    outputMode = SvgOutputMode.CSS_VARIABLES,
  )

  @Before
  fun setUp() {
    Pele.registerAll()
  }

  private fun expectPeleError(expectedCode: PeleErrorCode, block: () -> Unit): PeleError {
    try {
      block()
    } catch (e: PeleError) {
      assertEquals("Wrong PeleErrorCode: ${e.message}", expectedCode, e.code)
      return e
    }
    throw AssertionError("Expected PeleError($expectedCode)")
  }

  @Test
  fun errorCodesAndLocationMetadataArePopulated() {
    val syn = expectPeleError(PeleErrorCode.SYNTAX) { Pele.render("flowchart LR\n  A -->", opts) }
    assertEquals("flowchart", syn.type)
    assertEquals("flowchart-v2", syn.mermaidType)
    assertTrue(syn.line > 0)

    val outLim = expectPeleError(PeleErrorCode.LIMIT) {
      Pele.render("classDiagram\n  class A", opts.copy(outputLimit = 10))
    }
    assertEquals("class", outLim.type)
    assertEquals("classDiagram", outLim.mermaidType)

    val unsup = expectPeleError(PeleErrorCode.UNSUPPORTED_DIAGRAM) { Pele.render("not a diagram", opts) }
    assertEquals(null, unsup.type)
    assertEquals(null, unsup.mermaidType)

    val lim = expectPeleError(PeleErrorCode.LIMIT) { Pele.parse("graph TD\n  A", ParseOptions(limit = 5)) }
    assertEquals(null, lim.mermaidType)

    val badJson = expectPeleError(PeleErrorCode.SYNTAX) {
      Pele.render("usecase-beta\n  json d@{ bad: true }", opts)
    }
    assertEquals("usecase", badJson.type)
    assertTrue(badJson.line >= 2)
  }

  @Test
  fun enforcesEdgeAndOutputLimitsWithoutBypass() {
    val aIds = (0 until 2000).joinToString(" & ") { "a$it" }
    val bIds = (0 until 2000).joinToString(" & ") { "b$it" }
    val product = "$aIds --> $bIds"

    for (src in listOf("flowchart LR\n$product", "agentflow-beta LR\n$product")) {
      val started = System.nanoTime()
      val err = expectPeleError(PeleErrorCode.LIMIT) { Pele.render(src, opts) }
      assertTrue(err.message.contains("Edge limit exceeded"))
      val elapsedMs = (System.nanoTime() - started) / 1_000_000
      assertTrue("Refusing edge product took too long: ${elapsedMs}ms", elapsedMs < 2000)
    }

    val chain = "flowchart LR\n" + (0 until 11).joinToString("\n") { "N$it --> N${it + 1}" }
    val raised = "---\nconfig:\n  maxEdges: 100000\n  flowchart:\n    maxEdges: 100000\n---\n%%{init: {'maxEdges': 100000}}%%\n$chain"
    expectPeleError(PeleErrorCode.LIMIT) { Pele.render(raised, opts.copy(maxEdges = 10)) }
    expectPeleError(PeleErrorCode.LIMIT) { Pele.parse(chain, ParseOptions(maxEdges = 10)) }

    val exact = Pele.render(chain, opts)
    Pele.render(chain, opts.copy(outputLimit = exact.svg.length))
    expectPeleError(PeleErrorCode.LIMIT) { Pele.render(chain, opts.copy(outputLimit = exact.svg.length - 1)) }
  }

  @Test
  fun worstCaseStressInputsFinishQuicklyAndSafely() {
    val n = 50_000
    val cases: List<Pair<String, () -> Unit>> = listOf(
      "edges crossing 1000 nested subgraphs" to {
        val sb = StringBuilder("flowchart TD\n")
        for (i in 0 until 1000) sb.append("subgraph g").append(i).append('\n')
        sb.append("inner\n")
        repeat(1000) { sb.append("end\n") }
        for (i in 0 until 2000) sb.append("out").append(i % 50).append(" --> inner\n")
        Pele.render(sb.toString(), big)
      },
      "20000 nested subgraphs parsed" to {
        Pele.parse("graph TD\n" + "subgraph s\n".repeat(20000) + "A\n" + "end\n".repeat(20000), ParseOptions(limit = Int.MAX_VALUE, maxEdges = Int.MAX_VALUE))
      },
      "3000 nested subgraphs rendered" to {
        val sb = StringBuilder("graph TD\n")
        for (i in 0 until 3000) sb.append("subgraph s").append(i).append('\n')
        sb.append("A-->B\n")
        repeat(3000) { sb.append("end\n") }
        Pele.render(sb.toString(), big)
      },
      "deeply bracketed metadata" to {
        Pele.parse("graph TD\nA@{ a: " + "[".repeat(20000) + " }\n", ParseOptions(limit = Int.MAX_VALUE, maxEdges = Int.MAX_VALUE))
      },
      "50000 char label" to {
        Pele.render("graph TD\nA[\"" + "word ".repeat(n / 5) + "\"]", big)
      },
      "50000 char entity-encoded link" to {
        Pele.render("graph TD\nA\nclick A \"&" + "#38;".repeat(n / 4) + "x\"", big)
      },
      "2000 parallel edges + 2000 self-loops" to {
        Pele.render("graph TD\n" + "A-->B\n".repeat(2000) + "A-->A\n".repeat(2000), big)
      },
      "complete graph of 60" to {
        val sb = StringBuilder("graph TD\n")
        for (i in 0 until 60) for (j in i + 1 until 60) sb.append('n').append(i).append("-->n").append(j).append('\n')
        Pele.render(sb.toString(), big)
      },
    )

    for ((name, run) in cases) {
      val started = System.nanoTime()
      try {
        run()
      } catch (_: PeleError) {
        // Expected on invalid inputs such as deeply bracketed metadata
      }
      val ms = (System.nanoTime() - started) / 1_000_000
      assertTrue("Stress case '$name' exceeded 3000ms (${ms}ms)", ms < 3000)
    }
  }

  @Test
  fun customTextMeasurerDrivesLayoutDimensions() {
    val wideMeasurer = TextMeasurer { text, size, _ -> text.length * size * 1.4 }
    val normal = Pele.render("flowchart LR\n  A[Hello World] --> B[End]", opts)
    val wide = Pele.render(
      "flowchart LR\n  A[Hello World] --> B[End]",
      opts.copy(measurer = wideMeasurer),
    )
    assertTrue("Expected custom TextMeasurer to produce wider layout (${wide.width} vs ${normal.width})", wide.width > normal.width)
  }
}
