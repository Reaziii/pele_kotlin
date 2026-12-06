package io.pele.preprocess

import io.pele.errors.Edit
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.replacements
import io.pele.types.Config
import io.pele.types.MutableConfig
import io.pele.util.Chars
import io.pele.util.JsHelpers
import io.pele.util.JsonParser
import io.pele.util.Yaml
import java.util.regex.Pattern

internal data class Preprocessed(
  val text: String,
  val title: String?,
  val config: MutableConfig,
  val withComments: String,
  val lineOffset: Int,
)

internal object Preprocess {
  private val RE_COMMENT = Pattern.compile("^[ \\t]*%%(?!\\{)[^\\n]+\\n?", Pattern.MULTILINE)
  private val RE_DIRECTIVE = Pattern.compile(
    "%{2}\\{\\s*(?:(\\w+)\\s*:|(\\w+))\\s*(?:(\\w+)|((?:(?!}%{2}).|\\r?\\n)*))?\\s*(?:}%{2})?",
    Pattern.CASE_INSENSITIVE,
  )
  private val RE_HTML_TAG = Pattern.compile("<(\\w+)([^>]*)>")
  private val RE_ATTR = Pattern.compile("=\"([^\"]*)\"")
  private val RE_CR = Pattern.compile("\\r\\n?")
  private val UNSAFE_KEYS = setOf("__proto__", "constructor", "prototype")

  private fun removeAll(text: String, pattern: Pattern, steps: MutableList<List<Edit>>?): String {
    steps?.add(replacements(text, pattern, 0))
    return pattern.matcher(text).replaceAll("")
  }

  fun cleanupComments(textInput: String, steps: MutableList<List<Edit>>? = null): String {
    var text = textInput
    if (text.contains("%%")) text = removeAll(text, RE_COMMENT, steps)
    val trimmed = JsHelpers.jsTrimStart(text)
    steps?.add(listOf(Edit(0, text.length - trimmed.length, 0)))
    return trimmed
  }

  fun normalizeLineBreaks(text: String): String {
    return if (text.contains('\r')) RE_CR.matcher(text).replaceAll("\n") else text
  }

  private fun isLineBreak(ch: Int): Boolean = ch == '\n'.code || ch == '\r'.code

  private data class FrontMatter(val indent: String, val body: String, val length: Int)

  private fun matchFrontMatter(text: String): FrontMatter? {
    var cursor = 0
    while (cursor < text.length && Chars.isSpace(text[cursor].code) && !isLineBreak(text[cursor].code)) {
      cursor++
    }
    val indent = text.substring(0, cursor)
    if (!text.startsWith("---", cursor)) return null

    val openingEnds = ArrayList<Int>()
    var i = cursor + 3
    while (i < text.length && Chars.isSpace(text[i].code)) {
      if (isLineBreak(text[i].code)) openingEnds.add(i)
      i++
    }
    if (openingEnds.isEmpty()) return null

    val fence = "$indent---"
    fun closingEnd(idx: Int): Int {
      if (!isLineBreak(text[idx].code) || !text.startsWith(fence, idx + 1)) return -1
      var last = -1
      var j = idx + 1 + fence.length
      while (j < text.length && Chars.isSpace(text[j].code)) {
        if (isLineBreak(text[j].code)) last = j
        j++
      }
      return last
    }

    val needle = "\n$fence"
    var lastFence = -1
    var k = text.lastIndexOf(needle)
    while (k > openingEnds[0]) {
      if (closingEnd(k) != -1) {
        lastFence = k
        break
      }
      k = text.lastIndexOf(needle, k - 1)
    }
    if (lastFence == -1) return null

    var openingEnd = openingEnds[0]
    for (candidate in openingEnds) {
      if (candidate < lastFence) openingEnd = candidate
    }

    val bodyStart = openingEnd + 1
    val firstAt = if (bodyStart > 0) bodyStart - 1 else 0
    var pos = text.indexOf(needle, firstAt)
    while (pos != -1 && pos <= lastFence) {
      if (pos >= bodyStart) {
        val end = closingEnd(pos)
        if (end != -1) {
          return FrontMatter(indent, text.substring(bodyStart, pos), end + 1)
        }
      }
      pos = text.indexOf(needle, pos + 1)
    }
    return null
  }

  @Suppress("UNCHECKED_CAST")
  fun isRecord(value: Any?): Boolean = value is Map<*, *>

  @Suppress("UNCHECKED_CAST")
  fun merge(target: MutableConfig, source: Config): MutableConfig {
    for ((key, value) in source) {
      if (key in UNSAFE_KEYS) continue
      val current = target[key]
      if (value is Map<*, *> && current is MutableMap<*, *>) {
        merge(current as MutableConfig, value as Config)
      } else if (value is Map<*, *>) {
        target[key] = merge(LinkedHashMap(), value as Config)
      } else {
        target[key] = value
      }
    }
    return target
  }

  private fun directives(text: String, config: MutableConfig, steps: MutableList<List<Edit>>?): String {
    if (!text.contains("%%{")) return text
    val normalized = JsHelpers.jsTrim(text).replace('\'', '"')
    val m = RE_DIRECTIVE.matcher(normalized)
    var searchFrom = 0
    while (searchFrom <= normalized.length && m.find(searchFrom)) {
      searchFrom = if (m.start() == m.end()) m.end() + 1 else m.end()
      val type = m.group(1) ?: m.group(2)
      if (type == "wrap") {
        config["wrap"] = true
      } else if ((type == "init" || type == "initialize") && !m.group(4).isNullOrEmpty()) {
        try {
          val args = JsonParser.parse(JsHelpers.jsTrim(m.group(4)))
          if (args is Map<*, *>) {
            @Suppress("UNCHECKED_CAST")
            merge(config, args as Config)
          }
        } catch (_: Exception) {
          // Mermaid ignores an init directive whose body is not valid JSON.
        }
      }
    }
    return removeAll(text, RE_DIRECTIVE, steps)
  }

