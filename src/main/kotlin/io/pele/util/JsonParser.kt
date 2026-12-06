package io.pele.util

import java.util.regex.Pattern

internal object JsonParser {
  fun parse(src: String): Any? {
    val p = Parser(src)
    val v = p.readValue()
    p.skipWs()
    if (p.pos != src.length) throw IllegalArgumentException("Unexpected trailing JSON content at ${p.pos}")
    return v
  }

  private class Parser(private val s: String) {
    var pos = 0

    fun skipWs() {
      while (pos < s.length) {
        val c = s[pos]
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
      }
    }

    fun readValue(): Any? {
      skipWs()
      if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
      return when (val c = s[pos]) {
        '{' -> readObject()
        '[' -> readArray()
        '"' -> readString()
        't' -> expect("true", true)
        'f' -> expect("false", false)
        'n' -> expect("null", null)
        '-', in '0'..'9' -> readNumber()
        else -> throw IllegalArgumentException("Unexpected JSON char '$c' at $pos")
      }
    }

    private fun <T> expect(lit: String, value: T): T {
      if (!s.startsWith(lit, pos)) throw IllegalArgumentException("Expected '$lit' at $pos")
      pos += lit.length
      return value
    }

    private fun readObject(): Map<String, Any?> {
      pos++ // '{'
      skipWs()
      val out = LinkedHashMap<String, Any?>()
      if (pos < s.length && s[pos] == '}') {
        pos++
        return out
      }
      while (true) {
        skipWs()
        if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected string key at $pos")
        val key = readString()
        skipWs()
        if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
        pos++
        val value = readValue()
        out[key] = value
        skipWs()
        if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON object")
        when (s[pos]) {
          ',' -> pos++
          '}' -> {
            pos++
            return out
          }
          else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
        }
      }
    }

    private fun readArray(): List<Any?> {
      pos++ // '['
      skipWs()
      val out = ArrayList<Any?>()
      if (pos < s.length && s[pos] == ']') {
        pos++
        return out
      }
      while (true) {
        out.add(readValue())
        skipWs()
        if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON array")
        when (s[pos]) {
          ',' -> pos++
          ']' -> {
            pos++
            return out
          }
          else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
        }
      }
    }

    private fun readString(): String {
      pos++ // '"'
      val sb = StringBuilder()
      while (pos < s.length) {
        val c = s[pos++]
        if (c == '"') return sb.toString()
        if (c < ' ') throw IllegalArgumentException("Unescaped control char in JSON string")
        if (c == '\\') {
          if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
          when (val e = s[pos++]) {
            '"' -> sb.append('"')
            '\\' -> sb.append('\\')
            '/' -> sb.append('/')
            'b' -> sb.append('\b')
            'f' -> sb.append('\u000c')
            'n' -> sb.append('\n')
            'r' -> sb.append('\r')
            't' -> sb.append('\t')
            'u' -> {
              if (pos + 4 > s.length) throw IllegalArgumentException("Invalid unicode escape")
              val hex = s.substring(pos, pos + 4)
              val code = hex.toIntOrNull(16) ?: throw IllegalArgumentException("Invalid unicode escape")
              sb.append(code.toChar())
              pos += 4
            }
            else -> throw IllegalArgumentException("Invalid escape '\\$e'")
          }
        } else {
          sb.append(c)
        }
      }
      throw IllegalArgumentException("Unterminated JSON string")
    }

    private val RE_NUM = Pattern.compile("-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")

    private fun readNumber(): Double {
      val m = RE_NUM.matcher(s)
      m.region(pos, s.length)
      if (!m.lookingAt()) throw IllegalArgumentException("Invalid JSON number at $pos")
      pos = m.end()
      return m.group().toDouble()
    }
  }
}
