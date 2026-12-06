package io.pele.diagrams.mindmap

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.IconSvg
import io.pele.diagrams.common.Outline
import io.pele.diagrams.common.OutlineDb
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.Shapes
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.svg.TitleSvg
import io.pele.text.Icons
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.IconResolver
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal class MindmapNode(
  val id: Int,
  val nodeId: String,
  val level: Int,
  val descr: String,
  val nodeType: Int,
  val children: MutableList<MindmapNode> = ArrayList(),
  val isRoot: Boolean,
  var section: Int? = null,
  var className: String? = null,
  var icon: String? = null,
)

internal class MindmapDb : OutlineDb, DiagramModel {
  override val type: DiagramType = DiagramType.MINDMAP
  var title: String? = null
  val nodes: MutableList<MindmapNode> = ArrayList()
  private var baseLevel = 0
  private val open = ArrayList<MindmapNode>()

  override fun getType(start: String, end: String): Int = Outline.getType(start, end)

  override fun addNode(level: Int, id: String, descr: String, type: Int, shapeData: String?) {
    val isRoot = nodes.isEmpty()
    if (isRoot) baseLevel = level
    val relLevel = level - baseLevel
    var depth = open.size
    while (depth > 0 && open[depth - 1].level >= relLevel) depth--
    val parent = if (depth > 0) open[depth - 1] else null
    if (parent == null && !isRoot) {
      throw PeleError(
        "There can be only one root. No parent could be found for (\"$descr\")",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "mindmap"),
      )
    }
    val node = MindmapNode(
      id = nodes.size,
      nodeId = id,
      level = relLevel,
      descr = descr,
      nodeType = type,
      isRoot = isRoot,
    )
    if (parent != null) {
      node.section = if (parent.isRoot) parent.children.size % 11 else parent.section
      parent.children.add(node)
    }
    while (open.size > depth) open.removeAt(open.size - 1)
    open.add(node)
    nodes.add(node)
  }

  override fun decorateNode(icon: String?, className: String?) {
    val node = nodes.lastOrNull() ?: return
    if (!icon.isNullOrEmpty()) node.icon = icon
    if (!className.isNullOrEmpty()) node.className = className
  }
}

internal object MindmapDiagram : Diagram<MindmapDb> {
  override val type: DiagramType = DiagramType.MINDMAP
  override val math: Boolean = true

