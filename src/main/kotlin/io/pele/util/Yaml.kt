package io.pele.util

import java.util.regex.Pattern

internal object Yaml {
  private class Incomplete(message: String) : RuntimeException(message)

  private const val MAX_DEPTH = 64
  private val RE_CR = Pattern.compile("\\r\\n?")
  private val RE_KEY_START = Pattern.compile("[:?\\[\\]{},&*#!|>'\"%@`]")
  private val RE_INT = Pattern.compile("^[-+]?(?:0|[1-9]\\d*)$")
  private val RE_FLOAT = Pattern.compile("^[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?$")
  private val RE_HEX = Pattern.compile("^[-+]?0x[0-9a-fA-F]+$")
  private val RE_OCT = Pattern.compile("^[-+]?0o[0-7]+$")
  private val RE_BIN = Pattern.compile("^[-+]?0b[01]+$")
  private val RE_INF = Pattern.compile("^[-+]?\\.(?:inf|Inf|INF)$")
  private val RE_NAN = Pattern.compile("^\\.(?:nan|NaN|NAN)$")
  private val RE_BLOCK_HEADER = Pattern.compile("^[|>][-+0-9]*[ \\t]*(?:#.*)?$")
  private val RE_NEWLINES = Pattern.compile("\\n+")
  private val RE_FOLD_ESC = Pattern.compile("\\\\\\n[ \\t]*")

  private val ESCAPES = mapOf(
    '0' to "\u0000",
    'a' to "\u0007",
    'b' to "\b",
    't' to "\t",
    'n' to "\n",
    'v' to "\u000b",
    'f' to "\u000c",
    'r' to "\r",
    'e' to "\u001b",
    ' ' to " ",
    '"' to "\"",
    '/' to "/",
    '\\' to "\\",
    'N' to "\u0085",
    '_' to "\u00a0",
    'L' to "\u2028",
    'P' to "\u2029",
  )

  private class Reader(src: String) {
    val lines: MutableList<String> =
      (if (src.contains('\r')) RE_CR.matcher(src).replaceAll("\n") else src).split('\n').toMutableList()
    var i = 0

    fun skipBlank() {
      while (i < lines.size) {
        val t = JsHelpers.jsTrim(lines[i])
        if (t.isNotEmpty() && t[0] != '#' && t != "---") break
        i++
      }
    }

    fun indent(): Int {
      val line = lines[i]
      var k = 0
      while (k < line.length && line[k] == ' ') k++
      if (k < line.length && line[k] == '\t') {
        throw IllegalArgumentException("YAML: tabs are not allowed for indentation")
      }
      return k
    }
  }

  private fun isBlank(ch: Int): Boolean = ch == ' '.code || ch == '\t'.code || ch == '\n'.code || ch == '\r'.code

  private fun splitKey(line: String): Pair<String, Int>? {
    if (line.isEmpty()) return null
    val first = line[0]
    val end: Int
    var colon: Int
    if (first == '"' || first == '\'') {
      var i = 1
      while (true) {
        if (i >= line.length) return null
        val c = line[i]
        if (first == '"' && c == '\\') {
          i += 2
        } else if (c == first) {
          if (first == '"' || JsHelpers.charCodeAt(line, i + 1) != '\''.code) break
          i += 2
        } else {
          i++
        }
      }
      end = i + 1
      colon = end
      while (isBlank(JsHelpers.charCodeAt(line, colon))) colon++
      if (JsHelpers.charCodeAt(line, colon) != ':'.code) return null
    } else {
      if (RE_KEY_START.matcher(first.toString()).matches()) return null
      if (first == '-' && (line.length < 2 || isBlank(line[1].code) || line[1] == ':' || line[1] == '#')) return null
      colon = 1
      while (colon < line.length && line[colon] != ':' && line[colon] != '#') colon++
      if (JsHelpers.charCodeAt(line, colon) != ':'.code) return null
      end = colon
      while (end > 0 && isBlank(line[end - 1].code)) colon.let { /* trim end */ break }.let { }
      var e = end
      while (e > 0 && isBlank(line[e - 1].code)) e--
      val trimmedEnd = e
      var length = colon + 1
      if (length < line.length && !isBlank(line[length].code)) return null
      while (length < line.length && isBlank(line[length].code)) length++
      return Pair(line.substring(0, trimmedEnd), length)
    }
    var length = colon + 1
    if (length < line.length && !isBlank(line[length].code)) return null
    while (length < line.length && isBlank(line[length].code)) length++
    return Pair(line.substring(0, end), length)
  }

