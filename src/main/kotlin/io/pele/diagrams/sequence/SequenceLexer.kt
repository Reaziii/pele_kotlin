package io.pele.diagrams.sequence

import io.pele.util.Chars.isDigit
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers
import io.pele.util.JsHelpers.charCodeAt

internal class SeqTokenList(
  val types: IntArray,
  val texts: Array<String>,
  val starts: IntArray,
)

internal object SequenceLexer {
  private object S {
    const val INITIAL = 0
    const val ID = 1
    const val ALIAS = 2
    const val LINE = 3
    const val CONFIG = 4
    const val acc_title = 5
    const val acc_descr = 6
    const val acc_descr_multiline = 7
  }

  private object C {
    const val ActorStart = 1
    const val ActorRest = 2
    const val Id = 4
    const val IdWide = 8
    const val Line = 16
    const val Menu = 32
  }

  private val CLASS = IntArray(128).apply {
    for (c in 0 until 128) {
      val ch = c.toChar()
      val ws = c == 32 || (c in 9..13)
      var bits = 0
      if (ch !in "/\\+()<->:\n,;") bits = bits or C.ActorStart
      if (ch !in "+<->:\n,;") bits = bits or C.ActorRest
      if (ch !in "<>:\n,;@") bits = bits or C.IdWide or (if (ws) 0 else C.Id)
      if (ch !in "#\n;") bits = bits or C.Line
      if (ch !in "/\\+()<>:\n,;-" && !ws) bits = bits or C.Menu
      this[c] = bits
    }
  }

