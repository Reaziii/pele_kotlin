package io.pele.diagrams.classdiagram

import io.pele.detect.DiagramType
import io.pele.text.Entities.decodeEntities
import io.pele.types.DiagramModel
import io.pele.util.JsHelpers
import io.pele.util.UrlSanitizer.sanitizeUrl
import java.util.Collections
import java.util.IdentityHashMap
import java.util.regex.Pattern

internal class ClassDb : DiagramModel {
  companion object {
    const val LINE_TYPE_LINE = 0
    const val LINE_TYPE_DOTTED = 1
    const val REL_AGGREGATION = 0
    const val REL_EXTENSION = 1
    const val REL_COMPOSITION = 2
    const val REL_DEPENDENCY = 3
    const val REL_LOLLIPOP = 4
    private const val DOM_ID_PREFIX = "classId-"
    private val RE_NL_WS = Pattern.compile("\\n[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")
  }

  override val type: DiagramType = DiagramType.CLASS
  var direction: String = "TB"
    private set
  val classes = LinkedHashMap<String, ClassNode>()
  val relations = ArrayList<ClassRelation>()
  val notes = LinkedHashMap<String, ClassNote>()
  val namespaces = LinkedHashMap<String, NamespaceNode>()
  val interfaces = ArrayList<ClassInterface>()
  val styleClasses = LinkedHashMap<String, StyleClass>()
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set

  private val namespaceStack = ArrayList<String>()
  private val withCssClass = HashMap<String, MutableSet<ClassNode>>()

  private fun splitName(id: String): Pair<String, String> {
    val at = id.indexOf('~')
    if (at <= 0) return id to ""
    val end = id.indexOf('~', at + 1)
    return id.substring(0, at) to id.substring(at + 1, if (end == -1) id.length else end)
  }

  private fun lookupId(id: String): String {
    val c = JsHelpers.charCodeAt(id, 0)
    return splitName(if (c in 48..57) DOM_ID_PREFIX + id else id).first
  }

  fun addClass(id: String) {
    val (className, type) = splitName(id)
    if (classes.containsKey(className)) return
    val node = ClassNode(
      id = className,
      type = type,
      label = className,
      cssClasses = "default",
    )
    classes[className] = node
    tag(node, "default")
  }

  private fun tag(node: ClassNode, cssClass: String) {
    val set = withCssClass.getOrPut(cssClass) { Collections.newSetFromMap(IdentityHashMap()) }
    set.add(node)
  }

  private fun ensure(id: String): ClassNode {
    addClass(id)
    return classes[splitName(id).first]!!
  }

  fun setClassLabel(id: String, label: String) {
    ensure(id).label = label
  }

  fun addRelation(relation: ClassRelation) {
    val (type1, type2) = relation.relation.type1 to relation.relation.type2
    if (type1 == REL_LOLLIPOP && type2 == -1) {
      addClass(relation.id2)
      relation.id1 = addInterface(relation.id1, relation.id2)
    } else if (type2 == REL_LOLLIPOP && type1 == -1) {
      addClass(relation.id1)
      relation.id2 = addInterface(relation.id2, relation.id1)
    } else {
      addClass(relation.id1)
      addClass(relation.id2)
    }
    relation.id1 = splitName(relation.id1).first
    relation.id2 = splitName(relation.id2).first
    relation.relationTitle1 = JsHelpers.jsTrim(relation.relationTitle1)
    relation.relationTitle2 = JsHelpers.jsTrim(relation.relationTitle2)
    relations.add(relation)
  }

  private fun addInterface(label: String, classId: String): String {
    val id = "interface${interfaces.size}"
    interfaces.add(ClassInterface(id, label, classId))
    return id
  }

  fun addAnnotation(className: String, annotation: String) {
    ensure(className).annotations.add(annotation)
  }

  fun addMember(className: String, member: String) {
    val node = ensure(className)
    val text = JsHelpers.jsTrim(member)
    if (text.startsWith("<<") && text.endsWith(">>")) {
      node.annotations.add(text.substring(2, text.length - 2))
    } else if (text.indexOf(')') > 0) {
      val parsed = ClassMember(text, "method")
      if (parsed.memberType == "method") node.methods.add(parsed) else node.members.add(parsed)
    } else if (text.isNotEmpty()) {
      node.members.add(ClassMember(text, "attribute"))
    }
  }

  fun addMembers(className: String, members: MutableList<String>) {
    members.reverse()
    for (member in members) addMember(className, member)
  }