  private fun scalar(raw: String): Any? {
    val s = JsHelpers.jsTrim(raw)
    if (s.isEmpty() || s == "~" || s == "null" || s == "Null" || s == "NULL") return null
    if (s == "true" || s == "True" || s == "TRUE") return true
    if (s == "false" || s == "False" || s == "FALSE") return false
    val c = s[0]
    if (c != '-' && c != '+' && c != '.' && (c < '0' || c > '9')) return s
    if (RE_INT.matcher(s).matches() || RE_FLOAT.matcher(s).matches()) return JsHelpers.jsNumber(s)
    if (RE_HEX.matcher(s).matches() || RE_OCT.matcher(s).matches() || RE_BIN.matcher(s).matches()) {
      val neg = s[0] == '-'
      val sub = if (neg || s[0] == '+') s.substring(1) else s
      val v = JsHelpers.jsNumber(sub)
      return if (neg) -v else v
    }
    if (RE_INF.matcher(s).matches()) return if (s[0] == '-') Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
    if (RE_NAN.matcher(s).matches()) return Double.NaN
    return s
  }

  private fun fold(text: String): String {
    if (!text.contains('\n')) return text
    val lines = text.split('\n').toMutableList()
    val last = lines.size - 1
    for (i in 0..last) {
      val line = lines[i]
      var from = 0
      var to = line.length
      if (i > 0) while (from < to && (line[from] == ' ' || line[from] == '\t')) from++
      if (i < last) while (to > from && (line[to - 1] == ' ' || line[to - 1] == '\t')) to--
      lines[i] = line.substring(from, to)
    }
    val joined = lines.joinToString("\n")
    val m = RE_NEWLINES.matcher(joined)
    val sb = StringBuffer()
    while (m.find()) {
      val len = m.group().length
      val rep = if (len == 1) " " else "\n".repeat(len - 1)
      m.appendReplacement(sb, rep)
    }
    m.appendTail(sb)
    return sb.toString()
  }

  private fun unquoteDouble(body: String): String {
    if (!body.contains('\\')) return fold(body)
    val out = StringBuilder()
    val s = fold(RE_FOLD_ESC.matcher(body).replaceAll(""))
    var i = 0
    while (i < s.length) {
      val ch = s[i]
      if (ch != '\\') {
        out.append(ch)
        i++
        continue
      }
      if (i + 1 >= s.length) throw IllegalArgumentException("YAML: unknown escape sequence")
      val e = s[++i]
      if (e == 'x' || e == 'u' || e == 'U') {
        val len = if (e == 'x') 2 else if (e == 'u') 4 else 8
        if (i + 1 + len > s.length) throw IllegalArgumentException("YAML: unknown escape sequence")
        val cp = s.substring(i + 1, i + 1 + len).toIntOrNull(16)
          ?: throw IllegalArgumentException("YAML: unknown escape sequence")
        out.appendCodePoint(cp)
        i += len + 1
      } else {
        val esc = ESCAPES[e] ?: throw IllegalArgumentException("YAML: unknown escape sequence")
        out.append(esc)
        i++
      }
    }
    return out.toString()
  }

  private fun skip(s: String, startPos: Int, commas: Boolean): Int {
    var pos = startPos
    while (pos < s.length) {
      val c = s[pos]
      if (c == ' ' || c == '\n' || c == '\t' || c == '\r' || (commas && c == ',')) {
        pos++
      } else if (c == '#' && (pos == 0 || Chars.isSpace(s[pos - 1].code))) {
        val nl = s.indexOf('\n', pos)
        pos = if (nl == -1) s.length else nl
      } else {
        break
      }
    }
    return pos
  }

