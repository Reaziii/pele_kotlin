package io.pele.diagrams.wardley

import io.pele.detect.DiagramType
import io.pele.diagrams.common.AccDescr
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.Scanner
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.SvgBuilder.sharedStyle
import io.pele.svg.SvgBuilder.spanStyle
import io.pele.svg.SvgBuilder.textStyle
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal class WardleyNode(
  val id: String,
  val label: String,
  var x: Double? = null,
  var y: Double? = null,
  var className: String? = null,
  var labelOffsetX: Double? = null,
  var labelOffsetY: Double? = null,
  var inPipeline: Boolean = false,
  var isPipelineParent: Boolean = false,
  var inertia: Boolean = false,
  var sourceStrategy: String? = null,
)

internal class WardleyLink(
  val source: String,
  val target: String,
  val dashed: Boolean = false,
  val label: String? = null,
  val flow: String? = null,
)

internal class WardleyTrend(val nodeId: String, val targetX: Double, val targetY: Double)
internal class WardleyPipeline(val nodeId: String, val componentIds: MutableList<String> = ArrayList())
internal class WardleyAnnotation(val number: Int, val coordinates: List<Pair<Double, Double>>, val text: String? = null)
internal class WardleyNote(val text: String, val x: Double, val y: Double)
internal class WardleyForce(val name: String, val x: Double, val y: Double)

internal class WardleyAxesConfig(
  var xLabel: String? = null,
  var yLabel: String? = null,
  var stages: List<String>? = null,
  var stageBoundaries: List<Double>? = null,
)

internal class WardleyModel(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val nodes: List<WardleyNode>,
  val links: List<WardleyLink>,
  val trends: List<WardleyTrend>,
  val pipelines: List<WardleyPipeline>,
  val annotations: List<WardleyAnnotation>,
  val notes: List<WardleyNote>,
  val accelerators: List<WardleyForce>,
  val deaccelerators: List<WardleyForce>,
  val annotationsBox: Pair<Double, Double>?,
  val axes: WardleyAxesConfig,
  val size: Pair<Double, Double>?,
)

private class WardleyBuilder {
  private val nodes = LinkedHashMap<String, WardleyNode>()
  private var labels: HashMap<String, String>? = null
  private val links = ArrayList<WardleyLink>()
  private val trends = LinkedHashMap<String, WardleyTrend>()
  private val pipelines = LinkedHashMap<String, WardleyPipeline>()
  private val annotations = ArrayList<WardleyAnnotation>()
  private val notes = ArrayList<WardleyNote>()
  private val accelerators = ArrayList<WardleyForce>()
  private val deaccelerators = ArrayList<WardleyForce>()
  private var annotationsBox: Pair<Double, Double>? = null
  private var axes = WardleyAxesConfig()
  private var size: Pair<Double, Double>? = null

  fun addNode(
    id: String,
    label: String,
    x: Double? = null,
    y: Double? = null,
    className: String? = null,
    labelOffsetX: Double? = null,
    labelOffsetY: Double? = null,
    inertia: Boolean? = null,
    sourceStrategy: String? = null,
  ) {
    val existing = nodes[id]
    val merged = WardleyNode(
      id = id,
      label = label,
      x = x ?: existing?.x,
      y = y ?: existing?.y,
      className = className ?: existing?.className,
      labelOffsetX = labelOffsetX ?: existing?.labelOffsetX,
      labelOffsetY = labelOffsetY ?: existing?.labelOffsetY,
      inPipeline = existing?.inPipeline ?: false,
      isPipelineParent = existing?.isPipelineParent ?: false,
      inertia = inertia ?: existing?.inertia ?: false,
      sourceStrategy = sourceStrategy ?: existing?.sourceStrategy,
    )
    nodes[id] = merged
    labels = null
  }

  fun addLink(link: WardleyLink) {
    links.add(link)
  }

  fun addTrend(trend: WardleyTrend) {
    trends[trend.nodeId] = trend
  }

  fun startPipeline(nodeId: String) {
    pipelines[nodeId] = WardleyPipeline(nodeId)
    nodes[nodeId]?.isPipelineParent = true
  }

  fun addPipelineComponent(pipelineNodeId: String, componentId: String) {
    pipelines[pipelineNodeId]?.componentIds?.add(componentId)
    nodes[componentId]?.inPipeline = true
  }

  fun addAnnotation(annotation: WardleyAnnotation) {
    annotations.add(annotation)
  }

  fun addNote(note: WardleyNote) {
    notes.add(note)
  }

  fun addAccelerator(accelerator: WardleyForce) {
    accelerators.add(accelerator)
  }

  fun addDeaccelerator(deaccelerator: WardleyForce) {
    deaccelerators.add(deaccelerator)
  }

  fun setAnnotationsBox(x: Double, y: Double) {
    annotationsBox = x to y
  }

  fun setAxesStages(stages: List<String>, stageBoundaries: List<Double>) {
    axes = WardleyAxesConfig(axes.xLabel, axes.yLabel, stages, stageBoundaries)
  }

  fun setSize(width: Double, height: Double) {
    size = width to height
  }

  fun getNode(id: String): WardleyNode? = nodes[id]

  fun resolveNodeId(name: String): String {
    if (nodes.containsKey(name)) return name
    var map = labels
    if (map == null) {
      map = HashMap()
      for ((id, node) in nodes) {
        if (!map.containsKey(node.label)) map[node.label] = id
      }
      labels = map
    }
    return map[name] ?: name
  }

  fun build(title: String?, accTitle: String?, accDescr: String?): WardleyModel {
    val nodeList = ArrayList<WardleyNode>(nodes.size)
    for (node in nodes.values) {
      if (node.x == null || node.y == null) {
        throw PeleError("Node \"${node.label}\" is missing coordinates", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "wardley"))
      }
      nodeList.add(node)
    }
    return WardleyModel(
      title = title,
      accTitle = accTitle,
      accDescr = accDescr,
      nodes = nodeList,
      links = links.toList(),
      trends = trends.values.toList(),
      pipelines = pipelines.values.toList(),
      annotations = annotations.toList(),
      notes = notes.toList(),
      accelerators = accelerators.toList(),
      deaccelerators = deaccelerators.toList(),
      annotationsBox = annotationsBox,
      axes = axes,
      size = size,
    )
  }
}