  fun tokenize(src: String): SeqTokenList {
    val n = src.length
    val types = ArrayList<Int>(64)
    val texts = ArrayList<String>(64)
    val starts = ArrayList<Int>(64)
    val stack = ArrayList<Int>(16)
    var state = S.INITIAL
    var p = 0
    var nextNl = -1

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun emitText(type: Int, s: Int, e: Int, text: String) {
      types.add(type)
      texts.add(text)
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

    fun eol(q: Int): Int {
      if (nextNl < q) {
        nextNl = src.indexOf('\n', q)
        if (nextNl == -1) nextNl = n
      }
      return nextNl
    }

    fun has(q: Int, bit: Int): Boolean {
      val c = charCodeAt(src, q)
      if (c in 0..127) return (CLASS[c] and bit) != 0
      return if (bit == C.Id || bit == C.Menu) !isSpace(c) else true
    }

    fun ci(q: Int, word: String): Boolean {
      for (k in 0 until word.length) {
        val w = word[k].code
        val c = charCodeAt(src, q + k)
        if (if (w in 97..122) (c or 32) != w else c != w) return false
      }
      return true
    }

    fun word(lit: String): Boolean = ci(p, lit) && !isWord(charCodeAt(src, p + lit.length))

    fun skipWs(q: Int): Int {
      var j = q
      while (j < n && isSpace(src[j].code)) j++
      return j
    }

    fun skipSameLine(): Boolean {
      var q = p
      while (q < n) {
        val c = src[q].code
        if (c == 10 || !isSpace(c)) break
        q++
      }
      if (q == p) return false
      p = q
      return true
    }

    fun lineRun(q: Int): Int {
      var j = q
      while (j < n && has(j, C.Line)) j++
      return j
    }

    fun begin(type: Int, len: Int, next: Int) {
      emit(type, p, p + len)
      push(next)
    }

    fun keyword(lit: String, type: Int, next: Int = -1): Boolean {
      if (!word(lit)) return false
      emit(type, p, p + lit.length)
      if (next >= 0) push(next)
      return true
    }

    fun menu(lit: String, type: Int): Boolean {
      if (!ci(p, lit)) return false
      var q = p + lit.length
      var c = charCodeAt(src, q)
      if (c != 32 && c != 9) return false
      while (c == 32 || c == 9) c = charCodeAt(src, ++q)
      if (q >= n || !has(q, C.Menu)) return false
      emit(type, p, p + lit.length)
      return true
    }

    fun arrowAhead(q: Int): Boolean {
      val c = charCodeAt(src, q)
      val d = charCodeAt(src, q + 1)
      if (c == 45) {
        if (d == 120 || d == 88 || d == 41 || d == 92 || d == 47 || d == 45) return true
        val e = charCodeAt(src, q + 2)
        return d == 124 && (e == 92 || e == 47)
      }
      if (c == 47 || c == 92) return (d == 124 || d == c) && charCodeAt(src, q + 2) == 45
      return c == 40 && d == 41
    }

    fun actor() {
      var q = p + 1
      while (q < n && has(q, C.ActorStart)) q++
      while (q < n && !arrowAhead(q)) {
        var r = q
        while (charCodeAt(src, r) == 45) r++
        if (r >= n || !has(r, C.ActorRest)) break
        r++
        while (r < n && has(r, C.ActorRest)) r++
        q = r
      }
      emitText(SeqTokens.ACTOR, p, q, JsHelpers.jsTrim(src.substring(p, q)))
    }

    fun number(): Boolean {
      var q = p
      while (isDigit(charCodeAt(src, q))) q++
      val whole = q > p
      if (charCodeAt(src, q) == 46 && isDigit(charCodeAt(src, q + 1))) {
        val r = if (isDigit(charCodeAt(src, q + 2))) q + 3 else q + 2
        val after = charCodeAt(src, r)
        if (after == 32 || after == 10) {
          emit(SeqTokens.NUM, p, r)
          return true
        }
      }
      val after = charCodeAt(src, q)
      if (whole && (after == 32 || after == 10)) {
        emit(SeqTokens.NUM, p, q)
        return true
      }
      return false
    }

    fun dash() {
      val d = charCodeAt(src, p + 1)
      val e = charCodeAt(src, p + 2)
      when {
        d == 62 -> emit(if (e == 62) SeqTokens.SOLID_ARROW else SeqTokens.SOLID_OPEN_ARROW, p, p + (if (e == 62) 3 else 2))
        d == 120 || d == 88 -> emit(SeqTokens.SOLID_CROSS, p, p + 2)
        d == 41 -> emit(SeqTokens.SOLID_POINT, p, p + 2)
        d == 124 && e == 92 -> emit(SeqTokens.SOLID_ARROW_TOP, p, p + 3)
        d == 124 && e == 47 -> emit(SeqTokens.SOLID_ARROW_BOTTOM, p, p + 3)
        d == 92 && e == 92 -> emit(SeqTokens.STICK_ARROW_TOP, p, p + 3)
        d == 47 && e == 47 -> emit(SeqTokens.STICK_ARROW_BOTTOM, p, p + 3)
        d == 45 -> {
          val f = charCodeAt(src, p + 3)
          when {
            e == 62 -> emit(if (f == 62) SeqTokens.DOTTED_ARROW else SeqTokens.DOTTED_OPEN_ARROW, p, p + (if (f == 62) 4 else 3))
            e == 120 || e == 88 -> emit(SeqTokens.DOTTED_CROSS, p, p + 3)
            e == 41 -> emit(SeqTokens.DOTTED_POINT, p, p + 3)
            e == 124 && f == 92 -> emit(SeqTokens.SOLID_ARROW_TOP_DOTTED, p, p + 4)
            e == 124 && f == 47 -> emit(SeqTokens.SOLID_ARROW_BOTTOM_DOTTED, p, p + 4)
            e == 92 && f == 92 -> emit(SeqTokens.STICK_ARROW_TOP_DOTTED, p, p + 4)
            e == 47 && f == 47 -> emit(SeqTokens.STICK_ARROW_BOTTOM_DOTTED, p, p + 4)
            else -> emit(SeqTokens.MINUS, p, p + 1)
          }
        }
        else -> emit(SeqTokens.MINUS, p, p + 1)
      }
    }

    fun reverse(c: Int): Boolean {
      val d = charCodeAt(src, p + 1)
      if ((d != 124 && d != c) || charCodeAt(src, p + 2) != 45) return false
      val dotted = charCodeAt(src, p + 3) == 45
      val top = c == 47
      val type = if (d == 124) {
        if (dotted) {
          if (top) SeqTokens.SOLID_ARROW_TOP_REVERSE_DOTTED else SeqTokens.SOLID_ARROW_BOTTOM_REVERSE_DOTTED
        } else {
          if (top) SeqTokens.SOLID_ARROW_TOP_REVERSE else SeqTokens.SOLID_ARROW_BOTTOM_REVERSE
        }
      } else if (dotted) {
        if (top) SeqTokens.STICK_ARROW_TOP_REVERSE_DOTTED else SeqTokens.STICK_ARROW_BOTTOM_REVERSE_DOTTED
      } else {
        if (top) SeqTokens.STICK_ARROW_TOP_REVERSE else SeqTokens.STICK_ARROW_BOTTOM_REVERSE
      }
      emit(type, p, p + (if (dotted) 4 else 3))
      return true
    }

    fun title(): Boolean {
      if (!ci(p, "title")) return false
      var q = p + 5
      val legacy = charCodeAt(src, q) == 58
      if (legacy) q++
      var e = q
      while (e < n && src[e].code != 10 && isSpace(src[e].code)) e++
      if (e == n || src[e].code == 10) {
        p = e
        return true
      }
      val sep = charCodeAt(src, q)
      if (!isSpace(sep) || sep == 13 || !has(q + 1, C.Line)) return false
      emit(if (legacy) SeqTokens.legacy_title else SeqTokens.title, p, lineRun(q + 1))
      return true
    }

    fun acc(): Boolean {
      val descr = ci(p, "accdescr")
      if (!descr && !ci(p, "acctitle")) return false
      val q = skipWs(p + 8)
      val c = charCodeAt(src, q)
      if (c == 58) {
        emit(if (descr) SeqTokens.acc_descr else SeqTokens.acc_title, p, skipWs(q + 1))
        push(if (descr) S.acc_descr else S.acc_title)
        return true
      }
      if (descr && c == 123) {
        p = skipWs(q + 1)
        push(S.acc_descr_multiline)
        return true
      }
      return false
    }

    fun keywords(c: Int): Boolean = when (c or 32) {
      97 ->
        keyword("actor", SeqTokens.participant_actor, S.ID) ||
          keyword("alt", SeqTokens.alt, S.LINE) ||
          keyword("and", SeqTokens.and, S.LINE) ||
          keyword("activate", SeqTokens.activate, S.ID) ||
          acc() ||
          keyword("autonumber", SeqTokens.autonumber)
      98 -> keyword("box", SeqTokens.box, S.LINE) || keyword("break", SeqTokens.breakTok, S.LINE)
      99 -> keyword("create", SeqTokens.create) || keyword("critical", SeqTokens.critical, S.LINE)
      100 -> keyword("destroy", SeqTokens.destroy, S.ID) || menu("details", SeqTokens.details) || keyword("deactivate", SeqTokens.deactivate, S.ID)
      101 -> keyword("else", SeqTokens.elseTok, S.LINE) || keyword("end", SeqTokens.end)
      108 -> keyword("loop", SeqTokens.loop, S.LINE) || keyword("left of", SeqTokens.left_of) || menu("links", SeqTokens.links) || menu("link", SeqTokens.link)
      110 -> keyword("note", SeqTokens.note)
      111 -> keyword("opt", SeqTokens.opt, S.LINE) || keyword("option", SeqTokens.option, S.LINE) || keyword("over", SeqTokens.over) || keyword("off", SeqTokens.off)
      112 -> keyword("participant", SeqTokens.participant, S.ID) || keyword("par", SeqTokens.par, S.LINE) || keyword("par_over", SeqTokens.par_over, S.LINE) || menu("properties", SeqTokens.properties)
      114 -> keyword("rect", SeqTokens.rect, S.LINE) || keyword("right of", SeqTokens.right_of)
      115 -> keyword("sequencediagram", SeqTokens.SD)
      116 -> title()
      else -> false
    }

    fun initial() {
      val c = src[p].code
      if (c == 10) {
        var q = p + 1
        while (q < n && src[q].code == 10) q++
        emit(SeqTokens.NEWLINE, p, q)
        return
      }
      if (isSpace(c)) {
        p = skipWs(p + 1)
        return
      }
      if (c == 35 || (c == 37 && charCodeAt(src, p + 1) != 123)) {
        p = eol(p)
        return
      }
      if ((isDigit(c) || c == 46) && number()) return
      if (c < 128 && (c or 32) in 97..122 && keywords(c)) return
      when {
        c == 44 -> emit(SeqTokens.COMMA, p, p + 1)
        c == 59 -> emit(SeqTokens.NEWLINE, p, p + 1)
        has(p, C.ActorStart) -> actor()
        c == 45 -> dash()
        c == 60 && src.startsWith("<<->>", p) -> emit(SeqTokens.BIDIRECTIONAL_SOLID_ARROW, p, p + 5)
        c == 60 && src.startsWith("<<-->>", p) -> emit(SeqTokens.BIDIRECTIONAL_DOTTED_ARROW, p, p + 6)
        (c == 47 || c == 92) && reverse(c) -> Unit
        c == 58 -> emit(SeqTokens.TXT, p, lineRun(p + 1))
        c == 43 -> emit(SeqTokens.PLUS, p, p + 1)
        c == 40 && charCodeAt(src, p + 1) == 41 -> emit(SeqTokens.CENTRAL, p, p + 2)
        else -> emit(SeqTokens.INVALID, p, p + 1)
      }
    }

    fun id(): Boolean {
      if (skipSameLine()) return true
      val c = src[p].code
      if (c == 35) {
        p = eol(p)
        return true
      }
      if (c == 64 && charCodeAt(src, p + 1) == 123) {
        begin(SeqTokens.CONFIG_START, 2, S.CONFIG)
        return true
      }
      var a = p
      while (a < n && has(a, C.Id)) a++
      if (a > p) {
        val w = skipWs(a)
        if (charCodeAt(src, w) == 64 && charCodeAt(src, w + 1) == 123) {
          emit(SeqTokens.ACTOR, p, a)
          return true
        }
        if (w > a && ci(w, "as") && isSpace(charCodeAt(src, w + 2))) {
          emit(SeqTokens.ACTOR, p, a)
          push(S.ALIAS)
          return true
        }
      }
      var b = a
      while (b < n && has(b, C.IdWide)) b++
      if (b > p) {
        val end = charCodeAt(src, b)
        var cut = b
        if (b < n && end != 10 && end != 59) {
          cut--
          while (cut > p && src[cut].code != 35) cut--
        }
        if (cut > p) {
          emitText(SeqTokens.ACTOR, p, cut, JsHelpers.jsTrim(src.substring(p, cut)))
          pop()
          return true
        }
      }
      if (charCodeAt(src, b) == 60) {
        emit(SeqTokens.INVALID, p, eol(p))
        pop()
        return true
      }
      if (c != 10) {
        val e = eol(p)
        emitText(SeqTokens.INVALID, p, e, JsHelpers.jsTrim(src.substring(p, e)))
        pop()
        return true
      }
      return false
    }

    fun step(): Boolean = when (state) {
      S.INITIAL -> {
        initial()
        true
      }
      S.ID -> id()
      S.ALIAS -> {
        if (skipSameLine()) {
          true
        } else if (src[p].code == 35) {
          p = eol(p)
          true
        } else {
          pop()
          pop()
          if (word("as")) begin(SeqTokens.AS, 2, S.LINE) else emit(SeqTokens.NEWLINE, p, p)
          true
        }
      }
      S.LINE -> {
        if (skipSameLine()) {
          true
        } else if (src[p].code == 35) {
          p = eol(p)
          true
        } else {
          emit(SeqTokens.restOfLine, p, lineRun(p))
          pop()
          true
        }
      }
      S.CONFIG -> {
        if (src[p].code != 125) {
          var q = src.indexOf('}', p)
          if (q == -1) q = n
          emit(SeqTokens.CONFIG_CONTENT, p, q)
          true
        } else {
          val w = skipWs(p + 1)
          val alias = w > p + 1 && ci(w, "as") && isSpace(charCodeAt(src, w + 2))
          emit(SeqTokens.CONFIG_END, p, p + 1)
          pop()
          if (alias) push(S.ALIAS) else pop()
          true
        }
      }
      S.acc_title, S.acc_descr -> {
        emit(if (state == S.acc_title) SeqTokens.acc_title_value else SeqTokens.acc_descr_value, p, eol(p))
        pop()
        true
      }
      else -> {
        if (src[p].code == 125) {
          p++
          pop()
        } else {
          var q = src.indexOf('}', p)
          if (q == -1) q = n
          emit(SeqTokens.acc_descr_multiline_value, p, q)
        }
        true
      }
    }

    while (p < n) {
      if (!step()) {
        types.add(SeqTokens.ERROR)
        texts.add("")
        starts.add(p)
        return SeqTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
      }
    }

    when (state) {
      S.INITIAL, S.ALIAS -> emit(SeqTokens.NEWLINE, n, n)
      S.LINE -> emit(SeqTokens.restOfLine, n, n)
      S.acc_title -> emit(SeqTokens.acc_title_value, n, n)
      S.acc_descr -> emit(SeqTokens.acc_descr_value, n, n)
      S.acc_descr_multiline -> emit(SeqTokens.acc_descr_multiline_value, n, n)
    }
    types.add(SeqTokens.END)
    texts.add("")
    starts.add(n)
    return SeqTokenList(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}