  private fun entryStart(ch: Char, separated: Boolean) {
    if (!separated) throw IllegalArgumentException("YAML: missed comma between flow collection entries")
    if (ch == ',') throw IllegalArgumentException("YAML: expected the node content, but found ','")
  }

  private fun yamlString(v: Any?): String = when (v) {
    null -> "null"
    is Double -> JsHelpers.jsNumberString(v)
    else -> v.toString()
  }

  private fun flow(s: String, startPos: Int, stops: String, depth: Int = 0): Pair<Any?, Int> {
    if (depth > MAX_DEPTH) throw IllegalArgumentException("YAML: nesting is too deep")
    var pos = skip(s, startPos, false)
    if (pos < s.length) {
      val ch = s[pos]
      if (ch == '{') {
        val out = LinkedHashMap<String, Any?>()
        pos++
        var separated = true
        while (true) {
          pos = skip(s, pos, false)
          if (pos >= s.length) throw Incomplete("YAML: unexpected end of the stream within a flow collection")
          if (s[pos] == '}') return Pair(out, pos + 1)
          entryStart(s[pos], separated)
          val (key, pAfterKey) = flow(s, pos, ":,}", depth + 1)
          pos = skip(s, pAfterKey, false)
          var value: Any? = null
          if (pos < s.length && s[pos] == ':') {
            val (v, pAfterVal) = flow(s, pos + 1, ",}", depth + 1)
            value = v
            pos = pAfterVal
          }
          out[yamlString(key)] = value
          pos = skip(s, pos, false)
          separated = pos < s.length && s[pos] == ','
          if (separated) pos++
        }
      }
      if (ch == '[') {
        val out = ArrayList<Any?>()
        pos++
        var separated = true
        while (true) {
          pos = skip(s, pos, false)
          if (pos >= s.length) throw Incomplete("YAML: unexpected end of the stream within a flow collection")
          if (s[pos] == ']') return Pair(out, pos + 1)
          entryStart(s[pos], separated)
          val (value, pAfterVal) = flow(s, pos, ",]", depth + 1)
          out.add(value)
          pos = skip(s, pAfterVal, false)
          separated = pos < s.length && s[pos] == ','
          if (separated) pos++
        }
      }
      if (ch == '"') {
        var end = pos + 1
        while (end < s.length && s[end] != '"') {
          end += if (s[end] == '\\') 2 else 1
        }
        if (end >= s.length) throw Incomplete("YAML: unexpected end of the stream within a double quoted scalar")
        return Pair(unquoteDouble(s.substring(pos + 1, end)), end + 1)
      }
      if (ch == '\'') {
        var end = pos + 1
        while (end < s.length) {
          if (s[end] == '\'') {
            if (end + 1 >= s.length || s[end + 1] != '\'') break
            end++
          }
          end++
        }
        if (end >= s.length) throw Incomplete("YAML: unexpected end of the stream within a single quoted scalar")
        return Pair(fold(s.substring(pos + 1, end)).replace("''", "'"), end + 1)
      }
    }
    var end = pos
    while (end < s.length) {
      val c = s[end]
      val next = JsHelpers.charCodeAt(s, end + 1)
      val stopColon = c == ':' && (end + 1 >= s.length || Chars.isSpace(next) || next == ','.code || next == '['.code || next == ']'.code || next == '{'.code || next == '}'.code)
      if (stops.indexOf(c) >= 0 && (c != ':' || stopColon)) break
      if (c == '#' && end > pos && Chars.isSpace(s[end - 1].code)) {
        val nl = s.indexOf('\n', end)
        return Pair(scalar(fold(JsHelpers.jsTrim(s.substring(pos, end)))), if (nl == -1) s.length else nl)
      }
      end++
    }
    return Pair(scalar(fold(JsHelpers.jsTrim(s.substring(pos, end)))), end)
  }

