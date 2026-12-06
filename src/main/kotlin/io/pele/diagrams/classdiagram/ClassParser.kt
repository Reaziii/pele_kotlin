package io.pele.diagrams.classdiagram

import io.pele.errors.syntaxError
import io.pele.util.JsHelpers

internal object ClassParser {
  private const val COUNT = ClassTokens.PUNCTUATION + 1

  private val ALPHANUM = BooleanArray(COUNT).apply {
    for (t in intArrayOf(ClassTokens.UNICODE_TEXT, ClassTokens.ALPHA, ClassTokens.MINUS)) this[t] = true
  }

  private val STYLE_PART = BooleanArray(COUNT).apply {
    for (t in intArrayOf(ClassTokens.ALPHA, ClassTokens.COLON, ClassTokens.BRKT, ClassTokens.STYLE, ClassTokens.PCT, ClassTokens.LABEL)) {
      this[t] = true
    }
  }

  private val END_TYPE = IntArray(COUNT).apply {
    this[ClassTokens.AGGREGATION] = 1
    this[ClassTokens.EXTENSION] = 2
    this[ClassTokens.COMPOSITION] = 3
    this[ClassTokens.DEPENDENCY] = 4
    this[ClassTokens.LOLLIPOP] = 5
  }

  private const val NAME_TOKENS = "'UNICODE_TEXT', 'NUM', 'ALPHA', 'MINUS', 'BQUOTE_STR'"

  private class Frame(
    val id: String,
    val classes: MutableList<String> = ArrayList(),
    val notes: MutableList<String> = ArrayList(),
  )

  fun parseClassDiagram(src: String, db: ClassDb) {
    val tokens = ClassLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == ClassTokens.ERROR) throw syntaxError("class", src, starts[i], "", lexical = true)
      throw syntaxError("class", src, starts[i], "Expecting $expected, got '${ClassTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${ClassTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun alphaNum(): String {
      if (!ALPHANUM[types[i]]) fail("'UNICODE_TEXT', 'NUM', 'ALPHA', 'MINUS'")
      return texts[i++]
    }

    fun name(generic: Boolean): String {
      val sb = StringBuilder()
      while (true) {
        if (types[i] == ClassTokens.BQUOTE_STR) {
          sb.append(texts[i++])
          break
        }
        if (!ALPHANUM[types[i]]) fail(NAME_TOKENS)
        sb.append(texts[i++])
        val t = types[i]
        if (t == ClassTokens.DOT) {
          sb.append('.')
          i++
        } else if (!ALPHANUM[t] && t != ClassTokens.BQUOTE_STR) {
          break
        }
      }
      if (generic && types[i] == ClassTokens.GENERICTYPE) sb.append('~').append(texts[i++]).append('~')
      return sb.toString()
    }

    fun classLabel(): String {
      i++
      val label = expect(ClassTokens.STR)
      expect(ClassTokens.SQE)
      return label
    }

    fun members(): MutableList<String> {
      if (types[i] != ClassTokens.MEMBER) fail("'STRUCT_STOP', 'MEMBER'")
      val list = ArrayList<String>()
      while (types[i] == ClassTokens.MEMBER) list.add(texts[i++])
      expect(ClassTokens.STRUCT_STOP)
      list.reverse()
      return list
    }

    fun classStatement(): String {
      i++
      val id = name(true)
      db.addClass(id)
      if (types[i] == ClassTokens.SQS) db.setClassLabel(id, classLabel())
      when (types[i]) {
        ClassTokens.STYLE_SEPARATOR -> {
          i++
          val css = alphaNum()
          db.setCssClass(id, css)
          if (types[i] == ClassTokens.STRUCT_START) {
            i++
            db.addMembers(id, members())
          }
        }
        ClassTokens.STRUCT_START -> {
          i++
          if (types[i] == ClassTokens.STRUCT_STOP) i++
          else db.addMembers(id, members())
        }
        ClassTokens.ANNOTATION_START -> {
          i++
          val annotation = alphaNum()
          expect(ClassTokens.ANNOTATION_END)
          db.addAnnotation(id, annotation)
          if (types[i] == ClassTokens.STRUCT_START) {
            i++
            if (types[i] == ClassTokens.STRUCT_STOP) i++
            else db.addMembers(id, members())
          }
        }
      }
      return id
    }