  private val SHAPES = arrayOf("", "rounded", "rect", "circle", "cloud", "bang", "hex")
  private const val ROOT_SHAPE = "stadium"
  private const val GAP_X = 36.0
  private const val GAP_Y = 8.0
  private const val GROUP_GAP = 18.0
  private const val BRANCH_GAP_X = 52.0
  private const val BRANCH_GAP_Y = 28.0
  private const val TEXT_PAD = 6.0
  private const val PILL_PAD = 12.0
  private const val TINT = 0.22
  private const val ICON_GAP = 6.0
  private const val INDENT = 28.0
  private const val STEM = 12.0
  private const val BEND = 8.0
  private const val ROW_GAP = 10.0

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): MindmapDb {
    val db = MindmapDb()
    db.title = title
    Outline.parseOutline(source, db, false)
    return db
  }

  private fun leftLabel(label: Label, left: Double, cy: Double, icons: IconResolver?): String {
    if (label.lines.size < 2) return labelSvg(label, left + label.width / 2.0, cy, " class=\"pele-label\"", icons)
    val out = StringBuilder()
    val top = cy - label.height / 2.0
    for (k in label.lines.indices) {
      out.append(
        labelSvg(
          LabelLayout.labelLine(label, k),
          left + label.widths[k] / 2.0,
          top + LabelLayout.lineMiddle(label, k),
          " class=\"pele-label\"",
          icons,
        ),
      )
    }
    return out.toString()
  }

  override fun render(model: MindmapDb, config: Config, options: RenderOptions): Rendered {
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, down) }
  }

  private fun draw(model: MindmapDb, config: Config, options: RenderOptions, down: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val maxNodeWidth = (config["mindmap"] as? Map<*, *>)?.get("maxNodeWidth")
    val wrap = if (maxNodeWidth is Number && maxNodeWidth.toDouble() > 0.0) min(maxNodeWidth.toDouble(), 2000.0) else 200.0
    val glyph = size * 1.25
    val nodes = model.nodes
    val n = nodes.size
    val parent = IntArray(n)
    val depth = IntArray(n)
    for (i in 0 until n) {
      for (child in nodes[i].children) {
        parent[child.id] = i
        depth[child.id] = depth[i] + 1
      }
    }
    val room = if (down && options.maxWidth != null && options.maxWidth > 0.0) {
      options.maxWidth - 2.0 * pad
    } else {
      Double.POSITIVE_INFINITY
    }
    val labels = Array(n) { LabelLayout.EMPTY }
    val shapes = Array(n) { "" }
    val w = DoubleArray(n)
    val h = DoubleArray(n)
    val dy = DoubleArray(n)
    val anchor = DoubleArray(n)
    val drawn = BooleanArray(n)

    for (i in 0 until n) {
      val node = nodes[i]
      drawn[i] = node.icon != null && Icons.iconMarkup(node.icon!!).isNotEmpty()
      val fit = min(wrap, max(72.0, room - depth[i] * INDENT - 2.0 * TEXT_PAD - (if (drawn[i]) glyph + ICON_GAP else 0.0)))
      val label = LabelLayout.layoutLabel(node.descr, true, measurer, size, fit)
      labels[i] = label
      val tw = label.width + (if (drawn[i]) glyph + (if (label.width > 0.0) ICON_GAP else 0.0) else 0.0)
      val th = max(label.height, JsHelpers.jsRound(size * 1.5))
      var shape = if (node.nodeType in SHAPES.indices) SHAPES[node.nodeType] else ""
      if (shape.isEmpty() && i == 0) shape = ROOT_SHAPE
      if (down && i == 0 && shape != "rect" && shape != "rounded") shape = ROOT_SHAPE
      shapes[i] = shape
      if (shape.isEmpty()) {
        val pill = node.children.isNotEmpty()
        w[i] = tw + 2.0 * (if (pill) PILL_PAD else TEXT_PAD)
        h[i] = th + (if (pill) 6.0 else 0.0)
        anchor[i] = h[i] / 2.0
      } else {
        val s = Shapes.shapeSize(shape, tw, th)
        w[i] = s.w
        h[i] = s.h
        dy[i] = s.dy
        anchor[i] = s.h / 2.0
      }
    }

    val extent = DoubleArray(n)
    val rel = DoubleArray(n)
    val own = DoubleArray(n)
    val kids = DoubleArray(n)
    var stacked = 0.0

    fun stack(list: List<MindmapNode>, from: Int, to: Int, gap: Double): Double {
      var y = 0.0
      var last = 0.0
      for (k in from until to) {
        val c = list[k].id
        rel[c] = y
        val grouped = list[k].children.isNotEmpty() || (k + 1 < to && list[k + 1].children.isNotEmpty())
        last = if (grouped) max(gap, GROUP_GAP) else gap
        y += extent[c] + last
      }
      stacked = y - last
      val a = list[from].id
      val b = list[to - 1].id
      return (rel[a] + own[a] + anchor[a] + rel[b] + own[b] + anchor[b]) / 2.0
    }

    for (i in n - 1 downTo 1) {
      val children = nodes[i].children
      if (children.isEmpty()) {
        extent[i] = h[i]
        continue
      }
      val top = stack(children, 0, children.size, GAP_Y) - anchor[i]
      val low = min(0.0, top)
      extent[i] = max(stacked, top + h[i]) - low
      own[i] = top - low
      kids[i] = -low
    }

    val x = DoubleArray(n)
    val y = DoubleArray(n)
    val band = DoubleArray(n)
    val side = IntArray(n)
    val trunk = DoubleArray(n)

    if (down) {
      var row = 0.0
      for (i in 0 until n) {
        if (i > 0 && parent[i] == 0) row += ROW_GAP
        x[i] = depth[i] * INDENT + w[i] / 2.0
        y[i] = row
        row += h[i] + ROW_GAP
      }
    } else if (n > 0) {
      val branches = nodes[0].children
      val count = branches.size
      var total = 0.0
      for (branch in branches) total += extent[branch.id]
      var split = count
      var best = Double.POSITIVE_INFINITY
      var right = 0.0
      for (k in 1 until count) {
        right += extent[branches[k - 1].id]
        val diff = abs(2.0 * right - total + (2 * k - count) * BRANCH_GAP_Y)
        if (diff < best) {
          best = diff
          split = k
        }
      }
      var from = 0
      var to = split
      var dir = 1
      while (from < count) {
        val middle = stack(branches, from, to, BRANCH_GAP_Y)
        for (k in from until to) {
          val c = branches[k].id
          band[c] = rel[c] - middle
          side[c] = dir
        }
        from = to
        to = count
        dir = -1
      }
      y[0] = -h[0] / 2.0
      for (i in 0 until n) {
        if (i > 0) y[i] = band[i] + own[i]
        for (child in nodes[i].children) {
          val c = child.id
          if (i > 0) {
            side[c] = side[i]
            band[c] = band[i] + kids[i] + rel[c]
          }
          x[c] = x[i] + side[c] * (w[i] / 2.0 + (if (i > 0) GAP_X else BRANCH_GAP_X) + w[c] / 2.0)
        }
      }
    }

    var minX = 0.0
    var maxX = 0.0
    var minY = 0.0
    var maxY = 0.0
    val out = StringBuilder()
    val edges = StringBuilder()
    val body = StringBuilder()
    var color = ""

    fun flush(section: Int?) {
      if (body.isEmpty()) return
      out
        .append("<g class=\"pele-branch pele-section-${section ?: 0}\">")
        .append("<g class=\"pele-edges\" fill=\"none\" stroke=\"$color\" stroke-width=\"1.5\">$edges</g>")
        .append(body)
        .append("</g>")
      edges.setLength(0)
      body.setLength(0)
    }

    for (k in 1..n) {
      val i = k % n
      val node = nodes[i]
      val shape = shapes[i]
      val label = labels[i]
      val cx = x[i]
      val top = y[i]
      minX = min(minX, cx - w[i] / 2.0)
      maxX = max(maxX, cx + w[i] / 2.0)
      minY = min(minY, top)
      maxY = max(maxY, top + h[i])
      if (i == 0 || parent[i] == 0) flush(nodes[k - 1].section)
      if (i > 0 && down) {
        if (parent[i] == 0) color = Theme.seriesColor(node.section ?: 0)
        val p = parent[i]
        val stem = if (p == 0) min(max(STEM, h[0] / 2.0), INDENT - BEND) else STEM
        val x1 = x[p] - w[p] / 2.0 + min(stem, w[p] / 2.0)
        val y1 = if (trunk[p] != 0.0) trunk[p] else y[p] + h[p]
        val left = cx - w[i] / 2.0
        val x2 = left + (if (shape.isNotEmpty()) Shapes.shapeInset(shape, w[i], h[i], 3) else 0.0)
        val y2 = top + anchor[i]
        val bend = max(0.0, min(BEND, min(x2 - x1, y2 - y1)))
        trunk[p] = y2 - bend
        edges.append("<path class=\"pele-edge\" d=\"M${num(x1)},${num(y1)}V${num(y2 - bend)}Q${num(x1)},${num(y2)} ${num(x1 + bend)},${num(y2)}H${num(x2)}\"/>")
      } else if (i > 0) {
        if (parent[i] == 0) color = Theme.seriesColor(node.section ?: 0)
        val p = parent[i]
        val dir = side[i]
        val from = if (dir > 0) 1 else 3
        val x1 = x[p] + dir * (w[p] / 2.0 - (if (shapes[p].isNotEmpty()) Shapes.shapeInset(shapes[p], w[p], h[p], from) else 0.0))
        val y1 = y[p] + anchor[p]
        val near = cx - (dir * w[i]) / 2.0
        val x2 = near + (if (shape.isNotEmpty()) dir * Shapes.shapeInset(shape, w[i], h[i], 4 - from) else 0.0)
        val y2 = top + anchor[i]
        val mid = num((x1 + x2) / 2.0)
        edges.append("<path class=\"pele-edge\" d=\"M${num(x1)},${num(y1)}C$mid,${num(y1)} $mid,${num(y2)} ${num(x2)},${num(y2)}\"/>")
      }

      val pill = shape.isEmpty() && node.children.isNotEmpty()
      val tint = " fill=\"$color\" fill-opacity=\"$TINT\" stroke=\"$color\""
      val inner = StringBuilder()
      if (shape.isNotEmpty()) {
        inner.append(
          if (i > 0) Shapes.drawShape(shape, w[i], h[i], tint, " stroke=\"$color\"")
          else Shapes.drawShape(shape, w[i], h[i], " fill=\"var(--_s)\" stroke=\"var(--_b)\"", " stroke=\"var(--_b)\""),
        )
      } else if (pill) {
        inner.append("<rect x=\"${num(-w[i] / 2.0)}\" y=\"${num(-h[i] / 2.0)}\" width=\"${num(w[i])}\" height=\"${num(h[i])}\" rx=\"${num(h[i] / 2.0)}\"$tint/>")
      }
      var shift = 0.0
      if (node.icon != null && drawn[i]) {
        shift = (glyph + (if (label.width > 0.0) ICON_GAP else 0.0)) / 2.0
        inner.append(IconSvg.iconSvg(node.icon!!, -shift - label.width / 2.0, dy[i] - glyph / 2.0, glyph, icons))
      }
      val shapeClass = shape.ifEmpty { if (pill) "branch" else "text" }
      val rootClass = if (i > 0) "" else " pele-root"
      val group =
        "<g class=\"pele-node pele-shape-$shapeClass$rootClass${Theme.classNames(node.className ?: "")}\" data-id=\"${escText(node.nodeId)}\" transform=\"translate(${num(cx)},${num(top + h[i] / 2.0)})\">" +
          inner +
          (if (down && shape.isEmpty()) leftLabel(label, shift - label.width / 2.0, dy[i], icons)
          else labelSvg(label, shift, dy[i], " class=\"pele-label\"", icons)) +
          "</g>"
      if (i > 0) body.append(group) else out.append(group)
    }

    val title = TitleSvg.titleLabel(model.title, measurer, size, FitWidth.titleRoom(options))
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0
    val width = max(maxX - minX, title.width)
    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${num(pad - minX + (width - maxX + minX) / 2.0)},${num(pad + titleHeight - minY)})\">$out</g>"
    val svg = Root.svgDocument(
      type = "mindmap",
      width = totalWidth,
      height = totalHeight,
      fontSize = size,
      options = options,
      acc = Accessible(),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = totalHeight, links = mutableListOf())
  }
}
