package io.pele.diagrams.flowchart

import io.pele.util.Chars.isLineEnd
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.matchStickyEnd
import io.pele.util.Unicode.isUnicodeLetter
import java.util.regex.Pattern
import kotlin.math.min

internal class FlowTokenList(
  val types: IntArray,
  val texts: Array<String>,
  val starts: IntArray,
)

internal object FlowchartLexer {
  private object S {
    const val INITIAL = 0
    const val string = 1
    const val md_string = 2
    const val acc_title = 3
    const val acc_descr = 4
    const val acc_descr_multiline = 5
    const val dir = 6
    const val text = 7
    const val ellipseText = 8
    const val trapText = 9
    const val edgeText = 10
    const val thickEdgeText = 11
    const val dottedEdgeText = 12
    const val click = 13
    const val callbackname = 14
    const val callbackargs = 15
    const val shapeData = 16
    const val shapeDataStr = 17
  }

  private val NODE_CHAR = BooleanArray(128).apply {
    for (ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!\"#\$%&'*+.`?\\_/") {
      this[ch.code] = true
    }
  }

  private const val WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private const val INLINE_WS = "[ \\t\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private const val NOT_LINE_END = "[^\\n\\r\\u2028\\u2029]*"

  private val RE_ACC_TITLE = Pattern.compile("accTitle$WS*:$WS*")
  private val RE_ACC_DESCR = Pattern.compile("accDescr$WS*:$WS*")
  private val RE_ACC_DESCR_ML = Pattern.compile("accDescr$WS*\\{$WS*")
  private val RE_CALL = Pattern.compile("call$WS+")
  private val RE_CLICK = Pattern.compile("click$WS+")
  private val RE_NODIR = Pattern.compile("(?:\\r?\\n)*$WS*\\n")
  private val RE_DIR = Pattern.compile("$WS*(?:LR|RL|TB|BT|TD|BR)\\b")
  private val RE_DIR_SYM = Pattern.compile("$WS*[<>^]")
  private val RE_DIR_V = Pattern.compile("$WS*v\\b")
  private val RE_DIRECTION = arrayOf(
    Pattern.compile("${NOT_LINE_END}direction$WS+TB[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+BT[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+RL[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+LR[^\\n]*"),
    Pattern.compile("${NOT_LINE_END}direction$WS+TD[^\\n]*"),
  )
  private val RE_LINK = Pattern.compile("$WS*[xo<]?--+[-xo>]$WS*")
  private val RE_START_LINK = Pattern.compile("$WS*[xo<]?--$WS*")
  private val RE_THICK_LINK = Pattern.compile("$WS*[xo<]?==+[=xo>]$WS*")
  private val RE_THICK_START = Pattern.compile("$WS*[xo<]?==$WS*")
  private val RE_DOTTED_LINK = Pattern.compile("$WS*[xo<]?-?\\.+-[xo>]?$WS*")
  private val RE_DOTTED_START = Pattern.compile("$WS*[xo<]?-\\.$WS*")
  private val RE_INVIS_LINK = Pattern.compile("$WS*~~~+$WS*")
  private val RE_NEWLINE = Pattern.compile("(?:\\r?\\n)+")
  private val RE_SPACE = Pattern.compile("$INLINE_WS+")
  private val RE_EMPTY_CALL = Pattern.compile("\\($WS*\\)")
  private val RE_BR = Pattern.compile("\\n$WS*")