private object WardleyParser {
  private const val T_LBRACKET = 0
  private const val T_COMMA = 1
  private const val T_RBRACKET = 2
  private const val T_AT = 3
  private const val T_SLASH = 4
  private const val T_LPAREN = 5
  private const val T_RPAREN = 6
  private const val T_MINUS = 7
  private const val T_LBRACE = 8
  private const val T_RBRACE = 9
  private const val T_NUMBER = 10
  private const val T_ARROW = 11
  private const val T_LINK_PORT = 12
  private const val T_LINK_ARROW = 13
  private const val T_LINK_LABEL = 14
  private const val T_STRATEGY = 15
  private const val T_WARDLEY = 16
  private const val T_SIZE = 17
  private const val T_EVOLUTION = 18
  private const val T_ANCHOR = 19
  private const val T_COMPONENT = 20
  private const val T_LABEL = 21
  private const val T_INERTIA = 22
  private const val T_EVOLVE = 23
  private const val T_PIPELINE = 24
  private const val T_NOTE = 25
  private const val T_ANNOTATIONS = 26
  private const val T_ANNOTATION = 27
  private const val T_ACCELERATOR = 28
  private const val T_DEACCELERATOR = 29
  private const val T_NAME = 30
  private const val T_WS = 31
  private const val T_ACC_DESCR = 32
  private const val T_ACC_TITLE = 33
  private const val T_TITLE = 34
  private const val T_INT = 35
  private const val T_STRING = 36
  private const val T_ID = 37
  private const val T_NEWLINE = 38

  private fun digits(src: String, from: Int): Int {
    var i = from
    while (i < src.length && src[i] in '0'..'9') i++
    return i
  }

  private fun numberScanner(): Scanner {
    var from = 0
    var end = 0
    return { src, p, _ ->
      if (p < from || p >= end) {
        from = p
        end = digits(src, p)
      }
      if (end == p || end >= src.length || src[end] != '.') {
        -1
      } else {
        val stop = digits(src, end + 1)
        if (stop > end + 1) stop else -1
      }
    }
  }

  private val ARROW = TokenType("ARROW", literal = "->")
  private val LINK_ARROW = TokenType(
    "LINK_ARROW",
    pattern = Pattern.compile("-->|-\\.->|>|\\+'[^']*'<>|\\+'[^']*'<|\\+'[^']*'>"),
    first = "->+",
  )

  private fun word(name: String, text: String) =
    TokenType(name, literal = text)

  private val TOKENS: List<TokenType> = listOf(
    TokenType("[", literal = "["),
    TokenType(",", literal = ","),
    TokenType("]", literal = "]"),
    TokenType("@", literal = "@"),
    TokenType("/", literal = "/"),
    TokenType("(", literal = "("),
    TokenType(")", literal = ")"),
    TokenType("-", literal = "-", longer = listOf(ARROW, LINK_ARROW, TokenScanner.YAML)),
    TokenType("{", literal = "{"),
    TokenType("}", literal = "}"),
    TokenType("WARDLEY_NUMBER", first = "0123456789", scanner = ::numberScanner),
    ARROW,
    TokenType("LINK_PORT", pattern = Pattern.compile("\\+<>|\\+>|\\+<"), first = "+"),
    LINK_ARROW,
    TokenType("LINK_LABEL", pattern = Pattern.compile(";[^\\n\\r]+"), first = ";"),
    TokenType("STRATEGY", pattern = Pattern.compile("build|buy|outsource|market"), first = "bom"),
    word("KW_WARDLEY", "wardley-beta"),
    word("KW_SIZE", "size"),
    word("KW_EVOLUTION", "evolution"),
    word("KW_ANCHOR", "anchor"),
    word("KW_COMPONENT", "component"),
    word("KW_LABEL", "label"),
    word("KW_INERTIA", "inertia"),
    word("KW_EVOLVE", "evolve"),
    word("KW_PIPELINE", "pipeline"),
    word("KW_NOTE", "note"),
    word("KW_ANNOTATIONS", "annotations"),
    word("KW_ANNOTATION", "annotation"),
    word("KW_ACCELERATOR", "accelerator"),
    word("KW_DEACCELERATOR", "deaccelerator"),
    TokenType(
      "NAME_WITH_SPACES",
      pattern = Pattern.compile("(?!title$JS_WS_CLASS|accTitle|accDescr)[A-Za-z](?:[A-Za-z0-9_()&]|-(?!>))*(?:[ \\t]+[A-Za-z(](?:[A-Za-z0-9_()&]|-(?!>))*)*"),
      first = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz",
    ),
    TokenType("WS", pattern = Pattern.compile("[ \\t]+"), hidden = true, first = "\t "),
    AccDescr.accDescr(),
    TokenScanner.ACC_TITLE,
    TokenScanner.TITLE,
    TokenType("INT", pattern = Pattern.compile("0|[1-9][0-9]*(?!\\.)"), first = "0123456789"),
    TokenScanner.STRING,
    TokenType("ID", pattern = Pattern.compile("[\\w]([-\\w]*\\w)?"), first = "_0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"),
    TokenScanner.NEWLINE,
    TokenScanner.WHITESPACE,
    TokenScanner.YAML,
    TokenScanner.DIRECTIVE,
    TokenScanner.SINGLE_LINE_COMMENT,
  )

  private class LabelAst(val negX: Boolean, val offsetX: Double, val negY: Boolean, val offsetY: Double)
  private class StageAst(val name: String, val boundary: Double? = null, val secondName: String? = null)
  private class ComponentAst(
    val name: String,
    var visibility: Double = 0.0,
    var evolution: Double = 0.0,
    var label: LabelAst? = null,
    var strategy: String? = null,
    var inertia: Boolean = false,
  )

  private class PipelineComponentAst(val name: String, var evolution: Double = 0.0, var label: LabelAst? = null)
  private class LinkAst(
    val from: String,
    var fromPort: String? = null,
    var arrow: String? = null,
    var to: String = "",
    var toPort: String? = null,
    var linkLabel: String? = null,
  )

