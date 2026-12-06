package io.pele.diagrams.agentflow

import io.pele.detect.DiagramType
import io.pele.types.DiagramModel

internal data class AgentFlowText(
  val text: String,
  val type: String, // "text" | "string" | "markdown"
)

internal data class AgentLoc(
  val firstLine: Int,
  val firstColumn: Int,
  val lastLine: Int,
  val lastColumn: Int,
)

internal data class AgentNode(
  val id: String,
  var text: String? = null,
  var labelType: String = "text",
  var type: String? = null,
  val styles: MutableList<String> = mutableListOf(),
  val classes: MutableList<String> = mutableListOf(),
  var dir: String? = null,
  var props: MutableMap<String, String>? = null,
  var link: String? = null,
  var linkTarget: String? = null,
  var metadata: MutableMap<String, Any?>? = null,
  var isConnector: Boolean = false,
)

internal data class AgentEdge(
  val start: String,
  val end: String,
  var type: String? = null,
  var text: String = "",
  var labelType: String = "text",
  var stroke: String? = null,
  var edgeSemantic: String? = null,
  var length: Int? = null,
  var style: MutableList<String>? = null,
  val classes: MutableList<String> = mutableListOf(),
  var id: String? = null,
  var isUserDefinedId: Boolean = false,
  var interpolate: String? = null,
  var animate: Any? = null,
  var animation: Any? = null,
  var metadata: MutableMap<String, Any?>? = null,
)

internal data class AgentClassDef(
  val id: String,
  val styles: MutableList<String> = mutableListOf(),
  val textStyles: MutableList<String> = mutableListOf(),
)

internal data class AgentSubgraph(
  val id: String,
  var nodes: MutableList<String>,
  var title: String,
  val classes: MutableList<String> = mutableListOf(),
  var dir: String? = null,
  val labelType: String,
  val type: String = "flow",
  var metadata: MutableMap<String, Any?>? = null,
)

internal data class AgentLinkInfo(
  var type: String,
  var stroke: String,
  var length: Int? = null,
  var edgeSemantic: String? = null,
  var text: AgentFlowText? = null,
  var id: String? = null,
)

internal sealed interface AgentDocItem {
  data class Single(val value: String) : AgentDocItem
  data class Many(val values: List<String>) : AgentDocItem
  data class DirStmt(val value: String) : AgentDocItem
}

internal data class ElementPosition(
  val startLine: Int,
  val startColumn: Int,
  var endLine: Int,
  var endColumn: Int,
  val startIndex: Int = 0,
  val endIndex: Int = 0,
)

internal data class ElementMapping(
  val id: String,
  var type: String, // "vertex" | "edge" | "subgraph" | "connector" | "attachment"
  val position: ElementPosition,
)

internal data class AgentDiagnostic(
  val id: String,
  val severity: String, // "warning" | "error"
  val message: String,
  val nodeId: String? = null,
  val edgeId: String? = null,
  val position: ElementPosition? = null,
)

internal data class SemanticVertex(
  val id: String,
  var label: String? = null,
  var shape: String? = null,
  var vertexKind: String? = null,
  var metadata: Map<String, Any?>? = null,
)

internal data class SemanticEdge(
  val start: String,
  val end: String,
  var id: String? = null,
  var label: String? = null,
  var type: String? = null,
  var stroke: String? = null,
  var edgeSemantic: String? = null,
  var length: Int? = null,
  var metadata: Map<String, Any?>? = null,
)

internal data class SemanticSubgraph(
  val id: String,
  val type: String = "flow",
  val title: String,
  val nodes: List<String>,
  var metadata: Map<String, Any?>? = null,
  var direction: String? = null,
)

internal data class SemanticConnector(
  val id: String,
  var title: String? = null,
  var metadata: Map<String, Any?>? = null,
)

internal data class SemanticModel(
  var direction: String? = null,
  val vertices: List<SemanticVertex>,
  val edges: List<SemanticEdge>,
  val subGraphs: List<SemanticSubgraph>,
  val connectors: List<SemanticConnector>,
  val diagnostics: List<AgentDiagnostic>,
)

internal interface AgentflowModel : DiagramModel {
  override val type: DiagramType get() = DiagramType.AGENTFLOW
  val direction: String?
  val nodes: Map<String, AgentNode>
  val edges: List<AgentEdge>
  val subgraphs: List<AgentSubgraph>
  val connectors: Map<String, AgentNode>
  val classes: Map<String, AgentClassDef>
  val tooltips: Map<String, String>
  val defaultEdgeStyle: MutableList<String>?
  val defaultInterpolate: String?
  val mappings: List<ElementMapping>
  val diagnostics: List<AgentDiagnostic>
  val title: String?
  val accTitle: String?
  val accDescr: String?
  fun semanticModel(): SemanticModel
}
