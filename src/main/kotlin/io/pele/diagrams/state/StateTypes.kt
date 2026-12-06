package io.pele.diagrams.state

internal class StateNote(
  val position: String? = null,
  val text: String,
)

internal sealed interface StateStmtItem

internal class StateStmt(
  var id: String,
  var type: String? = null,
  var description: Any? = null, // String or List<String>
  val descriptions: MutableList<String> = ArrayList(),
  var doc: MutableList<StateStmtItem>? = null,
  var note: StateNote? = null,
  var start: Boolean? = null,
  val classes: MutableList<String> = ArrayList(),
  var styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
) : StateStmtItem

internal class RelationStmt(
  val state1: StateStmt,
  val state2: StateStmt,
  val description: String? = null,
) : StateStmtItem

internal class ClassDefStmt(
  val id: String,
  val classes: String,
) : StateStmtItem

internal class StyleStmt(
  val id: String,
  val styleClass: String,
) : StateStmtItem

internal class ApplyClassStmt(
  val id: String,
  val styleClass: String,
) : StateStmtItem

internal class DirectionStmt(
  var value: String,
) : StateStmtItem

internal class ClickStmt(
  val id: StateStmt,
  val url: String,
  val tooltip: String,
) : StateStmtItem

internal class TextStmt(
  val value: String,
) : StateStmtItem

internal class StateRelation(
  val id1: String,
  val id2: String,
  val relationTitle: String? = null,
)

internal class StateClassDef(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)

internal class StateLink(
  val url: String,
  val tooltip: String,
)