  private fun stripComment(s: String): String {
    var quote = '\u0000'
    var i = 0
    while (i < s.length) {
      val c = s[i]
      if (quote != '\u0000') {
        if (c == '\\' && quote == '"') i++
        else if (c == quote) quote = '\u0000'
      } else if (c == '"' || c == '\'') {
        quote = c
      } else if (c == '#' && (i == 0 || s[i - 1] == ' ' || s[i - 1] == '\t')) {
        return s.substring(0, i)
      }
      i++
    }
    return s
  }

  private fun blockScalar(r: Reader, header: String, parentIndent: Int): String {
    val folded = header[0] == '>'
    val chomp = if (header.contains('-')) '-' else if (header.contains('+')) '+' else '\u0000'
    val explicitMatch = Pattern.compile("[1-9]").matcher(header)
    var indent = if (explicitMatch.find()) parentIndent + explicitMatch.group().toInt() else -1
    val out = ArrayList<String>()
    while (r.i < r.lines.size) {
      val line = r.lines[r.i]
      if (JsHelpers.jsTrim(line).isEmpty()) {
        out.add("")
        r.i++
        continue
      }
      val k = line.length - JsHelpers.jsTrimStart(line).length
      if (indent == -1) {
        if (k <= parentIndent) break
        indent = k
      }
      if (k < indent) break
      out.add(JsHelpers.slice(line, indent))
      r.i++
    }
    var trailing = 0
    while (out.isNotEmpty() && out.last() == "") {
      out.removeAt(out.size - 1)
      trailing++
    }
    val text: String
    if (folded) {
      val sb = StringBuilder()
      for (i in out.indices) {
        val cur = out[i]
        if (i > 0) {
          val prev = out[i - 1]
          if (cur == "") sb.append('\n')
          else if (prev != "") {
            val prevBlank = prev.startsWith(' ') || prev.startsWith('\t')
            val curBlank = cur.startsWith(' ') || cur.startsWith('\t')
            sb.append(if (prevBlank || curBlank) '\n' else ' ')
          }
        }
        sb.append(cur)
      }
      text = sb.toString()
    } else {
      text = out.joinToString("\n")
    }
    if (out.isEmpty()) return if (chomp == '+') "\n".repeat(trailing) else ""
    if (chomp == '-') return text
    if (chomp == '+') return text + "\n".repeat(trailing + 1)
    return text + "\n"
  }

  private fun inlineValue(r: Reader, rest: String, indent: Int): Any? {
    val first = rest.firstOrNull()
    if (first == '|' || first == '>') {
      if (RE_BLOCK_HEADER.matcher(rest).matches()) return blockScalar(r, rest, indent)
    }
    if (first == '{' || first == '[' || first == '"' || first == '\'') {
      val start = r.i
      var text = rest
      var taken = 0
      var batch = 1
      while (true) {
        try {
          val (value, end) = flow(text, 0, "")
          var used = 0
          var k = text.indexOf('\n')
          while (k != -1 && k < end) {
            used++
            k = text.indexOf('\n', k + 1)
          }
          val lineEnd = text.indexOf('\n', end)
          val after = text.substring(end, if (lineEnd == -1) text.length else lineEnd)
          if (JsHelpers.jsTrim(stripComment(after)).isNotEmpty()) {
            throw IllegalArgumentException("YAML: unexpected content after a value")
          }
          r.i = start + used
          return value
        } catch (err: Incomplete) {
          if (start + taken >= r.lines.size) throw IllegalArgumentException(err.message)
          val toIdx = (start + taken + batch).coerceAtMost(r.lines.size)
          val more = r.lines.subList(start + taken, toIdx)
          text += "\n" + more.joinToString("\n")
          taken += more.size
          batch *= 2
        }
      }
    }
    var text = JsHelpers.jsTrim(stripComment(rest))
    while (r.i < r.lines.size) {
      val line = r.lines[r.i]
      if (JsHelpers.jsTrim(line).isEmpty()) {
        var j = r.i
        while (j < r.lines.size && JsHelpers.jsTrim(r.lines[j]).isEmpty()) j++
        if (j >= r.lines.size || r.lines[j].length - JsHelpers.jsTrimStart(r.lines[j]).length <= indent) break
        text += "\n".repeat(j - r.i)
        r.i = j
        continue
      }
      if (line.length - JsHelpers.jsTrimStart(line).length <= indent) break
      val more = JsHelpers.jsTrim(stripComment(line))
      text += (if (text.endsWith('\n')) "" else " ") + more
      r.i++
    }
    return scalar(text)
  }

