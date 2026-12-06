package io.pele.diagrams.usecase

import io.pele.util.JsHelpers

internal data class JsonRow(
  val key: String,
  val accessibleKey: String,
  val value: String,
)

internal data class UsecaseGraphNode(
  val id: String,
  val label: String,
  val labelType: String,
  val shape: String,
  val isGroup: Boolean,
  val padding: Int,
  val cssClasses: String,
  val cssStyles: List<String>,
  val cssCompiledStyles: List<String>,
  val actorType: String? = null,
  val business: Boolean = false,
  val icon: String? = null,
  val stereotype: String? = null,
  val parentId: String? = null,
  val noteTarget: String? = null,
  val jsonRows: List<JsonRow>? = null,
  val boundaryType: String? = null,
)

internal data class UsecaseGraphEdge(
  val id: String,
  val start: String,
  val end: String,
  val relationshipType: String,
  val pattern: String,
  val arrowTypeStart: String,
  val arrowTypeEnd: String,
  var label: String? = null,
  var labelType: String? = null,
  val classes: String,
  val style: List<String>,
  val cssCompiledStyles: List<String>,
  val animate: Boolean,
  val animation: String? = null,
  val minlen: Int,
  val explicitId: Boolean,
  val internal: Boolean,
)

internal data class UsecaseGraph(
  val nodes: List<UsecaseGraphNode>,
  val edges: List<UsecaseGraphEdge>,
)

internal object UsecaseGraphBuilder {
  private val ACTOR_SHAPES = mapOf(
    "normal" to "usecaseActor",
    "hollow" to "usecaseActorHollow",
    "awesome" to "usecaseActorAwesome",
    "icon" to "usecaseActorIcon",
  )

  private val MARKERS = arrayOf(
    arrayOf("none", "arrow_point"),
    arrayOf("arrow_point", "none"),
    arrayOf("none", "none"),
    arrayOf("none", "arrow_circle"),
    arrayOf("none", "arrow_cross"),
    arrayOf("arrow_circle", "none"),
    arrayOf("arrow_cross", "none"),
  )

  private fun scalar(value: Any?): String = when (value) {
    is String -> value
    null -> "null"
    is Double -> JsHelpers.jsNumberString(value)
    else -> value.toString()
  }

  private fun flattenJsonRows(json: UsecaseJsonNode): List<JsonRow> {
    val rows = ArrayList<JsonRow>()
    val stack = ArrayList<Triple<Any?, String, String>>()
    stack.add(Triple(json.value, "", ""))
    val children = ArrayList<Triple<Any?, String, String>>()
    while (stack.isNotEmpty()) {
      val (current, path, pointer) = stack.removeAt(stack.size - 1)
      children.clear()
      when {
        current is List<*> -> {
          if (current.isEmpty()) {
            rows.add(JsonRow(path, path, "[]"))
          } else if (current.all { it == null || (it !is Map<*, *> && it !is List<*>) }) {
            current.forEachIndexed { i, item ->
              rows.add(JsonRow(if (i == 0) path else "", path, scalar(item)))
            }
          } else {
            current.forEachIndexed { i, item ->
              children.add(Triple(item, "$path[$i]", "$pointer/$i"))
            }
          }
        }
        current is Map<*, *> -> {
          @Suppress("UNCHECKED_CAST")
          val obj = current as Map<String, Any?>
          val keys = json.propertyOrder[pointer] ?: obj.keys.toList()
          if (keys.isEmpty()) rows.add(JsonRow(path, path, "{}"))
          for (key in keys) {
            children.add(
              Triple(
                if (obj.containsKey(key)) obj[key] else null,
                if (path.isNotEmpty()) "$path.$key" else key,
                "$pointer/${key.replace("~", "~0").replace("/", "~1")}",
              )
            )
          }
        }
        else -> rows.add(JsonRow(path, path, scalar(current)))
      }
      for (i in children.size - 1 downTo 0) stack.add(children[i])
    }
    return rows
  }

  private fun classList(vararg names: String?): String = names.filter { !it.isNullOrEmpty() }.joinToString(" ")

  private fun markers(relationship: Relationship): Array<String> {
    if (relationship.type == "generalization") return arrayOf("none", "extension")
    if (relationship.type != "association") return MARKERS[UsecaseArrow.SOLID_ARROW]
    return MARKERS.getOrNull(relationship.arrowType) ?: MARKERS[UsecaseArrow.LINE_SOLID]
  }

