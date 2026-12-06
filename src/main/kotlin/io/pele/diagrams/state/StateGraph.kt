package io.pele.diagrams.state

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.util.JsHelpers

internal class StateNode(
  val id: String,
  var shape: String?,
  var label: String?,
  var description: MutableList<String>,
  var cssClasses: String,
  var cssCompiledStyles: MutableList<String>,
  var cssStyles: MutableList<String>,
  var type: String?,
  var isGroup: Boolean,
  var parentId: String? = null,
  var dir: String? = null,
  var position: String? = null,
  var noteFor: String? = null,
  var colorIndex: Int? = null,
)

internal class StateEdge(
  val id: String,
  val start: String,
  val end: String,
  val label: String,
  val classes: String,
  val pattern: String? = null,
)

internal class StateGraph(
  val nodes: List<StateNode>,
  val edges: List<StateEdge>,
)

internal object StateGraphBuilder {
  private class Draft(
    var shape: String?,
    var description: Any, // String or List<String>
    var cssClasses: String,
    var cssStyles: MutableList<String>,
    var type: String?,
    var dir: String?,
    var colorIndex: Int?,
  )

  private class Frame(
    val item: StateStmt?,
    val doc: List<StateStmtItem>,
    var at: Int,
    val alt: Boolean,
  )

  private fun direction(doc: List<StateStmtItem>): String {
    var dir = "TB"
    for (item in doc) if (item is DirectionStmt) dir = item.value
    return dir
  }

  private fun flattenToList(v: Any?): MutableList<String> = when (v) {
    is String -> mutableListOf(v)
    is List<*> -> v.mapNotNullTo(ArrayList()) { it as? String }
    else -> ArrayList()
  }

