package io.pele.diagrams.flowchart

import io.pele.detect.DiagramType
import io.pele.types.DiagramModel

internal enum class LabelType(val id: String) {
  TEXT("text"),
  STRING("string"),
  MARKDOWN("markdown");

  companion object {
    fun from(raw: String?): LabelType = when (raw) {
      "markdown" -> MARKDOWN
      "string" -> STRING
      "text" -> TEXT
      else -> MARKDOWN
    }
  }
}

internal data class FlowText(
  val text: String,
  val type: LabelType = LabelType.TEXT,
)

internal class FlowNode(
  val id: String,
  var text: String? = null,
  var labelType: LabelType = LabelType.TEXT,
  var type: String? = null,
  val styles: MutableList<String> = ArrayList(),
  val classes: MutableList<String> = ArrayList(),
  var dir: String? = null,
  var props: MutableMap<String, String>? = null,
  var link: String? = null,
  var linkTarget: String? = null,
  var icon: String? = null,
  var form: String? = null,
  var pos: String? = null,
  var img: String? = null,
  var constraint: String? = null,
  var assetWidth: Double? = null,
  var assetHeight: Double? = null,
)

internal class FlowEdge(
  val start: String,
  val end: String,
  var type: String? = null,
  var text: String = "",
  var labelType: LabelType = LabelType.TEXT,
  var stroke: String? = null,
  var length: Int? = null,
  var style: MutableList<String>? = null,
  val classes: MutableList<String> = ArrayList(),
  var id: String? = null,
  var isUserDefinedId: Boolean = false,
  var interpolate: String? = null,
  var animate: Boolean? = null,
  var animation: String? = null,
)

internal class FlowClassDef(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)

internal class FlowSubgraph(
  val id: String,
  var nodes: MutableList<String>,
  val title: String,
  val classes: MutableList<String> = ArrayList(),
  val dir: String? = null,
  val labelType: LabelType = LabelType.TEXT,
  var metadata: MutableMap<String, Any?>? = null,
)

internal class FlowLinkInfo(
  var type: String,
  var stroke: String,
  var length: Int? = null,
  var text: FlowText? = null,
  var id: String? = null,
)

internal sealed interface DocItem {
  class Str(val value: String) : DocItem
  class StrList(val values: List<String>) : DocItem
  class DirStmt(val value: String) : DocItem
}

internal interface FlowchartModel : DiagramModel {
  val direction: String?
  val nodes: Map<String, FlowNode>
  val edges: List<FlowEdge>
  val subgraphs: List<FlowSubgraph>
  val classes: Map<String, FlowClassDef>
  val tooltips: Map<String, String>
  val defaultEdgeStyle: List<String>?
  val defaultInterpolate: String?
  val title: String?
  val accTitle: String?
  val accDescr: String?
}

internal object FlowShapes {
  private val SHAPES: List<List<String>> = listOf(
    listOf("rect", "proc", "process", "rectangle", "squareRect"),
    listOf("rounded", "event", "roundedRect"),
    listOf("stadium", "terminal", "pill"),
    listOf("fr-rect", "subprocess", "subproc", "framed-rectangle", "subroutine"),
    listOf("cyl", "db", "database", "cylinder"),
    listOf("datastore", "data-store"),
    listOf("folder", "directory"),
    listOf("bucket"),
    listOf("console"),
    listOf("browser"),
    listOf("person"),
    listOf("circle", "circ"),
    listOf("bang"),
    listOf("cloud"),
    listOf("diam", "decision", "diamond", "question"),
    listOf("hex", "hexagon", "prepare"),
    listOf("lean-r", "lean-right", "in-out", "lean_right"),
    listOf("lean-l", "lean-left", "out-in", "lean_left"),
    listOf("trap-b", "priority", "trapezoid-bottom", "trapezoid"),
    listOf("trap-t", "manual", "trapezoid-top", "inv-trapezoid", "inv_trapezoid"),
    listOf("dbl-circ", "double-circle", "doublecircle"),
    listOf("text"),
    listOf("notch-rect", "card", "notched-rectangle"),
    listOf("lin-rect", "lined-rectangle", "lined-process", "lin-proc", "shaded-process"),
    listOf("sm-circ", "start", "small-circle", "stateStart"),
    listOf("fr-circ", "stop", "framed-circle", "stateEnd"),
    listOf("fork", "join", "forkJoin"),
    listOf("hourglass", "collate"),
    listOf("brace", "comment", "brace-l"),
    listOf("brace-r"),
    listOf("braces"),
    listOf("bolt", "com-link", "lightning-bolt"),
    listOf("doc", "document"),
    listOf("delay", "half-rounded-rectangle"),
    listOf("h-cyl", "das", "horizontal-cylinder"),
    listOf("lin-cyl", "disk", "lined-cylinder"),
    listOf("curv-trap", "curved-trapezoid", "display"),
    listOf("div-rect", "div-proc", "divided-rectangle", "divided-process"),
    listOf("tri", "extract", "triangle"),
    listOf("win-pane", "internal-storage", "window-pane"),
    listOf("f-circ", "junction", "filled-circle"),
    listOf("notch-pent", "loop-limit", "notched-pentagon"),
    listOf("flip-tri", "manual-file", "flipped-triangle"),
    listOf("sl-rect", "manual-input", "sloped-rectangle"),
    listOf("docs", "documents", "st-doc", "stacked-document"),
    listOf("st-rect", "procs", "processes", "stacked-rectangle"),
    listOf("bow-rect", "stored-data", "bow-tie-rectangle"),
    listOf("cross-circ", "summary", "crossed-circle"),
    listOf("tag-doc", "tagged-document"),
    listOf("tag-rect", "tagged-rectangle", "tag-proc", "tagged-process"),
    listOf("flag", "paper-tape"),
    listOf("odd", "rect_left_inv_arrow"),
    listOf("lin-doc", "lined-document"),
  )

  private val INTERNAL: List<String> = listOf(
    "state",
    "choice",
    "note",
    "composite",
    "rectWithTitle",
    "labelRect",
    "block_arrow",
    "collapsedGroup",
    "iconSquare",
    "iconCircle",
    "icon",
    "iconRounded",
    "imageSquare",
    "anchor",
    "kanbanItem",
    "mindmapCircle",
    "defaultMindmapNode",
    "classBox",
    "erBox",
    "requirementBox",
    "usecaseActor",
    "usecaseActorHollow",
    "usecaseActorAwesome",
    "usecaseActorIcon",
    "usecaseBusiness",
    "usecaseEllipse",
    "usecaseJsonTable",
  )

  private val SYNTAX: Map<String, String> = mapOf(
    "square" to "rect",
    "round" to "rounded",
    "ellipse" to "ellipse",
    "hexagon" to "hex",
    "diamond" to "diam",
  )

  private val canonical: Map<String, String> = HashMap<String, String>().apply {
    for (names in SHAPES) for (name in names) put(name, names[0])
    for (name in INTERNAL) put(name, name)
  }

  fun isValidShape(name: String): Boolean = canonical.containsKey(name)

  fun canonicalShape(name: String?): String {
    if (name == null) return "rect"
    return SYNTAX[name] ?: canonical[name] ?: "rect"
  }
}