  fun tokenize(src: String): FlowTokenList {
    val n = src.length
    val types = ArrayList<Int>(64)
    val texts = ArrayList<String>(64)
    val starts = ArrayList<Int>(64)
    val stack = ArrayList<Int>(16)
    var state = S.INITIAL
    var p = 0
    var firstGraph = true
    var dirNext = src.indexOf("direction")
    var atNext = src.indexOf('@')
    var lineEnd = -1
    var dirFailed = 0
    var runEnd = 0
    var runAt = -1
    var wsFrom = -1
    var wsTo = -1

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun at(re: Pattern, q: Int): Int = matchStickyEnd(re, src, q)

    fun kw(word: String): Boolean =
      src.startsWith(word, p) && !isWord(charCodeAt(src, p + word.length))

    fun linkChar(q: Int): Int {
      var j = q
      if (q in wsFrom..wsTo) {
        j = wsTo
      } else if (isSpace(charCodeAt(src, q))) {
        while (j < n && isSpace(charCodeAt(src, j))) j++
        wsFrom = q
        wsTo = j
      }
      val d = charCodeAt(src, j)
      return if (d == 120 || d == 111 || d == 60) charCodeAt(src, j + 1) else d
    }

    fun invisAhead(q: Int): Boolean {
      var j = q
      if (q in wsFrom..wsTo) {
        j = wsTo
      } else if (isSpace(charCodeAt(src, q))) {
        while (j < n && isSpace(charCodeAt(src, j))) j++
        wsFrom = q
        wsTo = j
      }
      return charCodeAt(src, j) == 126
    }

    fun quote() {
      if (charCodeAt(src, p + 1) == 96) {
        push(S.md_string)
        p += 2
      } else {
        push(S.string)
        p++
      }
    }

    fun invisLink(): Boolean {
      if (!invisAhead(p)) return false
      val e = at(RE_INVIS_LINK, p)
      if (e < 0) return false
      emit(FlowTokens.LINK, p, e)
      return true
    }

    fun opener(c: Int): Boolean {
      val d = charCodeAt(src, p + 1)
      if (c == 40) {
        if (d == 45) {
          push(S.ellipseText)
          emit(FlowTokens.ELLIPSE_START, p, p + 2)
        } else if (d == 91) {
          push(S.text)
          emit(FlowTokens.STADIUMSTART, p, p + 2)
        } else if (d == 40 && charCodeAt(src, p + 2) == 40) {
          push(S.text)
          emit(FlowTokens.DOUBLECIRCLESTART, p, p + 3)
        } else {
          push(S.text)
          emit(FlowTokens.PS, p, p + 1)
        }
        return true
      }
      if (c == 91) {
        if (d == 91) {
          push(S.text)
          emit(FlowTokens.SUBROUTINESTART, p, p + 2)
        } else if (d == 40) {
          push(S.text)
          emit(FlowTokens.CYLINDERSTART, p, p + 2)
        } else if (d == 47) {
          push(S.trapText)
          emit(FlowTokens.TRAPSTART, p, p + 2)
        } else if (d == 92) {
          push(S.trapText)
          emit(FlowTokens.INVTRAPSTART, p, p + 2)
        } else {
          push(S.text)
          emit(FlowTokens.SQS, p, p + 1)
        }
        return true
      }
      if (c == 124) {
        push(S.text)
        emit(FlowTokens.PIPE, p, p + 1)
        return true
      }
      if (c == 123) {
        push(S.text)
        emit(FlowTokens.DIAMOND_START, p, p + 1)
        return true
      }
      return false
    }

    fun graph(len: Int) {
      if (firstGraph) {
        firstGraph = false
        push(S.dir)
      }
      emit(FlowTokens.GRAPH, p, p + len)
    }

    fun nodeString(): Boolean {
      var q = p
      while (q < n) {
        val ch = src[q].code
        if (ch in 0..127 && NODE_CHAR[ch]) {
          q++
        } else if (ch == 45 && q + 1 < n) {
          val d = src[q + 1].code
          if (d == 62 || d == 45 || d == 46) break
          q++
        } else {
          break
        }
      }
      if (q == p) return false
      emit(FlowTokens.NODE_STRING, p, q)
      return true
    }

    fun link(c: Int): Boolean {
      val d = linkChar(p)
      var e: Int
      if (d == 45) {
        e = at(RE_LINK, p)
        if (e >= 0) {
          emit(FlowTokens.LINK, p, e)
          return true
        }
        e = at(RE_START_LINK, p)
        if (e >= 0) {
          push(S.edgeText)
          emit(FlowTokens.START_LINK, p, e)
          return true
        }
        e = at(RE_DOTTED_LINK, p)
        if (e >= 0) {
          emit(FlowTokens.LINK, p, e)
          return true
        }
        e = at(RE_DOTTED_START, p)
        if (e >= 0) {
          push(S.dottedEdgeText)
          emit(FlowTokens.START_LINK, p, e)
          return true
        }
      } else if (d == 61) {
        e = at(RE_THICK_LINK, p)
        if (e >= 0) {
          emit(FlowTokens.LINK, p, e)
          return true
        }
        e = at(RE_THICK_START, p)
        if (e >= 0) {
          push(S.thickEdgeText)
          emit(FlowTokens.START_LINK, p, e)
          return true
        }
      } else if (d == 46) {
        e = at(RE_DOTTED_LINK, p)
        if (e >= 0) {
          emit(FlowTokens.LINK, p, e)
          return true
        }
      }
      return c != 45 && c != 61 && c != 46 && invisLink()
    }

    fun initial(c: Int): Boolean {
      var e: Int
      when (c) {
        97 -> if (src.startsWith("acc", p)) {
          e = at(RE_ACC_TITLE, p)
          if (e >= 0) {
            push(S.acc_title)
            emit(FlowTokens.acc_title, p, e)
            return true
          }
          e = at(RE_ACC_DESCR, p)
          if (e >= 0) {
            push(S.acc_descr)
            emit(FlowTokens.acc_descr, p, e)
            return true
          }
          e = at(RE_ACC_DESCR_ML, p)
          if (e >= 0) {
            push(S.acc_descr_multiline)
            p = e
            return true
          }
        }
        64 -> if (charCodeAt(src, p + 1) == 123) {
          push(S.shapeData)
          types.add(FlowTokens.SHAPE_DATA)
          texts.add("")
          starts.add(p)
          p += 2
          return true
        }
        99 -> {
          e = at(RE_CALL, p)
          if (e >= 0) {
            push(S.callbackname)
            p = e
            return true
          }
          if (kw("classDef")) {
            emit(FlowTokens.CLASSDEF, p, p + 8)
            return true
          }
          if (kw("class")) {
            emit(FlowTokens.CLASS, p, p + 5)
            return true
          }
          e = at(RE_CLICK, p)
          if (e >= 0) {
            push(S.click)
            p = e
            return true
          }
        }
        34 -> {
          quote()
          return true
        }
        115 -> {
          if (kw("style")) {
            emit(FlowTokens.STYLE, p, p + 5)
            return true
          }
          if (kw("swimlane-beta")) {
            graph(13)
            return true
          }
          if (kw("subgraph")) {
            emit(FlowTokens.subgraph, p, p + 8)
            return true
          }
        }
        100 -> if (kw("default")) {
          emit(FlowTokens.DEFAULT, p, p + 7)
          return true
        }
        108 -> if (kw("linkStyle")) {
          emit(FlowTokens.LINKSTYLE, p, p + 9)
          return true
        }
        105 -> if (kw("interpolate")) {
          emit(FlowTokens.INTERPOLATE, p, p + 11)
          return true
        }
        104 -> if (src.startsWith("href", p) && isSpace(charCodeAt(src, p + 4))) {
          emit(FlowTokens.HREF, p, p + 5)
          return true
        }
        102 -> {
          if (kw("flowchart-elk")) {
            graph(13)
            return true
          }
          if (kw("flowchart")) {
            graph(9)
            return true
          }
        }
        103 -> if (kw("graph")) {
          graph(5)
          return true
        }
        101 -> if (kw("end")) {
          e = p + 3
          while (e < n && isSpace(src[e].code)) e++
          emit(FlowTokens.end, p, e)
          return true
        }
        95 -> {
          if (kw("_self")) {
            emit(FlowTokens.LINK_TARGET, p, p + 5)
            return true
          }
          if (kw("_blank")) {
            emit(FlowTokens.LINK_TARGET, p, p + 6)
            return true
          }
          if (kw("_parent")) {
            emit(FlowTokens.LINK_TARGET, p, p + 7)
            return true
          }
          if (kw("_top")) {
            emit(FlowTokens.LINK_TARGET, p, p + 4)
            return true
          }
        }
      }

      if (dirNext != -1 && p >= dirFailed) {
        if (dirNext < p) dirNext = src.indexOf("direction", p)
        if (dirNext != -1) {
          if (lineEnd < p) {
            var le = p
            while (le < n && !isLineEnd(src[le].code)) le++
            lineEnd = le
          }
          if (dirNext < lineEnd) {
            for (idx in 0 until 5) {
              e = at(RE_DIRECTION[idx], p)
              if (e >= 0) {
                emit(FlowTokens.direction_tb + idx, p, e)
                return true
              }
            }
            dirFailed = lineEnd
          }
        }
      }

      if (atNext != -1 && c != 34 && !isSpace(c)) {
        if (p >= runEnd) {
          if (atNext < p) atNext = src.indexOf('@', p)
          var q = p
          while (q < n) {
            val ch = src[q].code
            if (ch == 34 || isSpace(ch)) break
            q++
          }
          runEnd = q
          runAt = -1
          if (atNext != -1 && atNext < q) {
            for (k in min(q, n - 1) - 1 downTo atNext) {
              if (src[k].code != 64) continue
              val after = charCodeAt(src, k + 1)
              if (after != 123 && after != 34) {
                runAt = k
                break
              }
            }
          }
        }
        if (runAt > p) {
          emit(FlowTokens.LINK_ID, p, runAt + 1)
          return true
        }
      }

      if (c in 48..57) {
        var q = p + 1
        while (q < n) {
          val ch = src[q].code
          if (ch < 48 || ch > 57) break
          q++
        }
        emit(FlowTokens.NUM, p, q)
        return true
      }

      when (c) {
        35 -> {
          emit(FlowTokens.BRKT, p, p + 1)
          return true
        }
        58 -> {
          if (charCodeAt(src, p + 1) == 58 && charCodeAt(src, p + 2) == 58) emit(FlowTokens.STYLE_SEPARATOR, p, p + 3)
          else emit(FlowTokens.COLON, p, p + 1)
          return true
        }
        38 -> {
          emit(FlowTokens.AMP, p, p + 1)
          return true
        }
        59 -> {
          emit(FlowTokens.SEMI, p, p + 1)
          return true
        }
        44 -> {
          emit(FlowTokens.COMMA, p, p + 1)
          return true
        }
        42 -> {
          emit(FlowTokens.MULT, p, p + 1)
          return true
        }
        120, 111 -> return link(c) || nodeString()
        60 -> {
          if (link(c)) return true
          emit(FlowTokens.TAGSTART, p, p + 1)
          return true
        }
        45 -> {
          if (link(c) || nodeString()) return true
          emit(FlowTokens.MINUS, p, p + 1)
          return true
        }
        61 -> return link(c)
        46 -> return link(c) || nodeString()
        126 -> return invisLink()
        40 -> return opener(c)
        91 -> {
          if (charCodeAt(src, p + 1) == 124) {
            emit(FlowTokens.VERTEX_WITH_PROPS_START, p, p + 2)
            return true
          }
          return opener(c)
        }
        124, 123 -> return opener(c)
        62 -> {
          push(S.text)
          emit(FlowTokens.TAGEND, p, p + 1)
          return true
        }
        94 -> {
          emit(FlowTokens.UP, p, p + 1)
          return true
        }
        92 -> {
          if (charCodeAt(src, p + 1) == 124) {
            emit(FlowTokens.SEP, p, p + 2)
            return true
          }
          return nodeString()
        }
        118 -> {
          if (!isWord(charCodeAt(src, p + 1))) {
            emit(FlowTokens.DOWN, p, p + 1)
            return true
          }
          return nodeString()
        }
      }

      if (isSpace(c)) {
        if (link(c)) return true
        e = at(RE_NEWLINE, p)
        if (e >= 0) {
          emit(FlowTokens.NEWLINE, p, e)
          return true
        }
        e = at(RE_SPACE, p)
        if (e >= 0) {
          emit(FlowTokens.SPACE, p, e)
          return true
        }
        return false
      }

      if (c < 128) return nodeString()
      if (isUnicodeLetter(c)) {
        emit(FlowTokens.UNICODE_TEXT, p, p + 1)
        return true
      }
      return false
    }

    fun edgeText(c: Int, linkRe: Pattern, a: Int, b: Int): Boolean {
      if (c == 34) {
        quote()
        return true
      }
      val d = linkChar(p)
      if (d == a || d == b) {
        val e = at(linkRe, p)
        if (e >= 0) {
          pop()
          emit(FlowTokens.LINK, p, e)
          return true
        }
      }
      if (c == a && (a != 45 || charCodeAt(src, p + 1) == 45)) return false
      var q = p + 1
      while (q < n) {
        val ch = src[q].code
        if (ch == 34) break
        if (ch == a) {
          if (a != 45 || charCodeAt(src, q + 1) == 45) break
        } else if (ch == 120 || ch == 111 || ch == 60 || ch == b || isSpace(ch)) {
          val dd = linkChar(q)
          if ((dd == a || dd == b) && at(linkRe, q) >= 0) break
        }
        q++
      }
      emit(FlowTokens.EDGE_TEXT, p, q)
      return true
    }

    while (true) {
      if (p >= n) {
        val type = when (state) {
          S.INITIAL -> FlowTokens.EOF
          S.acc_title -> FlowTokens.acc_title_value
          S.acc_descr -> FlowTokens.acc_descr_value
          S.acc_descr_multiline -> FlowTokens.acc_descr_multiline_value
          S.click -> FlowTokens.CLICK
          S.callbackname -> FlowTokens.CALLBACKNAME
          S.callbackargs -> FlowTokens.CALLBACKARGS
          else -> -1
        }
        if (type != -1) emit(type, n, n)
        break
      }

      val c = src[p].code
      var ok = true

      when (state) {
        S.INITIAL -> ok = initial(c)
        S.string -> {
          if (c == 34) {
            if (charCodeAt(src, p + 1) == 96) {
              push(S.md_string)
              p += 2
            } else {
              pop()
              p++
            }
          } else {
            val e = src.indexOf('"', p)
            emit(FlowTokens.STR, p, if (e == -1) n else e)
          }
        }
        S.md_string -> {
          if (c == 96) {
            if (charCodeAt(src, p + 1) == 34) {
              pop()
              p += 2
            } else {
              ok = false
            }
          } else if (c == 34) {
            quote()
          } else {
            var q = p + 1
            while (q < n) {
              val ch = src[q].code
              if (ch == 96 || ch == 34) break
              q++
            }
            emit(FlowTokens.MD_STR, p, q)
          }
        }
        S.acc_title, S.acc_descr -> {
          var e = src.indexOf('\n', p)
          if (e == -1) e = n
          val type = if (state == S.acc_title) FlowTokens.acc_title_value else FlowTokens.acc_descr_value
          pop()
          emit(type, p, e)
        }
        S.acc_descr_multiline -> {
          if (c == 125) {
            pop()
            p++
          } else {
            var e = src.indexOf('}', p)
            if (e == -1) e = n
            emit(FlowTokens.acc_descr_multiline_value, p, e)
          }
        }
        S.dir -> {
          var e: Int
          if (c == 34) {
            quote()
          } else if (at(RE_NODIR, p).also { e = it } >= 0) {
            pop()
            emit(FlowTokens.NODIR, p, e)
          } else if (at(RE_DIR, p).also { e = it } >= 0 ||
            at(RE_DIR_SYM, p).also { e = it } >= 0 ||
            at(RE_DIR_V, p).also { e = it } >= 0
          ) {
            pop()
            emit(FlowTokens.DIR, p, e)
          } else {
            ok = invisLink() || opener(c)
          }
        }
        S.text -> {
          val d = charCodeAt(src, p + 1)
          when (c) {
            34 -> quote()
            40, 91, 123 -> opener(c)
            93 -> {
              pop()
              when (d) {
                41 -> emit(FlowTokens.STADIUMEND, p, p + 2)
                93 -> emit(FlowTokens.SUBROUTINEEND, p, p + 2)
                else -> emit(FlowTokens.SQE, p, p + 1)
              }
            }
            41 -> {
              pop()
              if (d == 93) emit(FlowTokens.CYLINDEREND, p, p + 2)
              else if (d == 41 && charCodeAt(src, p + 2) == 41) emit(FlowTokens.DOUBLECIRCLEEND, p, p + 3)
              else emit(FlowTokens.PE, p, p + 1)
            }
            124 -> {
              pop()
              emit(FlowTokens.PIPE, p, p + 1)
            }
            125 -> {
              pop()
              emit(FlowTokens.DIAMOND_STOP, p, p + 1)
            }
            else -> {
              if (!((c == 126 || isSpace(c)) && invisLink())) {
                var q = p + 1
                while (q < n) {
                  val ch = src[q].code
                  if (ch == 91 || ch == 93 || ch == 40 || ch == 41 || ch == 123 || ch == 125 || ch == 124 || ch == 34) {
                    break
                  }
                  q++
                }
                emit(FlowTokens.TEXT, p, q)
              }
            }
          }
        }
        S.ellipseText -> {
          val d = charCodeAt(src, p + 1)
          if (c == 34) {
            quote()
          } else if ((c == 126 || isSpace(c)) && invisLink()) {
            // handled
          } else if ((c == 45 || c == 47 || c == 41) && d == 41) {
            pop()
            emit(FlowTokens.ELLIPSE_END, p, p + 2)
          } else if (c == 40 || c == 91 || c == 123) {
            opener(c)
          } else if (c == 41 || c == 93 || c == 125) {
            ok = false
          } else {
            var q = p + 1
            while (q < n) {
              val ch = src[q].code
              if (ch == 34 || ch == 40 || ch == 41 || ch == 91 || ch == 93 || ch == 123 || ch == 125) break
              if ((ch == 45 || ch == 47) && charCodeAt(src, q + 1) == 41) break
              if ((ch == 126 || isSpace(ch)) && invisAhead(q) && at(RE_INVIS_LINK, q) >= 0) break
              q++
            }
            emit(FlowTokens.TEXT, p, q)
          }
        }
        S.trapText -> {
          val d = charCodeAt(src, p + 1)
          if (c == 34) {
            quote()
          } else if ((c == 126 || isSpace(c)) && invisLink()) {
            // handled
          } else {
            when (c) {
              40 -> {
                if (d == 45 || d == 91 || (d == 40 && charCodeAt(src, p + 2) == 40)) {
                  opener(c)
                } else if (d == 93) {
                  pop()
                  emit(FlowTokens.TRAPEND, p, p + 2)
                } else {
                  opener(c)
                }
              }
              91, 123 -> opener(c)
              92 -> {
                if (d == 93) {
                  pop()
                  emit(FlowTokens.TRAPEND, p, p + 2)
                } else {
                  emit(FlowTokens.TEXT, p, p + 1)
                }
              }
              47 -> {
                if (d == 93) {
                  pop()
                  emit(FlowTokens.INVTRAPEND, p, p + 2)
                } else {
                  emit(FlowTokens.TEXT, p, p + 1)
                }
              }
              93, 41 -> {
                if (d == 93) {
                  pop()
                  emit(FlowTokens.TRAPEND, p, p + 2)
                } else {
                  ok = false
                }
              }
              125 -> ok = false
              else -> {
                if ((c == 63 || c == 61) && d == 93) {
                  pop()
                  emit(FlowTokens.TRAPEND, p, p + 2)
                } else {
                  var q = p + 1
                  while (q < n) {
                    val ch = src[q].code
                    if (ch == 92 || ch == 91 || ch == 93 || ch == 40 || ch == 41 || ch == 123 || ch == 125 || ch == 47) {
                      break
                    }
                    q++
                  }
                  emit(FlowTokens.TEXT, p, q)
                }
              }
            }
          }
        }
        S.edgeText -> ok = edgeText(c, RE_LINK, 45, -1)
        S.thickEdgeText -> ok = edgeText(c, RE_THICK_LINK, 61, -1)
        S.dottedEdgeText -> ok = edgeText(c, RE_DOTTED_LINK, 46, 45)
        S.click -> {
          if (c == 34) {
            quote()
          } else if (isSpace(c)) {
            pop()
            p++
          } else {
            var q = p + 1
            while (q < n && !isSpace(src[q].code)) q++
            emit(FlowTokens.CLICK, p, q)
          }
        }
        S.callbackname -> {
          if (c == 40) {
            val e = at(RE_EMPTY_CALL, p)
            pop()
            if (e >= 0) {
              p = e
            } else {
              push(S.callbackargs)
              p++
            }
          } else {
            var e = src.indexOf('(', p)
            if (e == -1) e = n
            emit(FlowTokens.CALLBACKNAME, p, e)
          }
        }
        S.callbackargs -> {
          if (c == 41) {
            pop()
            p++
          } else {
            var e = src.indexOf(')', p)
            if (e == -1) e = n
            emit(FlowTokens.CALLBACKARGS, p, e)
          }
        }
        S.shapeData -> {
          if (c == 34) {
            push(S.shapeDataStr)
            emit(FlowTokens.SHAPE_DATA, p, p + 1)
          } else if (c == 125) {
            pop()
            p++
          } else if (c == 94) {
            ok = false
          } else {
            var q = p + 1
            while (q < n) {
              val ch = src[q].code
              if (ch == 125 || ch == 94 || ch == 34) break
              q++
            }
            emit(FlowTokens.SHAPE_DATA, p, q)
          }
        }
        S.shapeDataStr -> {
          if (c == 34) {
            pop()
            emit(FlowTokens.SHAPE_DATA, p, p + 1)
          } else {
            var e = src.indexOf('"', p)
            if (e == -1) e = n
            types.add(FlowTokens.SHAPE_DATA)
            texts.add(RE_BR.matcher(src.substring(p, e)).replaceAll("<br/>"))
            starts.add(p)
            p = e
          }
        }
      }

      if (!ok) {
        types.add(FlowTokens.ERROR)
        texts.add("")
        starts.add(p)
        return FlowTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
      }
    }

    types.add(FlowTokens.END)
    texts.add("")
    starts.add(n)
    return FlowTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}
