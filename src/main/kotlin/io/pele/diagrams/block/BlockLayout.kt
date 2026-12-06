package io.pele.diagrams.block

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.SvgBuilder.num
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal open class BlockCell(
  open val children: MutableList<BlockCell> = ArrayList(),
  var columns: Int = -1,
  var span: Int = 1,
  var space: Boolean = false,
  var head: Double = 0.0,
  var nw: Double = 0.0,
  var nh: Double = 0.0,
  var col: Int = 0,
  var row: Int = 0,
  var cols: Int = 0,
  var heights: DoubleArray = NO_HEIGHTS,
  var rowGaps: MutableList<Double> = NO_GAPS,
  var colGaps: MutableList<Double> = NO_GAPS,
  var x: Double = 0.0,
  var y: Double = 0.0,
  var w: Double = 0.0,
  var h: Double = 0.0,
) {
  companion object {
    val NO_HEIGHTS = DoubleArray(0)
    val NO_GAPS: MutableList<Double> = ArrayList(0)
  }
}

internal data class BlockSize(val width: Double, val height: Double)

internal object BlockArrows {
  const val RIGHT = 1
  const val LEFT = 2
  const val UP = 4
  const val DOWN = 8

  const val OVERHANG = 7.0
  private const val MAX_DEPTH = 20.0
  private const val NUB = 12.0

  data class ArrowSize(val w: Double, val h: Double, val dx: Double, val dy: Double)

  fun arrowMask(directions: List<String>?): Int {
    var mask = 0
    if (directions != null) {
      for (direction in directions) {
        when (direction.trim()) {
          "right" -> mask = mask or RIGHT
          "left" -> mask = mask or LEFT
          "up" -> mask = mask or UP
          "down" -> mask = mask or DOWN
          "x" -> mask = mask or RIGHT or LEFT
          "y" -> mask = mask or UP or DOWN
        }
      }
    }
    return mask
  }

  private fun bit(mask: Int, flag: Int): Int = if ((mask and flag) != 0) 1 else 0

  fun arrowAxis(mask: Int): String {
    if (mask != 0 && (mask and (UP or DOWN)) == 0) return "x"
    if (mask != 0 && (mask and (RIGHT or LEFT)) == 0) return "y"
    return ""
  }

  fun arrowSize(mask: Int, tw: Double, th: Double): ArrowSize {
    val axis = arrowAxis(mask)
    val across = (bit(mask, LEFT) - bit(mask, RIGHT)).toDouble()
    val along = (bit(mask, UP) - bit(mask, DOWN)).toDouble()
    if (axis == "x") {
      val h = max(th + 8.0, 14.0) + 2.0 * OVERHANG
      val depth = min(h / 2.0, MAX_DEPTH)
      val count = if (mask == (RIGHT or LEFT)) 2.0 else 1.0
      return ArrowSize(max(tw + 12.0, 16.0) + depth * count, h, (across * depth) / 2.0, 0.0)
    }
    if (axis == "y") {
      val w = max(tw + 16.0, 14.0) + 2.0 * OVERHANG
      val depth = min(w / 2.0, MAX_DEPTH)
      val count = if (mask == (UP or DOWN)) 2.0 else 1.0
      return ArrowSize(w, max(th + 8.0, 16.0) + depth * count, 0.0, (along * depth) / 2.0)
    }
    return ArrowSize(
      w = max(tw + 16.0, 24.0) + NUB * (bit(mask, LEFT) + bit(mask, RIGHT)),
      h = max(th + 8.0, 24.0) + NUB * (bit(mask, UP) + bit(mask, DOWN)),
      dx = (across * NUB) / 2.0,
      dy = (along * NUB) / 2.0,
    )
  }

