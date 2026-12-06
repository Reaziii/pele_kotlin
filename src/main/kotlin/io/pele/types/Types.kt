package io.pele.types

import io.pele.detect.DiagramType
import io.pele.text.TextMeasurer

typealias Config = Map<String, Any?>
typealias MutableConfig = MutableMap<String, Any?>

fun interface IconResolver {
  fun resolve(name: String): String?
}

sealed interface MathMarkup {
  val width: Double
  val height: Double

  data class Svg(val svg: String, override val width: Double, override val height: Double) : MathMarkup
  data class Html(val html: String, override val width: Double, override val height: Double) : MathMarkup
}

fun interface MathResolver {
  fun resolve(tex: String, size: Double): MathMarkup?
}

enum class MonospacePart(val id: String) {
  MEMBERS("members"),
  ATTRIBUTES("attributes"),
  FILES("files"),
  MESSAGES("messages"),
}

enum class SvgOutputMode {
  FLATTENED,
  CSS_VARIABLES,
}

data class PelePalette(
  val bg: String = "#ffffff",
  val fg: String = "#1f1f1f",
  val fgOnLight: String? = null,
  val fgOnDark: String? = null,
  val muted: String? = null,
  val line: String? = null,
  val surface: String? = null,
  val surfaceAlt: String = "#e6e6e6",
  val border: String? = null,
  val accent: String? = null,
  val code: String? = null,
  val critical: String = "#e45756",
  val radius: Double = 4.0,
  val strokeWidth: Double = 1.25,
  val thickStrokeWidth: Double = 2.5,
  val hairlineStrokeWidth: Double = 0.5,
  val fontFamily: String = "Helvetica,Arial,sans-serif",
  val monoFontFamily: String = "Menlo,Monaco,Consolas,monospace",
  val colors: List<String> = DEFAULT_SERIES,
) {
  companion object {
    val DEFAULT_SERIES: List<String> = listOf(
      "#4c78a8",
      "#f58518",
      "#54a24b",
      "#e45756",
      "#72b7b2",
      "#eeca3b",
      "#b279a2",
      "#9d755d",
    )

    val LIGHT: PelePalette = PelePalette(
      bg = "#ffffff",
      fg = "#1f1f1f",
      muted = "#6e6e6e",
      line = "#1f1f1f",
      surface = "#f3f3f3",
      surfaceAlt = "#e6e6e6",
      border = "#8a8a8a",
      accent = "#5b7bd5",
      critical = "#e45756",
      radius = 4.0,
    )

    val DARK: PelePalette = PelePalette(
      bg = "#1e1e1e",
      fg = "#dadada",
      muted = "#999999",
      line = "#dadada",
      surface = "#262626",
      surfaceAlt = "#2f2f2f",
      border = "#666666",
      accent = "#7594e8",
      critical = "#e45756",
      radius = 4.0,
    )
  }
}

data class ParseOptions(
  val limit: Int? = null,
  val maxEdges: Int? = null,
  val config: Config? = null,
)

data class RenderOptions(
  val measurer: TextMeasurer? = null,
  val fontFamily: String? = null,
  val fontFamilyMono: String? = null,
  val monospace: Set<MonospacePart>? = null,
  val fontSize: Double? = null,
  val idPrefix: String? = null,
  val responsive: Boolean? = null,
  val maxWidth: Double? = null,
  val autoDirection: Boolean? = null,
  val directionBreakpoint: Double? = null,
  val padding: Double? = null,
  val limit: Int? = null,
  val outputLimit: Int? = null,
  val maxEdges: Int? = null,
  val linkSchemes: List<String>? = null,
  val imageSchemes: List<String>? = null,
  val links: Boolean? = null,
  val images: Boolean? = null,
  val linkRel: String? = null,
  val icons: IconResolver? = null,
  val math: MathResolver? = null,
  val config: Config? = null,
  val nowEpochMs: Long? = null,
  val outputMode: SvgOutputMode = SvgOutputMode.FLATTENED,
  val palette: PelePalette = PelePalette.LIGHT,
)

data class LinkInfo(
  var id: String,
  val href: String,
  val internal: Boolean,
)

data class Rendered(
  val svg: String,
  val width: Int,
  val height: Int,
  val links: MutableList<LinkInfo>,
)

data class RenderResult(
  val type: DiagramType,
  val mermaidType: String,
  val svg: String,
  val width: Int,
  val height: Int,
  val links: List<LinkInfo>,
)

data class ParseLimits(val maxEdges: Int)

interface DiagramModel {
  val type: DiagramType
}

class ParsedDiagramModel internal constructor(
  val model: Any,
  val type: DiagramType,
  val mermaidType: String,
  internal val diagram: Diagram<Any>,
  internal val config: Config,
)

interface Diagram<Model : Any> {
  val type: DiagramType
  val section: String? get() = null
  val keepComments: Boolean get() = false
  val math: Boolean get() = false

  fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): Model

  fun render(
    model: Model,
    config: Config,
    options: RenderOptions,
  ): Rendered
}
