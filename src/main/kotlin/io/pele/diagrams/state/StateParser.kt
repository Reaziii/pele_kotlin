package io.pele.diagrams.state

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.locate
import io.pele.errors.syntaxError
import io.pele.util.JsHelpers

internal object StateParser {
  private val DIRECTIONS = arrayOf("TB", "BT", "RL", "LR")
  private const val STATEMENT =
    "'NL', 'ID', 'HIDE_EMPTY', 'scale', 'COMPOSIT_STATE', 'STATE_DESCR', 'FORK', 'JOIN', 'CHOICE', 'CONCURRENT', 'note', " +
      "'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'CLICK', 'classDef', 'style', 'class', 'direction_tb', " +
      "'direction_bt', 'direction_rl', 'direction_lr', 'EDGE_STATE'"

  fun parseState(src: String, db: StateDb): MutableList<StateStmtItem> {
    val tokens = StateLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == StateTokens.ERROR) {
        val err = tokens.error
        if (err != null) {
          val loc = locate(src, starts[i])
          throw PeleError(
            err,
            PeleErrorCode.SYNTAX,
            PeleErrorInfo(type = "state", line = loc.line, column = loc.column, snippet = loc.snippet),
          )
        }
        throw syntaxError("state", src, starts[i], "", lexical = true)
      }
      throw syntaxError("state", src, starts[i], "Expecting $expected, got '${StateTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${StateTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun idStatement(): StateStmt {
      val t = types[i]
      if (t != StateTokens.ID && t != StateTokens.EDGE_STATE) fail("'ID', 'EDGE_STATE'")
      val id = JsHelpers.jsTrim(texts[i++])
      if (types[i] != StateTokens.STYLE_SEPARATOR) return StateStmt(id = id, type = "default", description = "")
      i++
      return StateStmt(id = id, type = "default", description = "", classes = mutableListOf(JsHelpers.jsTrim(expect(StateTokens.ID))))
    }

    while (types[i] == StateTokens.NL) i++
    if (types[i] != StateTokens.SD) fail("'NL', 'SD'")
    i++

    var doc = ArrayList<StateStmtItem>()
    val outer = ArrayList<ArrayList<StateStmtItem>>()

    fun add(value: StateStmtItem) {
      if (value is TextStmt && value.value == "nl") return
      doc.add(value)
    }

    fun open(id: String, description: String) {
      i++
      val inner = ArrayList<StateStmtItem>()
      doc.add(StateStmt(id = id, type = "default", description = description, doc = inner))
      outer.add(doc)
      doc = inner
    }

