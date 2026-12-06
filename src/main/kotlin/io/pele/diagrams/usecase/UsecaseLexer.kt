package io.pele.diagrams.usecase

import io.pele.diagrams.usecase.UsecaseTokens as T
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.written
import io.pele.util.Chars.isBlank
import io.pele.util.Chars.isDigit
import io.pele.util.Chars.isHex
import io.pele.util.Chars.isLetter
import io.pele.util.JsHelpers.charCodeAt

internal class UsecaseTokenStream(
  val types: IntArray,
  val starts: IntArray,
  val ends: IntArray,
)

internal object UsecaseLexer {
  private const val WORD = 1
  private const val PUNCTUATION = 2

  private val CLASS = IntArray(128).apply {
    for (c in 48..57) this[c] = WORD
    for (c in 65..90) {
      this[c] = WORD
      this[c + 32] = WORD
    }
    this[95] = WORD
    for (ch in "!#$&*+/=?^|~") this[ch.code] = PUNCTUATION
  }

  private val KEYWORD_LENGTH = intArrayOf(0, 12, 5, 14, 3, 9, 2, 2, 2, 2, 2, 4, 3, 4, 8, 5, 5, 7, 6, 4, 5)

  private fun isWord(c: Int): Boolean = c in 0..127 && (CLASS[c] and WORD) != 0

  private fun startsWithNoCase(src: String, at: Int, word: String): Boolean {
    if (at + word.length > src.length) return false
    for (k in word.indices) {
      if ((charCodeAt(src, at + k) or 32) != word[k].code) return false
    }
    return true
  }

  private fun keywordAt(src: String, at: Int, c: Int): Int = when (c) {
    97 -> if (src.startsWith("actor", at)) T.ACTOR else 0
    115 -> when {
      src.startsWith("systemBoundary", at) -> T.SYSTEM_BOUNDARY
      src.startsWith("style", at) -> T.STYLE
      else -> 0
    }
    101 -> when {
      src.startsWith("end", at) -> T.END
      startsWithNoCase(src, at, "extend") -> T.EXTEND
      else -> 0
    }
    69 -> if (startsWithNoCase(src, at, "extend")) T.EXTEND else 0
    100 -> if (src.startsWith("direction", at)) T.DIRECTION else 0
    84 -> when {
      src.startsWith("TD", at) -> T.TD
      src.startsWith("TB", at) -> T.TB
      else -> 0
    }
    66 -> if (src.startsWith("BT", at)) T.BT else 0
    76 -> if (src.startsWith("LR", at)) T.LR else 0
    82 -> if (src.startsWith("RL", at)) T.RL else 0
    110 -> if (src.startsWith("note", at)) T.NOTE else 0
    102 -> when {
      src.startsWith("for", at) -> T.FOR
      src.startsWith("false", at) -> T.FALSE
      else -> 0
    }
    106 -> if (src.startsWith("json", at)) T.JSON else 0
    99 -> when {
      src.startsWith("classDef", at) -> T.CLASS_DEF
      src.startsWith("class", at) -> T.CLASS
      else -> 0
    }
    105, 73 -> if (startsWithNoCase(src, at, "include")) T.INCLUDE else 0
    116 -> if (src.startsWith("true", at)) T.TRUE else 0
    117 -> if (src.startsWith("usecase-beta", at)) T.USECASE else 0
    else -> 0
  }

  fun lineColumn(srcInput: String, offsetInput: Int): Pair<Int, Int> {
    val (src, offset) = written(srcInput, offsetInput)
    var line = 1
    var lineStart = 0
    var i = 0
    while (i < offset) {
      val c = charCodeAt(src, i)
      if (c != 10 && c != 13) {
        i++
        continue
      }
      if (c == 13 && i + 1 < offset && charCodeAt(src, i + 1) == 10) i++
      line++
      lineStart = i + 1
      i++
    }
    return Pair(line, offset - lineStart + 1)
  }

  fun locationText(src: String, start: Int, end: Int): String {
    val (line, column) = lineColumn(src, start)
    val from = written(src, start).second
    val to = written(src, end).second
    return "line $line, column $column [$from,$to)"
  }

  private fun stringEnd(src: String, at: Int, quote: Int): Int {
    for (k in at + 1 until src.length) {
      val c = charCodeAt(src, k)
      if (c == quote) return k + 1
      if (c == 10 || c == 13) return -1
    }
    return -1
  }

  private fun startsToken(src: String, at: Int): Boolean {
    val c = charCodeAt(src, at)
    if (c != 34 && c != 39) return true
    return (c == 34 && charCodeAt(src, at + 1) == 96) || stringEnd(src, at, c) != -1
  }

  private fun lexError(src: String, offset: Int, length: Int): PeleError {
    val (line, column) = lineColumn(src, offset)
    val from = written(src, offset).second
    val to = written(src, offset + length).second
    val ch = if (offset < src.length) src[offset].toString() else ""
    return PeleError(
      "Error lexing usecase diagram: unexpected character: ->$ch<- at offset: $from, skipped ${to - from} characters. at line $line, column $column [$from,$to)",
      PeleErrorCode.SYNTAX,
      PeleErrorInfo(type = "usecase", line = line, column = column),
    )
  }