  private class AnchorAst(val name: String, val visibility: Double, val evolution: Double)
  private class EvolveAst(val component: String, val target: Double)
  private class PipelineAst(val parent: String, val components: List<PipelineComponentAst>)
  private class NoteAst(val text: String, val visibility: Double, val evolution: Double)
  private class AnnotationAst(val number: Int, val x: Double, val y: Double, val text: String)
  private class PlacedAst(val name: String, val x: Double, val y: Double)

  private class WardleyAst {
    var title: String? = null
    var accTitle: String? = null
    var accDescr: String? = null
    var size: Pair<Double, Double>? = null
    var stages: List<StageAst>? = null
    val anchors = ArrayList<AnchorAst>()
    val components = ArrayList<ComponentAst>()
    val links = ArrayList<LinkAst>()
    val evolves = ArrayList<EvolveAst>()
    val pipelines = ArrayList<PipelineAst>()
    val notes = ArrayList<NoteAst>()
    val annotations = ArrayList<Pair<Double, Double>>()
    val annotation = ArrayList<AnnotationAst>()
    val accelerators = ArrayList<PlacedAst>()
    val deaccelerators = ArrayList<PlacedAst>()
  }

  private fun parseAst(src: String): WardleyAst {
    val r = Reader(TokenScanner.tokenize(src, TOKENS, "wardley"), TOKENS, "wardley")
    val ast = WardleyAst()

    fun at(kind: Int): Boolean = r.kinds[r.i] == kind
    fun isName(): Boolean = at(T_STRING) || at(T_ID) || at(T_NAME)
    fun name(): String {
      if (at(T_STRING)) return TokenScanner.stringValue(r.take())
      if (at(T_ID) || at(T_NAME)) return r.take()
      r.fail("a name")
    }

    fun number(): Double = JsHelpers.jsNumber(r.expect(T_NUMBER))
    fun intVal(): Double = JsHelpers.jsParseInt(r.expect(T_INT), 10)
    fun coordinate(): Double = if (at(T_NUMBER)) JsHelpers.jsNumber(r.take()) else JsHelpers.jsParseInt(r.expect(T_INT), 10)

    fun endOfLine() {
      if (at(-1)) return
      if (!at(T_NEWLINE)) r.fail("a line break or the end of input")
      while (at(T_NEWLINE)) r.i++
    }

    fun pair(read: () -> Double): Pair<Double, Double> {
      r.expect(T_LBRACKET)
      val first = read()
      r.expect(T_COMMA)
      val second = read()
      r.expect(T_RBRACKET)
      return first to second
    }

    fun label(): LabelAst {
      r.expect(T_LABEL)
      r.expect(T_LBRACKET)
      val negX = r.accept(T_MINUS)
      val offsetX = intVal()
      r.expect(T_COMMA)
      val negY = r.accept(T_MINUS)
      val offsetY = intVal()
      r.expect(T_RBRACKET)
      return LabelAst(negX, offsetX, negY, offsetY)
    }

    fun stage(): StageAst {
      val sName = name()
      val boundary = if (r.accept(T_AT)) number() else null
      val secondName = if (r.accept(T_SLASH)) name() else null
      return StageAst(sName, boundary, secondName)
    }

    while (at(T_NEWLINE)) r.i++
    r.expect(T_WARDLEY)
    while (!at(-1)) {
      when (r.kind) {
        T_NEWLINE -> r.i++
        T_ACC_DESCR -> {
          ast.accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        T_ACC_TITLE -> {
          ast.accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        T_TITLE -> {
          ast.title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        T_SIZE -> {
          r.i++
          val (w, h) = pair(::intVal)
          endOfLine()
          ast.size = w to h
        }
        T_EVOLUTION -> {
          r.i++
          val stages = ArrayList<StageAst>()
          stages.add(stage())
          r.expect(T_ARROW)
          stages.add(stage())
          while (r.accept(T_ARROW)) stages.add(stage())
          endOfLine()
          ast.stages = stages
        }
        T_ANCHOR -> {
          r.i++
          val anchor = name()
          val (vis, evo) = pair(::number)
          endOfLine()
          ast.anchors.add(AnchorAst(anchor, vis, evo))
        }
        T_COMPONENT -> {
          r.i++
          val comp = ComponentAst(name = name())
          val (vis, evo) = pair(::number)
          comp.visibility = vis
          comp.evolution = evo
          if (at(T_LABEL)) comp.label = label()
          if (at(T_LPAREN) && r.kinds[r.i + 1] == T_STRATEGY) {
            r.i++
            comp.strategy = r.take()
            r.expect(T_RPAREN)
          }
          if (r.accept(T_INERTIA)) {
            comp.inertia = true
          } else if (r.accept(T_LPAREN)) {
            r.expect(T_INERTIA)
            r.expect(T_RPAREN)
            comp.inertia = true
          }
          endOfLine()
          ast.components.add(comp)
        }
        T_EVOLVE -> {
          r.i++
          val comp = name()
          val target = number()
          endOfLine()
          ast.evolves.add(EvolveAst(comp, target))
        }
        T_PIPELINE -> {
          r.i++
          val parent = name()
          r.expect(T_LBRACE)
          r.expect(T_NEWLINE)
          while (at(T_NEWLINE)) r.i++
          val components = ArrayList<PipelineComponentAst>()
          do {
            r.expect(T_COMPONENT)
            val comp = PipelineComponentAst(name = name())
            r.expect(T_LBRACKET)
            comp.evolution = number()
            r.expect(T_RBRACKET)
            if (at(T_LABEL)) comp.label = label()
            endOfLine()
            components.add(comp)
          } while (at(T_COMPONENT))
          r.expect(T_RBRACE)
          endOfLine()
          ast.pipelines.add(PipelineAst(parent, components))
        }
        T_NOTE -> {
          r.i++
          val text = TokenScanner.stringValue(r.expect(T_STRING))
          val (vis, evo) = pair(::number)
          endOfLine()
          ast.notes.add(NoteAst(text, vis, evo))
        }
        T_ANNOTATIONS -> {
          r.i++
          val (x, y) = pair(::coordinate)
          endOfLine()
          ast.annotations.add(x to y)
        }
        T_ANNOTATION -> {
          r.i++
          val n = intVal().toInt()
          r.expect(T_COMMA)
          val (x, y) = pair(::coordinate)
          val text = TokenScanner.stringValue(r.expect(T_STRING))
          endOfLine()
          ast.annotation.add(AnnotationAst(n, x, y, text))
        }
        T_ACCELERATOR, T_DEACCELERATOR -> {
          val slow = r.kind == T_DEACCELERATOR
          r.i++
          val force = name()
          val (x, y) = pair(::number)
          endOfLine()
          if (slow) ast.deaccelerators.add(PlacedAst(force, x, y))
          else ast.accelerators.add(PlacedAst(force, x, y))
        }
        else -> {
          if (!isName()) r.fail("a statement")
          val link = LinkAst(from = name())
          if (at(T_LINK_PORT)) link.fromPort = r.take()
          if (at(T_LINK_ARROW) || at(T_ARROW)) link.arrow = r.take()
          link.to = name()
          if (at(T_LINK_PORT)) link.toPort = r.take()
          if (at(T_LINK_LABEL)) link.linkLabel = JsHelpers.jsTrim(r.take().substring(1))
          endOfLine()
          ast.links.add(link)
        }
      }
    }
    return ast
  }

  private fun toPercent(value: Double, context: String): Double {
    val normalized = if (value <= 1.0) value * 100.0 else value
    if (normalized < 0.0 || normalized > 100.0) {
      throw PeleError(
        "$context must be between 0-1 (decimal) or 0-100 (percentage). Received: ${JsHelpers.jsNumberString(value)}",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "wardley"),
      )
    }
    return normalized
  }

  private fun toCoordinates(visibility: Double, evolution: Double, context: String): Pair<Double, Double> =
    toPercent(evolution, "$context evolution") to toPercent(visibility, "$context visibility")

  private fun flowFromPort(port: String?): String? = when (port) {
    "+<>" -> "bidirectional"
    "+<" -> "backward"
    "+>" -> "forward"
    else -> null
  }

  private fun flowFromArrow(arrow: String?): Pair<String?, String?> {
    if (arrow == null || !arrow.startsWith("+")) return null to null
    val end = arrow.indexOf('\'', 2)
    val label = if (arrow.length > 1 && arrow[1] == '\'' && end != -1) arrow.substring(2, end) else null
    val flow = when {
      arrow.contains("<>") -> "bidirectional"
      arrow.contains("<") -> "backward"
      arrow.contains(">") -> "forward"
      else -> null
    }
    return flow to label
  }

  private fun offsets(label: LabelAst?): Pair<Double?, Double?> =
    if (label != null) {
      (if (label.negX) -1.0 else 1.0) * label.offsetX to (if (label.negY) -1.0 else 1.0) * label.offsetY
    } else {
      null to null
    }

  fun parseAndBuild(source: String, title: String?): WardleyModel {
    val ast = parseAst(source)
    val db = WardleyBuilder()
    ast.size?.let { (w, h) -> db.setSize(w, h) }
    ast.stages?.let { stages ->
      db.setAxesStages(
        stages = stages.map { st ->
          if (st.secondName != null) "${JsHelpers.jsTrim(st.name)} / ${JsHelpers.jsTrim(st.secondName)}" else JsHelpers.jsTrim(st.name)
        },
        stageBoundaries = stages.mapNotNull { it.boundary },
      )
    }
    for (anchor in ast.anchors) {
      val (x, y) = toCoordinates(anchor.visibility, anchor.evolution, "Anchor \"${anchor.name}\"")
      db.addNode(id = anchor.name, label = anchor.name, x = x, y = y, className = "anchor")
    }
    for (comp in ast.components) {
      val (x, y) = toCoordinates(comp.visibility, comp.evolution, "Component \"${comp.name}\"")
      val (ox, oy) = offsets(comp.label)
      db.addNode(
        id = comp.name,
        label = comp.name,
        x = x,
        y = y,
        className = "component",
        labelOffsetX = ox,
        labelOffsetY = oy,
        inertia = comp.inertia,
        sourceStrategy = comp.strategy,
      )
    }
    for (note in ast.notes) {
      val (x, y) = toCoordinates(note.visibility, note.evolution, "Note \"${note.text}\"")
      db.addNote(WardleyNote(note.text, x, y))
    }
    for (pipeline in ast.pipelines) {
      val parent = db.getNode(pipeline.parent)
      val y = parent?.y ?: throw PeleError(
        "Pipeline \"${pipeline.parent}\" must reference an existing component with coordinates.",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "wardley"),
      )
      db.startPipeline(pipeline.parent)
      for (comp in pipeline.components) {
        val id = "${pipeline.parent}_${comp.name}"
        val (ox, oy) = offsets(comp.label)
        val x = toPercent(comp.evolution, "Pipeline component \"${comp.name}\" evolution")
        db.addNode(
          id = id,
          label = comp.name,
          x = x,
          y = y,
          className = "pipeline-component",
          labelOffsetX = ox,
          labelOffsetY = oy,
          inertia = false,
          sourceStrategy = null,
        )
        db.addPipelineComponent(pipeline.parent, id)
      }
    }
    for (link in ast.links) {
      val dashed = link.arrow != null && (link.arrow!!.contains("-.->") || link.arrow!!.contains(".-."))
      val (arrowFlow, arrowLabel) = flowFromArrow(link.arrow)
      val flow = flowFromPort(link.fromPort) ?: flowFromPort(link.toPort) ?: arrowFlow
      db.addLink(
        WardleyLink(
          source = db.resolveNodeId(link.from),
          target = db.resolveNodeId(link.to),
          dashed = dashed,
          label = arrowLabel ?: link.linkLabel,
          flow = flow,
        ),
      )
    }
    for (evolve in ast.evolves) {
      val node = db.getNode(evolve.component)
      if (node?.y != null) {
        db.addTrend(
          WardleyTrend(
            nodeId = evolve.component,
            targetX = toPercent(evolve.target, "Evolve target for \"${evolve.component}\""),
            targetY = node.y!!,
          ),
        )
      }
    }
    if (ast.annotations.isNotEmpty()) {
      val (ax, ay) = toCoordinates(ast.annotations[0].first, ast.annotations[0].second, "Annotations box")
      db.setAnnotationsBox(ax, ay)
    }
    for (ann in ast.annotation) {
      val (x, y) = toCoordinates(ann.x, ann.y, "Annotation ${ann.number}")
      db.addAnnotation(WardleyAnnotation(ann.number, listOf(x to y), ann.text))
    }
    for (acc in ast.accelerators) {
      val (x, y) = toCoordinates(acc.x, acc.y, "Accelerator \"${acc.name}\"")
      db.addAccelerator(WardleyForce(acc.name, x, y))
    }
    for (deacc in ast.deaccelerators) {
      val (x, y) = toCoordinates(deacc.x, deacc.y, "Deaccelerator \"${deacc.name}\"")
      db.addDeaccelerator(WardleyForce(deacc.name, x, y))
    }

    val effectiveTitle = if (!ast.title.isNullOrEmpty()) ast.title else title
    val effectiveAccTitle = ast.accTitle?.replace(Regex("^\\s+"), "")
    val effectiveAccDescr = ast.accDescr?.replace(Regex("\\n\\s+"), "\n")
    return db.build(effectiveTitle, effectiveAccTitle, effectiveAccDescr)
  }
}

internal object WardleyDiagram : Diagram<WardleyModel> {
  override val type = DiagramType.WARDLEY
  override val section = "wardley-beta"