  fun preprocess(source: String, steps: MutableList<List<Edit>>? = null): Preprocessed {
    var text = normalizeLineBreaks(source)
    val lastClose = if (text.contains('<')) text.lastIndexOf('>') else -1
    if (lastClose > 0) {
      val prefix = text.substring(0, lastClose + 1)
      val m = RE_HTML_TAG.matcher(prefix)
      val sb = StringBuffer()
      while (m.find()) {
        val tag = m.group(1)
        val attrs = RE_ATTR.matcher(m.group(2)).replaceAll("='$1'")
        m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement("<$tag$attrs>"))
      }
      m.appendTail(sb)
      text = sb.toString() + text.substring(lastClose + 1)
    }

    val config: MutableConfig = LinkedHashMap()
    var title: String? = null
    var lineOffset = 0

    val front = if (text.contains("---")) matchFrontMatter(text) else null
    if (front != null) {
      val body = if (front.indent.isNotEmpty()) {
        front.body.split('\n').joinToString("\n") { line ->
          if (line.startsWith(front.indent)) line.substring(front.indent.length) else line
        }
      } else {
        front.body
      }
      val parsed: Any? = try {
        Yaml.parseYaml(body)
      } catch (e: Exception) {
        throw PeleError("Front matter is not valid YAML. ${e.message}", PeleErrorCode.SYNTAX)
      }
      if (parsed is Map<*, *>) {
        val rawTitle = parsed["title"]
        if (isTruthy(rawTitle)) title = yamlScalarString(rawTitle)
        val parsedConfig = parsed["config"]
        if (parsedConfig is Map<*, *>) {
          @Suppress("UNCHECKED_CAST")
          merge(config, parsedConfig as Config)
        }
        val dm = parsed["displayMode"]
        if (isTruthy(dm)) {
          val ganttExisting = config["gantt"]
          @Suppress("UNCHECKED_CAST")
          val gantt = if (ganttExisting is MutableMap<*, *>) {
            ganttExisting as MutableConfig
          } else {
            LinkedHashMap<String, Any?>().also { config["gantt"] = it }
          }
          gantt["displayMode"] = yamlScalarString(dm)
        }
      }
      var idx = text.indexOf('\n')
      while (idx != -1 && idx < front.length) {
        lineOffset++
        idx = text.indexOf('\n', idx + 1)
      }
      text = text.substring(front.length)
      steps?.add(listOf(Edit(0, front.length, 0)))
    }

    text = directives(text, config, steps)
    return Preprocessed(
      text = cleanupComments(text),
      title = title,
      config = config,
      withComments = text,
      lineOffset = lineOffset,
    )
  }

  private fun isTruthy(v: Any?): Boolean = when (v) {
    null -> false
    is Boolean -> v
    is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN()
    is String -> v.isNotEmpty()
    else -> true
  }

  private fun yamlScalarString(v: Any?): String = when (v) {
    null -> "null"
    is Double -> JsHelpers.jsNumberString(v)
    else -> v.toString()
  }

  private val RE_ENTITY = Pattern.compile("#\\w+;")
  private val RE_INT = Pattern.compile("^\\+?\\d+$")
  private val RE_LINE_BREAK = Pattern.compile("[\\n\\r\\u2028\\u2029]")

  private fun recording(steps: MutableList<List<Edit>>?): MutableList<Edit>? {
    if (steps == null) return null
    val edits = ArrayList<Edit>()
    steps.add(edits)
    return edits
  }

  private fun dropColorSemicolons(text: String, keyword: String, steps: MutableList<List<Edit>>?): String {
    val edits = recording(steps)
    var from = text.indexOf(keyword)
    if (from == -1) return text
    val out = StringBuilder()
    var last = 0
    while (from != -1) {
      val m = RE_LINE_BREAK.matcher(text)
      val lineEnd = if (m.find(from)) m.start() else text.length
      var afterColon = false
      var hash = -1
      for (j in (from + keyword.length) until lineEnd) {
        val c = text[j].code
        if (c == 58) {
          afterColon = true
        } else if (c == 35) {
          if (afterColon) {
            hash = j
            break
          }
        } else if (Chars.isSpace(c)) {
          afterColon = false
        }
      }
      if (hash != -1) {
        val semi = text.lastIndexOf(';', lineEnd - 1)
        if (semi > hash) {
          edits?.add(Edit(semi, semi + 1, 0))
          out.append(text, last, semi)
          last = semi + 1
        }
      }
      from = if (lineEnd >= text.length) -1 else text.indexOf(keyword, lineEnd + 1)
    }
    return if (last == 0) text else {
      out.append(text, last, text.length)
      out.toString()
    }
  }

  fun encodeEntities(textInput: String, steps: MutableList<List<Edit>>? = null): String {
    if (!textInput.contains('#')) return textInput
    val text = dropColorSemicolons(dropColorSemicolons(textInput, "style", steps), "classDef", steps)
    val edits = recording(steps)
    val m = RE_ENTITY.matcher(text)
    val sb = StringBuilder()
    var last = 0
    while (m.find()) {
      sb.append(text, last, m.start())
      val s = m.group()
      val inner = s.substring(1, s.length - 1)
      val code = (if (RE_INT.matcher(inner).matches()) "ﬂ°°" else "ﬂ°") + inner + "¶ß"
      edits?.add(Edit(m.start(), m.end(), code.length))
      sb.append(code)
      last = m.end()
    }
    if (last == 0) return text
    sb.append(text, last, text.length)
    return sb.toString()
  }
}