  fun drawArrow(mask: Int, w: Double, h: Double, attrs: String): String {
    val axis = arrowAxis(mask)
    val x = w / 2.0
    val y = h / 2.0
    val p = ArrayList<Double>(28)
    when (axis) {
      "x" -> {
        val depth = min(y, MAX_DEPTH)
        val s = y - OVERHANG
        val x0 = if ((mask and LEFT) != 0) -x + depth else -x
        val x1 = if ((mask and RIGHT) != 0) x - depth else x
        p.add(x0); p.add(-s); p.add(x1); p.add(-s)
        if ((mask and RIGHT) != 0) {
          p.add(x1); p.add(-y); p.add(x); p.add(0.0); p.add(x1); p.add(y)
        }
        p.add(x1); p.add(s); p.add(x0); p.add(s)
        if ((mask and LEFT) != 0) {
          p.add(x0); p.add(y); p.add(-x); p.add(0.0); p.add(x0); p.add(-y)
        }
      }
      "y" -> {
        val depth = min(x, MAX_DEPTH)
        val s = x - OVERHANG
        val y0 = if ((mask and UP) != 0) -y + depth else -y
        val y1 = if ((mask and DOWN) != 0) y - depth else y
        p.add(s); p.add(y0); p.add(s); p.add(y1)
        if ((mask and DOWN) != 0) {
          p.add(x); p.add(y1); p.add(0.0); p.add(y); p.add(-x); p.add(y1)
        }
        p.add(-s); p.add(y1); p.add(-s); p.add(y0)
        if ((mask and UP) != 0) {
          p.add(-x); p.add(y0); p.add(0.0); p.add(-y); p.add(x); p.add(y0)
        }
      }
      else -> {
        val x0 = if ((mask and LEFT) != 0) -x + NUB else -x
        val x1 = if ((mask and RIGHT) != 0) x - NUB else x
        val y0 = if ((mask and UP) != 0) -y + NUB else -y
        val y1 = if ((mask and DOWN) != 0) y - NUB else y
        val cx = (x0 + x1) / 2.0
        val cy = (y0 + y1) / 2.0
        val kx = min(10.0, (x1 - x0) / 2.0)
        val ky = min(10.0, (y1 - y0) / 2.0)
        p.add(x0); p.add(y0)
        if ((mask and UP) != 0) {
          p.add(cx - kx); p.add(y0); p.add(cx); p.add(-y); p.add(cx + kx); p.add(y0)
        }
        p.add(x1); p.add(y0)
        if ((mask and RIGHT) != 0) {
          p.add(x1); p.add(cy - ky); p.add(x); p.add(cy); p.add(x1); p.add(cy + ky)
        }
        p.add(x1); p.add(y1)
        if ((mask and DOWN) != 0) {
          p.add(cx + kx); p.add(y1); p.add(cx); p.add(y); p.add(cx - kx); p.add(y1)
        }
        p.add(x0); p.add(y1)
        if ((mask and LEFT) != 0) {
          p.add(x0); p.add(cy + ky); p.add(-x); p.add(cy); p.add(x0); p.add(cy - ky)
        }
      }
    }
    val points = StringBuilder()
    var i = 0
    while (i < p.size) {
      if (i > 0) points.append(' ')
      points.append(num(p[i])).append(',').append(num(p[i + 1]))
      i += 2
    }
    return "<polygon points=\"$points\" stroke-linejoin=\"round\"$attrs/>"
  }
}

internal object BlockGridLayout {
  private const val MAX_SPAN = 1000

