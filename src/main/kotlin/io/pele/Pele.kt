package io.pele

import io.pele.diagrams.agentflow.AgentflowDiagram
import io.pele.diagrams.architecture.ArchitectureDiagram
import io.pele.diagrams.block.BlockDiagram
import io.pele.diagrams.c4.C4Diagram
import io.pele.diagrams.classdiagram.ClassDiagram
import io.pele.diagrams.cynefin.CynefinDiagram
import io.pele.diagrams.er.ErDiagram
import io.pele.diagrams.eventmodeling.EventModelingDiagram
import io.pele.diagrams.flowchart.FlowchartDiagram
import io.pele.diagrams.gantt.GanttDiagram
import io.pele.diagrams.git.GitDiagram
import io.pele.diagrams.info.InfoDiagram
import io.pele.diagrams.ishikawa.IshikawaDiagram
import io.pele.diagrams.journey.JourneyDiagram
import io.pele.diagrams.kanban.KanbanDiagram
import io.pele.diagrams.mindmap.MindmapDiagram
import io.pele.diagrams.packet.PacketDiagram
import io.pele.diagrams.pie.PieDiagram
import io.pele.diagrams.quadrant.QuadrantDiagram
import io.pele.diagrams.radar.RadarDiagram
import io.pele.diagrams.railroad.RailroadDiagram
import io.pele.diagrams.requirement.RequirementDiagram
import io.pele.diagrams.sankey.SankeyDiagram
import io.pele.diagrams.sequence.SequenceDiagram
import io.pele.diagrams.state.StateDiagram
import io.pele.diagrams.swimlane.SwimlaneDiagram
import io.pele.diagrams.timeline.TimelineDiagram
import io.pele.diagrams.treemap.TreemapDiagram
import io.pele.diagrams.treeview.TreeViewDiagram
import io.pele.diagrams.usecase.UsecaseDiagram
import io.pele.diagrams.venn.VennDiagram
import io.pele.diagrams.wardley.WardleyDiagram
import io.pele.diagrams.xychart.XyChartDiagram
import io.pele.detect.Detected
import io.pele.detect.DiagramType
import io.pele.detect.detectDiagram
import io.pele.errors.Edit
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.inputOffset
import io.pele.errors.locatingIn
import io.pele.preprocess.Preprocess
import io.pele.svg.Flattener
import io.pele.svg.PaletteContext
import io.pele.text.Entities
import io.pele.text.Icons
import io.pele.text.MathContext
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.IconResolver
import io.pele.types.ParseLimits
import io.pele.types.ParseOptions
import io.pele.types.ParsedDiagramModel
import io.pele.types.RenderOptions
import io.pele.types.RenderResult
import io.pele.types.SvgOutputMode
import java.util.concurrent.ConcurrentHashMap

object Pele {
  const val DEFAULT_LIMIT = 50_000
  const val DEFAULT_OUTPUT_LIMIT = 4_000_000
  const val DEFAULT_MAX_EDGES = 5_000

  private val diagrams = ConcurrentHashMap<DiagramType, Diagram<*>>()

  private val ALL_DIAGRAMS: List<Diagram<*>> = listOf(
    InfoDiagram,
    PieDiagram,
    PacketDiagram,
    MindmapDiagram,
    KanbanDiagram,
    IshikawaDiagram,
    JourneyDiagram,
    TimelineDiagram,
    RadarDiagram,
    TreemapDiagram,
    CynefinDiagram,
    TreeViewDiagram,
    SankeyDiagram,
    EventModelingDiagram,
    GitDiagram,
    QuadrantDiagram,
    VennDiagram,
    XyChartDiagram,
    WardleyDiagram,
    ArchitectureDiagram,
    RequirementDiagram,
    RailroadDiagram,
    ErDiagram,
    C4Diagram,
    BlockDiagram,
    GanttDiagram,
    FlowchartDiagram,
    SwimlaneDiagram,
    StateDiagram,
    ClassDiagram,
    SequenceDiagram,
    UsecaseDiagram,
    AgentflowDiagram,
  )

  private val diagramsByType: Map<DiagramType, Diagram<*>> = ALL_DIAGRAMS.associateBy { it.type }

  init {
    registerAll()
  }

  fun register(vararg list: Diagram<*>) {
    for (diagram in list) {
      diagrams[diagram.type] = diagram
    }
  }

  fun register(vararg types: DiagramType) {
    for (type in types) {
      val diagram = diagramsByType[type] ?: continue
      diagrams[type] = diagram
    }
  }

  fun registerAll() {
    for (diagram in ALL_DIAGRAMS) {
      diagrams[diagram.type] = diagram
    }
  }

  fun clearRegistry() {
    diagrams.clear()
  }

  fun registered(type: DiagramType): Boolean = diagrams.containsKey(type)

  fun detectType(text: String): DiagramType? =
    detectDiagram(Preprocess.preprocess(text).text)?.type

  fun supports(text: String): Boolean = try {
    val type = detectType(text)
    type != null && diagrams.containsKey(type)
  } catch (_: PeleError) {
    false
  }

  private fun <T> guarded(run: () -> T): T {
    return try {
      run()
    } catch (_: StackOverflowError) {
      throw PeleError("Diagram is nested too deeply.", PeleErrorCode.LIMIT)
    }
  }