  fun buildUsecaseGraph(model: UsecaseModel): UsecaseGraph {
    val nodes = ArrayList<UsecaseGraphNode>()
    val edges = ArrayList<UsecaseGraphEdge>()

    fun compiled(classNames: List<String>): List<String> {
      val out = LinkedHashMap<String, String>()
      val names = ArrayList<String>(classNames.size + 1)
      names.add("default")
      names.addAll(classNames)
      for (name in names) {
        val definition = model.classDefs[name] ?: continue
        for (raw in definition.styles) {
          val style = raw.trim()
          val colon = style.indexOf(':')
          val property = (if (colon == -1) style else style.substring(0, colon)).trim()
          if (property.isNotEmpty()) out[property] = style
        }
      }
      return out.values.toList()
    }

    for (actor in model.actors.values) {
      val classes = ArrayList<String>()
      classes.add("default")
      classes.add("usecase-actor")
      classes.add("usecase-actor-${actor.type}")
      if (actor.business) classes.add("usecase-business")
      classes.addAll(actor.classes)
      nodes.add(
        UsecaseGraphNode(
          id = actor.id,
          label = actor.label,
          labelType = actor.labelType,
          shape = ACTOR_SHAPES[actor.type] ?: "usecaseActor",
          isGroup = false,
          padding = 10,
          cssClasses = classes.joinToString(" "),
          cssStyles = actor.styles.toList(),
          cssCompiledStyles = compiled(actor.classes),
          actorType = actor.type,
          business = actor.business,
          icon = actor.icon?.takeIf { it.isNotEmpty() },
          stereotype = actor.stereotype?.takeIf { it.isNotEmpty() },
          parentId = actor.parentId?.takeIf { it.isNotEmpty() },
        )
      )
    }

    for (useCase in model.useCases.values) {
      val ellipse = useCase.shape == "ellipse"
      val classes = ArrayList<String>()
      classes.add("default")
      classes.add("usecase-element")
      classes.add("usecase-${useCase.shape}")
      if (useCase.business) classes.add("usecase-business")
      classes.addAll(useCase.classes)
      nodes.add(
        UsecaseGraphNode(
          id = useCase.id,
          label = useCase.label,
          labelType = useCase.labelType,
          shape = if (!ellipse) "rect" else if (useCase.business) "usecaseBusiness" else "usecaseEllipse",
          isGroup = false,
          padding = if (ellipse) 20 else 10,
          cssClasses = classes.joinToString(" "),
          cssStyles = useCase.styles.toList(),
          cssCompiledStyles = compiled(useCase.classes),
          business = useCase.business,
          stereotype = useCase.stereotype?.takeIf { it.isNotEmpty() },
          parentId = useCase.parentId?.takeIf { it.isNotEmpty() },
        )
      )
    }

    for (note in model.notes.values) {
      nodes.add(
        UsecaseGraphNode(
          id = note.id,
          label = note.label,
          labelType = note.labelType,
          shape = "note",
          isGroup = false,
          padding = 10,
          cssClasses = "default usecase-note",
          cssStyles = emptyList(),
          cssCompiledStyles = compiled(emptyList()),
          noteTarget = note.target,
        )
      )
    }

    for (json in model.jsonNodes.values) {
      nodes.add(
        UsecaseGraphNode(
          id = json.id,
          label = json.id,
          labelType = "text",
          shape = "usecaseJsonTable",
          isGroup = false,
          padding = 10,
          cssClasses = classList("default", "usecase-json-table", *json.classes.toTypedArray()),
          cssStyles = json.styles.toList(),
          cssCompiledStyles = compiled(json.classes),
          jsonRows = flattenJsonRows(json),
        )
      )
    }

    for (boundary in model.systemBoundaries.values) {
      nodes.add(
        UsecaseGraphNode(
          id = boundary.id,
          label = boundary.label,
          labelType = boundary.labelType,
          shape = "usecaseSystemBoundary",
          isGroup = true,
          padding = 20,
          cssClasses = classList("default", "system-boundary", "system-boundary-${boundary.type}", *boundary.classes.toTypedArray()),
          cssStyles = boundary.styles.toList(),
          cssCompiledStyles = compiled(boundary.classes),
          boundaryType = boundary.type,
        )
      )
    }

    for (relationship in model.relationships) {
      val semantic = relationship.type == "include" || relationship.type == "extend"
      val m = markers(relationship)
      val animated = relationship.animate || relationship.animation != null
      val edgeClasses = ArrayList<String>()
      edgeClasses.add("default")
      edgeClasses.add("relationship")
      edgeClasses.add("relationship-${relationship.type}")
      edgeClasses.addAll(relationship.classes)
      if (animated) edgeClasses.add("edge-animation-${relationship.animation ?: "fast"}")
      val edge = UsecaseGraphEdge(
        id = relationship.id,
        start = relationship.source,
        end = relationship.target,
        relationshipType = relationship.type,
        pattern = if (semantic) "dotted" else "solid",
        arrowTypeStart = m[0],
        arrowTypeEnd = m[1],
        classes = edgeClasses.joinToString(" "),
        style = relationship.styles.toList(),
        cssCompiledStyles = compiled(relationship.classes),
        animate = relationship.animate,
        animation = relationship.animation,
        minlen = relationship.minlen,
        explicitId = relationship.explicitId,
        internal = false,
      )
      if (semantic) {
        edge.label = relationship.type
        edge.labelType = "text"
      } else if (relationship.type == "association") {
        if (!relationship.label.isNullOrEmpty()) edge.label = relationship.label
        if (relationship.labelType != null) edge.labelType = relationship.labelType
      }
      edges.add(edge)
    }

    for (note in model.notes.values) {
      edges.add(
        UsecaseGraphEdge(
          id = "${note.id}-edge",
          start = note.id,
          end = note.target,
          relationshipType = "note",
          pattern = "dotted",
          arrowTypeStart = "none",
          arrowTypeEnd = "none",
          classes = "default relationship relationship-note",
          style = emptyList(),
          cssCompiledStyles = compiled(emptyList()),
          animate = false,
          minlen = 1,
          explicitId = false,
          internal = true,
        )
      )
    }

    return UsecaseGraph(nodes, edges)
  }
}
