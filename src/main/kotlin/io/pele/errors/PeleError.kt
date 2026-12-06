package io.pele.errors

import java.util.regex.Pattern
import kotlin.math.min

enum class PeleErrorCode(val id: String) {
  UNSUPPORTED_DIAGRAM("unsupported-diagram"),
  SYNTAX("syntax"),
  SEMANTIC("semantic"),
  LIMIT("limit"),
}

data class PeleErrorInfo(
  val type: String? = null,
  val mermaidType: String? = null,
  val line: Int = 0,
  val column: Int = 0,
  val snippet: String = "",
)

class PeleError(
  message: String,
  val code: PeleErrorCode = PeleErrorCode.SYNTAX,
  info: PeleErrorInfo = PeleErrorInfo(),
) : RuntimeException(message) {
  private var _message: String = message
  override val message: String
    get() = _message

  var type: String? = info.type
  var mermaidType: String? = info.mermaidType
  var line: Int = info.line
  var column: Int = info.column
  var snippet: String = info.snippet

  internal fun updateMessage(newMessage: String) {
    _message = newMessage
  }
}

/** Input range `[from, to)` replaced by `length` output characters. */
data class Edit(val from: Int, val to: Int, val length: Int)

internal fun replacements(text: String, pattern: Pattern, length: Int): List<Edit> {
  val out = ArrayList<Edit>()
  val m = pattern.matcher(text)
  while (m.find()) {
    out.add(Edit(m.start(), m.end(), length))
  }
  return out
}

private fun stepInput(edits: List<Edit>, atPos: Int): Int {
  var at = atPos
  var shift = 0
  for (edit in edits) {
    val start = edit.from - shift
    if (at < start) break
    if (at < start + edit.length) {
      return edit.from + min(at - start, edit.to - edit.from - 1)
    }
    shift += edit.to - edit.from - edit.length
  }
  return at + shift
}

internal fun inputOffset(steps: List<List<Edit>>, atPos: Int): Int {
  var at = atPos
  for (s in steps.size - 1 downTo 0) {
    at = stepInput(steps[s], at)
  }
  return at
}

internal interface Origin {
  val parsed: String
  fun find(offset: Int): Pair<String, Int>
}

private val originLocal = ThreadLocal<Origin?>()

internal fun <T> locatingIn(next: Origin, run: () -> T): T {
  val outer = originLocal.get()
  originLocal.set(next)
  return try {
    run()
  } finally {
    originLocal.set(outer)
  }
}

internal fun written(src: String, offset: Int): Pair<String, Int> {
  val o = originLocal.get()
  return if (o != null && src == o.parsed) o.find(offset) else Pair(src, offset)
}

data class SourceLocation(val line: Int, val column: Int, val snippet: String)

internal fun locate(srcInput: String, offsetInput: Int): SourceLocation {
  var src = srcInput
  var offset = offsetInput
  // Keep EOF errors on the last content line.
  val end = io.pele.util.JsHelpers.jsTrimEnd(srcInput).length
  if (end > 0 && offset >= end) {
    val (s, o) = written(srcInput, end - 1)
    src = s
    offset = o + 1
  } else {
    val (s, o) = written(srcInput, offset)
    src = s
    offset = o
  }
  var line = 1
  var lineStart = 0
  var i = src.indexOf('\n')
  while (i != -1 && i < offset) {
    line++
    lineStart = i + 1
    i = src.indexOf('\n', i + 1)
  }
  var lineEnd = src.indexOf('\n', offset)
  if (lineEnd == -1) lineEnd = src.length
  val column = offset - lineStart + 1
  val text = src.substring(lineStart, lineEnd)
  val snippet = text + "\n" + "-".repeat((column - 1).coerceAtLeast(0)) + "^"
  return SourceLocation(line, column, snippet)
}

internal fun syntaxError(
  type: String,
  src: String,
  offset: Int,
  detail: String,
  lexical: Boolean = false,
): PeleError {
  val loc = locate(src, offset)
  val head = if (lexical) {
    "Lexical error on line ${loc.line}. Unrecognized text."
  } else {
    "Parse error on line ${loc.line}:"
  }
  val message = if (lexical) "$head\n${loc.snippet}" else "$head\n${loc.snippet}\n$detail"
  return PeleError(
    message,
    PeleErrorCode.SYNTAX,
    PeleErrorInfo(type = type, line = loc.line, column = loc.column, snippet = loc.snippet),
  )
}
