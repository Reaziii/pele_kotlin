package io.pele.diagrams.agentflow

import io.pele.diagrams.agentflow.AgentTokens as T
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.Unicode.isUnicodeLetter
import java.util.regex.Pattern

internal class AgentTokenStream(
  val types: IntArray,
  val texts: Array<String>,
  val starts: IntArray,
  val locs: IntArray,
)

internal object AgentflowLexer {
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
    const val click = 11
    const val callbackname = 12
    const val callbackargs = 13
    const val shapeData = 14
    const val shapeDataStr = 15
  }

  private val NODE_CHAR = BooleanArray(128).apply {
    for (ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!\"#\$%&'*+.`?\\_/") {
      this[ch.code] = true
    }
  }

  private const val WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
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
  private val RE_LINE_END = Pattern.compile("[\\n\\r\\u2028\\u2029]")
  private val RE_EMPTY_CALL = Pattern.compile("\\($WS*\\)")
  private val RE_BR = Pattern.compile("\\n$WS*")

  fun tokenize(src: String): AgentTokenStream {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val locs = ArrayList<Int>()
    val stack = ArrayList<Int>()
    var state = S.INITIAL
    var p = 0
    var line = 1
    var col = 0
    var firstGraph = true
    var dirNext = src.indexOf("direction")
    var atNext = src.indexOf('@')
    var lineEnd = -1
    var dirFailed = 0
    var runEnd = 0
    var runAt = -1
    var wsFrom = -1
    var wsTo = -1
    var blankFrom = -1
    var blankTo = -1
    var noLink = -1
    var noArrow = -1

    fun advance(e: Int) {
      var brk = -1
      var k = p
      while (k < e) {
        val ch = charCodeAt(src, k)
        if (ch == 10) {
          line++
          brk = k
        } else if (ch == 13) {
          if (k + 1 < e && charCodeAt(src, k + 1) == 10) k++
          line++
          brk = k
        }
        k++
      }
      if (brk < 0) {
        col += e - p
      } else {
        var cIdx = brk + 1
        while (cIdx < e) {
          val ch = charCodeAt(src, cIdx)
          if (ch == 0x2028 || ch == 0x2029) break
          cIdx++
        }
        col = cIdx - brk - 1
      }
      p = e
    }

    fun emit(type: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(p, e))
      starts.add(p)
      locs.add(line)
      locs.add(col)
      advance(e)
      locs.add(line)
      locs.add(col)
    }

    fun emitFlat(type: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(p, e))
      starts.add(p)
      locs.add(line)
      locs.add(col)
      col += e - p
      p = e
      locs.add(line)
      locs.add(col)
    }

    fun emitChars(type: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(p, e))
      starts.add(p)
      locs.add(line)
      locs.add(col)
      for (k in p until e) {
        val ch = charCodeAt(src, k)
        if (ch == 10 || ch == 13) {
          line++
          col = 0
        } else {
          col++
        }
      }
      p = e
      locs.add(line)
      locs.add(col)
    }

    fun emitText(type: Int, text: String, e: Int) {
      types.add(type)
      texts.add(text)
      starts.add(p)
      locs.add(line)
      locs.add(col)
      advance(e)
      locs.add(line)
      locs.add(col)
    }

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun at(re: Pattern, q: Int): Int = JsHelpers.matchStickyEnd(re, src, q)

    fun kw(word: String): Boolean =
      src.startsWith(word, p) && !isWord(charCodeAt(src, p + word.length))

    fun wsEnd(q: Int): Int {
      if (q in wsFrom..wsTo) return wsTo
      var j = q
      while (j < n && isSpace(charCodeAt(src, j))) j++
      wsFrom = q
      wsTo = j
      return j
    }

    fun blankEnd(q: Int): Int {
      if (q in blankFrom..blankTo) return blankTo
      var j = q
      while (j < n) {
        val ch = charCodeAt(src, j)
        if (ch != 32 && ch != 9) break
        j++
      }
      blankFrom = q
      blankTo = j
      return j
    }

    fun arrowEnd(q: Int): Int {
      val j = wsEnd(q)
      if (j == noArrow || charCodeAt(src, j) != 45 || charCodeAt(src, j + 1) != 45) return -1
      var k = j + 2
      while (charCodeAt(src, k) == 45) k++
      val t = charCodeAt(src, k)
      if (t == 120 || t == 62) return wsEnd(k + 1)
      noArrow = j
      return -1
    }

    fun link(): Boolean {
      val j = wsEnd(p)
      if (j == noLink || charCodeAt(src, j) != 45) return false
      val d = charCodeAt(src, j + 1)
      var k = j + 2
      if (d == 45) {
        while (charCodeAt(src, k) == 45) k++
        val t = charCodeAt(src, k)
        if (t == 120 || t == 62) {
          emit(T.LINK, wsEnd(k + 1))
        } else {
          push(S.edgeText)
          emit(T.START_LINK, wsEnd(j + 2))
        }
        return true
      }
      if (d == 46) {
        while (charCodeAt(src, k) == 46) k++
        if (charCodeAt(src, k) == 45) {
          emit(T.LINK, wsEnd(k + 1))
          return true
        }
      }
      noLink = j
      return false
    }

    fun commentEnd(q: Int): Int {
      if (charCodeAt(src, q) != 37 || charCodeAt(src, q + 1) != 37 || charCodeAt(src, q + 2) == 123) return -1
      val e = src.indexOf('\n', q + 2)
      return if (e == -1) n else e
    }

    fun quote() {
      if (charCodeAt(src, p + 1) == 96) {
        push(S.md_string)
        advance(p + 2)
      } else {
        push(S.string)
        advance(p + 1)
      }
    }

    fun opener(c: Int): Boolean {
      val d = charCodeAt(src, p + 1)
      when (c) {
        40 -> {
          when {
            d == 45 -> {
              push(S.ellipseText)
              emitFlat(T.ELLIPSE_START, p + 2)
            }
            d == 91 -> {
              push(S.text)
              emitFlat(T.STADIUMSTART, p + 2)
            }
            d == 40 && charCodeAt(src, p + 2) == 40 -> {
              push(S.text)
              emitFlat(T.DOUBLECIRCLESTART, p + 3)
            }
            else -> {
              push(S.text)
              emitFlat(T.PS, p + 1)
            }
          }
          return true
        }
        91 -> {
          when {
            d == 91 -> {
              push(S.text)
              emitFlat(T.SUBROUTINESTART, p + 2)
            }
            d == 40 -> {
              push(S.text)
              emitFlat(T.CYLINDERSTART, p + 2)
            }
            d == 47 -> {
              push(S.trapText)
              emitFlat(T.TRAPSTART, p + 2)
            }
            d == 92 -> {
              push(S.trapText)
              emitFlat(T.INVTRAPSTART, p + 2)
            }
            else -> {
              push(S.text)
              emitFlat(T.SQS, p + 1)
            }
          }
          return true
        }
        124 -> {
          push(S.text)
          emitFlat(T.PIPE, p + 1)
          return true
        }
        123 -> {
          push(S.text)
          emitFlat(T.DIAMOND_START, p + 1)
          return true
        }
      }
      return false
    }

    fun nodeString(): Boolean {
      var q = p
      while (q < n) {
        val ch = charCodeAt(src, q)
        if (ch in 0..127 && NODE_CHAR[ch]) {
          q++
        } else if (ch == 45 && q + 1 < n) {
          val d = charCodeAt(src, q + 1)
          if (d == 62 || d == 45 || d == 46) break
          q++
        } else {
          break
        }
      }
      if (q == p) return false
      emitFlat(T.NODE_STRING, q)
      return true
    }

    fun blanks(from: Int): Int {
      var e = from
      while (e < n) {
        val ch = charCodeAt(src, e)
        if (ch != 32 && ch != 9) break
        e++
      }
      return e
    }

    fun initial(c: Int): Boolean {
      var e: Int
      when (c) {
        97 -> {
          if (src.startsWith("acc", p)) {
            e = at(RE_ACC_TITLE, p)
            if (e >= 0) {
              push(S.acc_title)
              emit(T.acc_title, e)
              return true
            }
            e = at(RE_ACC_DESCR, p)
            if (e >= 0) {
              push(S.acc_descr)
              emit(T.acc_descr, e)
              return true
            }
            e = at(RE_ACC_DESCR_ML, p)
            if (e >= 0) {
              push(S.acc_descr_multiline)
              advance(e)
              return true
            }
          }
          if (kw("agentflow-beta")) {
            if (firstGraph) {
              firstGraph = false
              push(S.dir)
            }
            emitFlat(T.GRAPH, p + 14)
            return true
          }
        }
        64 -> {
          if (charCodeAt(src, p + 1) == 123) {
            push(S.shapeData)
            emitText(T.SHAPE_DATA, "", p + 2)
            return true
          }
        }
        99 -> {
          e = at(RE_CALL, p)
          if (e >= 0) {
            push(S.callbackname)
            advance(e)
            return true
          }
          if (kw("classDef")) {
            emitFlat(T.CLASSDEF, p + 8)
            return true
          }
          if (kw("class")) {
            emitFlat(T.CLASS, p + 5)
            return true
          }
          e = at(RE_CLICK, p)
          if (e >= 0) {
            push(S.click)
            advance(e)
            return true
          }
          if (kw("connector")) {
            emitFlat(T.connector, p + 9)
            return true
          }
        }
        34 -> {
          quote()
          return true
        }
        115 -> {
          if (kw("style")) {
            emitFlat(T.STYLE, p + 5)
            return true
          }
        }
        100 -> {
          if (kw("default")) {
            emitFlat(T.DEFAULT, p + 7)
            return true
          }
        }
        108 -> {
          if (kw("linkStyle")) {
            emitFlat(T.LINKSTYLE, p + 9)
            return true
          }
        }
        105 -> {
          if (kw("interpolate")) {
            emitFlat(T.INTERPOLATE, p + 11)
            return true
          }
        }
        104 -> {
          if (src.startsWith("href", p) && isSpace(charCodeAt(src, p + 4))) {
            emit(T.HREF, p + 5)
            return true
          }
        }
        102 -> {
          if (kw("flow")) {
            emitFlat(T.flow, p + 4)
            return true
          }
        }
        103 -> {
          if (kw("global")) {
            emitFlat(T.global, blanks(p + 6))
            return true
          }
        }
        101 -> {
          if (kw("end")) {
            emitFlat(T.end, blanks(p + 3))
            return true
          }
        }
        95 -> {
          if (kw("_self")) { emitFlat(T.LINK_TARGET, p + 5); return true }
          if (kw("_blank")) { emitFlat(T.LINK_TARGET, p + 6); return true }
          if (kw("_parent")) { emitFlat(T.LINK_TARGET, p + 7); return true }
          if (kw("_top")) { emitFlat(T.LINK_TARGET, p + 4); return true }
        }
      }

      if (dirNext != -1 && p >= dirFailed) {
        if (dirNext < p) dirNext = src.indexOf("direction", p)
        if (dirNext != -1) {
          if (lineEnd < p) {
            val m = RE_LINE_END.matcher(src)
            lineEnd = if (m.find(p)) m.start() else n
          }
          if (dirNext < lineEnd) {
            for (idx in 0 until 5) {
              e = at(RE_DIRECTION[idx], p)
              if (e >= 0) {
                emit(T.direction_tb + idx, e)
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
            val ch = charCodeAt(src, q)
            if (ch == 34 || isSpace(ch)) break
            q++
          }
          runEnd = q
          runAt = -1
          if (atNext != -1 && atNext < q) {
            var k = minOf(q, n - 1) - 1
            while (k >= atNext) {
              if (charCodeAt(src, k) == 64) {
                val after = charCodeAt(src, k + 1)
                if (after != 123 && after != 34) {
                  runAt = k
                  break
                }
              }
              k--
            }
          }
        }
        if (runAt > p) {
          emitFlat(T.LINK_ID, runAt + 1)
          return true
        }
      }

      if (c in 48..57) {
        var q = p + 1
        while (q < n) {
          val ch = charCodeAt(src, q)
          if (ch < 48 || ch > 57) break
          q++
        }
        emitFlat(T.NUM, q)
        return true
      }

      when (c) {
        35 -> { emitFlat(T.BRKT, p + 1); return true }
        58 -> {
          if (charCodeAt(src, p + 1) == 58 && charCodeAt(src, p + 2) == 58) emitFlat(T.STYLE_SEPARATOR, p + 3)
          else emitFlat(T.COLON, p + 1)
          return true
        }
        38 -> { emitFlat(T.AMP, p + 1); return true }
        59 -> { emitFlat(T.SEMI, p + 1); return true }
        44 -> { emitFlat(T.COMMA, p + 1); return true }
        42 -> { emitFlat(T.MULT, p + 1); return true }
        60 -> { emitFlat(T.TAGSTART, p + 1); return true }
        45 -> {
          if (link() || nodeString()) return true
          emitFlat(T.MINUS, p + 1)
          return true
        }
        40 -> return opener(c)
        91 -> {
          if (charCodeAt(src, p + 1) == 124) {
            emitFlat(T.VERTEX_WITH_PROPS_START, p + 2)
            return true
          }
          return opener(c)
        }
        124, 123 -> return opener(c)
        62 -> {
          push(S.text)
          emitFlat(T.TAGEND, p + 1)
          return true
        }
        94 -> { emitFlat(T.UP, p + 1); return true }
        92 -> {
          if (charCodeAt(src, p + 1) == 124) {
            emitFlat(T.SEP, p + 2)
            return true
          }
          return nodeString()
        }
        118 -> {
          if (!isWord(charCodeAt(src, p + 1))) {
            emitFlat(T.DOWN, p + 1)
            return true
          }
          return nodeString()
        }
        37 -> {
          e = commentEnd(p)
          if (e >= 0) {
            emit(T.COMMENT, e)
            return true
          }
          return nodeString()
        }
      }

      if (isSpace(c)) {
        if (link()) return true
        if (c == 32 || c == 9) {
          e = commentEnd(blankEnd(p))
          if (e >= 0) {
            emit(T.COMMENT, e)
            return true
          }
        }
        e = p
        while (true) {
          val ch = charCodeAt(src, e)
          if (ch == 10) e++
          else if (ch == 13 && charCodeAt(src, e + 1) == 10) e += 2
          else break
        }
        if (e > p) emit(T.NEWLINE, e)
        else emit(T.SPACE, p + 1)
        return true
      }

      if (c < 128) return nodeString()
      if (isUnicodeLetter(c)) {
        emitFlat(T.UNICODE_TEXT, p + 1)
        return true
      }
      return false
    }

    while (true) {
      if (p >= n) {
        val type = when (state) {
          S.INITIAL -> T.EOF
          S.acc_title -> T.acc_title_value
          S.acc_descr -> T.acc_descr_value
          S.acc_descr_multiline -> T.acc_descr_multiline_value
          S.click -> T.CLICK
          S.callbackname -> T.CALLBACKNAME
          S.callbackargs -> T.CALLBACKARGS
          else -> -1
        }
        if (type != -1) emitFlat(type, n)
        break
      }

      val c = charCodeAt(src, p)
      var ok = true

      when (state) {
        S.INITIAL -> ok = initial(c)

        S.string -> {
          if (c == 34) {
            if (charCodeAt(src, p + 1) == 96) {
              push(S.md_string)
              advance(p + 2)
            } else {
              pop()
              advance(p + 1)
            }
          } else {
            val idx = src.indexOf('"', p)
            emit(T.STR, if (idx == -1) n else idx)
          }
        }

        S.md_string -> {
          if (c == 96) {
            if (charCodeAt(src, p + 1) == 34) {
              pop()
              advance(p + 2)
            } else {
              ok = false
            }
          } else if (c == 34) {
            quote()
          } else {
            var q = p + 1
            while (q < n) {
              val ch = charCodeAt(src, q)
              if (ch == 96 || ch == 34) break
              q++
            }
            emit(T.MD_STR, q)
          }
        }

        S.acc_title, S.acc_descr -> {
          val idx = src.indexOf('\n', p)
          val e = if (idx == -1) n else idx
          val type = if (state == S.acc_title) T.acc_title_value else T.acc_descr_value
          pop()
          emit(type, e)
        }

        S.acc_descr_multiline -> {
          if (c == 125) {
            pop()
            advance(p + 1)
          } else {
            val idx = src.indexOf('}', p)
            emit(T.acc_descr_multiline_value, if (idx == -1) n else idx)
          }
        }

        S.dir -> {
          var e: Int
          if (c == 34) {
            quote()
          } else if (at(RE_NODIR, p).also { e = it } >= 0) {
            pop()
            emit(T.NODIR, e)
          } else if (at(RE_DIR, p).also { e = it } >= 0 || at(RE_DIR_SYM, p).also { e = it } >= 0 || at(RE_DIR_V, p).also { e = it } >= 0) {
            pop()
            emit(T.DIR, e)
          } else {
            ok = opener(c)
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
                41 -> emitFlat(T.STADIUMEND, p + 2)
                93 -> emitFlat(T.SUBROUTINEEND, p + 2)
                else -> emitFlat(T.SQE, p + 1)
              }
            }
            41 -> {
              pop()
              when {
                d == 93 -> emitFlat(T.CYLINDEREND, p + 2)
                d == 41 && charCodeAt(src, p + 2) == 41 -> emitFlat(T.DOUBLECIRCLEEND, p + 3)
                else -> emitFlat(T.PE, p + 1)
              }
            }
            124 -> {
              pop()
              emitFlat(T.PIPE, p + 1)
            }
            125 -> {
              pop()
              emitFlat(T.DIAMOND_STOP, p + 1)
            }
            37 -> {
              val e = commentEnd(p)
              if (e >= 0) advance(e) else ok = false
            }
            else -> {
              var q = p + 1
              while (q < n) {
                val ch = charCodeAt(src, q)
                if (ch == 91 || ch == 93 || ch == 40 || ch == 41 || ch == 123 || ch == 125 || ch == 124 || ch == 34 || ch == 37) {
                  break
                }
                q++
              }
              emit(T.TEXT, q)
            }
          }
        }

        S.ellipseText -> {
          val d = charCodeAt(src, p + 1)
          var e = -1
          when {
            c == 34 -> quote()
            c == 37 && commentEnd(p).also { e = it } >= 0 -> advance(e)
            (c == 45 || c == 47 || c == 41) && d == 41 -> {
              pop()
              emitFlat(T.ELLIPSE_END, p + 2)
            }
            c == 40 || c == 91 || c == 123 -> opener(c)
            c == 41 || c == 93 || c == 125 -> ok = false
            else -> {
              var q = p + 1
              while (q < n) {
                val ch = charCodeAt(src, q)
                if (ch == 34 || ch == 40 || ch == 41 || ch == 91 || ch == 93 || ch == 123 || ch == 125) break
                if ((ch == 45 || ch == 47) && charCodeAt(src, q + 1) == 41) break
                if (ch == 37 && charCodeAt(src, q + 1) == 37 && charCodeAt(src, q + 2) != 123) break
                q++
              }
              emitChars(T.TEXT, q)
            }
          }
        }

        S.trapText -> {
          val d = charCodeAt(src, p + 1)
          if (c == 34) {
            quote()
          } else {
            when (c) {
              40 -> {
                if (d == 45 || d == 91 || (d == 40 && charCodeAt(src, p + 2) == 40)) {
                  opener(c)
                } else if (d == 93) {
                  pop()
                  emitFlat(T.TRAPEND, p + 2)
                } else {
                  opener(c)
                }
              }
              91, 123 -> opener(c)
              92 -> {
                if (d == 93) {
                  pop()
                  emitFlat(T.TRAPEND, p + 2)
                } else {
                  emitFlat(T.TEXT, p + 1)
                }
              }
              47 -> {
                if (d == 93) {
                  pop()
                  emitFlat(T.INVTRAPEND, p + 2)
                } else {
                  emitFlat(T.TEXT, p + 1)
                }
              }
              93, 41 -> {
                if (d == 93) {
                  pop()
                  emitFlat(T.TRAPEND, p + 2)
                } else {
                  ok = false
                }
              }
              125 -> ok = false
              37 -> {
                val e = commentEnd(p)
                if (e >= 0) advance(e) else ok = false
              }
              else -> {
                if ((c == 63 || c == 61) && d == 93) {
                  pop()
                  emitFlat(T.TRAPEND, p + 2)
                } else {
                  var q = p + 1
                  while (q < n) {
                    val ch = charCodeAt(src, q)
                    if (ch == 92 || ch == 91 || ch == 93 || ch == 40 || ch == 41 || ch == 123 || ch == 125 || ch == 47 || ch == 37) {
                      break
                    }
                    q++
                  }
                  emit(T.TEXT, q)
                }
              }
            }
          }
        }

        S.edgeText -> {
          if (c == 34) {
            quote()
          } else {
            val e = arrowEnd(p)
            if (e >= 0) {
              pop()
              emit(T.LINK, e)
            } else if (c == 45 && charCodeAt(src, p + 1) == 45) {
              ok = false
            } else {
              var q = p + 1
              while (q < n) {
                val ch = charCodeAt(src, q)
                if (ch == 34) break
                if (ch == 45) {
                  if (charCodeAt(src, q + 1) == 45) break
                } else if (isSpace(ch) && arrowEnd(q) >= 0) {
                  break
                }
                q++
              }
              emitChars(T.EDGE_TEXT, q)
            }
          }
        }

        S.click -> {
          when {
            c == 34 -> quote()
            isSpace(c) -> {
              pop()
              advance(p + 1)
            }
            else -> {
              var q = p + 1
              while (q < n && !isSpace(charCodeAt(src, q))) q++
              emitFlat(T.CLICK, q)
            }
          }
        }

        S.callbackname -> {
          if (c == 40) {
            val e = at(RE_EMPTY_CALL, p)
            pop()
            if (e >= 0) {
              advance(e)
            } else {
              push(S.callbackargs)
              advance(p + 1)
            }
          } else {
            val idx = src.indexOf('(', p)
            emit(T.CALLBACKNAME, if (idx == -1) n else idx)
          }
        }

        S.callbackargs -> {
          if (c == 41) {
            pop()
            advance(p + 1)
          } else {
            val idx = src.indexOf(')', p)
            emit(T.CALLBACKARGS, if (idx == -1) n else idx)
          }
        }

        S.shapeData -> {
          when {
            c == 34 -> {
              push(S.shapeDataStr)
              emitFlat(T.SHAPE_DATA, p + 1)
            }
            c == 125 -> {
              pop()
              advance(p + 1)
            }
            c == 94 -> ok = false
            else -> {
              var q = p + 1
              while (q < n) {
                val ch = charCodeAt(src, q)
                if (ch == 125 || ch == 94 || ch == 34) break
                q++
              }
              emit(T.SHAPE_DATA, q)
            }
          }
        }

        S.shapeDataStr -> {
          if (c == 34) {
            pop()
            emitFlat(T.SHAPE_DATA, p + 1)
          } else {
            val idx = src.indexOf('"', p)
            val e = if (idx == -1) n else idx
            emitText(T.SHAPE_DATA, RE_BR.matcher(src.substring(p, e)).replaceAll("<br/>"), e)
          }
        }
      }

      if (!ok) {
        types.add(T.ERROR)
        texts.add("")
        starts.add(p)
        locs.add(line)
        locs.add(col)
        locs.add(line)
        locs.add(col)
        return AgentTokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray(), locs.toIntArray())
      }
    }

    types.add(T.END)
    texts.add("")
    starts.add(n)
    locs.add(line)
    locs.add(col)
    locs.add(line)
    locs.add(col)
    return AgentTokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray(), locs.toIntArray())
  }
}
