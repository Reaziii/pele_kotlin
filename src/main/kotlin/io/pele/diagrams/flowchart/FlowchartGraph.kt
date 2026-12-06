package io.pele.diagrams.flowchart

import io.pele.util.JsHelpers

internal class GraphNode(
  val id: String,
  val label: String?,
  val labelType: LabelType,
  var shape: String,
  var isGroup: Boolean,
  var parentId: String?,
  var cssStyles: List<String>,
  var cssCompiledStyles: List<String>,
  var cssClasses: String,
  var dir: String?,
  val link: String? = null,
  val linkTarget: String? = null,
  val tooltip: String? = null,
  val icon: String? = null,
  val pos: String? = null,
  val img: String? = null,
  val assetWidth: Double? = null,
  val assetHeight: Double? = null,
  val constraint: String? = null,
  val colorIndex: Int? = null,
  var metadata: Map<String, Any?>? = null,
)

internal class GraphEdge(
  val id: String,
  val isUserDefinedId: Boolean,
  val start: String,
  val end: String,
  val type: String,
  val label: String,
  val labelType: LabelType,
  val thickness: String?,
  val pattern: String?,
  val minlen: Int?,
  val arrowTypeStart: String,
  val arrowTypeEnd: String,
  val cssCompiledStyles: List<String>,
  val style: List<String>,
  val classes: String,
  val animate: Boolean?,
  val animation: String?,
  val curve: String?,
)

internal class FlowGraph(
  val nodes: MutableList<GraphNode>,
  val edges: MutableList<GraphEdge>,
)

internal object FlowchartGraphBuilder {
  private fun shapeOf(vertex: FlowNode): String {
    if (!vertex.img.isNullOrEmpty()) return "imageSquare"
    if (!vertex.icon.isNullOrEmpty()) {
      return when (vertex.form) {
        "circle" -> "iconCircle"
        "square" -> "iconSquare"
        "rounded" -> "iconRounded"
        else -> "icon"
      }
    }
    return when (vertex.type) {
      "square", null -> "squareRect"
      "round" -> "roundedRect"
      else -> vertex.type!!
    }
  }

  private fun arrows(type: String?): Pair<String, String> = when (type) {
    "arrow_point", "arrow_circle", "arrow_cross" -> "none" to type
    "double_arrow_point", "double_arrow_circle", "double_arrow_cross" -> {
      val single = type.replace("double_", "")
      single to single
    }
    else -> "none" to "arrow_point"
  }

