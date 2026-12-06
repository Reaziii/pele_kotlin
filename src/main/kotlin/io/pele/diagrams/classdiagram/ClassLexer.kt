package io.pele.diagrams.classdiagram

import io.pele.util.Chars.isLineEnd
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.matchStickyEnd
import io.pele.util.Unicode.isUnicodeLetter
import java.util.regex.Pattern

internal class ClassTokenList(
  val types: IntArray,
  val texts: Array<String>,
  val starts: IntArray,
)

internal object ClassLexer {
  private object S {
    const val INITIAL = 0
    const val string = 1
    const val bqstring = 2
    const val generic = 3
    const val callbackName = 4
    const val callbackArgs = 5
    const val accTitle = 6
    const val accDescr = 7
    const val accDescrMultiline = 8
    const val cls = 9
    const val classBody = 10
    const val namespace = 11
    const val namespaceBody = 12
  }

  private val AT_END = intArrayOf(
    ClassTokens.EOF,
    ClassTokens.STR,
    ClassTokens.EOF,
    ClassTokens.GENERICTYPE,
    ClassTokens.CALLBACK_NAME,
    ClassTokens.CALLBACK_ARGS,
    ClassTokens.acc_title_value,
    ClassTokens.acc_descr_value,
    ClassTokens.acc_descr_multiline_value,
    ClassTokens.EOF,
    ClassTokens.EOF_IN_STRUCT,
    ClassTokens.EOF,
    ClassTokens.EOF_IN_STRUCT,
  )

  private const val WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private const val NOT_LINE_END = "[^\\n\\r\\u2028\\u2029]*"

  private val RE_DIRECTION = arrayOf(
    Pattern.compile("${NOT_LINE_END}direction$WS+TB[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+BT[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+RL[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+LR[^\\n]*"),
  )