  private val DEFAULT_STAGES = listOf("Genesis", "Custom Built", "Product", "Commodity")
  private const val CANVAS_MARGIN = 48.0
  private const val R = 6.0
  private const val SQUARE = 10.0
  private const val LABEL_OFFSET = 8.0
  private const val PIPELINE_PAD = 15.0
  private const val FORCE_WIDTH = 60.0
  private const val FORCE_HEIGHT = 30.0
  private const val FORCE_HEAD = 20.0
  private const val ACCENT = "var(--_c)"
  private const val LINE = "var(--_l)"

  private class Placed(var x: Double, var y: Double, val node: WardleyNode)

  private fun setting(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val sectionMap = config["wardley-beta"] as? Map<*, *>
    val v = (sectionMap?.get(key) as? Number)?.toDouble()
    return if (v != null && v >= minVal && v <= maxVal) v else fallback
  }

  private fun clamp(value: Double, minVal: Double, maxVal: Double): Double =
    if (value < minVal) minVal else if (value > maxVal) maxVal else value

  private fun startLabel(label: Label, x: Double, y: Double, attrs: String): String {
    val shared = sharedStyle(label)
    val body = StringBuilder()
    var baseline = y
    for (line in label.lines) {
      var first = true
      for (span in line) {
        if (span.icon != null) continue
        val style = spanStyle(span.style and shared.inv())
        val pos = if (first) " x=\"${num(x)}\" y=\"${num(baseline)}\"" else ""
        body.append("<tspan$pos$style>${esc(span.text)}</tspan>")
        first = false
      }
      baseline += label.lineHeight
    }
    return if (body.isEmpty()) "" else "<text${textStyle(attrs, shared)} xml:space=\"preserve\">$body</text>"
  }

