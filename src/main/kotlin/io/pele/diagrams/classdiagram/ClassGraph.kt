package io.pele.diagrams.classdiagram

internal class GraphNode(
  val id: String,
  val label: String,
  val isGroup: Boolean,
  val shape: String,
  val parentId: String?,
  var parent: Int,
  val classNode: ClassNode? = null,
  val colorIndex: Int? = null,
)

internal class GraphEdge(
  val id: String,
  val start: String,
  val end: String,
  val source: Int,
  val target: Int,
  val label: String?,
  val arrowTypeStart: String,
  val arrowTypeEnd: String,
  val startLabelRight: String,
  val endLabelLeft: String,
  val pattern: String,
  val classes: String,
)

internal class ClassGraph(
  val nodes: List<GraphNode>,
  val edges: List<GraphEdge>,
)

internal object ClassGraphBuilder {
  private val MARKERS = arrayOf("aggregation", "extension", "composition", "dependency", "lollipop")

  private fun marker(type: Int): String =
    if (type in MARKERS.indices) MARKERS[type] else "none"

  fun buildClassGraph(model: ClassDb, hierarchical: Boolean = true): ClassGraph {
    val nodes = ArrayList<GraphNode>()
    val edges = ArrayList<GraphEdge>()
    val namespaceAt = HashMap<String, Int>()
    val classAt = HashMap<String, Int>()
    val interfaceAt = HashMap<String, Int>()

    val declared = HashMap<String, String?>()
    fun declaredAncestor(id: String?): String? {
      if (hierarchical || id == null) return id
      val chain = ArrayList<String>()
      var current: String? = id
      var found: String? = null
      while (!current.isNullOrEmpty()) {
        if (declared.containsKey(current)) {
          found = declared[current]
          break
        }
        val ns = model.namespaces[current] ?: break
        if (ns.explicit) {
          found = current
          break
        }
        chain.add(current)
        current = ns.parent
      }
      for (visited in chain) declared[visited] = found
      return found
    }

    fun group(id: String?): Int = if (id == null) -1 else (namespaceAt[id] ?: -1)

    for (ns in model.namespaces.values) {
      if (!hierarchical && !ns.explicit) continue
      namespaceAt[ns.id] = nodes.size
      nodes.add(
        GraphNode(
          id = ns.id,
          label = if (hierarchical) ns.label else ns.id,
          isGroup = true,
          shape = "rect",
          parentId = if (hierarchical) ns.parent else null,
          parent = -1,
        ),
      )
    }
    for (node in nodes) node.parent = group(node.parentId)

    var colorIndex = 0
    for (classNode in model.classes.values) {
      val parentId = declaredAncestor(classNode.parent)
      classAt[classNode.id] = nodes.size
      nodes.add(
        GraphNode(
          id = classNode.id,
          label = classNode.label,
          isGroup = false,
          shape = "classBox",
          parentId = parentId,
          parent = group(parentId),
          classNode = classNode,
          colorIndex = colorIndex++,
        ),
      )
    }

    for (note in model.notes.values) {
      val parentId = declaredAncestor(note.parent)
      val target = if (note.targetClass == null) null else classAt[note.targetClass]
      if (target != null) {
        edges.add(
          GraphEdge(
            id = "edgeNote${note.index}",
            start = note.id,
            end = nodes[target].id,
            source = nodes.size,
            target = target,
            label = null,
            arrowTypeStart = "none",
            arrowTypeEnd = "none",
            startLabelRight = "",
            endLabelLeft = "",
            pattern = "dotted",
            classes = "relation",
          ),
        )
      }
      nodes.add(
        GraphNode(
          id = note.id,
          label = note.text,
          isGroup = false,
          shape = "note",
          parentId = parentId,
          parent = group(parentId),
        ),
      )
    }

    for (item in model.interfaces) {
      val owner = classAt[item.classId]
      interfaceAt[item.id] = nodes.size
      nodes.add(
        GraphNode(
          id = item.id,
          label = item.label,
          isGroup = false,
          shape = "interface",
          parentId = null,
          parent = if (owner == null) -1 else nodes[owner].parent,
        ),
      )
    }

    var count = 0
    for (relation in model.relations) {
      count++
      val type1 = relation.relation.type1
      val type2 = relation.relation.type2
      val startAt = if (type1 == ClassDb.REL_LOLLIPOP && type2 == -1) interfaceAt else classAt
      val endAt = if (startAt === classAt && type2 == ClassDb.REL_LOLLIPOP && type1 == -1) interfaceAt else classAt
      edges.add(
        GraphEdge(
          id = "id_${relation.id1}_${relation.id2}_$count",
          start = relation.id1,
          end = relation.id2,
          source = startAt[relation.id1] ?: -1,
          target = endAt[relation.id2] ?: -1,
          label = relation.title,
          arrowTypeStart = marker(type1),
          arrowTypeEnd = marker(type2),
          startLabelRight = if (relation.relationTitle1 == "none") "" else relation.relationTitle1,
          endLabelLeft = if (relation.relationTitle2 == "none") "" else relation.relationTitle2,
          pattern = if (relation.relation.lineType == 1) "dashed" else "solid",
          classes = "relation",
        ),
      )
    }

    return ClassGraph(nodes, edges)
  }
}
