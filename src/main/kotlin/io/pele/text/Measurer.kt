package io.pele.text

object TextStyle {
  const val BOLD = 1
  const val ITALIC = 2
  const val MONO = 4
  const val SUB = 8
  const val SUP = 16
  const val UNDERLINE = 32
}

fun interface TextMeasurer {
  fun width(text: String, size: Double, style: Int): Double
}

object PeleMetricsMeasurer : TextMeasurer {
  private const val SMALLER = 1.2

  private val regular: IntArray by lazy { unpack(Metrics.REGULAR) }
  private val bold: IntArray by lazy { unpack(Metrics.BOLD) }

  private fun unpack(packed: String): IntArray {
    val out = IntArray(95)
    for (i in 0 until 95) {
      out[i] = packed.substring(i * 2, i * 2 + 2).toInt(36)
    }
    return out
  }

  private fun isWide(c: Int): Boolean {
    return (c in 0x1100..0x115f) ||
      (c in 0x2e80..0xa4cf) ||
      (c in 0xac00..0xd7a3) ||
      (c in 0xf900..0xfaff) ||
      (c in 0xfe30..0xfe4f) ||
      (c in 0xff00..0xff60) ||
      (c in 0xffe0..0xffe6) ||
      (c in 0xd800..0xdbff)
  }

  private fun isZeroWidth(c: Int): Boolean {
    return c == 0xad ||
      (c in 0x300..0x36f) ||
      (c in 0x200b..0x200f) ||
      (c in 0xdc00..0xdfff) ||
      (c in 0xfe00..0xfe0f) ||
      c == 0xfeff
  }

  override fun width(text: String, size: Double, style: Int): Double {
    val mono = (style and TextStyle.MONO) != 0
    val eff = if ((style and (TextStyle.SUB or TextStyle.SUP)) != 0) size / SMALLER else size
    val table = if ((style and TextStyle.BOLD) != 0) bold else regular
    var units = 0L
    for (i in text.indices) {
      val c = text[i].code
      if (c < 32) continue
      if (c < 127) {
        units += if (mono) 600 else table[c - 32]
      } else if (isZeroWidth(c)) {
        continue
      } else if (isWide(c)) {
        units += if (mono) 1200 else 1000
      } else {
        units += if (mono) 600 else 580
      }
    }
    return (units * eff) / 1000.0
  }
}
