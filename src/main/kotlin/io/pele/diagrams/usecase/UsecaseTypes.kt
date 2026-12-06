package io.pele.diagrams.usecase

import io.pele.detect.DiagramType
import io.pele.types.DiagramModel

internal data class UsecaseSpan(val start: Int, val end: Int)

internal data class Actor(
  val id: String,
  val label: String,
  val labelType: String, // "text" | "markdown"
  val type: String, // "normal" | "hollow" | "awesome" | "icon"
  var icon: String? = null,
  val business: Boolean,
  var stereotype: String? = null,
  var parentId: String? = null,
  val classes: MutableList<String> = mutableListOf(),
  val styles: MutableList<String> = mutableListOf(),
)

internal data class UseCase(
  val id: String,
  val label: String,
  val labelType: String,
  val shape: String, // "ellipse" | "rect"
  val business: Boolean,
  var stereotype: String? = null,
  var parentId: String? = null,
  val classes: MutableList<String> = mutableListOf(),
  val styles: MutableList<String> = mutableListOf(),
)

internal data class SystemBoundary(
  val id: String,
  val label: String,
  val labelType: String,
  var type: String = "rect", // "rect" | "package"
  var members: MutableList<String> = mutableListOf(),
  var classes: MutableList<String> = mutableListOf(),
  val styles: MutableList<String> = mutableListOf(),
)

internal object UsecaseArrow {
  const val SOLID_ARROW = 0
  const val BACK_ARROW = 1
  const val LINE_SOLID = 2
  const val CIRCLE_ARROW = 3
  const val CROSS_ARROW = 4
  const val CIRCLE_ARROW_REVERSED = 5
  const val CROSS_ARROW_REVERSED = 6
}

internal data class Relationship(
  val id: String,
  val explicitId: Boolean,
  val source: String,
  val target: String,
  val type: String, // "association" | "include" | "extend" | "generalization"
  val arrowType: Int,
  var label: String? = null,
  var labelType: String? = null,
  val minlen: Int,
  val classes: MutableList<String> = mutableListOf(),
  val styles: MutableList<String> = mutableListOf(),
  var animate: Boolean = false,
  var animation: String? = null, // "fast" | "slow"
)

internal data class UsecaseNote(
  val id: String,
  val target: String,
  val label: String,
  val labelType: String,
)

internal data class UsecaseJsonNode(
  val id: String,
  var value: Map<String, Any?>,
  var propertyOrder: Map<String, List<String>>,
  val classes: MutableList<String> = mutableListOf(),
  val styles: MutableList<String> = mutableListOf(),
)

internal data class ClassDef(
  val id: String,
  val styles: MutableList<String>,
)

internal data class MetadataOccurrence(
  val key: String,
  val span: UsecaseSpan,
  val keySpan: UsecaseSpan,
  val valueSpan: UsecaseSpan,
)

internal data class NodeOccurrence(
  var id: String,
  val span: UsecaseSpan,
  val idSpan: UsecaseSpan,
  val labelSpan: UsecaseSpan? = null,
  var defines: Boolean? = null,
  val stereotypeSpan: UsecaseSpan? = null,
  val metadata: List<MetadataOccurrence>? = null,
  val classSpans: List<UsecaseSpan>? = null,
)

internal data class EdgeOccurrence(
  val id: String,
  var span: UsecaseSpan,
  var labelSpan: UsecaseSpan? = null,
  var idSpan: UsecaseSpan? = null,
  val metadata: List<MetadataOccurrence>? = null,
)

internal data class GraphStatement(
  var kind: String,
  var span: UsecaseSpan,
  var nodes: List<NodeOccurrence>? = null,
  var edges: List<EdgeOccurrence>? = null,
  var group: String? = null,
  var idSpan: UsecaseSpan? = null,
  var titleSpan: UsecaseSpan? = null,
  var endSpan: UsecaseSpan? = null,
  var ref: String? = null,
  var refSpan: UsecaseSpan? = null,
  var children: List<GraphStatement>? = null,
  var metadata: List<MetadataOccurrence>? = null,
  var classSpans: List<UsecaseSpan>? = null,
)

internal data class UsecaseModel(
  override val type: DiagramType = DiagramType.USECASE,
  val actors: LinkedHashMap<String, Actor> = LinkedHashMap(),
  val useCases: LinkedHashMap<String, UseCase> = LinkedHashMap(),
  val systemBoundaries: LinkedHashMap<String, SystemBoundary> = LinkedHashMap(),
  val relationships: MutableList<Relationship> = mutableListOf(),
  val notes: LinkedHashMap<String, UsecaseNote> = LinkedHashMap(),
  val jsonNodes: LinkedHashMap<String, UsecaseJsonNode> = LinkedHashMap(),
  val classDefs: LinkedHashMap<String, ClassDef> = LinkedHashMap(),
  var direction: String = "LR",
  var title: String? = null,
  var accTitle: String = "",
  var accDescr: String = "",
  var accDescription: String = "",
  var source: String = "",
  var headerSpan: UsecaseSpan = UsecaseSpan(0, 0),
  var statements: List<GraphStatement> = emptyList(),
) : DiagramModel