  fun buildStateGraph(
    rootDoc: List<StateStmtItem>,
    states: Map<String, StateStmt>,
    classes: Map<String, StateClassDef>,
  ): StateGraph {
    val nodes = ArrayList<StateNode>()
    val edges = ArrayList<StateEdge>()
    val byId = HashMap<String, StateNode>()
    val drafts = HashMap<String, Draft>()
    val slots = HashMap<String, Int?>()
    var counter = 0
    var nextSlot = 0

    fun insert(node: StateNode) {
      if (node.id.isEmpty() || node.id == "</join></fork>" || node.id == "</choice>") return
      if (node.cssClasses.isNotEmpty()) {
        var compiled: MutableList<String>? = null
        for (name in node.cssClasses.split(' ')) {
          val def = classes[name] ?: continue
          if (compiled == null) compiled = node.cssCompiledStyles.toMutableList()
          compiled.addAll(def.styles)
        }
        if (compiled != null) node.cssCompiledStyles = compiled
      }
      val existing = byId[node.id]
      if (existing != null) {
        val parentId = node.parentId ?: existing.parentId
        existing.shape = node.shape
        existing.label = node.label
        existing.description = node.description
        existing.cssClasses = node.cssClasses
        existing.cssCompiledStyles = node.cssCompiledStyles
        existing.cssStyles = node.cssStyles
        existing.type = node.type
        existing.isGroup = node.isGroup
        existing.dir = node.dir
        existing.position = node.position
        existing.noteFor = node.noteFor
        existing.colorIndex = node.colorIndex
        if (parentId != null) existing.parentId = parentId
      } else {
        byId[node.id] = node
        nodes.add(node)
      }
    }

    fun visit(parent: StateStmt?, item: StateStmt, alt: Boolean) {
      val id = item.id
      if (id == "root") return
      val known = states[id]
      val classStr = known?.classes?.joinToString(" ") ?: ""
      val styles = known?.styles ?: ArrayList()

      var draft = drafts[id]
      if (draft == null) {
        var shape: String? = "rect"
        if (item.start == true) shape = "stateStart"
        else if (item.start == false) shape = "stateEnd"
        if (item.type != "default") shape = item.type
        draft = Draft(
          shape = shape,
          description = id,
          cssClasses = "$classStr statediagram-state",
          cssStyles = styles,
          type = null,
          dir = null,
          colorIndex = null,
        )
        drafts[id] = draft
      }

      val itemDescr = item.description
      val hasDescr = when (itemDescr) {
        is String -> itemDescr.isNotEmpty()
        is List<*> -> itemDescr.isNotEmpty()
        else -> false
      }
      if (hasDescr) {
        val dd = draft.description
        if (dd is List<*>) {
          draft.shape = "rectWithTitle"
          val combined = flattenToList(dd)
          combined.addAll(flattenToList(itemDescr))
          draft.description = combined
        } else if ((dd as String).isNotEmpty()) {
          draft.shape = "rectWithTitle"
          if (dd == id) {
            draft.description = flattenToList(itemDescr)
          } else {
            val combined = mutableListOf(dd)
            combined.addAll(flattenToList(itemDescr))
            draft.description = combined
          }
        } else {
          draft.shape = "rect"
          draft.description = if (itemDescr is List<*>) flattenToList(itemDescr) else itemDescr as String
        }
      }

      val descrLen = when (val dd = draft.description) {
        is String -> dd.length
        is List<*> -> dd.size
        else -> 0
      }
      if (descrLen == 1 && draft.shape == "rectWithTitle") {
        draft.shape = if (draft.type == "group") "roundedWithTitle" else "rect"
      }

      if (draft.type == null && item.doc != null) {
        draft.type = "group"
        draft.dir = direction(item.doc!!)
        draft.shape = if (item.type == "divider") "divider" else "roundedWithTitle"
        if (draft.shape == "divider" && parent != null && slots.containsKey(parent.id)) {
          draft.colorIndex = slots[parent.id]
        } else {
          val slot = nextSlot++
          draft.colorIndex = if (JsHelpers.jsTrim(classStr).isNotEmpty() || styles.isNotEmpty()) null else slot
        }
        slots[id] = draft.colorIndex
        draft.cssClasses = "${draft.cssClasses} statediagram-cluster ${if (alt) "statediagram-cluster-alt" else ""}"
      }

      val full = draft.description
      val label: String
      val descrList: MutableList<String>
      if (full is List<*>) {
        val list = flattenToList(full)
        label = list.firstOrNull() ?: ""
        descrList = if (list.size > 1) list.subList(1, list.size).toMutableList() else ArrayList()
      } else {
        label = full as String
        descrList = ArrayList()
      }

      val node = StateNode(
        id = id,
        shape = draft.shape,
        label = if (draft.shape == "divider") "" else label,
        description = descrList,
        cssClasses = draft.cssClasses,
        cssCompiledStyles = ArrayList(),
        cssStyles = draft.cssStyles,
        type = draft.type,
        isGroup = draft.type == "group",
        dir = draft.dir,
        colorIndex = draft.colorIndex,
      )
      if (parent != null && parent.id != "root") node.parentId = parent.id

      val note = item.note
      if (note == null) {
        insert(node)
        return
      }
      fun aside(asideId: String, shape: String, cssClasses: String, isGroup: Boolean): StateNode = StateNode(
        id = asideId,
        shape = shape,
        label = note.text,
        description = ArrayList(),
        cssClasses = cssClasses,
        cssCompiledStyles = ArrayList(),
        cssStyles = ArrayList(),
        type = if (isGroup) "group" else "node",
        isGroup = isGroup,
        position = note.position,
      )

      val noteNode = aside("${id}----note-${counter++}", "note", "statediagram-note", false)
      noteNode.parentId = "${id}----parent"
      noteNode.noteFor = id
      insert(aside(noteNode.parentId!!, "noteGroup", draft.cssClasses, true))
      insert(noteNode)
      insert(node)
      val left = note.position == "left of"
      val from = if (left) noteNode.id else id
      val to = if (left) id else noteNode.id
      edges.add(StateEdge(id = "$from-$to", start = from, end = to, label = "", classes = "transition note-edge", pattern = "dashed"))
    }

    val stack = mutableListOf(Frame(null, rootDoc, 0, true))
    while (stack.isNotEmpty()) {
      val frame = stack[stack.size - 1]
      if (frame.at >= frame.doc.size) {
        stack.removeAt(stack.size - 1)
        continue
      }
      val item = frame.doc[frame.at++]
      when (item) {
        is StateStmt -> {
          visit(frame.item, item, frame.alt)
          val itemDoc = item.doc
          if (itemDoc != null) stack.add(Frame(item, itemDoc, 0, !frame.alt))
        }
        is RelationStmt -> {
          visit(frame.item, item.state1, frame.alt)
          visit(frame.item, item.state2, frame.alt)
          edges.add(StateEdge(id = "edge${counter++}", start = item.state1.id, end = item.state2.id, label = item.description ?: "", classes = "transition"))
        }
        else -> Unit
      }
    }

    for (node in nodes) {
      if (node.isGroup && node.description.isNotEmpty()) {
        throw PeleError(
          "Group nodes can only have label. Remove the additional description for node [${node.id}]",
          PeleErrorCode.SEMANTIC,
          PeleErrorInfo(type = "state"),
        )
      }
    }
    return StateGraph(nodes, edges)
  }
}
