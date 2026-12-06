package io.pele.diagrams.usecase

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.text.Entities
import io.pele.util.Chars.isDigit
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsonParser

internal data class OrderedJson(
  val value: Map<String, Any?>,
  val propertyOrder: Map<String, List<String>>,
)

internal object UsecaseJson {
  private class WalkError(val offset: Int) : RuntimeException("Invalid JSON token")

  private data class Frame(
    val isObject: Boolean,
    val pointer: String,
    val keys: MutableList<String> = mutableListOf(),
    val ranges: HashMap<String, Pair<Int, Int>> = HashMap(),
    var key: String = "",
    var from: Int = 0,
    var index: Int = 0,
  )

  private const val STATE_VALUE = 0
  private const val STATE_KEY = 1
  private const val STATE_AFTER = 2

  private val RE_HEX4 = Regex("^[\\dA-Fa-f]{4}$")
  private val RE_AT_INT = Regex("\\bat (\\d+)\\b")

  private fun propertyOrder(text: String): Map<String, List<String>> {
    val order = HashMap<String, List<String>>()
    val created = ArrayList<String>()
    val stack = ArrayList<Frame>()
    val n = text.length
    var at = 0
    var pointer = ""
    var state = STATE_VALUE

    fun skip() {
      while (at < n) {
        val c = charCodeAt(text, at)
        if (c != 32 && c != 9 && c != 10 && c != 13) return
        at++
      }
    }

    fun readString(decode: Boolean): String {
      at++
      val value = StringBuilder()
      while (at < n) {
        val start = at
        val ch = text[at++]
        if (ch == '"') return value.toString()
        if (ch.code < 0x20) throw WalkError(start)
        if (ch != '\\') {
          if (decode) value.append(ch)
          continue
        }
        val escapeAt = at
        if (at >= n) throw WalkError(escapeAt)
        val escape = text[at++]
        val decoded: String = when (escape) {
          '"', '\\', '/' -> escape.toString()
          'b' -> "\b"
          'f' -> "\u000c"
          'n' -> "\n"
          'r' -> "\r"
          't' -> "\t"
          'u' -> {
            if (at + 4 > n) throw WalkError(at)
            val unit = text.substring(at, at + 4)
            if (!RE_HEX4.matches(unit)) throw WalkError(at)
            at += 4
            unit.toInt(16).toChar().toString()
          }
          else -> throw WalkError(escapeAt)
        }
        if (decode) value.append(decoded)
      }
      throw WalkError(at)
    }

    fun literal(word: String) {
      for (k in word.indices) {
        if (at + k >= n || text[at + k] != word[k]) throw WalkError(at + k)
      }
      at += word.length
    }

    fun number() {
      if (charCodeAt(text, at) == 45) at++
      if (charCodeAt(text, at) == 48) {
        at++
      } else if (isDigit(charCodeAt(text, at))) {
        while (isDigit(charCodeAt(text, at))) at++
      } else {
        throw WalkError(at)
      }
      if (charCodeAt(text, at) == 46) {
        at++
        if (!isDigit(charCodeAt(text, at))) throw WalkError(at)
        while (isDigit(charCodeAt(text, at))) at++
      }
      val exp = charCodeAt(text, at)
      if (exp != -1 && (exp or 32) == 101) {
        at++
        val sign = charCodeAt(text, at)
        if (sign == 43 || sign == 45) at++
        if (!isDigit(charCodeAt(text, at))) throw WalkError(at)
        while (isDigit(charCodeAt(text, at))) at++
      }
    }

    skip()
    while (true) {
      when (state) {
        STATE_VALUE -> {
          skip()
          val c = charCodeAt(text, at)
          state = STATE_AFTER
          when {
            c == 123 -> {
              at++
              val keys = ArrayList<String>()
              order[pointer] = keys
              created.add(pointer)
              skip()
              if (charCodeAt(text, at) == 125) {
                at++
              } else {
                stack.add(Frame(isObject = true, pointer = pointer, keys = keys))
                state = STATE_KEY
              }
            }
            c == 91 -> {
              at++
              skip()
              if (charCodeAt(text, at) == 93) {
                at++
              } else {
                stack.add(Frame(isObject = false, pointer = pointer))
                pointer += "/0"
                state = STATE_VALUE
              }
            }
            c == 34 -> readString(false)
            c == 116 -> literal("true")
            c == 102 -> literal("false")
            c == 110 -> literal("null")
            c == 45 || isDigit(c) -> number()
            else -> throw WalkError(at)
          }
        }
        STATE_KEY -> {
          val frame = stack.last()
          if (charCodeAt(text, at) != 34) throw WalkError(at)
          val key = readString(true)
          val range = frame.ranges[key]
          if (range == null) {
            frame.keys.add(key)
          } else {
            for (k in range.first until range.second) order.remove(created[k])
          }
          frame.key = key
          frame.from = created.size
          skip()
          if (charCodeAt(text, at) != 58) throw WalkError(at)
          at++
          pointer = "${frame.pointer}/${key.replace("~", "~0").replace("/", "~1")}"
          state = STATE_VALUE
        }
        else -> {
          val frame = stack.lastOrNull() ?: break
          if (frame.isObject) {
            frame.ranges[frame.key] = Pair(frame.from, created.size)
          } else {
            frame.index++
          }
          skip()
          val c = charCodeAt(text, at)
          if (c == if (frame.isObject) 125 else 93) {
            at++
            stack.removeAt(stack.size - 1)
          } else if (c != 44) {
            throw WalkError(at)
          } else {
            at++
            skip()
            pointer = "${frame.pointer}/${frame.index}"
            state = if (frame.isObject) STATE_KEY else STATE_VALUE
          }
        }
      }
    }
    skip()
    if (at != n) throw WalkError(at)
    return order
  }

