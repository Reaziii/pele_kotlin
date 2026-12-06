package io.pele.diagrams.agentflow

import io.pele.diagrams.flowchart.FlowShapes
import kotlin.math.max

internal object AgentflowShapes {
  val SHAPE_ALIASES = mapOf(
    "task" to "roundedRect",
    "tool" to "subroutine",
    "input" to "lean-right",
    "decision" to "diamond",
    "refdoc" to "lin-doc",
    "action" to "hexagon",
    "round" to "rect",
  )

  val REMOVED_SHAPES = hashSetOf(
    "doc",
    "stadium",
    "terminal",
    "circle",
    "trapezoid",
    "inv_trapezoid",
    "inv-trapezoid",
    "doublecircle",
    "double-circle",
    "typeDeclaration",
    "procs",
    "lean_left",
    "lean-left",
    "in-out",
    "cylinder",
    "ellipse",
    "odd",
    "tag-rect",
    "tagged-rectangle",
    "delay",
    "half-rounded-rectangle",
    "lin-rect",
    "lined-rectangle",
    "win-pane",
    "window-pane",
    "curv-trap",
    "curved-trapezoid",
  )

  val ALLOWED_SHAPES = hashSetOf(
    "roundedRect",
    "subroutine",
    "subprocess",
    "subproc",
    "framed-rectangle",
    "lean-right",
    "diamond",
    "lin-doc",
    "lined-document",
    "hexagon",
    "hex",
    "connector",
    "collapsedGroup",
  )

  const val DEFAULT_SHAPE = "roundedRect"

  fun resolveShapeAlias(shape: String?): String? {
    if (shape.isNullOrEmpty()) return shape
    return SHAPE_ALIASES[shape] ?: shape
  }

  fun isValidShape(name: String): Boolean = FlowShapes.isValidShape(name) || name == "constructor"

  fun normaliseNodeShapes(nodes: List<AgentGraphNode>, db: AgentflowDb) {
    for (node in nodes) {
      if (node.isGroup) continue
      if (node.shape.isEmpty() || node.shape == "squareRect" || node.shape == "rect") {
        node.shape = DEFAULT_SHAPE
      }
      if (REMOVED_SHAPES.contains(node.shape)) {
        db.emitError(
          "SHAPE_REMOVED",
          "shape \"${node.shape}\" was removed in v0.8.1, using \"$DEFAULT_SHAPE\"",
          nodeId = node.id,
        )
        node.shape = DEFAULT_SHAPE
      } else if (!ALLOWED_SHAPES.contains(node.shape)) {
        db.emitWarning(
          "SHAPE_UNSUPPORTED",
          "shape \"${node.shape}\" is not supported, using \"$DEFAULT_SHAPE\"",
          nodeId = node.id,
        )
        node.shape = DEFAULT_SHAPE
      }
    }
  }
}

internal object AgentColorSlots {
  val KIND_SLOT = mapOf(
    "tool" to 0,
    "task" to 1,
    "decision" to 2,
    "input" to 3,
    "refdoc" to 4,
    "connector" to 5,
    "action" to 6,
  )

  val KIND_COUNT = KIND_SLOT.size

  fun containerSlotCount(paletteLength: Int): Int = max(1, paletteLength - KIND_COUNT)

  fun containerSlot(n: Int, paletteLength: Int): Int {
    val slot = KIND_COUNT + (n % containerSlotCount(paletteLength))
    return if (paletteLength > 0) slot % paletteLength else slot
  }

  fun assignColorSlots(
    nodes: List<AgentGraphNode>,
    kindOf: (String) -> String?,
    containerOrder: Map<String, Int>,
    paletteLength: Int,
  ) {
    var fallback = containerOrder.size
    for (node in nodes) {
      if (node.isGroup || node.shape == "collapsedGroup") {
        node.colorIndex = containerSlot(containerOrder[node.id] ?: fallback++, paletteLength)
        continue
      }
      val kind = kindOf(node.id)
      if (kind != null && KIND_SLOT.containsKey(kind)) node.kind = kind
    }
  }
}