  private fun dimension(config: Config, given: Double?, key: String, fallback: Double): Double {
    val value = if (given != null && given.isFinite()) given else setting(config, key, fallback, 1.0, 1e6)
    return clamp(value, 200.0, 10000.0) - 2.0 * CANVAS_MARGIN
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): WardleyModel = WardleyParser.parseAndBuild(source, title)

  override fun render(model: WardleyModel, config: Config, options: RenderOptions): Rendered {
    val natural = dimension(config, model.size?.first, "width", 900.0)
    return FitWidth.fitWidth(options, natural, 160.0) { plotW, tight ->
      draw(model, config, options, plotW, natural, tight)
    }
  }

  private fun draw(
    model: WardleyModel,
    config: Config,
    options: RenderOptions,
    plotW: Double,
    naturalW: Double,
    tight: Boolean,
  ): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.8125)
    val tiny = JsHelpers.jsRound(size * 0.6875)
    val smallStr = JsHelpers.jsNumberString(small)
    val tinyStr = JsHelpers.jsNumberString(tiny)
    val tinyPlus1Str = JsHelpers.jsNumberString(tiny + 1.0)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    val plotH = dimension(config, model.size?.second, "height", 600.0) * max(0.75, plotW / naturalW)
    val showGrid = (config["wardley-beta"] as? Map<*, *>)?.get("showGrid") == true

    var minX = 0.0
    var minY = 0.0
    var maxX = plotW
    var maxY = plotH
    fun grow(x0: Double, y0: Double, x1: Double, y1: Double) {
      if (x0 < minX) minX = x0
      if (y0 < minY) minY = y0
      if (x1 > maxX) maxX = x1
      if (y1 > maxY) maxY = y1
    }

    fun centered(label: Label, cx: Double, cy: Double, attrs: String): String {
      grow(cx - label.width / 2.0, cy - label.height / 2.0, cx + label.width / 2.0, cy + label.height / 2.0)
      return labelSvg(label, cx, cy, attrs, options.icons)
    }

    fun starting(label: Label, x: Double, y: Double, attrs: String): String {
      grow(x, y - label.size, x + label.width, y - label.size + label.height + 4.0)
      return startLabel(label, x, y, attrs)
    }

    fun text(
      raw: String,
      fontSize: Double,
      maxW: Double = if (tight) max(64.0, min(120.0, plotW / 2.0)) else 4000.0,
      style: Int = 0,
    ): Label = LabelLayout.layoutLabel(raw, false, measurer, fontSize, maxW, style)

    fun projectX(value: Double): Double = (value / 100.0) * plotW
    fun projectY(value: Double): Double = plotH - (value / 100.0) * plotH

