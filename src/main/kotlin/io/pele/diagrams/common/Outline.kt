package io.pele.diagrams.common

import io.pele.errors.syntaxError
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.max

internal interface OutlineDb {
  fun getType(start: String, end: String): Int
  fun addNode(level: Int, id: String, descr: String, type: Int, shapeData: String? = null)
  fun decorateNode(icon: String? = null, className: String? = null)
}

internal object Outline {
  object T {
    const val END = 0
    const val ERROR = 1
    const val SPACELINE = 2
    const val NL = 3
    const val EOF = 4
    const val KEYWORD = 5
    const val SPACELIST = 6
    const val ICON = 7
    const val CLASS = 8
    const val NODE_DSTART = 9
    const val NODE_ID = 10
    const val NODE_DESCR = 11
    const val NODE_DEND = 12
    const val SHAPE_DATA = 13
  }

  private val NAMES = arrayOf(
    "1",
    "INVALID",
    "SPACELINE",
    "NL",
    "EOF",
    "",
    "SPACELIST",
    "ICON",
    "CLASS",
    "NODE_DSTART",
    "NODE_ID",
    "NODE_DESCR",
    "NODE_DEND",
    "SHAPE_DATA",
  )

  fun tokenName(type: Int, kanban: Boolean): String =
    if (type == T.KEYWORD) (if (kanban) "KANBAN" else "MINDMAP") else NAMES[type]

  class OutlineTokens(
    val types: IntArray,
    val texts: Array<String>,
    val starts: IntArray,
  )

  object NODE_TYPE {
    const val DEFAULT = 0
    const val NO_BORDER = 0
    const val ROUNDED_RECT = 1
    const val RECT = 2
    const val CIRCLE = 3
    const val CLOUD = 4
    const val BANG = 5
    const val HEXAGON = 6
  }

  fun getType(start: String, end: String): Int = when (start) {
    "[" -> NODE_TYPE.RECT
    "(" -> if (end == ")") NODE_TYPE.ROUNDED_RECT else NODE_TYPE.CLOUD
    "((" -> NODE_TYPE.CIRCLE
    ")" -> NODE_TYPE.CLOUD
    "))" -> NODE_TYPE.BANG
    "{{" -> NODE_TYPE.HEXAGON
    else -> NODE_TYPE.DEFAULT
  }

  private object S {
    const val INITIAL = 0
    const val CLASS = 1
    const val ICON = 2
    const val NODE = 3
    const val NSTR = 4
    const val NSTR2 = 5
    const val DATA = 6
    const val DATA_STR = 7
  }

  private val RE_SPACE = Pattern.compile("$JS_WS_CLASS+")
  private val RE_LINE = Pattern.compile("[^\\n\\r\\u2028\\u2029]+")
  private val RE_ID = Pattern.compile("[^(\\[\\n){}]+")
  private val RE_ID_KANBAN = Pattern.compile("[^(\\[\\n){}@]+")
  private val RE_DESCR = Pattern.compile("[^)\\](}]+")
  private val RE_MD = Pattern.compile("[^`\"]+")
  private val RE_DATA = Pattern.compile("[^}^\"]+")
  private val RE_BR = Pattern.compile("\\n$JS_WS_CLASS*")

  private fun letters(src: String, p: Int, word: String): Boolean {
    for (k in word.indices) {
      val c = JsHelpers.charCodeAt(src, p + k)
      if (c < 0 || (c or 32) != word[k].code) return false
    }
    return true
  }

