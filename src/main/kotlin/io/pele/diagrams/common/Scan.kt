package io.pele.diagrams.common

import io.pele.util.Chars
import io.pele.util.JsHelpers

internal class ScanTokens {
  val types = ArrayList<Int>()
  val texts = ArrayList<String>()
  val starts = ArrayList<Int>()
}

internal object Scan {
  fun lineEnd(src: String, from: Int): Int {
    val at = src.indexOf('\n', from)
    return if (at == -1) src.length else at
  }

  fun keywordAt(src: String, p: Int, word: String): Boolean {
    for (i in word.indices) {
      val c = JsHelpers.charCodeAt(src, p + i)
      if (c < 0 || (c or 32) != word[i].code) return false
    }
    return true
  }

  fun skipTrivia(src: String, from: Int): Int {
    val n = src.length
    var p = from
    while (p < n) {
      val c = src[p].code
      if (c == 37 && JsHelpers.charCodeAt(src, p + 1) != 123) {
        p = lineEnd(src, p)
      } else if (c == 10) {
        return p
      } else if (Chars.isSpace(c)) {
        do p++
        while (p < n && Chars.isSpace(src[p].code))
      } else if (c == 35) {
        p = lineEnd(src, p)
      } else {
        return p
      }
    }
    return p
  }

  private fun skipSpace(src: String, from: Int): Int {
    var p = from
    while (Chars.isSpace(JsHelpers.charCodeAt(src, p))) p++
    return p
  }

  fun accessibility(src: String, p: Int, out: ScanTokens, first: Int): Int {
    val descr = keywordAt(src, p, "accdescr")
    if (!descr && !keywordAt(src, p, "acctitle")) return p
    val n = src.length
    var q = skipSpace(src, p + 8)
    val c = JsHelpers.charCodeAt(src, q)
    fun emit(type: Int, s: Int, e: Int) {
      out.types.add(type)
      out.texts.add(src.substring(s, e))
      out.starts.add(s)
    }
    if (c == 58) {
      q = skipSpace(src, q + 1)
      val end = lineEnd(src, q)
      emit(if (descr) first + 2 else first, p, q)
      emit(if (descr) first + 3 else first + 1, q, end)
      return end
    }
    if (!descr || c != 123) return p
    q = skipSpace(src, q + 1)
    while (JsHelpers.charCodeAt(src, q) != 125) {
      var end = src.indexOf('}', q)
      if (end == -1) end = n
      emit(first + 4, q, end)
      if (q == n) return n
      q = end
    }
    return q + 1
  }
}