    val stages = model.axes.stages?.takeIf { it.isNotEmpty() } ?: DEFAULT_STAGES
    val boundaries = model.axes.stageBoundaries
    val custom = boundaries != null && boundaries.size == stages.size
    val frame = StringBuilder()
    val stageLabels = StringBuilder()
    var stageBottom = plotH
    var previous = 0.0
    stages.forEachIndexed { index, stage ->
      val start = if (custom) previous else index.toDouble() / stages.size
      val end = if (custom) clamp(boundaries!![index], 0.0, 1.0) else (index + 1).toDouble() / stages.size
      previous = end
      if (index > 0) {
        frame.append("<path class=\"pele-wardley-stage\" d=\"M${num(start * plotW)},0V${num(plotH)}\" stroke=\"var(--_b)\" stroke-dasharray=\"4 4\"/>")
      }
      val label = text(stage, small, max(48.0, abs(end - start) * plotW - 12.0))
      stageLabels.append(
        centered(label, ((start + end) / 2.0) * plotW, plotH + 8.0 + label.height / 2.0, " class=\"pele-wardley-stage-label\" font-size=\"$smallStr\" fill=\"var(--_m)\""),
      )
      stageBottom = max(stageBottom, plotH + 8.0 + label.height)
    }
    if (showGrid) {
      for (i in 1 until 4) {
        frame.append(
          "<path class=\"pele-wardley-grid\" d=\"M${num((plotW * i) / 4.0)},0V${num(plotH)}M0,${num((plotH * i) / 4.0)}H${num(plotW)}\" stroke=\"var(--_b)\" stroke-dasharray=\"2 6\"/>",
        )
      }
    }
    frame.append("<path class=\"pele-wardley-axis\" d=\"M0,0V${num(plotH)}H${num(plotW)}\" stroke=\"$LINE\"/>")

    val xTitle = text(model.axes.xLabel ?: "Evolution", small)
    val yTitle = text(model.axes.yLabel ?: "Visibility", small)
    val axisAttrs = " class=\"pele-wardley-axis-label\" font-size=\"$smallStr\" font-weight=\"var(--_hw)\""
    val axisLabels =
      centered(xTitle, plotW / 2.0, stageBottom + 6.0 + xTitle.height / 2.0, axisAttrs) +
        labelSvg(yTitle, -16.0, plotH / 2.0, "$axisAttrs transform=\"rotate(-90 -16 ${num(plotH / 2.0)})\"")
    grow(-16.0 - yTitle.height / 2.0, 0.0, 0.0, 0.0)
    val legendTop = stageBottom + 6.0 + xTitle.height + 10.0

    val positions = LinkedHashMap<String, Placed>()
    for (node in model.nodes) {
      positions[node.id] = Placed(projectX(node.x!!), projectY(node.y!!), node)
    }