    while (true) {
      val t = types[i]
      when (t) {
        StateTokens.NL -> i++
        StateTokens.ID, StateTokens.EDGE_STATE -> {
          val first = idStatement()
          when (types[i]) {
            StateTokens.DESCR -> {
              first.description = db.trimColon(texts[i++])
              add(first)
            }
            StateTokens.ARROW -> {
              i++
              val second = idStatement()
              if (types[i] == StateTokens.DESCR) {
                add(RelationStmt(first, second, db.trimColon(texts[i++])))
              } else {
                add(RelationStmt(first, second))
              }
            }
            else -> add(first)
          }
        }
        StateTokens.HIDE_EMPTY -> add(TextStmt(texts[i++]))
        StateTokens.scale -> {
          i++
          expect(StateTokens.WIDTH)
          add(TextStmt(texts[i - 2]))
        }
        StateTokens.COMPOSIT_STATE -> {
          if (types[i + 1] == StateTokens.STRUCT_START) open(texts[i++], "")
          else add(TextStmt(texts[i++]))
        }
        StateTokens.STATE_DESCR -> {
          val description = texts[i++]
          expect(StateTokens.AS)
          val id = expect(StateTokens.ID)
          if (types[i] == StateTokens.STRUCT_START) {
            open(id, description)
          } else if (id.contains(':')) {
            val parts = id.split(':')
            add(StateStmt(id = parts[0], type = "default", description = listOf(JsHelpers.jsTrim(description), parts[1])))
          } else {
            add(StateStmt(id = id, type = "default", description = JsHelpers.jsTrim(description)))
          }
        }
        StateTokens.FORK -> add(StateStmt(id = texts[i++], type = "fork"))
        StateTokens.JOIN -> add(StateStmt(id = texts[i++], type = "join"))
        StateTokens.CHOICE -> add(StateStmt(id = texts[i++], type = "choice"))
        StateTokens.CONCURRENT -> {
          i++
          add(StateStmt(id = db.getDividerId(), type = "divider"))
        }
        StateTokens.note -> {
          val keyword = texts[i++]
          if (types[i] == StateTokens.left_of || types[i] == StateTokens.right_of) {
            val position = JsHelpers.jsTrim(texts[i++])
            val id = JsHelpers.jsTrim(expect(StateTokens.ID))
            add(StateStmt(id = id, note = StateNote(position, JsHelpers.jsTrim(expect(StateTokens.NOTE_TEXT)))))
          } else {
            if (types[i] != StateTokens.NOTE_TEXT) fail("'NOTE_TEXT', 'left_of', 'right_of'")
            i++
            expect(StateTokens.AS)
            expect(StateTokens.ID)
            add(TextStmt(keyword))
          }
        }
        StateTokens.direction_tb,
        StateTokens.direction_bt,
        StateTokens.direction_rl,
        StateTokens.direction_lr -> {
          val value = DIRECTIONS[t - StateTokens.direction_tb]
          i++
          db.setDirection(value)
          add(DirectionStmt(value))
        }
        StateTokens.acc_title -> {
          i++
          val value = JsHelpers.jsTrim(expect(StateTokens.acc_title_value))
          db.setAccTitle(value)
          add(TextStmt(value))
        }
        StateTokens.acc_descr -> {
          i++
          val value = JsHelpers.jsTrim(expect(StateTokens.acc_descr_value))
          db.setAccDescription(value)
          add(TextStmt(value))
        }
        StateTokens.acc_descr_multiline_value -> {
          val value = JsHelpers.jsTrim(texts[i++])
          db.setAccDescription(value)
          add(TextStmt(value))
        }
        StateTokens.CLICK -> {
          i++
          val id = idStatement()
          val url: String
          var tooltip = ""
          if (types[i] == StateTokens.HREF) {
            i++
            url = expect(StateTokens.STRING)
          } else {
            if (types[i] != StateTokens.STRING) fail("'STRING', 'HREF'")
            url = texts[i++]
            tooltip = expect(StateTokens.STRING)
          }
          expect(StateTokens.NL)
          add(ClickStmt(id, url, tooltip))
        }
        StateTokens.classDef -> {
          i++
          val id = JsHelpers.jsTrim(expect(StateTokens.CLASSDEF_ID))
          add(ClassDefStmt(id, JsHelpers.jsTrim(expect(StateTokens.CLASSDEF_STYLEOPTS))))
        }
        StateTokens.style -> {
          i++
          val id = JsHelpers.jsTrim(expect(StateTokens.STYLE_IDS))
          add(StyleStmt(id, JsHelpers.jsTrim(expect(StateTokens.STYLEDEF_STYLEOPTS))))
        }
        StateTokens.classTok -> {
          i++
          val id = JsHelpers.jsTrim(expect(StateTokens.CLASSENTITY_IDS))
          add(ApplyClassStmt(id, JsHelpers.jsTrim(expect(StateTokens.STYLECLASS))))
        }
        StateTokens.STRUCT_STOP -> {
          if (outer.isEmpty()) fail("'\$end', $STATEMENT")
          i++
          doc = outer.removeAt(outer.size - 1)
        }
        StateTokens.END -> {
          if (outer.isNotEmpty()) fail("'STRUCT_STOP', $STATEMENT")
          db.setRootDoc(doc)
          return doc
        }
        else -> fail(if (outer.isNotEmpty()) "'STRUCT_STOP', $STATEMENT" else "'\$end', $STATEMENT")
      }
    }
  }
}