  private fun locationAt(text: String, offset: Int, startLine: Int, startCol: Int): Pair<Int, Int> {
    var line = startLine
    var column = startCol
    val end = minOf(maxOf(offset, 0), text.length)
    for (i in 0 until end) {
      val c = charCodeAt(text, i)
      if (c == 13) {
        line++
        column = 1
      } else if (c == 10) {
        if (i == 0 || charCodeAt(text, i - 1) != 13) {
          line++
          column = 1
        }
      } else {
        column++
      }
    }
    return Pair(line, column)
  }

  private fun jsonError(message: String, line: Int, column: Int): PeleError =
    PeleError("$message (line $line, column $column)", PeleErrorCode.SYNTAX, PeleErrorInfo(type = "usecase", line = line, column = column))

  fun parseOrderedJson(text: String, origin: () -> Pair<Int, Int>): OrderedJson {
    val parsed: Any? = try {
      JsonParser.parse(text)
    } catch (error: IllegalArgumentException) {
      val shown = Entities.writtenCodes(text)
      var msg = error.message ?: "Invalid JSON"
      if (shown != text) {
        try {
          JsonParser.parse(shown)
        } catch (again: IllegalArgumentException) {
          if (again.message != null) msg = again.message!!
        }
      }
      val (line, column) = origin()
      var offset = -1
      try {
        propertyOrder(shown)
      } catch (walk: WalkError) {
        offset = walk.offset
      }
      if (offset < 0) {
        val m = RE_AT_INT.find(msg)
        offset = m?.groupValues?.get(1)?.toIntOrNull() ?: shown.length
      }
      val loc = locationAt(shown, offset, line, column)
      throw jsonError("Invalid JSON: $msg", loc.first, loc.second)
    }
    @Suppress("UNCHECKED_CAST")
    val obj = parsed as? Map<String, Any?> ?: run {
      val (line, column) = origin()
      throw jsonError("JSON value must have an object root", line, column)
    }
    return OrderedJson(obj, propertyOrder(text))
  }
}
