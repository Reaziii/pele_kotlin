package io.pele.diagrams.classdiagram

import io.pele.diagrams.common.Generics.parseGenericTypes
import io.pele.util.Chars.isLineEnd
import io.pele.util.JsHelpers

internal class ClassMember(input: String, initialType: String) {
  var id: String = ""
  var memberType: String = initialType
  var visibility: String = ""
  var classifier: String = ""
  var parameters: String = ""
  var returnType: String = ""

  init {
    if (memberType != "method" || !parseMethod(input)) parseAttribute(input)
    id = if (id.startsWith(' ')) " " + JsHelpers.jsTrim(id) else JsHelpers.jsTrim(id)
  }

  private fun isVisibility(ch: String): Boolean =
    ch == "#" || ch == "+" || ch == "~" || ch == "-"

  private fun parseMethod(input: String): Boolean {
    val n = input.length
    var start = 0
    while (start < n) {
      var end = start
      while (end < n && !isLineEnd(input[end].code)) end++
      var close = end - 1
      while (close > start && input[close].code != 41) close--
      var open = close - 1
      while (open > start && input[open].code != 40) open--
      if (open > start) {
        val first = input[start].toString()
        val visible = isVisibility(first) && open > start + 1
        if (visible) visibility = first
        id = input.substring(if (visible) start + 1 else start, open)
        parameters = JsHelpers.jsTrim(input.substring(open + 1, close))
        var rest = close + 1
        var cls = ""
        if (rest < n) {
          val next = input[rest]
          if (next == '$' || next == '*' || JsHelpers.jsTrim(next.toString()).isEmpty()) {
            cls = JsHelpers.jsTrim(next.toString())
            rest++
          }
        }
        var stop = rest
        while (stop < n && !isLineEnd(input[stop].code)) stop++
        returnType = JsHelpers.jsTrim(input.substring(rest, stop))
        if (cls.isEmpty()) {
          val last = JsHelpers.slice(returnType, -1)
          if (last == "$" || last == "*") {
            cls = last
            returnType = JsHelpers.slice(returnType, 0, -1)
          }
        }
        classifier = cls
        return true
      }
      start = end + 1
    }
    memberType = "attribute"
    return false
  }

  private fun parseAttribute(input: String) {
    val first = JsHelpers.slice(input, 0, 1)
    val last = JsHelpers.slice(input, -1)
    if (isVisibility(first)) visibility = first
    if (last == "$" || last == "*") classifier = last
    id = input.substring(
      if (visibility.isEmpty()) 0 else 1,
      if (classifier.isEmpty()) input.length else input.length - 1,
    )
  }

  fun displayText(): String {
    var text = visibility + parseGenericTypes(id)
    if (memberType == "method") {
      text += "(${parseGenericTypes(JsHelpers.jsTrim(parameters))})"
      if (returnType.isNotEmpty()) text += " : ${parseGenericTypes(returnType)}"
    }
    return JsHelpers.jsTrim(text)
  }
}
