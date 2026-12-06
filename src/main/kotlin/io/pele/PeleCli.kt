package io.pele

import io.pele.errors.PeleError
import io.pele.text.PeleMetricsMeasurer
import io.pele.types.PelePalette
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode
import io.pele.util.JsonParser
import java.io.File
import kotlin.system.exitProcess

/**
 * Minimal CLI entrypoint for rendering Mermaid source files with pure-Kotlin [Pele].
 */
object PeleCli {
  @JvmStatic
  fun main(args: Array<String>) {
    if (args.isEmpty() || args[0] == "--help" || args[0] == "-h") {
      System.err.println(
        "Usage: io.pele.PeleCli <input.mmd> <output.svg> [--mode css|flattened] [--palette light|dark] [--max-width N] [--now EPOCH_MS]",
      )
      exitProcess(if (args.isEmpty()) 1 else 0)
    }

    if (args[0] == "--bench") {
      val tsvPath = args.getOrNull(1) ?: error("Missing TSV path after --bench")
      runBenchmark(File(tsvPath))
      return
    }

    val inputFile = File(args[0])
    if (!inputFile.isFile) {
      System.err.println("Input file not found: ${inputFile.path}")
      exitProcess(1)
    }

    val positional = ArrayList<String>()
    var mode = SvgOutputMode.CSS_VARIABLES
    var palette = PelePalette.LIGHT
    var maxWidth: Double? = null
    var nowEpochMs: Long? = null

    var i = 0
    while (i < args.size) {
      when (args[i]) {
        "--mode" -> {
          val v = args.getOrNull(++i)?.lowercase()
          mode = when (v) {
            "css", "css_variables" -> SvgOutputMode.CSS_VARIABLES
            "flat", "flattened" -> SvgOutputMode.FLATTENED
            else -> error("Unknown mode: $v")
          }
        }
        "--palette" -> {
          val v = args.getOrNull(++i)?.lowercase()
          palette = when (v) {
            "light" -> PelePalette.LIGHT
            "dark" -> PelePalette.DARK
            else -> error("Unknown palette: $v")
          }
        }
        "--max-width" -> maxWidth = args.getOrNull(++i)?.toDoubleOrNull()
        "--now" -> nowEpochMs = args.getOrNull(++i)?.toLongOrNull()
        else -> positional.add(args[i])
      }
      i++
    }

    val source = inputFile.readText(Charsets.UTF_8)
    val options = RenderOptions(
      measurer = PeleMetricsMeasurer,
      maxWidth = maxWidth,
      nowEpochMs = nowEpochMs,
      outputMode = mode,
      palette = palette,
    )

    val startedNs = System.nanoTime()
    val result = try {
      Pele.render(source, options)
    } catch (e: PeleError) {
      System.err.println("PeleError [${e.code.id}]${if (e.type != null) " (${e.type})" else ""}: ${e.message}")
      exitProcess(2)
    }
    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000.0

    val outFile = positional.getOrNull(1)?.let { File(it) }
    if (outFile != null) {
      outFile.parentFile?.mkdirs()
      outFile.writeText(result.svg, Charsets.UTF_8)
      println(
        "kotlin: type=${result.type.id} (${result.mermaidType}) size=${result.width}x${result.height} bytes=${result.svg.toByteArray().size} time=${"%.2f".format(elapsedMs)}ms -> ${outFile.path}",
      )
    } else {
      print(result.svg)
    }
  }

  private fun runBenchmark(tsvFile: File) {
    val sources = tsvFile.readLines(Charsets.UTF_8)
      .filter { it.isNotBlank() }
      .map { JsonParser.parse(it.split('\t')[6]) as String }

    val opts = RenderOptions(
      measurer = PeleMetricsMeasurer,
      nowEpochMs = 1768478400000L,
      outputMode = SvgOutputMode.CSS_VARIABLES,
    )
    // Warmup passes for JIT
    repeat(3) {
      for (src in sources) Pele.render(src, opts)
    }
    val iterations = 5
    val started = System.nanoTime()
    var bytes = 0L
    repeat(iterations) {
      for (src in sources) {
        bytes += Pele.render(src, opts).svg.length
      }
    }
    val totalMs = (System.nanoTime() - started) / 1_000_000.0
    val perPassMs = totalMs / iterations
    val perDiagramMs = perPassMs / sources.size
    println(
      "JVM Pele benchmark: ${sources.size} diagrams x $iterations runs | avg_pass=${"%.2f".format(perPassMs)}ms | avg_diagram=${"%.4f".format(perDiagramMs)}ms | bytes/pass=${bytes / iterations}",
    )
  }
}
