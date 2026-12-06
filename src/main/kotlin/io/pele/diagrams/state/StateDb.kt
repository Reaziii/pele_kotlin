package io.pele.diagrams.state

import io.pele.detect.DiagramType
import io.pele.types.DiagramModel
import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal class StateDb : DiagramModel {
  override val type: DiagramType = DiagramType.STATE
  var rootDoc: MutableList<StateStmtItem> = ArrayList()
    private set
  var states = LinkedHashMap<String, StateStmt>()
  val relations = ArrayList<StateRelation>()
  var classes = LinkedHashMap<String, StateClassDef>()
  val links = LinkedHashMap<String, StateLink>()
  var graph: StateGraph = StateGraph(emptyList(), emptyList())
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set

  private var dividerCount = 0

  companion object {
    private val RE_NL_WS = Pattern.compile("\\n[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")
  }

  val direction: String
    get() {
      var dir = "TB"
      for (item in rootDoc) if (item is DirectionStmt) dir = item.value
      return dir
    }

  fun setRootDoc(doc: MutableList<StateStmtItem>) {
    rootDoc = doc
    translate()
    extract(doc)
  }

  fun extract(doc: List<StateStmtItem>) {
    states = LinkedHashMap()
    relations.clear()
    classes = LinkedHashMap()
    for (item in doc) {
      when (item) {
        is StateStmt -> addState(JsHelpers.jsTrim(item.id), item.type, item.doc, item.description, item.note)
        is RelationStmt -> addRelation(item.state1, item.state2, item.description ?: "")
        is ClassDefStmt -> addStyleClass(JsHelpers.jsTrim(item.id), item.classes)
        is StyleStmt -> {
          val styles = item.styleClass.split(',').mapTo(ArrayList()) { JsHelpers.jsTrim(it.replace(";", "")) }
          for (state in named(JsHelpers.jsTrim(item.id))) state.styles = styles.toMutableList()
        }
        is ApplyClassStmt -> setCssClass(JsHelpers.jsTrim(item.id), item.styleClass)
        is ClickStmt -> addLink(item.id.id, item.url, item.tooltip)
        else -> Unit
      }
    }
    graph = StateGraphBuilder.buildStateGraph(doc, states, classes)
  }

  private class TranslateFrame(
    val parentId: String,
    val item: StateStmtItem?, // null represents root
    val first: Boolean,
  )

  fun translate() {
    val pending = mutableListOf(TranslateFrame("root", null, true))
    while (pending.isNotEmpty()) {
      val frame = pending.removeAt(pending.size - 1)
      val parentId = frame.parentId
      val node = frame.item
      val first = frame.first
      if (node is RelationStmt) {
        pending.add(TranslateFrame(parentId, node.state2, false))
        pending.add(TranslateFrame(parentId, node.state1, true))
        continue
      }
      val doc: MutableList<StateStmtItem>?
      val nodeId: String
      if (node == null) {
        nodeId = "root"
        doc = rootDoc
      } else if (node is StateStmt) {
        if (node.id == "[*]") {
          node.id = parentId + (if (first) "_start" else "_end")
          node.start = first
        } else {
          node.id = JsHelpers.jsTrim(node.id)
        }
        nodeId = node.id
        doc = node.doc
      } else {
        continue
      }
      if (doc == null) continue

      val regions = ArrayList<StateStmt>()
      var current = ArrayList<StateStmtItem>()
      for (item in doc) {
        if (item is StateStmt && item.type == "divider" && item.doc == null) {
          regions.add(
            StateStmt(
              id = item.id,
              type = item.type,
              description = item.description,
              doc = current,
              note = item.note,
              start = item.start,
            ),
          )
          current = ArrayList()
        } else {
          current.add(item)
        }
      }
      val finalDoc: MutableList<StateStmtItem>
      if (regions.isNotEmpty()) {
        if (current.isNotEmpty()) {
          regions.add(StateStmt(id = getDividerId(), type = "divider", doc = current))
        }
        @Suppress("UNCHECKED_CAST")
        finalDoc = regions as MutableList<StateStmtItem>
        if (node == null) rootDoc = finalDoc else (node as StateStmt).doc = finalDoc
      } else {
        finalDoc = doc
      }
      for (i in finalDoc.size - 1 downTo 0) {
        pending.add(TranslateFrame(nodeId, finalDoc[i], true))
      }
    }
  }

  fun addState(
    id: String,
    type: String? = "default",
    doc: MutableList<StateStmtItem>? = null,
    descr: Any? = null,
    note: StateNote? = null,
    classes: List<String>? = null,
  ) {
    val trimmedId = JsHelpers.jsTrim(id)
    var state = states[trimmedId]
    if (state == null) {
      state = StateStmt(id = trimmedId, type = type, doc = doc, note = note)
      states[trimmedId] = state
    } else {
      if (state.doc == null) state.doc = doc
      if (state.type.isNullOrEmpty()) state.type = type
    }
    if (descr != null) {
      if (descr is String) {
        if (descr.isNotEmpty()) addDescription(trimmedId, JsHelpers.jsTrim(descr))
      } else if (descr is List<*>) {
        for (text in descr) if (text is String) addDescription(trimmedId, JsHelpers.jsTrim(text))
      }
    }
    if (note != null) state.note = note
    if (classes != null) for (name in classes) setCssClass(trimmedId, JsHelpers.jsTrim(name))
  }

  fun addLink(stateId: String, url: String, tooltip: String) {
    links[stateId] = StateLink(url, tooltip)
  }

  fun addRelation(item1: StateStmt, item2: StateStmt, title: String = "") {
    addState(item1.id, item1.type, item1.doc, item1.description, item1.note, item1.classes)
    addState(item2.id, item2.type, item2.doc, item2.description, item2.note, item2.classes)
    relations.add(StateRelation(JsHelpers.jsTrim(item1.id), JsHelpers.jsTrim(item2.id), title))
  }

  fun addDescription(id: String, descr: String) {
    val d = if (descr.startsWith(':')) JsHelpers.jsTrim(descr.replaceFirst(":", "")) else descr
    states[id]?.descriptions?.add(d)
  }

  fun getDividerId(): String = "divider-id-${++dividerCount}"

  fun addStyleClass(id: String, styleAttributes: String = "") {
    var found = classes[id]
    if (found == null) {
      found = StateClassDef(id)
      classes[id] = found
    }
    if (styleAttributes.isEmpty()) return
    for (attrib in styleAttributes.split(',')) {
      val fixed = JsHelpers.jsTrim(attrib.replaceFirst(";", ""))
      if (attrib.contains("color")) {
        found.textStyles.add(fixed.replaceFirst("fill", "bgFill").replaceFirst("color", "fill"))
      }
      found.styles.add(fixed)
    }
  }

  fun setCssClass(itemIds: String, cssClassName: String) {
    for (state in named(itemIds)) state.classes.add(cssClassName)
  }

  fun setDirection(dir: String) {
    for (item in rootDoc) {
      if (item is DirectionStmt) {
        item.value = dir
        return
      }
    }
    rootDoc.add(0, DirectionStmt(dir))
  }

  fun trimColon(text: String): String =
    if (text.startsWith(':')) JsHelpers.jsTrim(text.substring(1)) else JsHelpers.jsTrim(text)

  fun setAccTitle(text: String) {
    accTitle = JsHelpers.jsTrimStart(text)
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  private fun named(ids: String): List<StateStmt> {
    val out = ArrayList<StateStmt>()
    for (id in ids.split(',')) {
      var state = states[id]
      if (state == null) {
        addState(id)
        state = states[JsHelpers.jsTrim(id)]
      }
      if (state != null) out.add(state)
    }
    return out
  }
}