  private fun <T> tagErrors(found: Detected, run: () -> T): T {
    return try {
      run()
    } catch (_: StackOverflowError) {
      throw PeleError(
        "Diagram is nested too deeply.",
        PeleErrorCode.LIMIT,
        PeleErrorInfo(type = found.type.id, mermaidType = found.mermaidType),
      )
    } catch (error: PeleError) {
      if (error.type == null) error.type = found.type.id
      if (error.mermaidType == null) error.mermaidType = found.mermaidType
      val message = Entities.writtenCodes(error.message)
      if (message != error.message) error.updateMessage(message)
      error.snippet = Entities.writtenCodes(error.snippet)
      throw error
    }
  }

  private fun inSource(text: String, keepComments: Boolean): (Int) -> Pair<String, Int> {
    var steps: MutableList<List<Edit>>? = null
    var source = ""
    return { at ->
      val resolvedSteps = steps ?: run {
        val recorded = ArrayList<List<Edit>>()
        val pre = Preprocess.preprocess(text, recorded)
        val body = if (keepComments) pre.withComments else Preprocess.cleanupComments(pre.withComments, recorded)
        Preprocess.encodeEntities(body, recorded)
        source = Preprocess.normalizeLineBreaks(text) + "\n"
        steps = recorded
        recorded
      }
      Pair(source, inputOffset(resolvedSteps, at))
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun parseSource(
    text: String,
    limit: Int = DEFAULT_LIMIT,
    maxEdges: Int = DEFAULT_MAX_EDGES,
    extra: Config? = null,
  ): ParsedDiagramModel {
    if (text.length > limit) {
      throw PeleError("Diagram source is longer than the limit of $limit characters.", PeleErrorCode.LIMIT)
    }
    val pre = Preprocess.preprocess(text)
    val found = detectDiagram(pre.text)
      ?: throw PeleError("No diagram type detected for the given text.", PeleErrorCode.UNSUPPORTED_DIAGRAM)
    val diagram = diagrams[found.type] as? Diagram<Any>
      ?: throw PeleError(
        "Diagram type \"${found.type.id}\" is not supported yet.",
        PeleErrorCode.UNSUPPORTED_DIAGRAM,
        PeleErrorInfo(type = found.type.id, mermaidType = found.mermaidType),
      )
    val config: Config = if (extra != null) {
      LinkedHashMap<String, Any?>(extra.size + pre.config.size).apply {
        putAll(extra)
        putAll(pre.config)
      }
    } else {
      pre.config
    }
    val keepComments = diagram.keepComments
    val parsed = Preprocess.encodeEntities(if (keepComments) pre.withComments else pre.text) + "\n"
    val origin = object : io.pele.errors.Origin {
      private val finder = inSource(text, keepComments)
      override val parsed: String get() = parsed
      override fun find(offset: Int): Pair<String, Int> = finder(offset)
    }
    val model = tagErrors(found) {
      locatingIn(origin) {
        diagram.parse(parsed, config, pre.title, pre.lineOffset, ParseLimits(maxEdges))
      }
    }
    return ParsedDiagramModel(
      model = model,
      type = found.type,
      mermaidType = found.mermaidType,
      diagram = diagram,
      config = config,
    )
  }

  fun parse(text: String, options: ParseOptions = ParseOptions()): ParsedDiagramModel = guarded {
    parseSource(
      text = text,
      limit = options.limit ?: DEFAULT_LIMIT,
      maxEdges = options.maxEdges ?: DEFAULT_MAX_EDGES,
      extra = options.config,
    )
  }

  fun render(source: String, options: RenderOptions = RenderOptions()): RenderResult = guarded {
    val parsed = parseSource(
      text = source,
      limit = options.limit ?: DEFAULT_LIMIT,
      maxEdges = options.maxEdges ?: DEFAULT_MAX_EDGES,
      extra = options.config,
    )
    renderParsed(parsed, options)
  }

  fun render(model: ParsedDiagramModel, options: RenderOptions = RenderOptions()): RenderResult = guarded {
    renderParsed(model, options)
  }

  private fun renderParsed(parsed: ParsedDiagramModel, options: RenderOptions): RenderResult {
    val sectionKey = parsed.diagram.section ?: parsed.type.id
    val section = parsed.config[sectionKey]
    val fixed = section is Map<*, *> && section["useMaxWidth"] == false
    val responsive = options.responsive ?: !fixed
    val icons = options.icons?.let { resolve ->
      IconResolver { name -> resolve.resolve(Entities.decodeEntities(name)) }
    }
    val effectiveOptions = options.copy(responsive = responsive, icons = icons)
    val detected = Detected(parsed.type, parsed.mermaidType)
    val rendered = tagErrors(detected) {
      PaletteContext.withPalette(PaletteContext.palette(parsed.type, parsed.config)) {
        MathContext.withMath(if (parsed.diagram.math) options.math else null) {
          Icons.withIcons(icons) {
            parsed.diagram.render(parsed.model, parsed.config, effectiveOptions)
          }
        }
      }
    }
    val outputLimit = options.outputLimit ?: DEFAULT_OUTPUT_LIMIT
    if (rendered.svg.length > outputLimit) {
      throw PeleError(
        "Diagram output is longer than the limit of $outputLimit characters.",
        PeleErrorCode.LIMIT,
        PeleErrorInfo(type = parsed.type.id, mermaidType = parsed.mermaidType),
      )
    }
    for (link in rendered.links) {
      link.id = Entities.decodeEntities(link.id)
    }
    val svg = when (options.outputMode) {
      SvgOutputMode.CSS_VARIABLES -> rendered.svg
      SvgOutputMode.FLATTENED -> Flattener.flatten(rendered.svg, options.palette)
    }
    return RenderResult(
      type = parsed.type,
      mermaidType = parsed.mermaidType,
      svg = svg,
      width = rendered.width,
      height = rendered.height,
      links = rendered.links,
    )
  }
}
