package io.pele.diagrams.agentflow

internal data class AgentGraphNode(
  val id: String,
  val label: String?,
  val labelType: String,
  var shape: String,
  val isGroup: Boolean,
  val parentId: String?,
  var cssStyles: List<String>,
  var cssCompiledStyles: List<String>,
  var cssClasses: String,
  val dir: String?,
  val link: String? = null,
  val linkTarget: String? = null,
  val tooltip: String? = null,
  var colorIndex: Int? = null,
  var kind: String? = null,
  val metadata: Map<String, Any?>? = null,
)

internal data class AgentGraphEdge(
  val id: String,
  val isUserDefinedId: Boolean,
  val start: String,
  val end: String,
  val type: String,
  val label: String,
  val labelType: String,
  val thickness: String?,
  val pattern: String?,
  val minlen: Int?,
  val arrowTypeStart: String,
  val arrowTypeEnd: String,
  val cssCompiledStyles: List<String>,
  val style: List<String>,
  val classes: String,
  val animate: Any?,
  val animation: Any?,
  val curve: String?,
  val metadata: Map<String, Any?>?,
)

internal data class AgentGraph(
  val nodes: List<AgentGraphNode>,
  val edges: List<AgentGraphEdge>,
)

internal object AgentflowGraphBuilder {
  fun buildAgentGraph(db: AgentflowDb, paletteLength: Int, defaultCurve: String? = null): AgentGraph {
    val nodes = ArrayList<AgentGraphNode>()
    val edges = ArrayList<AgentGraphEdge>()
    val subgraphs = db.subgraphs

    fun compiled(classNames: List<String>): List<String> {
      val out = ArrayList<String>()
      for (name in classNames) {
        val def = db.classes[name] ?: continue
        for (s in def.styles) out.add(s.trim())
        for (s in def.textStyles) out.add(s.trim())
      }
      return out
    }

    val hidden = HashSet<String>()
    val owner = HashMap<String, String>()
    val walked = HashSet<String>()
    for (sg in subgraphs) {
      if (sg.metadata?.get("view") != "collapsed" || hidden.contains(sg.id)) continue
      val pending = ArrayList<String>()
      pending.add(sg.id)
      while (pending.isNotEmpty()) {
        val members = db.subgraph(pending.removeAt(pending.size - 1))?.nodes ?: continue
        for (childId in members) {
          if (childId == sg.id || hidden.contains(childId)) continue
          hidden.add(childId)
          owner[childId] = sg.id
          if (!walked.contains(childId)) pending.add(childId)
        }
      }
      walked.add(sg.id)
    }

    val collapsedInto = HashMap<String, String>()
    for (id in hidden) {
      val path = ArrayList<String>()
      path.add(id)
      var top = owner[id]!!
      while (true) {
        val known = collapsedInto[top]
        val up = known ?: owner[top]
        if (up == null) break
        if (known == null) path.add(top)
        top = up
        if (known != null) break
      }
      for (p in path) collapsedInto[p] = top
    }

    val position = HashMap<String, Int>()
    subgraphs.forEachIndexed { idx, sg -> position[sg.id] = idx }

    val parentOf = HashMap<String, String>()
    fun closesLoop(childId: String, parentId: String, at: Int): Boolean {
      val childAt = position[childId]
      if (childAt == null || childAt < at) return false
      var current: String? = parentId
      var hops = 0
      while (current != null && hops <= subgraphs.size) {
        if (current == childId) return true
        current = parentOf[current]
        hops++
      }
      return false
    }

    for (i in subgraphs.size - 1 downTo 0) {
      val sg = subgraphs[i]
      if (hidden.contains(sg.id)) continue
      for (id in sg.nodes) {
        if (closesLoop(id, sg.id, i)) {
          db.emitWarning(
            "CONTAINMENT_VIOLATION",
            "Container \"${sg.id}\" cannot contain \"$id\" because \"$id\" already contains it. The nesting that would close the loop is dropped.",
            nodeId = id,
          )
          continue
        }
        parentOf[id] = sg.id
      }
    }

    val byId = HashMap<String, AgentGraphNode>()
    for (i in subgraphs.size - 1 downTo 0) {
      val sg = subgraphs[i]
      if (hidden.contains(sg.id)) continue
      val collapsed = sg.metadata?.get("view") == "collapsed"
      val meta = if (collapsed) {
        LinkedHashMap<String, Any?>(sg.metadata.orEmpty()).apply { put("containerType", sg.type) }
      } else {
        sg.metadata
      }
      val node = AgentGraphNode(
        id = sg.id,
        label = sg.title,
        labelType = sg.labelType,
        shape = if (collapsed) "collapsedGroup" else "flowGroup",
        isGroup = !collapsed,
        parentId = parentOf[sg.id],
        cssStyles = emptyList(),
        cssCompiledStyles = compiled(sg.classes),
        cssClasses = sg.classes.joinToString(" "),
        dir = sg.dir,
        metadata = meta,
      )
      nodes.add(node)
      byId[sg.id] = node
    }

    for (vertex in db.nodes.values) {
      if (hidden.contains(vertex.id)) continue
      val existing = byId[vertex.id]
      if (existing != null) {
        existing.cssStyles = vertex.styles.toList()
        existing.cssCompiledStyles = compiled(vertex.classes)
        existing.cssClasses = vertex.classes.joinToString(" ")
        continue
      }
      val type = AgentflowShapes.resolveShapeAlias(vertex.type)
      val node = AgentGraphNode(
        id = vertex.id,
        label = vertex.text,
        labelType = vertex.labelType,
        shape = if (type == "square" || type == null) "squareRect" else type,
        isGroup = false,
        parentId = parentOf[vertex.id],
        cssStyles = vertex.styles.toList(),
        cssCompiledStyles = compiled(listOf("default", "node") + vertex.classes),
        cssClasses = "default " + vertex.classes.joinToString(" "),
        dir = vertex.dir,
        link = vertex.link,
        linkTarget = vertex.linkTarget,
        tooltip = db.tooltips[vertex.id],
        metadata = vertex.metadata,
      )
      nodes.add(node)
      byId[vertex.id] = node
    }

    db.edges.forEachIndexed { index, raw ->
      val start = collapsedInto[raw.start] ?: raw.start
      val end = collapsedInto[raw.end] ?: raw.end
      if (start == end && raw.start != raw.end) return@forEachIndexed
      val styles = ArrayList<String>()
      db.defaultEdgeStyle?.let { styles.addAll(it) }
      raw.style?.let { styles.addAll(it) }
      val arrow = when (raw.type) {
        "arrow_open" -> "none"
        "arrow_cross", "arrow_point" -> raw.type!!
        else -> "arrow_point"
      }
      edges.add(
        AgentGraphEdge(
          id = raw.id ?: "L_${start}_${end}_$index",
          isUserDefinedId = raw.isUserDefinedId,
          start = start,
          end = end,
          type = raw.type ?: "normal",
          label = raw.text,
          labelType = raw.labelType,
          thickness = raw.stroke,
          pattern = raw.stroke,
          minlen = raw.length,
          arrowTypeStart = "none",
          arrowTypeEnd = arrow,
          cssCompiledStyles = compiled(raw.classes),
          style = styles,
          classes = "edge-thickness-normal edge-pattern-solid flowchart-link",
          animate = raw.animate,
          animation = raw.animation,
          curve = raw.interpolate ?: db.defaultInterpolate ?: defaultCurve,
          metadata = raw.metadata,
        )
      )
    }

    AgentflowShapes.normaliseNodeShapes(nodes, db)

    val children = HashMap<String, MutableList<String>>()
    for (sg in subgraphs) {
      val parent = parentOf[sg.id] ?: continue
      val kids = children[parent]
      if (kids != null) kids.add(sg.id) else children[parent] = mutableListOf(sg.id)
    }
    val order = HashMap<String, Int>()
    for (sg in subgraphs) {
      if (parentOf[sg.id] != null) continue
      val pending = ArrayList<String>()
      pending.add(sg.id)
      while (pending.isNotEmpty()) {
        val id = pending.removeAt(pending.size - 1)
        if (order.containsKey(id)) continue
        order[id] = order.size
        val kids = children[id]
        if (kids != null) {
          for (i in kids.size - 1 downTo 0) pending.add(kids[i])
        }
      }
    }

    AgentColorSlots.assignColorSlots(
      nodes,
      { id ->
        if (db.connectors.containsKey(id)) "connector"
        else db.nodes[id]?.let { db.vertexKind(it) }
      },
      order,
      paletteLength,
    )

    return AgentGraph(nodes, edges)
  }
}