    fun noteStatement(): String {
      if (types[i++] == ClassTokens.NOTE) return db.addNote(expect(ClassTokens.STR))
      val id = name(true)
      return db.addNote(expect(ClassTokens.STR), id)
    }

    fun namespaceStatement() {
      val open = ArrayList<Frame>()
      while (true) {
        i++
        val ns = name(false)
        val id = if (types[i] == ClassTokens.SQS) db.addNamespace(ns, classLabel()) else db.addNamespace(ns)
        expect(ClassTokens.STRUCT_START)
        if (types[i] == ClassTokens.NEWLINE) i++
        open.add(Frame(id))
        var item = true
        while (item) {
          val frame = open[open.size - 1]
          val t = types[i]
          if (t == ClassTokens.NAMESPACE) break
          if (t == ClassTokens.CLASS) frame.classes.add(classStatement())
          else if (t == ClassTokens.NOTE || t == ClassTokens.NOTE_FOR) frame.notes.add(noteStatement())
          else fail("'NAMESPACE', 'CLASS', 'NOTE_FOR', 'NOTE'")
          while (true) {
            if (types[i] == ClassTokens.NEWLINE) {
              val next = types[i + 1]
              if (next == ClassTokens.NAMESPACE || next == ClassTokens.CLASS || next == ClassTokens.NOTE || next == ClassTokens.NOTE_FOR) {
                i++
                break
              }
              i++
            }
            expect(ClassTokens.STRUCT_STOP)
            val done = open.removeAt(open.size - 1)
            db.addClassesToNamespace(done.id, done.classes, done.notes)
            db.popNamespace()
            if (open.isEmpty()) {
              item = false
              break
            }
          }
        }
        if (open.isEmpty()) return
      }
    }

    fun relationEnd(): Int {
      val type = END_TYPE[types[i]]
      if (type == 0) return -1
      i++
      return type - 1
    }

    fun classOrRelation() {
      val id1 = name(true)
      var t = types[i]
      if (t == ClassTokens.LABEL) {
        db.addMember(id1, db.cleanupLabel(texts[i++]))
        return
      }
      var title1 = "none"
      if (t == ClassTokens.STR) {
        title1 = texts[i++]
        t = types[i]
      } else if (END_TYPE[t] == 0 && t != ClassTokens.LINE && t != ClassTokens.DOTTED_LINE) {
        return
      }
      val type1 = relationEnd()
      t = types[i]
      if (t != ClassTokens.LINE && t != ClassTokens.DOTTED_LINE) {
        fail("'AGGREGATION', 'EXTENSION', 'COMPOSITION', 'DEPENDENCY', 'LOLLIPOP', 'LINE', 'DOTTED_LINE'")
      }
      i++
      val type2 = relationEnd()
      val title2 = if (types[i] == ClassTokens.STR) texts[i++] else "none"
      val id2 = name(true)
      val relation = ClassRelation(
        id1 = id1,
        id2 = id2,
        relation = ClassRelationSpec(type1, type2, if (t == ClassTokens.LINE) 0 else 1),
        relationTitle1 = title1,
        relationTitle2 = title2,
      )
      if (types[i] == ClassTokens.LABEL) relation.title = db.cleanupLabel(texts[i++])
      db.addRelation(relation)
    }

    fun styles(): List<String> {
      val out = ArrayList<String>()
      while (true) {
        if (!STYLE_PART[types[i]]) fail("'ALPHA', 'NUM', 'COLON', 'UNIT', 'SPACE', 'BRKT', 'STYLE', 'PCT', 'LABEL'")
        val sb = StringBuilder(texts[i++])
        while (STYLE_PART[types[i]]) sb.append(texts[i++])
        out.add(sb.toString())
        if (types[i] != ClassTokens.COMMA) return out
        i++
      }
    }

    fun tooltip(id: String) {
      if (types[i] == ClassTokens.STR) db.setTooltip(id, texts[i++])
    }

