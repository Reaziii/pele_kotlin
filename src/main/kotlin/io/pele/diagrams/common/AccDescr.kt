package io.pele.diagrams.common

import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal object AccDescr {
  private val RE_HEAD = Pattern.compile("[\\t ]*accDescr(?:[\\t ]*:(?:[^\\n\\r]*?(?=%%)|[^\\n\\r]*)|$JS_WS_CLASS*(\\{))")

  private fun scanner(): Scanner {
    var unclosed = false
    return { src, at, _ ->
      val m = JsHelpers.matchSticky(RE_HEAD, src, at)
      if (m == null) {
        -1
      } else {
        val end = m.end()
        if (m.group(1) == null) {
          end
        } else if (unclosed) {
          -1
        } else {
          val close = src.indexOf('}', end)
          unclosed = close == -1
          if (close == -1) -1 else close + 1
        }
      }
    }
  }

  fun accDescr(name: String = "ACC_DESCR"): TokenType =
    TokenScanner.ACC_DESCR.copy(name = name, scanner = ::scanner)
}
