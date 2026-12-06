package io.pele.diagrams.common

import io.pele.util.JsHelpers

internal object Caseless {
  /** Whether `word`, written in lower case, is at `at` (ASCII case-folding only). */
  fun wordAt(src: String, at: Int, word: String): Boolean {
    for (k in word.indices) {
      val c = JsHelpers.charCodeAt(src, at + k)
      val w = word[k].code
      if (c != w && !(w in 97..122 && c == w - 32)) return false
    }
    return true
  }
}