    fun linkStatement(id: String) {
      val href = expect(ClassTokens.STR)
      val tip = if (types[i] == ClassTokens.STR) texts[i++] else null
      if (types[i] == ClassTokens.LINK_TARGET) db.setLink(id, href, texts[i++])
      else db.setLink(id, href)
      if (tip != null) db.setTooltip(id, tip)
    }

    fun statement() {
      when (val t = types[i]) {
        ClassTokens.UNICODE_TEXT, ClassTokens.ALPHA, ClassTokens.MINUS, ClassTokens.BQUOTE_STR -> classOrRelation()
        ClassTokens.NAMESPACE -> namespaceStatement()
        ClassTokens.CLASS -> classStatement()
        ClassTokens.MEMBER -> i++
        ClassTokens.ANNOTATION_START -> {
          i++
          val annotation = alphaNum()
          expect(ClassTokens.ANNOTATION_END)
          db.addAnnotation(name(true), annotation)
        }
        ClassTokens.CALLBACK -> {
          i++
          val id = name(true)
          db.setClickEvent(id, expect(ClassTokens.STR))
          tooltip(id)
        }
        ClassTokens.LINK -> {
          i++
          linkStatement(name(true))
        }
        ClassTokens.CLICK -> {
          i++
          val id = name(true)
          if (types[i] == ClassTokens.HREF) {
            i++
            linkStatement(id)
          } else {
            val fn = expect(ClassTokens.CALLBACK_NAME)
            if (types[i] == ClassTokens.CALLBACK_ARGS) db.setClickEvent(id, fn, texts[i++])
            else db.setClickEvent(id, fn)
            tooltip(id)
          }
        }
        ClassTokens.STYLE -> {
          i++
          val id = expect(ClassTokens.ALPHA)
          db.setCssStyle(id, styles())
        }
        ClassTokens.CSSCLASS -> {
          i++
          val ids = expect(ClassTokens.STR)
          db.setCssClass(ids, expect(ClassTokens.ALPHA))
        }
        ClassTokens.NOTE, ClassTokens.NOTE_FOR -> noteStatement()
        ClassTokens.CLASSDEF -> {
          i++
          val ids = mutableListOf(expect(ClassTokens.ALPHA))
          while (types[i] == ClassTokens.COMMA) {
            i++
            ids.add(expect(ClassTokens.ALPHA))
          }
          db.defineClass(ids, styles())
        }
        ClassTokens.direction_tb, ClassTokens.direction_bt, ClassTokens.direction_rl, ClassTokens.direction_lr -> {
          i++
          db.setDirection(
            when (t) {
              ClassTokens.direction_tb -> "TB"
              ClassTokens.direction_bt -> "BT"
              ClassTokens.direction_rl -> "RL"
              else -> "LR"
            },
          )
        }
        ClassTokens.acc_title -> {
          i++
          db.setAccTitle(JsHelpers.jsTrim(expect(ClassTokens.acc_title_value)))
        }
        ClassTokens.acc_descr -> {
          i++
          db.setAccDescription(JsHelpers.jsTrim(expect(ClassTokens.acc_descr_value)))
        }
        ClassTokens.acc_descr_multiline_value -> db.setAccDescription(JsHelpers.jsTrim(texts[i++]))
        else -> fail(
          "'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'NAMESPACE', 'ANNOTATION_START', 'CLASS', 'MEMBER', 'NOTE_FOR', 'NOTE', 'CLASSDEF', 'direction_tb', 'CALLBACK', 'LINK', 'CLICK', 'STYLE', 'CSSCLASS', 'ALPHA', 'MINUS', 'BQUOTE_STR'",
        )
      }
    }

    val header = types[i] == ClassTokens.CLASS_DIAGRAM
    if (header) {
      i++
      expect(ClassTokens.NEWLINE)
    }
    while (true) {
      statement()
      if (types[i] != ClassTokens.NEWLINE) break
      i++
      if (types[i] == ClassTokens.EOF || types[i] == ClassTokens.END) break
    }
    if (header) expect(ClassTokens.EOF)
    expect(ClassTokens.END)
  }
}