  fun calculateBlockPosition(columns: Int, position: Int): Pair<Int, Int> {
    if (columns == 0) {
      throw PeleError("Columns must be an integer !== 0.", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "block"))
    }
    if (position < 0) {
      throw PeleError("Position must be a non-negative integer.$position", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "block"))
    }
    if (columns < 0) return Pair(position, 0)
    return Pair(position % columns, floor(position.toDouble() / columns.toDouble()).toInt())
  }

  private fun total(gaps: List<Double>): Double {
    var sum = 0.0
    for (gap in gaps) sum += gap
    return sum
  }

  private fun measure(box: BlockCell, gap: Double, inset: Double) {
    val columns = box.columns
    val heightsList = ArrayList<Double>()
    var position = 0
    var cols = 0
    var cw = 0.0
    var tallest = 0.0
    for (child in box.children) {
      val (px, py) = calculateBlockPosition(columns, position)
      var span = if (child.span >= 1) min(child.span, MAX_SPAN) else 1
      if (columns > 0 && span > columns - px) span = columns - px
      child.span = span
      child.col = px
      child.row = py
      position += span
      if (px + span > cols) cols = px + span
      if (py == heightsList.size) heightsList.add(0.0)
      if (child.children.isEmpty()) {
        heightsList[py] = -1.0
      } else if (heightsList[py] >= 0.0 && child.nh > heightsList[py]) {
        heightsList[py] = child.nh
      }
      if (child.space) continue
      val width = (child.nw - gap * (span - 1)) / span
      if (width > cw) cw = width
      if (child.nh > tallest) tallest = child.nh
    }
    var height = (heightsList.size - 1) * gap + total(box.rowGaps)
    val heights = DoubleArray(heightsList.size)
    for (row in heightsList.indices) {
      val hVal = if (heightsList[row] < 0.0) tallest else heightsList[row]
      heights[row] = hVal
      height += hVal
    }
    box.cols = cols
    box.heights = heights
    box.nw = max(box.nw, cols * cw + (cols - 1) * gap + total(box.colGaps) + 2.0 * inset)
    box.nh = height + 2.0 * inset + box.head
  }

  private fun arrange(box: BlockCell, gap: Double, inset: Double) {
    val cols = box.cols
    val heights = box.heights
    val rowGaps = box.rowGaps
    val colGaps = box.colGaps
    val rows = heights.size
    val cw = (box.w - 2.0 * inset - (cols - 1) * gap - total(colGaps)) / cols
    val room = box.h - 2.0 * inset - box.head - (rows - 1) * gap - total(rowGaps)
    val offsets = if (colGaps.isNotEmpty()) {
      DoubleArray(cols).also { arr ->
        var sum = 0.0
        for (col in 0 until cols) {
          arr[col] = sum
          sum += colGaps.getOrElse(col) { 0.0 }
        }
      }
    } else {
      DoubleArray(0)
    }
    var needed = 0.0
    for (height in heights) needed += height
    val scale = if (needed > 0.0) room / needed else 0.0
    val share = if (needed > 0.0) 0.0 else room / rows
    val left = box.x - box.w / 2.0 + inset
    var top = box.y - box.h / 2.0 + inset + box.head
    var row = 0
    for (child in box.children) {
      while (row < child.row) {
        top += heights[row] * scale + share + gap + rowGaps.getOrElse(row) { 0.0 }
        row++
      }
      val before = offsets.getOrElse(child.col) { 0.0 }
      val after = offsets.getOrElse(child.col + child.span - 1) { 0.0 }
      child.w = cw * child.span + gap * (child.span - 1) + after - before
      child.h = heights[row] * scale + share
      child.x = left + child.col * (cw + gap) + before + child.w / 2.0
      child.y = top + child.h / 2.0
    }
  }

  fun layout(root: BlockCell, gap: Double): BlockSize {
    val order = ArrayList<BlockCell>()
    order.add(root)
    var i = 0
    while (i < order.size) {
      for (child in order[i].children) order.add(child)
      i++
    }
    for (idx in order.size - 1 downTo 0) {
      val box = order[idx]
      if (box.children.isNotEmpty()) measure(box, gap, if (idx == 0) 0.0 else gap)
    }
    root.w = root.nw
    root.h = root.nh
    root.x = root.w / 2.0
    root.y = root.h / 2.0
    for (idx in order.indices) {
      val box = order[idx]
      if (box.children.isNotEmpty()) arrange(box, gap, if (idx == 0) 0.0 else gap)
    }
    return BlockSize(root.w, root.h)
  }
}
