package io.pele.util

/** Tests on UTF-16 code units, matching Pele's `src/util/chars.ts`. Negative values represent EOF. */
internal object Chars {
  /** Whitespace as JS `\s` sees it. */
  fun isSpace(c: Int): Boolean {
    if (c < 0) return false
    if (c < 128) return c == 32 || (c in 9..13)
    return c == 0xa0 ||
      c == 0x1680 ||
      (c in 0x2000..0x200a) ||
      c == 0x2028 ||
      c == 0x2029 ||
      c == 0x202f ||
      c == 0x205f ||
      c == 0x3000 ||
      c == 0xfeff
  }

  fun isBlank(c: Int): Boolean = c == 32 || c == 9

  /** A line terminator: what `.` does not match in JS. */
  fun isLineEnd(c: Int): Boolean = c == 10 || c == 13 || c == 0x2028 || c == 0x2029

  fun isDigit(c: Int): Boolean = c in 48..57

  fun isLetter(c: Int): Boolean = (c in 65..90) || (c in 97..122)

  fun isHex(c: Int): Boolean = (c in 48..57) || (c in 65..70) || (c in 97..102)

  /** A character of `\w`. */
  fun isWord(c: Int): Boolean =
    (c in 48..57) || (c in 65..90) || (c in 97..122) || c == 95
}
