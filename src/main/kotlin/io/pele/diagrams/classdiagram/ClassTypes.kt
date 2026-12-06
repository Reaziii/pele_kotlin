package io.pele.diagrams.classdiagram

internal class ClassNode(
  val id: String,
  val type: String,
  var label: String,
  var cssClasses: String,
  val methods: MutableList<ClassMember> = ArrayList(),
  val members: MutableList<ClassMember> = ArrayList(),
  val annotations: MutableList<String> = ArrayList(),
  val styles: MutableList<String> = ArrayList(),
  var parent: String? = null,
  var link: String? = null,
  var linkTarget: String? = null,
  var haveCallback: Boolean = false,
  var tooltip: String? = null,
)

internal class ClassRelationSpec(
  val type1: Int, // -1 represents 'none'
  val type2: Int, // -1 represents 'none'
  val lineType: Int,
)

internal class ClassRelation(
  var id1: String,
  var id2: String,
  var relationTitle1: String,
  var relationTitle2: String,
  var title: String? = null,
  val relation: ClassRelationSpec,
)

internal class ClassNote(
  val id: String,
  val targetClass: String?,
  val text: String,
  val index: Int,
  var parent: String? = null,
)

internal class ClassInterface(
  val id: String,
  val label: String,
  val classId: String,
)

internal class NamespaceNode(
  val id: String,
  var label: String,
  val classes: MutableMap<String, ClassNode> = LinkedHashMap(),
  val notes: MutableMap<String, ClassNote> = LinkedHashMap(),
  val children: MutableMap<String, NamespaceNode> = LinkedHashMap(),
  var parent: String? = null,
  var explicit: Boolean = false,
)

internal class StyleClass(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)