  fun tokenize(src: String): ClassTokenList {
    val n = src.length
    val types = ArrayList<Int>(64)
    val texts = ArrayList<String>(64)
    val starts = ArrayList<Int>(64)
    val stack = ArrayList<Int>(16)
    var state = S.INITIAL
    var p = 0
    var dirNext = src.indexOf("direction")
    var lineEnd = -1
    var dirFailed = 0

    fun emit(type: Int, s: Int, e: Int): Boolean {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
      return true
    }

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun kw(word: String): Boolean =
      src.startsWith(word, p) && !isWord(charCodeAt(src, p + word.length))

    fun skipWs(q: Int): Int {
      var j = q
      while (j < n && isSpace(src[j].code)) j++
      return j
    }

    fun until(ch: Char): Int {
      val e = src.indexOf(ch, p)
      return if (e == -1) n else e
    }

    fun space(leaves: Boolean) {
      var q = p
      var k = -1
      while (q < n) {
        val c = src[q].code
        if (!isSpace(c)) break
        if (c == 10) k = q
        q++
      }
      if (k < 0) {
        p = q
        return
      }
      if (leaves) pop()
      emit(ClassTokens.NEWLINE, p, k + 1)
    }

    fun keyword(c: Int): Boolean {
      when (c) {
        99 -> {
          if (kw("cssClass")) return emit(ClassTokens.CSSCLASS, p, p + 8)
          if (kw("callback")) return emit(ClassTokens.CALLBACK, p, p + 8)
          if (kw("click")) return emit(ClassTokens.CLICK, p, p + 5)
        }
        108 -> if (kw("link")) return emit(ClassTokens.LINK, p, p + 4)
        110 -> {
          if (kw("note for")) return emit(ClassTokens.NOTE_FOR, p, p + 8)
          if (kw("note")) return emit(ClassTokens.NOTE, p, p + 4)
        }
        60 -> if (charCodeAt(src, p + 1) == 60) return emit(ClassTokens.ANNOTATION_START, p, p + 2)
        62 -> if (charCodeAt(src, p + 1) == 62) return emit(ClassTokens.ANNOTATION_END, p, p + 2)
        104 -> if (kw("href")) return emit(ClassTokens.HREF, p, p + 4)
      }
      return false
    }

    fun common(c: Int): Boolean {
      if (keyword(c)) return true
      val d = charCodeAt(src, p + 1)
      when (c) {
        34 -> {
          push(S.string)
          p++
          return true
        }
        126 -> {
          push(S.generic)
          p++
          return true
        }
        96 -> {
          push(S.bqstring)
          p++
          return true
        }
        95 -> {
          if (kw("_self")) return emit(ClassTokens.LINK_TARGET, p, p + 5)
          if (kw("_blank")) return emit(ClassTokens.LINK_TARGET, p, p + 6)
          if (kw("_parent")) return emit(ClassTokens.LINK_TARGET, p, p + 7)
          if (kw("_top")) return emit(ClassTokens.LINK_TARGET, p, p + 4)
        }
        60 -> return if (d == 124) emit(ClassTokens.EXTENSION, p, p + 2) else emit(ClassTokens.DEPENDENCY, p, p + 1)
        124 -> return d == 62 && emit(ClassTokens.EXTENSION, p, p + 2)
        62 -> return emit(ClassTokens.DEPENDENCY, p, p + 1)
        42 -> return emit(ClassTokens.COMPOSITION, p, p + 1)
        111 -> if (!isWord(d)) return emit(ClassTokens.AGGREGATION, p, p + 1)
        40 -> return d == 41 && emit(ClassTokens.LOLLIPOP, p, p + 2)
        45 -> return if (d == 45) emit(ClassTokens.LINE, p, p + 2) else emit(ClassTokens.MINUS, p, p + 1)
        46 -> return if (d == 46) emit(ClassTokens.DOTTED_LINE, p, p + 2) else emit(ClassTokens.DOT, p, p + 1)
        58 -> {
          var q = p + 1
          while (q < n) {
            val ch = src[q].code
            if (ch == 58 || ch == 10 || ch == 59) break
            q++
          }
          if (q > p + 1) return emit(ClassTokens.LABEL, p, q)
          return d == 58 && charCodeAt(src, p + 2) == 58 && emit(ClassTokens.STYLE_SEPARATOR, p, p + 3)
        }
        43 -> return emit(ClassTokens.PLUS, p, p + 1)
        37 -> return emit(ClassTokens.PCT, p, p + 1)
        61 -> return emit(ClassTokens.EQUALS, p, p + 1)
        91 -> return emit(ClassTokens.SQS, p, p + 1)
        93 -> return emit(ClassTokens.SQE, p, p + 1)
        33, 35, 36, 38, 39, 44, 63, 92, 47 -> return emit(ClassTokens.PUNCTUATION, p, p + 1)
      }
      if (isWord(c)) {
        var q = p + 1
        while (q < n && isWord(src[q].code)) q++
        return emit(ClassTokens.ALPHA, p, q)
      }
      return isUnicodeLetter(c) && emit(ClassTokens.UNICODE_TEXT, p, p + 1)
    }

    fun direction(): Boolean {
      if (dirNext == -1 || p < dirFailed) return false
      if (dirNext < p) dirNext = src.indexOf("direction", p)
      if (dirNext == -1) return false
      if (lineEnd < p) {
        var le = p
        while (le < n && !isLineEnd(src[le].code)) le++
        lineEnd = le
      }
      if (dirNext >= lineEnd) return false
      for (idx in 0 until 4) {
        val e = matchStickyEnd(RE_DIRECTION[idx], src, p)
        if (e >= 0) return emit(ClassTokens.direction_tb + idx, p, e)
      }
      dirFailed = lineEnd
      return false
    }

    fun initial(c: Int): Boolean {
      if (direction()) return true
      if (isSpace(c)) {
        space(false)
        return true
      }
      when (c) {
        37 -> if (charCodeAt(src, p + 1) == 37) {
          var e = until('\n')
          while (e < n && (src[e].code == 10 || src[e].code == 13)) e++
          p = e
          return true
        }
        97 -> {
          val title = src.startsWith("accTitle", p)
          if (title || src.startsWith("accDescr", p)) {
            val q = skipWs(p + 8)
            val d = charCodeAt(src, q)
            if (d == 58) {
              emit(if (title) ClassTokens.acc_title else ClassTokens.acc_descr, p, skipWs(q + 1))
              push(if (title) S.accTitle else S.accDescr)
              return true
            }
            if (d == 123 && !title) {
              p = skipWs(q + 1)
              push(S.accDescrMultiline)
              return true
            }
          }
        }
        99 -> {
          if (kw("classDiagram-v2")) return emit(ClassTokens.CLASS_DIAGRAM, p, p + 15)
          if (kw("classDiagram")) return emit(ClassTokens.CLASS_DIAGRAM, p, p + 12)
          if (src.startsWith("call", p) && isSpace(charCodeAt(src, p + 4))) {
            p = skipWs(p + 4)
            push(S.callbackName)
            return true
          }
          if (kw("classDef")) return emit(ClassTokens.CLASSDEF, p, p + 8)
          if (kw("class")) {
            push(S.cls)
            return emit(ClassTokens.CLASS, p, p + 5)
          }
        }
        91 -> if (src.startsWith("*]", p + 1)) return emit(ClassTokens.EDGE_STATE, p, p + 3)
        115 -> if (kw("style")) return emit(ClassTokens.STYLE, p, p + 5)
        110 -> if (kw("namespace")) {
          push(S.namespace)
          return emit(ClassTokens.NAMESPACE, p, p + 9)
        }
        44 -> return emit(ClassTokens.COMMA, p, p + 1)
        35 -> return emit(ClassTokens.BRKT, p, p + 1)
      }
      return common(c) || (c == 58 && emit(ClassTokens.COLON, p, p + 1))
    }

    while (true) {
      if (p >= n) {
        types.add(AT_END[state])
        texts.add("")
        starts.add(n)
        break
      }
      val c = src[p].code
      var ok = true
      when (state) {
        S.INITIAL -> ok = initial(c)
        S.cls -> {
          if (isSpace(c)) {
            space(true)
          } else if (c == 125) {
            pop()
            pop()
            emit(ClassTokens.STRUCT_STOP, p, p + 1)
          } else if (c == 123) {
            push(S.classBody)
            emit(ClassTokens.STRUCT_START, p, p + 1)
          } else {
            ok = common(c)
          }
        }
        S.classBody -> {
          when {
            c == 34 -> {
              push(S.string)
              p++
            }
            c == 125 -> {
              pop()
              emit(ClassTokens.STRUCT_STOP, p, p + 1)
            }
            c == 91 && src.startsWith("*]", p + 1) -> emit(ClassTokens.EDGE_STATE, p, p + 3)
            c == 123 -> emit(ClassTokens.OPEN_IN_STRUCT, p, p + 1)
            c == 10 -> p++
            else -> {
              var q = p + 1
              while (q < n) {
                val ch = src[q].code
                if (ch == 123 || ch == 125 || ch == 10) break
                q++
              }
              emit(ClassTokens.MEMBER, p, q)
            }
          }
        }
        S.namespace -> {
          if (isSpace(c)) {
            space(true)
          } else if (c == 123) {
            push(S.namespaceBody)
            emit(ClassTokens.STRUCT_START, p, p + 1)
          } else if (c == 125) {
            pop()
          } else if (c == 110 && kw("namespace")) {
            push(S.namespace)
            emit(ClassTokens.NAMESPACE, p, p + 9)
          } else {
            ok = common(c)
          }
        }
        S.namespaceBody -> {
          if (isSpace(c)) {
            space(false)
          } else if (c == 125) {
            pop()
            emit(ClassTokens.STRUCT_STOP, p, p + 1)
          } else if (c == 110 && kw("namespace")) {
            push(S.namespace)
            emit(ClassTokens.NAMESPACE, p, p + 9)
          } else if (c == 91 && src.startsWith("*]", p + 1)) {
            emit(ClassTokens.EDGE_STATE, p, p + 3)
          } else if (c == 99 && kw("class")) {
            push(S.cls)
            emit(ClassTokens.CLASS, p, p + 5)
          } else {
            ok = common(c)
          }
        }
        S.string -> {
          if (c == 34) {
            pop()
            p++
          } else {
            emit(ClassTokens.STR, p, until('"'))
          }
        }
        S.generic -> {
          if (c == 34) {
            push(S.string)
            p++
          } else if (keyword(c)) {
            // handled
          } else if (c == 126) {
            pop()
            p++
          } else {
            emit(ClassTokens.GENERICTYPE, p, until('~'))
          }
        }
        S.bqstring -> {
          if (c == 34) {
            push(S.string)
            p++
          } else if (keyword(c)) {
            // handled
          } else if (c == 126) {
            push(S.generic)
            p++
          } else if (c == 96) {
            pop()
            p++
          } else {
            emit(ClassTokens.BQUOTE_STR, p, until('`'))
          }
        }
        S.callbackName -> {
          if (c == 40) {
            val q = skipWs(p + 1)
            pop()
            if (charCodeAt(src, q) == 41) {
              p = q + 1
            } else {
              push(S.callbackArgs)
              p++
            }
          } else {
            emit(ClassTokens.CALLBACK_NAME, p, until('('))
          }
        }
        S.callbackArgs -> {
          if (c == 41) {
            pop()
            p++
          } else {
            emit(ClassTokens.CALLBACK_ARGS, p, until(')'))
          }
        }
        S.accTitle, S.accDescr -> {
          emit(if (state == S.accTitle) ClassTokens.acc_title_value else ClassTokens.acc_descr_value, p, until('\n'))
          pop()
        }
        S.accDescrMultiline -> {
          if (c == 125) {
            pop()
            p++
          } else {
            emit(ClassTokens.acc_descr_multiline_value, p, until('}'))
          }
        }
      }

      if (!ok) {
        types.add(ClassTokens.ERROR)
        texts.add("")
        starts.add(p)
        return ClassTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
      }
    }

    types.add(ClassTokens.END)
    texts.add("")
    starts.add(n)
    return ClassTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}
