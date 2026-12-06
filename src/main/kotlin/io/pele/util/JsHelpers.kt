package io.pele.util

import java.math.BigDecimal
import java.util.regex.Matcher
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.floor

internal object JsHelpers {
  fun charCodeAt(s: String, index: Int): Int {
    return if (index in 0 until s.length) s[index].code else -1
  }

  fun slice(s: String, start: Int, end: Int = s.length): String {
    val len = s.length
    val from = if (start < 0) (len + start).coerceAtLeast(0) else start.coerceAtMost(len)
    val to = if (end < 0) (len + end).coerceAtLeast(0) else end.coerceAtMost(len)
    return if (from >= to) "" else s.substring(from, to)
  }

  fun substring(s: String, start: Int, end: Int = s.length): String {
    val len = s.length
    val a = start.coerceIn(0, len)
    val b = end.coerceIn(0, len)
    return if (a <= b) s.substring(a, b) else s.substring(b, a)
  }

  /** JavaScript `Math.round(x)`: rounds half toward +Infinity. */
  fun jsRound(x: Double): Double {
    if (x.isNaN() || x.isInfinite()) return x
    return floor(x + 0.5)
  }

  /** JavaScript `Math.round(x)` as Long for finite values within Long range. */
  fun jsRoundLong(x: Double): Long = floor(x + 0.5).toLong()

  /** Formats a Double matching ECMAScript `Number.prototype.toString()` / `String(n)`. */
  fun jsNumberString(value: Double): String {
    if (value.isNaN()) return "NaN"
    if (value == Double.POSITIVE_INFINITY) return "Infinity"
    if (value == Double.NEGATIVE_INFINITY) return "-Infinity"
    if (value == 0.0) return "0"
    val neg = value < 0.0
    val bd = BigDecimal(abs(value).toString()).stripTrailingZeros()
    val digits = bd.unscaledValue().toString()
    val k = digits.length
    val n = k - bd.scale()
    val body = when {
      k <= n && n <= 21 -> digits + "0".repeat(n - k)
      n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
      n in -5..0 -> "0." + "0".repeat(-n) + digits
      else -> {
        val exp = n - 1
        val sign = if (exp > 0) "+" else "-"
        val mantissa = if (k == 1) digits else "${digits[0]}.${digits.substring(1)}"
        "${mantissa}e$sign${abs(exp)}"
      }
    }
    return if (neg) "-$body" else body
  }

  private val RE_PARSE_FLOAT =
    Pattern.compile("^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?")

  /** JavaScript `parseFloat(s)`. */
  fun jsParseFloat(s: String): Double {
    val trimmed = s.trimStart()
    if (trimmed.isEmpty()) return Double.NaN
    if (trimmed.startsWith("Infinity") || trimmed.startsWith("+Infinity")) return Double.POSITIVE_INFINITY
    if (trimmed.startsWith("-Infinity")) return Double.NEGATIVE_INFINITY
    val m = RE_PARSE_FLOAT.matcher(trimmed)
    if (!m.find()) return Double.NaN
    return m.group().toDoubleOrNull() ?: Double.NaN
  }

  /** JavaScript `Number(s)`. */
  fun jsNumber(s: String): Double {
    val t = s.trim()
    if (t.isEmpty()) return 0.0
    if (t == "Infinity" || t == "+Infinity") return Double.POSITIVE_INFINITY
    if (t == "-Infinity") return Double.NEGATIVE_INFINITY
    if (t.startsWith("0x", ignoreCase = true)) {
      return t.substring(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
    }
    if (t.startsWith("0o", ignoreCase = true)) {
      return t.substring(2).toLongOrNull(8)?.toDouble() ?: Double.NaN
    }
    if (t.startsWith("0b", ignoreCase = true)) {
      return t.substring(2).toLongOrNull(2)?.toDouble() ?: Double.NaN
    }
    return t.toDoubleOrNull() ?: Double.NaN
  }

  /** JavaScript `parseInt(s, radix)`. */
  fun jsParseInt(s: String, radix: Int = 10): Double {
    val t = s.trimStart()
    if (t.isEmpty()) return Double.NaN
    var i = 0
    var neg = false
    if (t[0] == '-') {
      neg = true
      i++
    } else if (t[0] == '+') {
      i++
    }
    var r = radix
    if (r == 0) {
      if (i + 1 < t.length && t[i] == '0' && (t[i + 1] == 'x' || t[i + 1] == 'X')) {
        r = 16
        i += 2
      } else {
        r = 10
      }
    } else if (r == 16 && i + 1 < t.length && t[i] == '0' && (t[i + 1] == 'x' || t[i + 1] == 'X')) {
      i += 2
    }
    if (r < 2 || r > 36) return Double.NaN
    var end = i
    while (end < t.length) {
      val d = Character.digit(t[end], r)
      if (d < 0) break
      end++
    }
    if (end == i) return Double.NaN
    val digits = t.substring(i, end)
    val parsed = digits.toBigIntegerOrNull(r) ?: return Double.NaN
    val v = parsed.toDouble()
    return if (neg) -v else v
  }

  /** Sticky match at exact index [at] matching JS `/.../y` semantics. Returns end index or -1. */
  fun matchStickyEnd(pattern: Pattern, src: String, at: Int): Int {
    if (at < 0 || at > src.length) return -1
    val m = pattern.matcher(src)
    m.useTransparentBounds(true)
    m.useAnchoringBounds(false)
    m.region(at, src.length)
    return if (m.lookingAt()) m.end() else -1
  }

  /** Sticky match at exact index [at], returning Matcher positioned at match or null. */
  fun matchSticky(pattern: Pattern, src: String, at: Int): Matcher? {
    if (at < 0 || at > src.length) return null
    val m = pattern.matcher(src)
    m.useTransparentBounds(true)
    m.useAnchoringBounds(false)
    m.region(at, src.length)
    return if (m.lookingAt()) m else null
  }

  /** JS `String.prototype.trim()` matches all Unicode `\s` plus `\ufeff`. */
  fun jsTrim(s: String): String {
    var start = 0
    var end = s.length
    while (start < end && Chars.isSpace(s[start].code)) start++
    while (end > start && Chars.isSpace(s[end - 1].code)) end--
    return if (start == 0 && end == s.length) s else s.substring(start, end)
  }

  fun jsTrimStart(s: String): String {
    var start = 0
    val end = s.length
    while (start < end && Chars.isSpace(s[start].code)) start++
    return if (start == 0) s else s.substring(start, end)
  }

  fun jsTrimEnd(s: String): String {
    var end = s.length
    while (end > 0 && Chars.isSpace(s[end - 1].code)) end--
    return if (end == s.length) s else s.substring(0, end)
  }
}