  fun tokenize(src: String, kanban: Boolean): OutlineTokens {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val keyword = if (kanban) "kanban" else "mindmap"
    val reId = if (kanban) RE_ID_KANBAN else RE_ID
    var state = S.INITIAL
    var p = 0
    var nextBreak = -1

    fun put(type: Int, text: String, end: Int) {
      types.add(type)
      texts.add(text)
      starts.add(p)
      p = end
    }

    fun emit(type: Int, end: Int, next: Int) {
      put(type, src.substring(p, end), end)
      state = next
    }

    fun at(re: Pattern, from: Int): Int = JsHelpers.matchStickyEnd(re, src, from)

    fun upTo(ch: Char): Int {
      val e = src.indexOf(ch, p)
      return if (e == -1) n else e
    }

    while (p < n) {
      val c = src[p].code
      val d = if (p + 1 < n) src[p + 1].code else -1
      if (state == S.INITIAL) {
        val w = if (c <= 32 || c >= 160) max(at(RE_SPACE, p), p) else p
        if (kanban && c == 64 && d == 123) {
          put(T.SHAPE_DATA, "", p + 2)
          state = S.DATA
        } else if (JsHelpers.charCodeAt(src, w) == 37 && JsHelpers.charCodeAt(src, w + 1) == 37) {
          emit(T.SPACELINE, at(RE_LINE, w), S.INITIAL)
        } else if (w > p) {
          if (nextBreak < p) nextBreak = upTo('\n')
          if (nextBreak >= w) {
            emit(T.SPACELIST, w, S.INITIAL)
          } else {
            val nl = src.lastIndexOf('\n', w - 1)
            if (nl > p) emit(T.SPACELINE, nl + 1, S.INITIAL)
            else emit(T.NL, p + 1, S.INITIAL)
          }
        } else if (letters(src, p, keyword) && !Chars.isWord(JsHelpers.charCodeAt(src, p + keyword.length))) {
          emit(T.KEYWORD, p + keyword.length, S.INITIAL)
        } else if (c == 58 && d == 58 && JsHelpers.charCodeAt(src, p + 2) == 58) {
          p += 3
          state = S.CLASS
        } else if (c == 58 && d == 58 && letters(src, p + 2, "icon") && JsHelpers.charCodeAt(src, p + 6) == 40) {
          p += 7
          state = S.ICON
        } else if ((c == 45 && d == 41) || (c == 40 && (d == 45 || d == 40)) || ((c == 41 || c == 123) && d == c)) {
          emit(T.NODE_DSTART, p + 2, S.NODE)
        } else if (c == 41 || c == 40 || c == 91) {
          emit(T.NODE_DSTART, p + 1, S.NODE)
        } else {
          val e = at(reId, p)
          if (e != -1) emit(T.NODE_ID, e, S.INITIAL)
          else break
        }
      } else if (state == S.NODE) {
        if (c == 34) {
          state = if (d == 96) S.NSTR2 else S.NSTR
          p += if (d == 96) 2 else 1
        } else if (c == 41 || c == 40) {
          val end = if (d == c || (c == 40 && d == 45)) p + 2 else p + 1
          emit(T.NODE_DEND, end, S.INITIAL)
        } else if (c == 93) {
          emit(T.NODE_DEND, p + 1, S.INITIAL)
        } else if ((c == 125 && d == 125) || (c == 45 && d == 41)) {
          emit(T.NODE_DEND, p + 2, S.INITIAL)
        } else {
          emit(T.NODE_DESCR, at(if (c == 125) RE_LINE else RE_DESCR, p), S.NODE)
        }
      } else if (state == S.NSTR) {
        if (c == 34) {
          p++
          state = S.NODE
        } else {
          emit(T.NODE_DESCR, upTo('"'), S.NSTR)
        }
      } else if (state == S.NSTR2) {
        if (c == 96 && d == 34) {
          p += 2
          state = S.NODE
        } else {
          val e = at(RE_MD, p)
          if (e != -1) emit(T.NODE_DESCR, e, S.NSTR2)
          else break
        }
      } else if (state == S.CLASS) {
        val e = at(RE_LINE, p)
        if (e != -1) {
          emit(T.CLASS, e, S.INITIAL)
        } else if (c == 10) {
          p++
          state = S.INITIAL
        } else {
          break
        }
      } else if (state == S.ICON) {
        if (c == 41) {
          p++
          state = S.INITIAL
        } else {
          emit(T.ICON, upTo(')'), S.ICON)
        }
      } else if (state == S.DATA) {
        if (c == 34) {
          emit(T.SHAPE_DATA, p + 1, S.DATA_STR)
        } else if (c == 125) {
          p++
          state = S.INITIAL
        } else {
          val e = at(RE_DATA, p)
          if (e != -1) emit(T.SHAPE_DATA, e, S.DATA)
          else break
        }
      } else if (c == 34) {
        emit(T.SHAPE_DATA, p + 1, S.DATA)
      } else {
        val e = upTo('"')
        val replaced = RE_BR.matcher(src.substring(p, e)).replaceAll("<br/>")
        put(T.SHAPE_DATA, replaced, e)
      }
    }
    if (p < n) {
      put(T.ERROR, "", p)
    } else {
      if (state == S.INITIAL) put(T.EOF, "", n)
      put(T.END, "", n)
    }
    return OutlineTokens(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }

  private const val STOP = "'SPACELINE', 'NL', 'EOF'"
  private val START = BooleanArray(T.SHAPE_DATA + 1).apply {
    for (t in intArrayOf(T.SPACELINE, T.SPACELIST, T.ICON, T.CLASS, T.NODE_DSTART, T.NODE_ID)) {
      this[t] = true
    }
  }

  private fun isStop(type: Int): Boolean = type == T.SPACELINE || type == T.NL || type == T.EOF

  fun parseOutline(src: String, db: OutlineDb, kanban: Boolean) {
    val diagram = if (kanban) "kanban" else "mindmap"
    val tok = tokenize(src, kanban)
    val types = tok.types
    val texts = tok.texts
    val starts = tok.starts
    val data = if (kanban) ", 'SHAPE_DATA'" else ""
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == T.ERROR) throw syntaxError(diagram, src, starts[i], "", lexical = true)
      throw syntaxError(diagram, src, starts[i], "Expecting $expected, got '${tokenName(t, kanban)}'")
    }