  fun tokenize(src: String): UsecaseTokenStream {
    val types = ArrayList<Int>()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    val n = src.length
    var i = 0
    var lineStart = true
    var noBrace = false

    while (i < n) {
      val c = charCodeAt(src, i)
      if (c == 32 || c == 9) {
        i++
        continue
      }
      var type = 0
      var end = i + 1
      var fresh = false

      if (c in 0..127 && (CLASS[c] and WORD) != 0) {
        if (c == 97 && lineStart && src.startsWith("acc", i)) {
          val descr = src.startsWith("Descr", i + 3)
          if (descr || src.startsWith("Title", i + 3)) {
            var j = i + 8
            while (isBlank(charCodeAt(src, j))) j++
            val next = charCodeAt(src, j)
            if (next == 58) {
              type = if (descr) T.ACC_DESCR_LINE else T.ACC_TITLE_LINE
              end = j + 1
              while (end < n && charCodeAt(src, end) != 10 && charCodeAt(src, end) != 13) end++
            } else if (next == 123 && descr && !noBrace) {
              val close = src.indexOf('}', j + 1)
              if (close == -1) {
                noBrace = true
              } else {
                type = T.ACC_DESCR_BLOCK
                end = close + 1
              }
            }
          }
        } else if (c == 106 && src.startsWith("json", i) && isBlank(charCodeAt(src, i + 4))) {
          var j = i + 5
          while (isBlank(charCodeAt(src, j))) j++
          val id = j
          while (isWord(charCodeAt(src, j))) j++
          if (j > id) {
            while (isBlank(charCodeAt(src, j))) j++
            if (charCodeAt(src, j) == 64) {
              j++
              while (isBlank(charCodeAt(src, j))) j++
              if (charCodeAt(src, j) == 123) {
                types.add(T.JSON_DECLARATION_START)
                starts.add(i)
                ends.add(j)
                var depth = 0
                var quoted = false
                var escaped = false
                var k = j
                while (k < n) {
                  val ch = charCodeAt(src, k)
                  if (quoted) {
                    if (escaped) escaped = false
                    else if (ch == 92) escaped = true
                    else if (ch == 34) quoted = false
                  } else if (ch == 34) {
                    quoted = true
                  } else if (ch == 123) {
                    depth++
                  } else if (ch == 125 && --depth == 0) {
                    break
                  }
                  k++
                }
                types.add(if (k < n) T.JSON_OBJECT_LITERAL else T.UNCLOSED_JSON_OBJECT_LITERAL)
                starts.add(j)
                i = if (k < n) k + 1 else n
                ends.add(i)
                lineStart = false
                continue
              }
            }
          }
        }
        if (type == 0) {
          while (end < n && isWord(charCodeAt(src, end))) end++
          val keyword = keywordAt(src, i, c)
          if (keyword != 0) {
            if (keyword == T.USECASE || end - i == KEYWORD_LENGTH[keyword]) {
              type = keyword
              end = i + KEYWORD_LENGTH[keyword]
            } else {
              type = T.IDENTIFIER
            }
          } else if ((c == 111 || c == 120) && charCodeAt(src, i + 1) == 45 && charCodeAt(src, i + 2) == 45) {
            type = if (c == 111) T.BACKWARD_CIRCLE else T.BACKWARD_CROSS
            end = i + 3
          } else if (isDigit(c)) {
            var digits = i + 1
            while (isDigit(charCodeAt(src, digits))) digits++
            if (charCodeAt(src, digits) == 46 && isDigit(charCodeAt(src, digits + 1))) {
              type = T.NUMBER
              end = digits + 2
              while (isDigit(charCodeAt(src, end))) end++
              while (isLetter(charCodeAt(src, end))) end++
            } else {
              type = T.IDENTIFIER
            }
          } else {
            type = T.IDENTIFIER
            while (charCodeAt(src, end) == 45 && isWord(charCodeAt(src, end + 1))) {
              type = T.CSS_IDENTIFIER
              end += 2
              while (isWord(charCodeAt(src, end))) end++
            }
          }
        }
      } else if (c == 10) {
        type = T.NEWLINE
        fresh = true
      } else if (c == 13) {
        type = T.NEWLINE
        fresh = true
        if (charCodeAt(src, end) == 10) end++
      } else if (c == 34 || c == 39) {
        if (c == 34 && charCodeAt(src, i + 1) == 96) {
          val close = src.indexOf("`\"", i + 2)
          type = if (close == -1) T.UNCLOSED_MARKDOWN_STRING else T.MARKDOWN_STRING
          end = if (close == -1) n else close + 2
        } else {
          type = T.PLAIN_STRING
          end = stringEnd(src, i, c)
          if (end == -1) {
            var resume = i + 1
            while (resume < n && !startsToken(src, resume)) resume++
            throw lexError(src, i, resume - i)
          }
        }
      } else if (c == 37) {
        if (lineStart && charCodeAt(src, end) == 37) {
          type = T.COMMENT
          while (end < n && charCodeAt(src, end) != 10 && charCodeAt(src, end) != 13) end++
        } else {
          type = T.PERCENT
        }
      } else if (c == 45) {
        if (charCodeAt(src, end) != 45) {
          type = T.DASH
        } else {
          while (charCodeAt(src, end) == 45) end++
          val next = charCodeAt(src, end)
          val two = end - i == 2
          when {
            two && next == 124 && charCodeAt(src, end + 1) == 62 -> {
              type = T.GENERALIZATION
              end += 2
            }
            next == 62 -> {
              type = T.FORWARD_SOLID
              end++
            }
            two && (next == 111 || next == 120) -> {
              type = if (next == 111) T.FORWARD_CIRCLE else T.FORWARD_CROSS
              end++
            }
            else -> type = T.MARKERLESS_SOLID
          }
        }
      } else if (c == 46) {
        val next = charCodeAt(src, end)
        when {
          next == 46 && charCodeAt(src, end + 1) == 62 -> {
            type = T.DEPENDENCY_ARROW
            end += 2
          }
          isDigit(next) -> {
            type = T.NUMBER
            while (isDigit(charCodeAt(src, end))) end++
            while (isLetter(charCodeAt(src, end))) end++
          }
          else -> type = T.DOT
        }
      } else if (c == 60) {
        if (charCodeAt(src, end) == 60) {
          types.add(T.STEREOTYPE_START)
          starts.add(i)
          ends.add(i + 2)
          lineStart = false
          i += 2
          if (i >= n) break
          if (charCodeAt(src, i) == 62 && charCodeAt(src, i + 1) == 62) {
            type = T.STEREOTYPE_END
            end = i + 2
          } else {
            var close = i
            var found = false
            while (close < n) {
              val ch = charCodeAt(src, close)
              if (ch == 10 || ch == 13) break
              if (ch == 62 && charCodeAt(src, close + 1) == 62) {
                found = true
                break
              }
              close++
            }
            if (found && src.substring(i, close).trim().isNotEmpty()) {
              types.add(T.STEREOTYPE_TEXT)
              starts.add(i)
              ends.add(close)
              type = T.STEREOTYPE_END
              i = close
              end = close + 2
            } else {
              while (close < n && charCodeAt(src, close) != 10 && charCodeAt(src, close) != 13) close++
              if (close == i) {
                while (close < n && (charCodeAt(src, close) == 10 || charCodeAt(src, close) == 13)) close++
                throw lexError(src, i, close - i)
              }
              type = T.UNCLOSED_STEREOTYPE_TEXT
              end = close
            }
          }
        } else if (charCodeAt(src, end) == 45 && charCodeAt(src, end + 1) == 45) {
          type = T.BACKWARD_SOLID
          end += 2
          while (charCodeAt(src, end) == 45) end++
        } else {
          type = T.LABEL_PUNCTUATION
        }
      } else if (c == 58) {
        if (charCodeAt(src, end) == 58 && charCodeAt(src, end + 1) == 58) {
          type = T.CLASS_SEPARATOR
          end += 2
        } else {
          type = T.COLON
        }
      } else if (c == 64) {
        if (charCodeAt(src, end) == 123) {
          type = T.METADATA_START
          end++
        } else {
          type = T.AT
        }
      } else if (c == 123) {
        type = T.LBRACE
      } else if (c == 125) {
        type = T.RBRACE
      } else if (c == 91) {
        type = T.LBRACKET
      } else if (c == 93) {
        type = T.RBRACKET
      } else if (c == 40) {
        type = T.LPAREN
      } else if (c == 41) {
        type = T.RPAREN
      } else if (c == 44) {
        type = T.COMMA
      } else if (c == 35) {
        while (isHex(charCodeAt(src, end))) end++
        type = if (end > i + 1) T.HASH_COLOR else T.CSS_PUNCTUATION
      } else if (c == 92) {
        if (charCodeAt(src, end) == 44) {
          type = T.CSS_ESCAPED_COMMA
          end++
        } else {
          type = T.LABEL_PUNCTUATION
        }
      } else if (c in 33..126) {
        type = if ((CLASS[c] and PUNCTUATION) != 0) T.CSS_PUNCTUATION else T.LABEL_PUNCTUATION
      } else {
        type = T.LABEL_SYMBOL
        while (end < n) {
          val ch = charCodeAt(src, end)
          if ((ch in 32..126) || ch == 9 || ch == 10 || ch == 13) break
          end++
        }
      }

      types.add(type)
      starts.add(i)
      ends.add(end)
      i = end
      lineStart = fresh
    }

    repeat(3) {
      types.add(T.EOF)
      starts.add(n)
      ends.add(n)
    }
    return UsecaseTokenStream(types.toIntArray(), starts.toIntArray(), ends.toIntArray())
  }
}