  fun addNote(text: String, className: String? = null): String {
    val index = notes.size
    val id = "note$index"
    notes[id] = ClassNote(id, className, text, index)
    return id
  }

  fun cleanupLabel(label: String): String =
    JsHelpers.jsTrim(if (label.startsWith(':')) label.substring(1) else label)

  fun setCssClass(ids: String, className: String) {
    for (id in ids.split(',')) {
      val node = classes[lookupId(id)] ?: continue
      node.cssClasses += " $className"
      for (word in className.split(' ')) tag(node, word)
    }
  }

  fun defineClass(ids: List<String>, style: List<String>) {
    for (id in ids) {
      var styleClass = styleClasses[id]
      if (styleClass == null) {
        styleClass = StyleClass(id)
        styleClasses[id] = styleClass
      }
      for (s in style) {
        if (s.contains("color")) styleClass.textStyles.add(s.replaceFirst("fill", "bgFill"))
        styleClass.styles.add(s)
      }
      val tagged = withCssClass[id] ?: continue
      val parts = style.flatMap { it.split(',') }
      for (node in tagged) for (part in parts) node.styles.add(part)
    }
  }

  fun setTooltip(ids: String, tooltip: String?) {
    if (tooltip == null) return
    for (id in ids.split(',')) {
      classes[splitName(id).first]?.tooltip = tooltip
    }
  }

  fun setLink(ids: String, link: String, target: String? = null) {
    val url = JsHelpers.jsTrim(decodeEntities(link))
    for (id in ids.split(',')) {
      val node = classes[lookupId(id)]
      if (node != null) {
        node.link = if (url.isNotEmpty()) sanitizeUrl(url) else null
        node.linkTarget = target ?: "_blank"
      }
    }
    setCssClass(ids, "clickable")
  }

  fun setClickEvent(ids: String, functionName: String? = null, functionArgs: String? = null) {
    for (id in ids.split(',')) {
      classes[splitName(id).first]?.haveCallback = true
    }
    setCssClass(ids, "clickable")
  }

  fun setDirection(dir: String) {
    direction = dir
  }

  fun setAccTitle(text: String) {
    accTitle = JsHelpers.jsTrimStart(text)
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  fun addNamespace(id: String, label: String? = null): String {
    val prefix = namespaceStack.lastOrNull()
    val qualified = if (!prefix.isNullOrEmpty()) "$prefix.$id" else id
    namespaceStack.add(qualified)

    val existing = namespaces[qualified]
    if (existing != null) {
      existing.explicit = true
      if (!label.isNullOrEmpty()) existing.label = label
      return qualified
    }

    var parentId: String? = if (!prefix.isNullOrEmpty()) prefix else null
    var from = if (!prefix.isNullOrEmpty()) prefix.length + 1 else 0
    while (true) {
      val dot = qualified.indexOf('.', from)
      val leaf = dot == -1
      val current = if (leaf) qualified else qualified.substring(0, dot)
      var node = namespaces[current]
      if (node == null) {
        val part = qualified.substring(from, if (leaf) qualified.length else dot)
        node = NamespaceNode(
          id = current,
          label = if (leaf && !label.isNullOrEmpty()) label else part,
          parent = parentId,
          explicit = leaf,
        )
        namespaces[current] = node
      } else if (leaf) {
        node.explicit = true
      }
      val parent = if (!parentId.isNullOrEmpty()) namespaces[parentId] else null
      if (parent != null) {
        if (!parent.children.containsKey(current)) parent.children[current] = node
        if (node.parent == null) node.parent = parentId
      }
      if (leaf) return qualified
      parentId = current
      from = dot + 1
    }
  }

  fun popNamespace() {
    if (namespaceStack.isNotEmpty()) namespaceStack.removeAt(namespaceStack.size - 1)
  }

  fun addClassesToNamespace(id: String, classNames: List<String>, noteNames: List<String>) {
    val ns = namespaces[id] ?: return
    for (name in classNames) {
      val (className, _) = splitName(name)
      val node = classes[className] ?: continue
      node.parent = id
      ns.classes[className] = node
    }
    for (name in noteNames) {
      val note = notes[name] ?: continue
      note.parent = id
      ns.notes[name] = note
    }
  }

  fun setCssStyle(id: String, styles: List<String>) {
    val node = classes[id] ?: return
    for (s in styles) for (part in s.split(',')) node.styles.add(part)
  }
}