    val keyword = "'${tokenName(T.KEYWORD, kanban)}'"
    if (types[i] == T.SPACELINE) {
      i++
      while (types[i] == T.SPACELINE || types[i] == T.NL) i++
      if (types[i] != T.KEYWORD) fail("'SPACELINE', 'NL', $keyword")
    } else if (types[i] != T.KEYWORD) {
      fail("'SPACELINE', $keyword")
    }
    i++
    var first = "'SPACELINE', 'NL', 'SPACELIST', 'ICON', 'CLASS', 'NODE_DSTART', 'NODE_ID'"
    if (types[i] == T.NL) {
      i++
      first = "'SPACELINE', 'SPACELIST', 'ICON', 'CLASS', 'NODE_DSTART', 'NODE_ID'"
    }
    while (true) {
      var t = types[i]
      var level = 0
      val indented = t == T.SPACELIST
      if (indented) {
        level = texts[i++].length
        t = types[i]
      }
      if (t == T.NODE_ID || t == T.NODE_DSTART) {
        var id: String? = null
        val descr: String
        var type = 0
        if (t == T.NODE_ID) id = texts[i++]
        if (types[i] == T.NODE_DSTART) {
          val start = texts[i++]
          if (types[i] != T.NODE_DESCR) fail("'NODE_DESCR'")
          descr = texts[i++]
          if (types[i] != T.NODE_DEND) fail("'NODE_DEND'")
          val end = texts[i++]
          if (!isStop(types[i]) && types[i] != T.SHAPE_DATA) fail(STOP + data)
          type = db.getType(start, end)
        } else {
          if (!isStop(types[i]) && types[i] != T.SHAPE_DATA) fail("$STOP, 'NODE_DSTART'$data")
          descr = id!!
        }
        if (types[i] == T.SHAPE_DATA) {
          val sb = StringBuilder(texts[i++])
          while (types[i] == T.SHAPE_DATA) sb.append(texts[i++])
          if (!isStop(types[i])) fail(STOP + data)
          db.addNode(level, id ?: descr, descr, type, sb.toString())
        } else {
          db.addNode(level, id ?: descr, descr, type)
        }
      } else if (t == T.ICON || t == T.CLASS) {
        val text = texts[i++]
        if (!isStop(types[i])) fail(STOP)
        if (t == T.ICON) db.decorateNode(icon = text) else db.decorateNode(className = text)
      } else if (indented) {
        if (!isStop(t)) fail("$STOP, 'ICON', 'CLASS', 'NODE_DSTART', 'NODE_ID'")
      } else if (t == T.SPACELINE) {
        if (!isStop(types[++i])) fail(STOP)
      } else {
        fail(first)
      }
      i++
      while (types[i] == T.NL || types[i] == T.EOF) i++
      if (types[i] == T.END) return
      if (!START[types[i]]) fail("$STOP, 'SPACELIST', 'ICON', 'CLASS', 'NODE_DSTART', 'NODE_ID'")
    }
  }
}