  private fun block(r: Reader, minIndent: Int, depth: Int = 0): Any? {
    if (depth > MAX_DEPTH) throw IllegalArgumentException("YAML: nesting is too deep")
    r.skipBlank()
    if (r.i >= r.lines.size) return null
    val indent = r.indent()
    if (indent < minIndent) return null
    val line = r.lines[r.i].substring(indent)

    if (line == "-" || line.startsWith("- ")) {
      val out = ArrayList<Any?>()
      while (r.i < r.lines.size) {
        r.skipBlank()
        if (r.i >= r.lines.size || r.indent() != indent) break
        val cur = r.lines[r.i].substring(indent)
        if (cur != "-" && !cur.startsWith("- ")) break
        val rest = cur.substring(1)
        val trimmedStart = JsHelpers.jsTrimStart(rest)
        val pad = rest.length - trimmedStart.length + 1
        val body = JsHelpers.jsTrim(stripComment(rest))
        if (body.isEmpty()) {
          r.i++
          out.add(block(r, indent + 1, depth + 1))
        } else if (splitKey(body) != null) {
          r.lines[r.i] = " ".repeat(indent + pad) + trimmedStart
          out.add(block(r, indent + pad, depth + 1))
        } else {
          r.i++
          out.add(inlineValue(r, JsHelpers.jsTrim(rest), indent))
        }
      }
      return out
    }

    if (splitKey(line) == null) {
      r.i++
      return inlineValue(r, JsHelpers.jsTrim(line), indent - 1)
    }

    val out = LinkedHashMap<String, Any?>()
    while (r.i < r.lines.size) {
      r.skipBlank()
      if (r.i >= r.lines.size) break
      val k = r.indent()
      if (k < indent) break
      if (k > indent) throw IllegalArgumentException("YAML: bad indentation of a mapping entry")
      val cur = r.lines[r.i].substring(indent)
      val km = splitKey(cur) ?: throw IllegalArgumentException("YAML: can not read a block mapping entry")
      val key = yamlString(flow(km.first, 0, "").first)
      val rest = cur.substring(km.second)
      r.i++
      if (JsHelpers.jsTrim(stripComment(rest)).isEmpty()) {
        r.skipBlank()
        if (r.i < r.lines.size) {
          val next = r.indent()
          val nextLine = r.lines[r.i].substring(next)
          val seq = nextLine == "-" || nextLine.startsWith("- ")
          out[key] = if (next > indent || (seq && next == indent)) {
            block(r, if (seq) indent else indent + 1, depth + 1)
          } else {
            null
          }
        } else {
          out[key] = null
        }
      } else {
        out[key] = inlineValue(r, JsHelpers.jsTrim(rest), indent)
      }
    }
    return out
  }

  fun parseYaml(src: String): Any? {
    val trimmed = JsHelpers.jsTrim(src)
    if (trimmed.isNotEmpty() && (trimmed[0] == '{' || trimmed[0] == '[')) {
      val (value, end) = flow(trimmed, 0, "")
      if (skip(trimmed, end, false) == trimmed.length) return value
    }
    val r = Reader(src)
    val value = block(r, 0)
    r.skipBlank()
    if (r.i < r.lines.size && JsHelpers.jsTrim(r.lines[r.i]) != "...") {
      throw IllegalArgumentException("YAML: end of the stream or a document separator is expected")
    }
    return value
  }
}
