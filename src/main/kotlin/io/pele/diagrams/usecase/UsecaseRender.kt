package io.pele.diagrams.usecase

import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.usecase.UsecaseGraphBuilder.buildUsecaseGraph
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.ClusterSvg.markCrossings
import io.pele.svg.Crossings
import io.pele.svg.Edges.casing
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeInk
import io.pele.svg.Edges.edgeLabelSvg
import io.pele.svg.Edges.fillUnder
import io.pele.svg.Edges.hollowOn
import io.pele.svg.Edges.marker
import io.pele.svg.Edges.markerTrim
import io.pele.svg.Edges.routePath
import io.pele.svg.EdgePath
import io.pele.svg.FillRegion
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.Root.svgDocument
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.Theme.setsFill
import io.pele.svg.ResolvedStyle
import io.pele.svg.TitleSvg.titleLabel
import io.pele.text.Label
import io.pele.text.LabelLayout.labelLine
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.LabelLayout.lineMiddle
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.IconResolver
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers.jsRound
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal object UsecaseRender {
  private const val NODE_SEP = 32.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 72.0
  private const val GROUP_PAD = 20.0
  private const val LOOP = 26.0
  private const val FIGURE_W = 40.0
  private const val FIGURE_H = 60.0
  private const val FIGURE_GAP = 6.0
  private const val TAB_PAD = 6.0
  private const val CELL_PAD = 10.0
  private const val ROW_PAD = 8.0
  private const val FOLD = 9.0
  private const val EXTENSION = 12.0
  private const val PORT_GAP = 14.0
  private const val SHAPE_ATTRS = " fill=\"var(--_s)\" stroke=\"var(--_b)\""

  private enum class Kind {
    Actor,
    Ellipse,
    Box,
    Json,
    Boundary,
  }

  private class View(
    val node: UsecaseGraphNode,
    var kind: Kind,
    val style: ResolvedStyle,
    var label: Label,
    val stereotype: Label,
    var w: Double = 0.0,
    var h: Double = 0.0,
    val rows: MutableList<Pair<Label, Label>> = mutableListOf(),
    var keyW: Double = 0.0,
    var headH: Double = 0.0,
    var loops: Int = 0,
  )

  private class End(
    val route: MutableList<Double>,
    val at: Int,
    val toward: Double,
  )

  private val RE_LITERAL = Regex("[&<>\\\\]")
  private val RE_DEFAULT_NODE = Regex("^default\\s?")
  private val RE_DEFAULT_EDGE = Regex("^default relationship relationship-\\S+\\s?")

  private fun numberOption(config: Config, key: String, fallback: Double): Double {
    val section = config["usecase"] as? Map<*, *> ?: return fallback
    val value = section[key] as? Number ?: return fallback
    val d = value.toDouble()
    return if (!d.isNaN() && d > 0.0) min(d, 2000.0) else fallback
  }

  private fun literal(text: String): String =
    RE_LITERAL.replace(text) { m -> "&#${m.value[0].code};" }

  private fun text(
    raw: String?,
    markdown: Boolean,
    measurer: TextMeasurer,
    size: Double,
    wrap: Double,
    base: Int = 0,
  ): Label {
    val input = if (!raw.isNullOrEmpty() && !markdown) literal(raw) else raw
    return layoutLabel(input, markdown, measurer, size, wrap, base)
  }

  private fun anchor(view: View, c: CNode, side: Int, along: Double): Pair<Double, Double> {
    val sign = if (side == 1 || side == 2) 1.0 else -1.0
    val upright = side == 1 || side == 3
    var reach = (if (upright) view.w else view.h) / 2.0
    var middle = 0.0
    if (view.kind == Kind.Actor) {
      if (upright) {
        reach = FIGURE_W / 2.0 + 3.0
        middle = (FIGURE_H - view.h) / 2.0
      } else {
        reach += 2.0
      }
    } else if (view.kind == Kind.Ellipse) {
      val span = (if (upright) view.h else view.w) / 2.0
      val ratio = along / span
      reach *= sqrt(max(1.0 - ratio * ratio, 0.0))
    }
    return if (upright) {
      Pair(c.x + sign * reach, c.y + middle + along)
    } else {
      Pair(c.x + along, c.y + sign * reach)
    }
  }

  private fun sideLength(view: View, side: Int): Double {
    val upright = side == 1 || side == 3
    if (view.kind == Kind.Actor) return if (upright) FIGURE_H * 0.5 else FIGURE_W * 0.6
    val length = if (upright) view.h else view.w
    return if (view.kind == Kind.Ellipse) length * 0.6 else length - 16.0
  }

  private fun attachEnds(cedges: List<CEdge>, cnodes: List<CNode>, views: List<View>) {
    val sides = LinkedHashMap<Int, MutableList<End>>()
    fun add(index: Int, route: MutableList<Double>, at: Int, next: Int) {
      val c = cnodes[index]
      if (c.isGroup) return
      val dx = route[at] - c.x
      val dy = route[at + 1] - c.y
      val side = when {
        abs(abs(dy) - c.h / 2.0) < 0.5 -> if (dy < 0.0) 0 else 2
        abs(abs(dx) - c.w / 2.0) < 0.5 -> if (dx < 0.0) 3 else 1
        else -> return
      }
      val key = index * 4 + side
      val end = End(route, at, route[next + (if ((side and 1) != 0) 1 else 0)])
      val list = sides[key]
      if (list != null) list.add(end) else sides[key] = mutableListOf(end)
    }
    for (e in cedges) {
      val last = e.route.size - 3
      if (e.src == e.dst || last < 3) continue
      add(e.src, e.route, 0, 3)
      add(e.dst, e.route, last, last - 3)
    }
    for ((key, ends) in sides) {
      val index = key ushr 2
      val side = key and 3
      val view = views[index]
      val step = if (ends.size > 1) min(PORT_GAP, sideLength(view, side) / (ends.size - 1)) else 0.0
      ends.sortWith(compareBy { it.toward })
      for (i in ends.indices) {
        val (x, y) = anchor(view, cnodes[index], side, (i - (ends.size - 1) / 2.0) * step)
        ends[i].route[ends[i].at] = x
        ends[i].route[ends[i].at + 1] = y
      }
    }
  }

  private fun extensionMarker(x: Double, y: Double, dx: Double, dy: Double, color: String): String {
    val bx = x - dx * EXTENSION
    val by = y - dy * EXTENSION
    val half = EXTENSION * 0.5
    return "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L${num(bx - dy * half)},${num(by + dx * half)}L${num(bx + dy * half)},${num(by - dx * half)}Z\" fill=\"var(--_bg)\" stroke=\"$color\" stroke-linejoin=\"round\"/>"
  }

  private fun trim(type: String): Double = if (type == "extension") EXTENSION else markerTrim(type)

  private fun mark(
    type: String,
    x: Double,
    y: Double,
    dx: Double,
    dy: Double,
    color: String,
    stroke: String = "none",
  ): String = if (type == "extension") extensionMarker(x, y, dx, dy, color) else marker(type, x, y, dx, dy, color, stroke)

  private fun figure(view: View, icons: IconResolver?): String {
    val node = view.node
    val shape = view.style.shape
    val line = " fill=\"none\" stroke=\"var(--_b)\"${view.style.line}"
    var head = -21.0
    var radius = 9.0
    var out = when (node.actorType) {
      "hollow" -> {
        radius = 8.0
        "<circle cy=\"-21\" r=\"8\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"$shape/>" +
          "<path d=\"M-20,-9H20V0H5.5L20,15.5L12,25.5L0,12L-12,25.5L-20,15.5L-5.5,0H-20Z\" fill=\"var(--_bg)\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"$shape/>"
      }
      "awesome" ->
        "<path d=\"M0,-30A11,11 0 1 1 0,-8A11,11 0 1 1 0,-30ZM-20,25C-20,9 -12,-3 0,-3C12,-3 20,9 20,25C20,28 18,30 15,30H-15C-18,30 -20,28 -20,25Z\" fill=\"var(--_b)\"$shape/>"
      "icon" -> {
        head = -14.0
        radius = 12.0
        "<rect x=\"-22\" y=\"-26\" width=\"44\" height=\"44\"${rounded(SHAPE_ATTRS + shape)}/>" +
          "<svg class=\"pele-icon\" data-icon=\"${escText(node.icon ?: "")}\" x=\"-14\" y=\"-18\" width=\"28\" height=\"28\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">${
            icons?.resolve(node.icon ?: "") ?: ""
          }</svg>"
      }
      else ->
        "<circle cy=\"-21\" r=\"9\"$SHAPE_ATTRS$shape/><path d=\"M0,-12V10M-14,-3H14M0,10L-12,30M0,10L12,30\"$line/>"
    }
    if (node.business) {
      out += "<path class=\"pele-business\" d=\"M${num(0.12 * radius)},${num(head + 0.99 * radius)}L${num(0.92 * radius)},${num(head - 0.39 * radius)}\"$line/>"
    }
    return out
  }

  fun renderUsecase(model: UsecaseModel, config: Config, options: RenderOptions): Rendered {
    if (!FitWidth.runsAcross(model.direction)) return draw(model, config, options, turned = false)
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, turned = down) }
  }

  private fun draw(model: UsecaseModel, config: Config, options: RenderOptions, turned: Boolean): Rendered {
    val graph = buildUsecaseGraph(model)
    val size = options.fontSize ?: 16.0
    val small = jsRound(size * 0.875)
    val tiny = jsRound(size * 0.8125)
    val smallStr = num(small)
    val tinyStr = num(tiny)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val rootDir = if (turned) direction("TB") else direction(model.direction)
    val sideways = rootDir.name == "LR" || rootDir.name == "RL"

    val index = HashMap<String, Int>()
    val views = ArrayList<View>(graph.nodes.size)
    val cnodes = ArrayList<CNode>(graph.nodes.size)
    graph.nodes.forEachIndexed { i, node -> index[node.id] = i }

    for (node in graph.nodes) {
      val decls = if (node.cssStyles.isNotEmpty()) node.cssCompiledStyles + node.cssStyles else node.cssCompiledStyles
      val style = resolveStyle(decls)
      val base = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val fontSize = style.fontSize ?: size
      val markdown = node.labelType == "markdown"
      val stereotype = text(node.stereotype?.let { "«$it»" }, false, measurer, tiny, 200.0, base)
      val view = View(node, Kind.Box, style, stereotype, stereotype)
      val c: CNode
      if (node.isGroup) {
        view.kind = Kind.Boundary
        view.label = text(node.label, markdown, measurer, fontSize, 4000.0, base)
        val titleH = view.label.height
        c = cnode(0.0, 0.0)
        c.isGroup = true
        c.padX = GROUP_PAD
        c.padBottom = GROUP_PAD
        c.padTop = when {
          node.boundaryType == "package" -> titleH + 2.0 * TAB_PAD + 16.0
          titleH > 0.0 -> titleH + 16.0
          else -> GROUP_PAD
        }
        c.minW = view.label.width + 2.0 * GROUP_PAD
      } else {
        if (node.jsonRows != null) {
          view.kind = Kind.Json
          view.label = text(node.label, false, measurer, fontSize, 4000.0, base or TextStyle.BOLD)
          var valueW = 0.0
          for (row in node.jsonRows) {
            val key = text(row.key, false, measurer, small, 4000.0, base)
            val value = text(row.value, false, measurer, small, 260.0, base)
            view.rows.add(Pair(key, value))
            view.keyW = max(view.keyW, key.width)
            valueW = max(valueW, value.width)
            view.h += max(max(key.height, value.height), jsRound(small * 1.5)) + ROW_PAD
          }
          if (view.keyW > 0.0) view.keyW += 2.0 * CELL_PAD
          view.headH = max(view.label.height, jsRound(fontSize * 1.5)) + ROW_PAD
          view.w = max(max(view.label.width + 2.0 * CELL_PAD, if (view.rows.isNotEmpty()) view.keyW + valueW + 2.0 * CELL_PAD else 0.0), 72.0)
          view.h += view.headH
        } else if (node.actorType != null) {
          view.kind = Kind.Actor
          view.label = text(node.label, markdown, measurer, fontSize, 140.0, base)
          view.w = max(FIGURE_W, max(view.label.width, stereotype.width))
          view.h = FIGURE_H + FIGURE_GAP + stereotype.height + view.label.height
        } else {
          view.label = text(node.label, markdown, measurer, if (node.shape == "note") small else fontSize, 180.0, base)
          val tw = max(view.label.width, stereotype.width)
          val th = view.label.height + stereotype.height
          when {
            node.shape == "usecaseEllipse" || node.shape == "usecaseBusiness" -> {
              view.kind = Kind.Ellipse
              view.w = max(tw + 2.0 * node.padding + (if (node.business) 16.0 else 4.0), 88.0)
              view.h = max(th + 28.0, 48.0)
            }
            node.shape == "note" -> {
              view.w = tw + 2.0 * node.padding + 6.0
              view.h = th + 18.0
            }
            else -> {
              view.w = max(tw + 2.0 * node.padding + 12.0, 80.0)
              view.h = max(th + 24.0, 44.0)
            }
          }
        }
        c = cnode(view.w, view.h)
      }
      c.seq = views.size.toDouble()
      views.add(view)
      cnodes.add(c)
    }

    graph.nodes.forEachIndexed { i, node ->
      cnodes[i].parent = if (node.parentId != null) (index[node.parentId] ?: -1) else -1
    }

    val cedges = ArrayList<CEdge>()
    val edgeLabels = ArrayList<Label>()
    val drawn = ArrayList<UsecaseGraphEdge>()
    for (edge in graph.edges) {
      val src = index[edge.start]
      val dst = index[edge.end]
      if (src == null || dst == null) continue
      val semantic = edge.relationshipType == "include" || edge.relationshipType == "extend"
      val label = text(if (semantic) "«${edge.label}»" else edge.label, edge.labelType == "markdown", measurer, small, 200.0)
      if (src == dst) {
        views[src].loops++
        if (sideways) cnodes[src].h += 2.0 * (LOOP + (if (label.height > 0.0) label.height + 8.0 else 0.0))
        else cnodes[src].w += 2.0 * (LOOP + (if (label.width > 0.0) label.width + 12.0 else 0.0))
      }
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(
        CEdge(
          src = src,
          dst = dst,
          minlen = edge.minlen,
          labelW = if (label.width > 0.0) label.width + 12.0 else 0.0,
          labelH = if (label.height > 0.0) label.height + 4.0 else 0.0,
        )
      )
    }

    val layout = CompoundLayout.compoundLayout(
      cnodes,
      cedges,
      rootDir,
      LayeredOptions(
        nodeSep = numberOption(config, "nodeSpacing", NODE_SEP),
        edgeSep = EDGE_SEP,
        rankSep = numberOption(config, "rankSpacing", RANK_SEP),
        portSep = 20.0,
      ),
    )

    val title = titleLabel(model.title, measurer, size, 4000.0)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(layout.width, title.width)
    val ox = pad + (inner - layout.width) / 2.0
    val oy = pad + titleHeight
    CompoundLayout.shiftLayout(cnodes, cedges, ox, oy)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(layout.height + titleHeight + 2.0 * pad).toInt()

    val crossings: Crossings = HashMap()
    for (e in cedges) markCrossings(crossings, e.route)
    attachEnds(cedges, cnodes, views)

    val clusters = StringBuilder()
    val fills = ArrayList<FillRegion>()
    val nodesOut = StringBuilder()
    for (i in views.indices) {
      val view = views[i]
      val c = cnodes[i]
      val node = view.node
      val classes = classNames(RE_DEFAULT_NODE.replaceFirst(node.cssClasses, ""))
      val id = escText(node.id)
      val textAttrs = view.style.text
      val shape = view.style.shape
      val color = inkFill(view.style)
      val muted = color.ifEmpty { " fill=\"var(--_m)\"" }
      val w = view.w
      val h = view.h

      if (view.kind == Kind.Boundary) {
        val x = c.x - c.w / 2.0
        val y = c.y - c.h / 2.0
        if (paints(shape)) fills.add(FillRegion(doubleArrayOf(x, y, x + c.w, y + c.h), shape))
        val box = " fill=\"var(--_a)\"${if (setsFill(shape)) "" else " fill-opacity=\"0.5\""} stroke=\"var(--_b)\"$shape"
        val titleAttrs = " class=\"pele-cluster-label\"$muted$textAttrs"
        val body = if (node.boundaryType == "package") {
          val tabW = min(view.label.width + 2.0 * TAB_PAD + 8.0, c.w)
          val tabH = view.label.height + 2.0 * TAB_PAD
          "<rect class=\"pele-boundary-tab\" x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(tabW)}\" height=\"${num(tabH)}\"$box/>" +
            "<rect x=\"${num(x)}\" y=\"${num(y + tabH)}\" width=\"${num(c.w)}\" height=\"${num(c.h - tabH)}\"$box/>" +
            labelSvg(view.label, x + tabW / 2.0, y + tabH / 2.0, titleAttrs, icons)
        } else {
          "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(c.w)}\" height=\"${num(c.h)}\"${rounded(box)}/>" +
            labelSvg(view.label, titleX(c, view.label.width, crossings), y + 8.0 + view.label.height / 2.0, titleAttrs, icons)
        }
        clusters.append("<g class=\"pele-cluster pele-boundary$classes\" data-id=\"$id\">$body</g>")
        continue
      }

      val body: String
      val kind: String
      when (view.kind) {
        Kind.Actor -> {
          kind = "pele-actor"
          val top = -h / 2.0
          val stereotypeY = top + FIGURE_H + FIGURE_GAP + view.stereotype.height / 2.0
          body =
            "<g class=\"pele-actor-figure\" transform=\"translate(0,${num(top + FIGURE_H / 2.0)})\">${figure(view, icons)}</g>" +
            labelSvg(view.stereotype, 0.0, stereotypeY, " class=\"pele-stereotype\" font-size=\"$tinyStr\" fill=\"var(--_m)\"", icons) +
            labelSvg(view.label, 0.0, h / 2.0 - view.label.height / 2.0, " class=\"pele-label\"$textAttrs", icons)
        }
        Kind.Json -> {
          kind = "pele-json"
          val x0 = -w / 2.0
          var y = -h / 2.0 + view.headH
          val cells = StringBuilder()
          val lines = StringBuilder("M${num(x0)},${num(y)}H${num(x0 + w)}")
          if (view.keyW > 0.0) lines.append("M${num(x0 + view.keyW)},${num(y)}V${num(h / 2.0)}")
          for ((key, value) in view.rows) {
            val rowH = max(max(key.height, value.height), jsRound(small * 1.5)) + ROW_PAD
            cells.append(
              labelSvg(key, x0 + CELL_PAD + key.width / 2.0, y + rowH / 2.0, " class=\"pele-json-key\"$muted", icons) +
                leftLabel(value, x0 + view.keyW + CELL_PAD, y + rowH / 2.0, " class=\"pele-json-value\"$color$textAttrs", icons)
            )
            y += rowH
          }
          body =
            "<rect x=\"${num(x0)}\" y=\"${num(-h / 2.0)}\" width=\"${num(w)}\" height=\"${num(h)}\"${rounded(SHAPE_ATTRS + shape)}/>" +
            "<path class=\"pele-json-lines\" d=\"$lines\" fill=\"none\" stroke=\"var(--_b)\"${view.style.line}/>" +
            labelSvg(view.label, 0.0, -h / 2.0 + view.headH / 2.0, " class=\"pele-label\" font-weight=\"var(--_hw)\"$color$textAttrs", icons) +
            "<g font-size=\"$smallStr\">$cells</g>"
        }
        else -> {
          val labelY = view.stereotype.height / 2.0
          var outline: String
          when {
            view.kind == Kind.Ellipse -> {
              kind = "pele-usecase"
              outline = "<ellipse rx=\"${num(w / 2.0)}\" ry=\"${num(h / 2.0)}\"$SHAPE_ATTRS$shape/>"
              if (node.business) {
                val from = w / 2.0 - 15.0
                val to = w / 2.0 - 5.0
                fun arc(at: Double): Double {
                  val ratio = at / (w / 2.0)
                  return (h / 2.0) * sqrt(1.0 - ratio * ratio)
                }
                outline += "<path class=\"pele-business\" d=\"M${num(from)},${num(arc(from))}L${num(to)},${num(-arc(to))}\" fill=\"none\" stroke=\"var(--_b)\"${view.style.line}/>"
              }
            }
            node.shape == "note" -> {
              kind = "pele-note"
              val r = w / 2.0
              val b = h / 2.0
              outline =
                "<path d=\"M${num(-r)},${num(-b)}H${num(r - FOLD)}L${num(r)},${num(FOLD - b)}V${num(b)}H${num(-r)}Z\" fill=\"var(--_a)\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"$shape/>" +
                "<path d=\"M${num(r - FOLD)},${num(-b)}V${num(FOLD - b)}H${num(r)}\" fill=\"none\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"${view.style.line}/>"
            }
            else -> {
              kind = "pele-usecase"
              outline = "<rect x=\"${num(-w / 2.0)}\" y=\"${num(-h / 2.0)}\" width=\"${num(w)}\" height=\"${num(h)}\"${rounded(SHAPE_ATTRS + shape)}/>"
            }
          }
          body =
            outline +
            labelSvg(view.stereotype, 0.0, -view.label.height / 2.0, " class=\"pele-stereotype\" font-size=\"$tinyStr\"$muted", icons) +
            labelSvg(
              view.label,
              0.0,
              labelY,
              " class=\"pele-label\"${if (node.shape == "note") " font-size=\"$smallStr\"" else ""}$color$textAttrs",
              icons,
            )
        }
      }
      nodesOut.append("<g class=\"pele-node $kind$classes\" data-id=\"$id\" transform=\"translate(${num(c.x)},${num(c.y)})\">$body</g>")
    }

    val casings = StringBuilder()
    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    val loopSeen = HashMap<Int, Int>()
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val style = if (edge.style.isNotEmpty() || edge.cssCompiledStyles.isNotEmpty()) {
        resolveStyle(edge.cssCompiledStyles + edge.style)
      } else {
        null
      }
      val startType = edge.arrowTypeStart
      val endType = edge.arrowTypeEnd
      val path: EdgePath
      if (ce.src == ce.dst) {
        val c = cnodes[ce.src]
        val view = views[ce.src]
        val k = loopSeen[ce.src] ?: 0
        loopSeen[ce.src] = k + 1
        val side = if (sideways) 2 else 1
        val spread = min(sideLength(view, side) / 2.0, 8.0 + k * 6.0)
        val reach = LOOP + k * 8.0
        val (ax, ay) = anchor(view, c, side, -spread)
        val (bx, by) = anchor(view, c, side, spread)
        val len = hypot(reach, spread).let { if (it == 0.0) 1.0 else it }
        val ux = (if (sideways) spread else reach) / len
        val uy = (if (sideways) reach else spread) / len
        val st = trim(startType)
        val et = trim(endType)
        fun outPt(x: Double, y: Double, sign: Double, far: Double): String = if (sideways) {
          "${num(x + sign * spread * (if (far != 0.0) 1.0 else 0.0))},${num(y + far)}"
        } else {
          "${num(x + far)},${num(y + sign * spread * (if (far != 0.0) 1.0 else 0.0))}"
        }
        val sx = if (sideways) ax - ux * st else ax + ux * st
        val sy = if (sideways) ay + uy * st else ay - uy * st
        val ex = bx + ux * et
        val ey = by + uy * et
        path = EdgePath(
          d = "M${num(sx)},${num(sy)}C${outPt(ax, ay, -1.0, reach)} ${outPt(bx, by, 1.0, reach)} ${num(ex)},${num(ey)}",
          sx = ax,
          sy = ay,
          sdx = if (sideways) ux else -ux,
          sdy = if (sideways) -uy else uy,
          ex = bx,
          ey = by,
          edx = -ux,
          edy = -uy,
        )
        if (sideways) {
          ce.labelX = c.x
          ce.labelY = max(ay, by) + reach * 0.75 + 6.0 + label.height / 2.0
        } else {
          ce.labelX = max(ax, bx) + reach * 0.75 + 8.0 + label.width / 2.0
          ce.labelY = c.y
        }
      } else {
        if (ce.route.size < 6) continue
        path = routePath(ce.route, null, trim(startType), trim(endType))
      }

      val crossed = booleanArrayOf(false)
      val under = fillUnder(path.d, doubleArrayOf(path.sx, path.sy, path.ex, path.ey), fills, path.tokens, crossed)
      val over: String? = if (crossed[0]) "" else if (under != null) edgeInk(under, style?.line ?: "") else null
      val color = if (!over.isNullOrEmpty()) over else if (style?.stroke != null) esc(style.stroke) else "var(--_l)"
      if (over == "") {
        val bg = "var(--_bg)"
        casings.append(
          casing(
            path.d,
            mark(startType, path.sx, path.sy, path.sdx, path.sdy, bg, bg) +
              mark(endType, path.ex, path.ey, path.edx, path.edy, bg, bg),
            style?.line ?: "",
          )
        )
      }
      val dashes = when {
        edge.internal -> "2 3"
        edge.pattern == "dotted" -> "5 4"
        edge.animate -> "9 5"
        else -> ""
      }
      val marks = mark(startType, path.sx, path.sy, path.sdx, path.sdy, color) +
        mark(endType, path.ex, path.ey, path.edx, path.edy, color)
      edgesOut.append(
        "<g class=\"pele-edge pele-${edge.relationshipType}${classNames(RE_DEFAULT_EDGE.replaceFirst(edge.classes, ""))}\" data-id=\"${escText(edge.id)}\"${if (!over.isNullOrEmpty()) " stroke=\"$over\"" else ""}${style?.line ?: ""}>" +
          "<path d=\"${path.d}\"${if (dashes.isNotEmpty()) " stroke-dasharray=\"$dashes\"" else ""}/>" +
          (if (under != null && !over.isNullOrEmpty()) hollowOn(marks, under) else marks) +
          "</g>"
      )
      if (label.width > 0.0) {
        val x = ce.labelX
        val y = ce.labelY
        val semantic = edge.relationshipType == "include" || edge.relationshipType == "extend"
        labelsOut.append(
          edgeLabelSvg(
            edge.id,
            label,
            x,
            y,
            (if (semantic) " fill=\"var(--_m)\"" else "") + (style?.text ?: ""),
            icons,
          )
        )
      }
    }

    val clustersStr = clusters.toString()
    val edgesStr = edgesOut.toString()
    val labelsStr = labelsOut.toString()
    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (clustersStr.isNotEmpty()) "<g class=\"pele-clusters\">$clustersStr</g>" else "") +
        casingsSvg(casings.toString()) +
        (if (edgesStr.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edgesStr</g>" else "") +
        (if (labelsStr.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$smallStr\">$labelsStr</g>" else "") +
        "<g class=\"pele-nodes\">$nodesOut</g>"

    val svg = svgDocument(
      "usecase",
      width,
      height,
      size,
      options,
      Accessible(model.accTitle, model.accDescr),
      content,
    )
    return Rendered(svg, width, height, mutableListOf())
  }

  private fun titleX(c: CNode, width: Double, crossings: Crossings): Double {
    val xs = crossings[jsRound(c.y - c.h / 2.0).toLong()]
    if (width == 0.0 || xs == null) return c.x
    val left = c.x - c.w / 2.0 + 6.0
    val right = c.x + c.w / 2.0 - 6.0
    val cuts = xs.filter { it > left && it < right }.sorted().toMutableList()
    cuts.add(right)
    val need = width / 2.0 + 6.0
    var best = c.x
    var bestOff = Double.POSITIVE_INFINITY
    var widest = 0.0
    var from = left
    for (cut in cuts) {
      if (cut - from >= 2.0 * need) {
        val x = min(max(c.x, from + need), cut - need)
        if (abs(x - c.x) < bestOff) {
          bestOff = abs(x - c.x)
          best = x
        }
      } else if (bestOff == Double.POSITIVE_INFINITY && cut - from > widest) {
        widest = cut - from
        best = (from + cut) / 2.0
      }
      from = cut
    }
    return best
  }

  private fun leftLabel(
    label: Label,
    x: Double,
    cy: Double,
    attrs: String,
    icons: IconResolver?,
  ): String {
    if (label.lines.size < 2) return labelSvg(label, x + label.width / 2.0, cy, attrs, icons)
    val out = StringBuilder()
    for (i in label.lines.indices) {
      out.append(
        labelSvg(
          labelLine(label, i),
          x + label.widths[i] / 2.0,
          cy - label.height / 2.0 + lineMiddle(label, i),
          attrs,
          icons,
        )
      )
    }
    return out.toString()
  }
}