    val pipelines = StringBuilder()
    val members = HashMap<String, Set<String>>()
    for (pipeline in model.pipelines) {
      members[pipeline.nodeId] = pipeline.componentIds.toHashSet()
      val parts = ArrayList<Placed>()
      for (id in pipeline.componentIds) positions[id]?.let { parts.add(it) }
      if (parts.isEmpty()) continue
      parts.sortWith(compareBy { it.x })
      val left = parts[0].x
      val right = parts[parts.size - 1].x
      val y = parts[0].y
      val top = y - 2.0 * R
      positions[pipeline.nodeId]?.let { parent ->
        parent.x = (left + right) / 2.0
        parent.y = top - SQUARE / 6.0
      }
      grow(left - PIPELINE_PAD, top, right + PIPELINE_PAD, top + 4.0 * R)
      pipelines.append(
        "<g class=\"pele-wardley-pipeline\" data-id=\"${escText(pipeline.nodeId)}\">" +
          "<rect x=\"${num(left - PIPELINE_PAD)}\" y=\"${num(top)}\" width=\"${num(right - left + 2.0 * PIPELINE_PAD)}\" height=\"${num(4.0 * R)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          (if (parts.size > 1) "<path d=\"M${num(left)},${num(y)}H${num(right)}\" stroke=\"$LINE\" stroke-dasharray=\"4 4\"/>" else "") +
          "</g>",
      )
    }

    val anchorLabels = java.util.IdentityHashMap<WardleyNode, Label>()
    fun reach(at: Placed, ux: Double, uy: Double): Double {
      val node = at.node
      if (node.className == "anchor") {
        val label = anchorLabels[node] ?: text(node.label, small, if (tight) max(64.0, plotW / 2.0) else 4000.0, TextStyle.BOLD).also {
          anchorLabels[node] = it
        }
        return 1.0 / hypot(ux / (label.width / 2.0 + 5.0), uy / (small * 0.8))
      }
      if (node.isPipelineParent) return SQUARE / sqrt(2.0)
      return if (node.sourceStrategy != null) 2.0 * R else R
    }

    val taken = java.util.IdentityHashMap<Placed, Int>()
    fun occupy(at: Placed, ux: Double, uy: Double) {
      if (abs(ux) < 0.25 || abs(uy) < 0.25) return
      val bit = if (ux > 0.0) (if (uy < 0.0) 1 else 2) else (if (uy < 0.0) 4 else 8)
      taken[at] = (taken[at] ?: 0) or bit
    }

    val links = StringBuilder()
    val trimLen = Edges.markerTrim("arrow_point")
    for (link in model.links) {
      val from = positions[link.source]
      val to = positions[link.target]
      if (from == null || to == null || from === to) continue
      if (members[link.target]?.contains(link.source) == true) continue
      val dx = to.x - from.x
      val dy = to.y - from.y
      val distance = hypot(dx, dy)
      if (distance < 0.01) continue
      val ux = dx / distance
      val uy = dy / distance
      val start = reach(from, ux, uy)
      val end = reach(to, ux, uy)
      if (start + end >= distance) continue
      occupy(from, ux, uy)
      occupy(to, -ux, -uy)
      var x1 = from.x + ux * start
      var y1 = from.y + uy * start
      var x2 = to.x - ux * end
      var y2 = to.y - uy * end
      val heads = StringBuilder()
      if (link.flow == "forward" || link.flow == "bidirectional") {
        heads.append(Edges.marker("arrow_point", x2, y2, ux, uy, LINE))
        x2 -= ux * trimLen
        y2 -= uy * trimLen
      }
      if (link.flow == "backward" || link.flow == "bidirectional") {
        heads.append(Edges.marker("arrow_point", x1, y1, -ux, -uy, LINE))
        x1 += ux * trimLen
        y1 += uy * trimLen
      }
      var caption = ""
      if (!link.label.isNullOrEmpty()) {
        val label = text(link.label, tiny + 1.0, 200.0)
        val side = if (ux >= 0.0) 1.0 else -1.0
        val px = uy * side
        val py = -ux * side
        val away = 5.0 + (abs(px) * label.width) / 2.0 + (abs(py) * label.height) / 2.0
        caption = centered(
          label,
          (from.x + to.x) / 2.0 + px * away,
          (from.y + to.y) / 2.0 + py * away,
          " class=\"pele-edge-label\" font-size=\"$tinyPlus1Str\" fill=\"var(--_m)\"",
        )
      }
      links.append(
        "<g class=\"pele-edge${if (link.dashed) " pele-wardley-dashed" else ""}\" data-id=\"${escText(link.source)}-${escText(link.target)}\">" +
          "<path d=\"M${num(x1)},${num(y1)}L${num(x2)},${num(y2)}\" stroke=\"$LINE\"${if (link.dashed) " stroke-dasharray=\"6 6\"" else ""}/>" +
          heads +
          caption +
          "</g>",
      )
    }

    val trends = StringBuilder()
    for (trend in model.trends) {
      val origin = positions[trend.nodeId] ?: continue
      val tx = projectX(trend.targetX)
      val ty = projectY(trend.targetY)
      val dx = tx - origin.x
      val dy = ty - origin.y
      val distance = hypot(dx, dy)
      var arrow = ""
      val start = if (distance > 0.0) reach(origin, dx / distance, dy / distance) else 0.0
      if (distance > start + R + 4.0) {
        val ux = dx / distance
        val uy = dy / distance
        val ex = tx - ux * (R + 2.0)
        val ey = ty - uy * (R + 2.0)
        arrow =
          "<path d=\"M${num(origin.x + ux * start)},${num(origin.y + uy * start)}L${num(ex - ux * trimLen)},${num(ey - uy * trimLen)}\" stroke=\"$ACCENT\" stroke-dasharray=\"4 4\"/>" +
          Edges.marker("arrow_point", ex, ey, ux, uy, ACCENT)
      }
      grow(tx - R, ty - R, tx + R, ty + R)
      trends.append(
        "<g class=\"pele-wardley-trend\" data-id=\"${escText(trend.nodeId)}\">$arrow" +
          "<circle cx=\"${num(tx)}\" cy=\"${num(ty)}\" r=\"${R.toInt()}\" fill=\"var(--_bg)\" stroke=\"$ACCENT\"/></g>",
      )
    }

    val nodesOut = StringBuilder()
    val tri = 1.2 * R
    val dot = 0.7 * R
    val rInt = R.toInt()
    val r2Int = (2.0 * R).toInt()
    val sqInt = SQUARE.toInt()
    for (at in positions.values) {
      val node = at.node
      val x = at.x
      val y = at.y
      val anchor = node.className == "anchor"
      val strategy = node.sourceStrategy
      val shape = StringBuilder()
      if (strategy != null) {
        val fill = when (strategy) {
          "outsource" -> "var(--_m)"
          "buy" -> "var(--_a)"
          "build" -> "var(--_s)"
          else -> "var(--_bg)"
        }
        shape.append("<circle class=\"pele-wardley-$strategy\" cx=\"${num(x)}\" cy=\"${num(y)}\" r=\"$r2Int\" fill=\"$fill\" stroke=\"$LINE\"/>")
      }
      if (strategy == "market") {
        val bx = tri * cos(PI / 6.0)
        val by = y + tri * sin(PI / 6.0)
        shape.append("<path d=\"M${num(x)},${num(y - tri)}L${num(x - bx)},${num(by)}H${num(x + bx)}Z\" fill=\"none\" stroke=\"$LINE\"/>")
        for ((cx, cy) in arrayOf(x to (y - tri), (x - bx) to by, (x + bx) to by)) {
          shape.append("<circle cx=\"${num(cx)}\" cy=\"${num(cy)}\" r=\"${num(dot)}\" fill=\"var(--_bg)\" stroke=\"$LINE\"/>")
        }
      } else if (node.isPipelineParent) {
        shape.append("<rect x=\"${num(x - SQUARE / 2.0)}\" y=\"${num(y - SQUARE / 2.0)}\" width=\"$sqInt\" height=\"$sqInt\" fill=\"var(--_bg)\" stroke=\"$LINE\"/>")
      } else if (!anchor) {
        shape.append("<circle cx=\"${num(x)}\" cy=\"${num(y)}\" r=\"$rInt\" fill=\"var(--_bg)\" stroke=\"$LINE\"/>")
      }
      if (node.inertia) {
        val offset = (if (node.isPipelineParent) SQUARE / 2.0 else R) + 10.0 + (if (strategy != null) R + 4.0 else 0.0)
        shape.append("<rect class=\"pele-wardley-inertia\" x=\"${num(x + offset)}\" y=\"${num(y - R)}\" width=\"4\" height=\"$r2Int\" fill=\"$LINE\"/>")
      }
      val ox = node.labelOffsetX?.let { clamp(it, -5000.0, 5000.0) }
      val oy = node.labelOffsetY?.let { clamp(it, -5000.0, 5000.0) }
      val caption = if (anchor) {
        val label = anchorLabels[node] ?: text(node.label, small, if (tight) max(64.0, plotW / 2.0) else 4000.0, TextStyle.BOLD)
        centered(label, x + (ox ?: 0.0), y + (oy ?: -3.0), " class=\"pele-label\" font-size=\"$smallStr\" font-weight=\"var(--_hw)\"")
      } else {
        val label = text(node.label, small)
        val attrs = " class=\"pele-label\" font-size=\"$smallStr\""
        val lift = LABEL_OFFSET + (if (strategy != null) 10.0 else 0.0)
        if (ox != null || oy != null) {
          starting(label, x + (ox ?: lift), y + (oy ?: -lift), attrs)
        } else if (node.inPipeline) {
          centered(label, x, y + 2.0 * R + 4.0 + label.height / 2.0, attrs)
        } else {
          val busy = taken[at] ?: 0
          val corner = when {
            (busy and 1) == 0 -> 1
            (busy and 2) == 0 -> 2
            (busy and 4) == 0 -> 4
            (busy and 8) == 0 -> 8
            else -> 1
          }
          val isRight = corner == 1 || corner == 2
          val isUp = corner == 1 || corner == 4
          starting(label, if (isRight) x + lift else x - lift - label.width, if (isUp) y - lift else y + lift + small * 0.75, attrs)
        }
      }
      grow(x - 2.0 * R, y - 2.0 * R, x + 2.0 * R + 20.0, y + 2.0 * R)
      val cls = when {
        anchor -> "anchor"
        node.isPipelineParent -> "pipeline-parent"
        node.inPipeline -> "pipeline-component"
        else -> "component"
      }
      nodesOut.append("<g class=\"pele-node pele-wardley-$cls\" data-id=\"${escText(node.id)}\">$shape$caption</g>")
    }

    val annotationsOut = StringBuilder()
    for (ann in model.annotations) {
      val label = text(ann.number.toString(), tiny, 4000.0, TextStyle.BOLD)
      val marks = StringBuilder()
      for ((cxVal, cyVal) in ann.coordinates) {
        val x = projectX(cxVal)
        val y = projectY(cyVal)
        val r = max(10.0, label.width / 2.0 + 4.0)
        grow(x - r, y - r, x + r, y + r)
        marks.append(
          "<circle cx=\"${num(x)}\" cy=\"${num(y)}\" r=\"${num(r)}\" fill=\"var(--_bg)\" stroke=\"$LINE\"/>" +
            labelSvg(label, x, y, " font-size=\"$tinyStr\" font-weight=\"var(--_hw)\""),
        )
      }
      annotationsOut.append("<g class=\"pele-wardley-annotation\" data-id=\"${escText(ann.number.toString())}\">$marks</g>")
    }
    val listed = model.annotations.filter { !it.text.isNullOrEmpty() }.sortedBy { it.number }
    if (listed.isNotEmpty()) {
      val lines = listed.map { text("${it.number}. ${it.text!!}", small, if (tight) max(80.0, plotW - 20.0) else 320.0) }
      var boxW = 0.0
      var boxH = 0.0
      for (line in lines) {
        boxW = max(boxW, line.width)
        boxH += line.height
      }
      boxW += 20.0
      boxH += 14.0
      val box = model.annotationsBox
      val bx = if (box != null) clamp(projectX(box.first), 0.0, max(0.0, plotW - boxW)) else 0.0
      val by = if (box != null) clamp(projectY(box.second), 0.0, max(0.0, plotH - boxH)) else legendTop
      grow(bx, by, bx + boxW, by + boxH)
      val rows = StringBuilder()
      var y = by + 7.0
      for (line in lines) {
        rows.append(startLabel(line, bx + 10.0, y + line.lineHeight / 2.0 + small * 0.35, " font-size=\"$smallStr\""))
        y += line.height
      }
      annotationsOut.append(
        "<g class=\"pele-wardley-annotations\"><rect x=\"${num(bx)}\" y=\"${num(by)}\" width=\"${num(boxW)}\" height=\"${num(boxH)}\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>$rows</g>",
      )
    }

    val notesOut = StringBuilder()
    for (note in model.notes) {
      notesOut.append(
        starting(
          text(note.text, small, min(360.0, plotW * 0.6), TextStyle.BOLD),
          projectX(note.x),
          projectY(note.y),
          " class=\"pele-wardley-note\" font-size=\"$smallStr\" font-weight=\"var(--_hw)\"",
        ),
      )
    }

    val forcesOut = StringBuilder()
    fun force(name: String, fx: Double, fy: Double, forward: Boolean) {
      val x = projectX(fx)
      val y = projectY(fy)
      val half = FORCE_HEIGHT / 2.0
      val tip = if (forward) x + FORCE_WIDTH else x
      val tail = if (forward) x else x + FORCE_WIDTH
      val neck = if (forward) x + FORCE_WIDTH - FORCE_HEAD else x + FORCE_HEAD
      val d = "M${num(tail)},${num(y - half)}H${num(neck)}V${num(y - half - 8.0)}L${num(tip)},${num(y)}L${num(neck)},${num(y + half + 8.0)}V${num(y + half)}H${num(tail)}Z"
      grow(x, y - half - 8.0, x + FORCE_WIDTH, y + half + 8.0)
      forcesOut.append(
        "<g class=\"pele-wardley-${if (forward) "accelerator" else "deaccelerator"}\" data-id=\"${escText(name)}\">" +
          "<path d=\"$d\" fill=\"var(--_s)\" stroke=\"$LINE\"/>" +
          centered(text(name, tiny + 1.0, 160.0, TextStyle.BOLD), x + FORCE_WIDTH / 2.0, y + half + 8.0 + 12.0, " font-size=\"$tinyPlus1Str\" font-weight=\"var(--_hw)\"") +
          "</g>",
      )
    }
    for (a in model.accelerators) force(a.name, a.x, a.y, true)
    for (d in model.deaccelerators) force(d.name, d.x, d.y, false)

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, if (tight) max(80.0, plotW) else 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val left = min(minX, plotW / 2.0 - title.width / 2.0)
    val right = max(maxX, plotW / 2.0 + title.width / 2.0)
    val tx = pad - left
    val ty = pad + titleHeight - minY
    val totalWidth = ceil(right - left + 2.0 * pad).toInt()
    val totalHeight = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val content =
      labelSvg(title, tx + plotW / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${num(tx)},${num(ty)})\">" +
        "<g class=\"pele-wardley-frame\" fill=\"none\">$frame</g>" +
        stageLabels +
        axisLabels +
        pipelines +
        (if (links.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\">$links</g>" else "") +
        (if (trends.isNotEmpty()) "<g class=\"pele-wardley-trends\" fill=\"none\">$trends</g>" else "") +
        nodesOut +
        annotationsOut +
        notesOut +
        forcesOut +
        "</g>"

    return Rendered(
      svg = Root.svgDocument("wardley", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}