  fun buildFlowGraph(db: FlowDb, defaultCurve: String? = null): FlowGraph {
    val nodes = ArrayList<GraphNode>()
    val edges = ArrayList<GraphEdge>()
    val subgraphs = db.subgraphs

    fun compiled(classNames: List<String>): List<String> {
      val out = ArrayList<String>()
      for (name in classNames) {
        val def = db.classes[name] ?: continue
        for (s in def.styles) out.add(JsHelpers.jsTrim(s))
        for (s in def.textStyles) out.add(JsHelpers.jsTrim(s))
      }
      return out
    }

    val subgraphParent = HashMap<String, String>()
    for (sg in subgraphs) {
      for (childId in sg.nodes) {
        if (db.subgraph(childId) != null) subgraphParent[childId] = sg.id
      }
    }

    val declarationIndex = HashMap<String, Int>()
    val childrenOf = HashMap<String, MutableList<String>>()
    for (sg in subgraphs) {
      val parent = subgraphParent[sg.id] ?: continue
      childrenOf.getOrPut(parent) { ArrayList() }.add(sg.id)
    }
    var nextIndex = 0
    for (sg in subgraphs) {
      if (subgraphParent.containsKey(sg.id)) continue
      val pending = ArrayList<String>()
      pending.add(sg.id)
      while (pending.isNotEmpty()) {
        val id = pending.removeAt(pending.size - 1)
        if (declarationIndex.containsKey(id)) continue
        declarationIndex[id] = nextIndex++
        val kids = childrenOf[id]
        if (kids != null) {
          for (i in kids.size - 1 downTo 0) pending.add(kids[i])
        }
      }
    }

    fun isCollapsed(id: String): Boolean = db.subgraph(id)?.metadata?.get("view") == "collapsed"
    var anyCollapsed = false
    for (sg in subgraphs) if (sg.metadata?.get("view") == "collapsed") anyCollapsed = true

    val outermost = HashMap<String, String?>()
    fun outermostCollapsed(id: String): String? {
      val chain = ArrayList<String>()
      val seen = HashSet<String>()
      var current: String? = id
      while (current != null && !outermost.containsKey(current) && seen.add(current)) {
        chain.add(current)
        current = subgraphParent[current]
      }
      var result = if (current != null) outermost[current] else null
      for (i in chain.size - 1 downTo 0) {
        if (result == null && isCollapsed(chain[i])) result = chain[i]
        outermost[chain[i]] = result
      }
      return result
    }

    val hidden = HashSet<String>()
    val collapsedInto = HashMap<String, String>()
    if (anyCollapsed) {
      for (sg in subgraphs) {
        val ancestor = outermostCollapsed(sg.id) ?: continue
        if (sg.id != ancestor) {
          hidden.add(sg.id)
          collapsedInto[sg.id] = ancestor
        }
        for (childId in sg.nodes) {
          if (childId == ancestor) continue
          hidden.add(childId)
          collapsedInto[childId] = ancestor
        }
      }
    }

    val parentOf = HashMap<String, String>()
    val groups = HashSet<String>()
    for (i in subgraphs.size - 1 downTo 0) {
      val sg = subgraphs[i]
      if (hidden.contains(sg.id)) continue
      if (sg.nodes.isNotEmpty()) groups.add(sg.id)
      for (id in sg.nodes) parentOf[id] = sg.id
    }

    val byId = HashMap<String, GraphNode>()
    for (i in subgraphs.size - 1 downTo 0) {
      val sg = subgraphs[i]
      if (hidden.contains(sg.id)) continue
      val collapsed = sg.metadata?.get("view") == "collapsed"
      val node = GraphNode(
        id = sg.id,
        label = sg.title,
        labelType = sg.labelType,
        parentId = parentOf[sg.id],
        cssStyles = emptyList(),
        cssCompiledStyles = compiled(sg.classes),
        cssClasses = sg.classes.joinToString(" "),
        shape = if (collapsed) "collapsedGroup" else "rect",
        dir = sg.dir,
        isGroup = !collapsed,
        colorIndex = declarationIndex[sg.id],
        metadata = if (!collapsed) sg.metadata else null,
      )
      nodes.add(node)
      byId[sg.id] = node
    }

    for (vertex in db.nodes.values) {
      if (hidden.contains(vertex.id)) continue
      val existing = byId[vertex.id]
      if (existing != null) {
        existing.cssStyles = vertex.styles
        existing.cssCompiledStyles = compiled(vertex.classes)
        existing.cssClasses = vertex.classes.joinToString(" ")
        continue
      }
      val isGroup = groups.contains(vertex.id)
      val compiledList = ArrayList<String>(2 + vertex.classes.size)
      compiledList.add("default")
      compiledList.add("node")
      compiledList.addAll(vertex.classes)
      val node = GraphNode(
        id = vertex.id,
        label = vertex.text,
        labelType = vertex.labelType,
        parentId = parentOf[vertex.id],
        cssStyles = vertex.styles,
        cssCompiledStyles = compiled(compiledList),
        cssClasses = "default " + vertex.classes.joinToString(" "),
        dir = vertex.dir,
        link = vertex.link,
        linkTarget = vertex.linkTarget,
        tooltip = db.tooltips[vertex.id],
        icon = vertex.icon,
        pos = vertex.pos,
        img = vertex.img,
        assetWidth = vertex.assetWidth,
        assetHeight = vertex.assetHeight,
        constraint = vertex.constraint,
        isGroup = isGroup,
        shape = if (isGroup) "rect" else shapeOf(vertex),
      )
      nodes.add(node)
    }

    db.edges.forEachIndexed { index, raw ->
      val start = collapsedInto[raw.start] ?: raw.start
      val end = collapsedInto[raw.end] ?: raw.end
      if (start == end && (collapsedInto.containsKey(raw.start) || collapsedInto.containsKey(raw.end))) return@forEachIndexed

      val (arrowStart, arrowEnd) = arrows(raw.type)
      val styles = ArrayList<String>()
      db.defaultEdgeStyle?.let { styles.addAll(it) }
      raw.style?.let { styles.addAll(it) }
      val plain = raw.stroke == "invisible" || raw.type == "arrow_open"
      edges.add(
        GraphEdge(
          id = if (!raw.id.isNullOrEmpty()) raw.id!! else "L_${start}_${end}_$index",
          isUserDefinedId = raw.isUserDefinedId,
          start = start,
          end = end,
          type = raw.type ?: "normal",
          label = raw.text,
          labelType = raw.labelType,
          thickness = raw.stroke,
          pattern = raw.stroke,
          minlen = raw.length,
          classes = if (raw.stroke == "invisible") "" else "edge-thickness-normal edge-pattern-solid flowchart-link",
          arrowTypeStart = if (plain) "none" else arrowStart,
          arrowTypeEnd = if (plain) "none" else arrowEnd,
          cssCompiledStyles = compiled(raw.classes),
          style = styles,
          animate = raw.animate,
          animation = raw.animation,
          curve = if (!raw.interpolate.isNullOrEmpty()) raw.interpolate
          else if (!db.defaultInterpolate.isNullOrEmpty()) db.defaultInterpolate
          else defaultCurve,
        ),
      )
    }

    return FlowGraph(nodes, edges)
  }
}
