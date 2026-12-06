package io.pele.diagrams.agentflow

import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.flowchart.FlowShapes
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout
import io.pele.layout.Dir
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.ClusterSvg.clusterTitleX
import io.pele.svg.ClusterSvg.markCrossings
import io.pele.svg.Crossings
import io.pele.svg.EdgePath
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeCasing
import io.pele.svg.Edges.edgeLabelSvg
import io.pele.svg.Edges.loopPath
import io.pele.svg.Edges.marker
import io.pele.svg.Edges.markerTrim
import io.pele.svg.Edges.overFills
import io.pele.svg.Edges.routePath
import io.pele.svg.FillRegion
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.Root.svgDocument
import io.pele.svg.ShapeView
import io.pele.svg.Shapes.PAD_X
import io.pele.svg.Shapes.PAD_Y
import io.pele.svg.Shapes.drawShape
import io.pele.svg.Shapes.insetRoute
import io.pele.svg.Shapes.shapeFilled
import io.pele.svg.Shapes.shapeSize
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.ResolvedStyle
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.Theme.seriesColor
import io.pele.svg.Theme.setsFill
import io.pele.text.Entities.decodeEntities
import io.pele.text.Label
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.LinkInfo
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers.jsRound
import io.pele.util.UrlSanitizer.internalLink
import io.pele.util.UrlSanitizer.linked
import io.pele.util.UrlSanitizer.relAttr
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal object AgentflowRender {
  const val PALETTE = 8

  private const val NODE_SEP = 40.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 48.0
  private const val GROUP_PAD = 20.0
  private const val LOOP = 26.0
  private const val DOTS = 14.0
  private const val COLLAPSED = "collapsed"

  private val RE_DEFAULT_PREFIX = Regex("^default\\s?")
  private val RE_EDGE_CLASS_STRIP = Regex("edge-thickness-normal|edge-pattern-solid|flowchart-link")
  private val RE_INTERNAL_LINK = Regex(" internal-link(?: |$)")

  private fun flowEnd(dir: Dir): Int = when (dir) {
    Dir.TB -> 2
    Dir.RL -> 3
    Dir.BT -> 0
    Dir.LR -> 1
  }

  private class NodeView(
    val node: AgentGraphNode,
    val style: ResolvedStyle,
    val label: Label,
    shape: String,
    w: Double,
    h: Double,
    val dy: Double,
    var loops: Int = 0,
  ) : ShapeView(shape, w, h)

  private class HeldEdge(
    val edge: AgentGraphEdge,
    val label: Label,
    val src: Int,
    val dst: Int,
  )

  fun agentGraph(db: AgentflowDb, config: Config): AgentGraph {
    db.cachedGraph?.let { return it }
    val flowchart = config["flowchart"] as? Map<*, *>
    val curve = flowchart?.get("curve") as? String
    return AgentflowGraphBuilder.buildAgentGraph(db, PALETTE, curve).also { db.cachedGraph = it }
  }

  private fun numberOption(config: Config, key: String, fallback: Double): Double {
    val section = config["agentflow"] as? Map<*, *> ?: return fallback
    val value = section[key] as? Number ?: return fallback
    val d = value.toDouble()
    return if (!d.isNaN() && d > 0.0) min(d, 2000.0) else fallback
  }

  private fun tint(slot: Int, wash: String, style: ResolvedStyle): String {
    val color = seriesColor(slot)
    return " fill=\"$color\"${if (setsFill(style.shape)) "" else " fill-opacity=\"$wash\""} stroke=\"$color\""
  }

  private fun dot(x: Double, y: Double): String =
    "M${num(x - 1.75)},${num(y)}a1.75,1.75 0 1 0 3.5,0a1.75,1.75 0 1 0 -3.5,0Z"

  fun renderAgentflow(db: AgentflowDb, config: Config, options: RenderOptions): Rendered {
    if (!FitWidth.runsAcross(db.direction)) return draw(db, config, options, turned = false)
    return FitWidth.turnToFit(options) { down -> draw(db, config, options, turned = down) }
  }

  private fun draw(db: AgentflowDb, config: Config, options: RenderOptions, turned: Boolean): Rendered {
    val graph = agentGraph(db, config)
    val size = options.fontSize ?: 16.0
    val edgeSize = jsRound(size * 0.875)
    val edgeSizeStr = num(edgeSize)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val wrapWidth = numberOption(config, "wrappingWidth", 120.0)
    val minWidth = numberOption(config, "minNodeWidth", 120.0)
    val pad = options.padding ?: 8.0
    val icons = options.icons

    val index = HashMap<String, Int>()
    val views = ArrayList<NodeView>(graph.nodes.size)
    val cnodes = ArrayList<CNode>(graph.nodes.size)
    graph.nodes.forEachIndexed { i, node -> index[node.id] = i }

    for (node in graph.nodes) {
      val styles = if (node.cssStyles.isNotEmpty()) node.cssCompiledStyles + node.cssStyles else node.cssCompiledStyles
      val style = resolveStyle(styles)
      val textStyle = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val markdown = node.labelType == "markdown"
      val fontSize = style.fontSize ?: size
      val view: NodeView
      val c: CNode
      when {
        node.isGroup -> {
          val label = layoutLabel(node.label, markdown, measurer, fontSize, 4000.0, textStyle)
          view = NodeView(node, style, label, "group", 0.0, 0.0, 0.0)
          c = cnode(0.0, 0.0)
          c.isGroup = true
          c.dir = if (node.dir != null) direction(node.dir) else null
          c.padX = GROUP_PAD
          c.padTop = if (label.height > 0.0) label.height + 16.0 else GROUP_PAD
          c.padBottom = GROUP_PAD
          c.minW = label.width + 2.0 * GROUP_PAD - 12.0
        }
        node.shape == "collapsedGroup" -> {
          val label = layoutLabel(node.label, markdown, measurer, fontSize, wrapWidth, textStyle)
          val w = max(label.width, minWidth) + 2.0 * PAD_X
          val h = label.height + 2.0 * PAD_Y + DOTS
          view = NodeView(node, style, label, COLLAPSED, w, h, -DOTS / 2.0)
          c = cnode(w, h)
        }
        else -> {
          val shape = FlowShapes.canonicalShape(node.shape)
          val label = layoutLabel(node.label, markdown, measurer, fontSize, wrapWidth, textStyle)
          val s = shapeSize(shape, if (shape == "diam") label.width else max(label.width, minWidth), label.height)
          view = NodeView(node, style, label, shape, s.w, s.h, s.dy)
          c = cnode(s.w, s.h)
        }
      }
      c.seq = views.size.toDouble()
      views.add(view)
      cnodes.add(c)
    }

    graph.nodes.forEachIndexed { i, node ->
      cnodes[i].parent = if (node.parentId != null) (index[node.parentId] ?: -1) else -1
    }
    CompoundLayout.inheritCrossedDirections(
      cnodes,
      graph.edges.map { edge -> Pair(index[edge.start] ?: -1, index[edge.end] ?: -1) },
    )

    val rootDir = if (turned) Dir.TB else direction(db.direction)
    fun flowOf(i: Int): Dir {
      var dir: Dir? = null
      var p = cnodes[i].parent
      var hops = 0
      while (p >= 0 && dir == null && hops < 10000) {
        dir = cnodes[p].dir
        p = cnodes[p].parent
        hops++
      }
      return dir ?: rootDir
    }
    fun flowsSideways(i: Int): Boolean {
      val dir = flowOf(i)
      return dir == Dir.LR || dir == Dir.RL
    }

    val depth = IntArray(cnodes.size) { -1 }
    for (i in cnodes.indices) {
      val chain = ArrayList<Int>()
      var j = i
      while (j >= 0 && depth[j] < 0 && chain.size <= cnodes.size) {
        chain.add(j)
        j = cnodes[j].parent
      }
      var d = if (j >= 0) depth[j] + 1 else 0
      for (k in chain.size - 1 downTo 0) depth[chain[k]] = d++
    }
    fun contains(group: Int, i: Int): Boolean {
      var j = i
      var d = depth[i]
      while (d > depth[group]) {
        j = cnodes[j].parent
        d--
      }
      return j == group && i != group
    }

    val cedges = ArrayList<CEdge>()
    val edgeLabels = ArrayList<Label>()
    val drawn = ArrayList<AgentGraphEdge>()
    val held = ArrayList<HeldEdge>()
    for (edge in graph.edges) {
      val src = index[edge.start]
      val dst = index[edge.end]
      if (src == null || dst == null) continue
      val label = layoutLabel(edge.label, edge.labelType == "markdown", measurer, edgeSize, wrapWidth)
      if (contains(src, dst) || contains(dst, src)) {
        held.add(HeldEdge(edge, label, src, dst))
        continue
      }
      if (src == dst) {
        views[src].loops++
        if (flowsSideways(src)) cnodes[src].h += 2.0 * (LOOP + (if (label.height > 0.0) label.height + 8.0 else 0.0))
        else cnodes[src].w += 2.0 * (LOOP + (if (label.width > 0.0) label.width + 12.0 else 0.0))
      }
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(
        CEdge(
          src = src,
          dst = dst,
          minlen = edge.minlen ?: 1,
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

    val title = layoutLabel(db.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(layout.width, title.width)
    val ox = pad + (inner - layout.width) / 2.0
    val oy = pad + titleHeight
    CompoundLayout.shiftLayout(cnodes, cedges, ox, oy)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(layout.height + titleHeight + 2.0 * pad).toInt()
    val links = mutableListOf<LinkInfo>()

    val heldPaths = ArrayList<EdgePath>(held.size)
    val heldLabels = ArrayList<Double>(held.size * 2)
    val heldRoutes = ArrayList<List<Double>>(held.size)
    val careful = held.size.toDouble() * cnodes.size.toDouble() < 2e6
    for (hEdge in held) {
      val out = contains(hEdge.dst, hEdge.src)
      val outer = if (out) hEdge.dst else hEdge.src
      val i = if (out) hEdge.src else hEdge.dst
      val g = cnodes[outer]
      val n = cnodes[i]
      val end = flowEnd(g.dir ?: flowOf(outer))
      val first = if (out) end else (end + 2) and 3
      fun toward(side: Int): MutableList<Double> {
        val upright = (side and 1) == 0
        val sign = if (side == 0 || side == 3) -1.0 else 1.0
        val nx = if (upright) n.x else n.x + sign * n.w / 2.0
        val ny = if (upright) n.y + sign * n.h / 2.0 else n.y
        val bx = if (upright) n.x else g.x + sign * g.w / 2.0
        val by = if (upright) g.y + sign * g.h / 2.0 else n.y
        val axis = if (upright) 0.0 else 1.0
        return if (out) {
          mutableListOf(nx, ny, axis, bx, by, axis)
        } else {
          mutableListOf(bx, by, axis, nx, ny, axis)
        }
      }
      fun blocked(r: List<Double>): Boolean {
        for (k in cnodes.indices) {
          val c = cnodes[k]
          if (
            k != i &&
            !c.isGroup &&
            c.x + c.w / 2.0 > min(r[0], r[3]) - 1.0 &&
            c.x - c.w / 2.0 < max(r[0], r[3]) + 1.0 &&
            c.y + c.h / 2.0 > min(r[1], r[4]) - 1.0 &&
            c.y - c.h / 2.0 < max(r[1], r[4]) + 1.0
          ) {
            return true
          }
        }
        return false
      }
      var route = toward(first)
      if (careful && blocked(route)) {
        for (side in intArrayOf((first + 1) and 3, (first + 3) and 3, (first + 2) and 3)) {
          val other = toward(side)
          if (!blocked(other)) {
            route = other
            break
          }
        }
      }
      heldRoutes.add(route)
      heldLabels.add((route[0] + route[3]) / 2.0)
      heldLabels.add((route[1] + route[4]) / 2.0)
      val drawnRoute = route.toMutableList()
      insetRoute(drawnRoute, if (out) 0 else 3, views[i], n)
      heldPaths.add(routePath(drawnRoute, "linear", 0.0, markerTrim(hEdge.edge.arrowTypeEnd)))
    }

    val crossings: Crossings = HashMap()
    val anyGroup = cnodes.any { it.isGroup }
    if (anyGroup) {
      for (e in cedges) markCrossings(crossings, e.route)
      for (route in heldRoutes) markCrossings(crossings, route)
    }

    val clusters = StringBuilder()
    val nodesOut = StringBuilder()
    val fills = ArrayList<FillRegion>()
    for (i in views.indices) {
      val view = views[i]
      val c = cnodes[i]
      val node = view.node
      val x = c.x
      val y = c.y
      val classes = classNames(RE_DEFAULT_PREFIX.replaceFirst(node.cssClasses, ""))
      val id = escText(node.id)
      if (c.isGroup) {
        if (paints(view.style.shape)) {
          fills.add(FillRegion(doubleArrayOf(x - c.w / 2.0, y - c.h / 2.0, x + c.w / 2.0, y + c.h / 2.0), view.style.shape))
        }
        val titleX = clusterTitleX(c, view.label.width, crossings, GROUP_PAD)
        clusters.append(
          "<g class=\"pele-cluster pele-flow$classes\" data-id=\"$id\">" +
            "<rect x=\"${num(x - c.w / 2.0)}\" y=\"${num(y - c.h / 2.0)}\" width=\"${num(c.w)}\" height=\"${num(c.h)}\"${
              rounded(tint(node.colorIndex ?: AgentColorSlots.KIND_COUNT, "0.06", view.style) + view.style.shape)
            }/>" +
            labelSvg(view.label, titleX, y - c.h / 2.0 + 8.0 + view.label.height / 2.0, " class=\"pele-cluster-label\"${inkFill(view.style, "var(--_m)")}${view.style.text}", icons) +
            "</g>"
        )
        continue
      }

      val w = view.w
      val h = view.h
      var kind = ""
      val shape: String
      if (view.shape == COLLAPSED) {
        val color = seriesColor(node.colorIndex ?: AgentColorSlots.KIND_COUNT)
        val line = h / 2.0 - DOTS - 2.0
        val dots = line + (DOTS + 2.0) / 2.0
        shape =
          "<rect x=\"${num(-w / 2.0)}\" y=\"${num(-h / 2.0)}\" width=\"${num(w)}\" height=\"${num(h)}\"${
            rounded(tint(node.colorIndex ?: AgentColorSlots.KIND_COUNT, "0.06", view.style) + view.style.shape)
          }/>" +
          "<path d=\"M${num(-w / 2.0 + 10.0)},${num(line)}H${num(w / 2.0 - 10.0)}\" fill=\"none\" stroke=\"$color\" stroke-dasharray=\"3 3\"${view.style.line}/>" +
          "<path class=\"pele-collapsed-mark\" d=\"${dot(-9.0, dots)}${dot(0.0, dots)}${dot(9.0, dots)}\" fill=\"$color\" stroke=\"none\"/>"
      } else {
        val slot = AgentColorSlots.KIND_SLOT[node.kind ?: "task"] ?: 1
        kind = " pele-kind-${node.kind ?: "task"}"
        shape = drawShape(
          view.shape,
          w,
          h,
          tint(slot, "0.14", view.style) + view.style.shape,
          " stroke=\"${seriesColor(slot)}\"" + view.style.line,
        )
      }

      val ink = if (view.shape == COLLAPSED || shapeFilled(view.shape)) inkFill(view.style) else ""
      var text = labelSvg(view.label, 0.0, view.dy, " class=\"pele-label\"$ink${view.style.text}", icons)
      val internal = RE_INTERNAL_LINK.containsMatchIn("$classes ")
      if (internal && !node.label.isNullOrEmpty() && options.links != false) {
        val name = decodeEntities(node.label)
        val safe = internalLink(name, options)
        val target = esc(name)
        text = "<a class=\"internal-link\"${if (safe) " href=\"$target\"${relAttr(options)}" else ""} data-href=\"$target\">$text</a>"
        links.add(LinkInfo(node.id, name, internal = true))
      }
      var body = shape + text
      if (!node.tooltip.isNullOrEmpty()) body = "<title>${escText(node.tooltip)}</title>$body"
      if (!node.link.isNullOrEmpty()) {
        body = linked(
          body,
          node.link,
          node.id,
          links,
          options,
          if (!node.linkTarget.isNullOrEmpty()) " target=\"${esc(node.linkTarget)}\"" else "",
        )
      }
      nodesOut.append("<g class=\"pele-node pele-shape-${view.shape}$kind$classes\" data-id=\"$id\" transform=\"translate(${num(x)},${num(y)})\">$body</g>")
    }

    val casings = StringBuilder()
    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    fun put(edge: AgentGraphEdge, label: Label, path: EdgePath, x: Double, y: Double) {
      val style = if (edge.style.isNotEmpty() || edge.cssCompiledStyles.isNotEmpty()) {
        resolveStyle(edge.cssCompiledStyles + edge.style)
      } else {
        null
      }
      val endType = edge.arrowTypeEnd
      val over = overFills(path.d, doubleArrayOf(path.ex, path.ey), fills, style?.line ?: "", path.tokens)
      val color = if (!over.isNullOrEmpty()) over else if (style?.stroke != null) esc(style.stroke) else "var(--_l)"
      val kind = when {
        edge.thickness == "dotted" -> "reference"
        endType == "arrow_cross" -> "failure"
        else -> "sequence"
      }
      val classes = classNames(RE_EDGE_CLASS_STRIP.replace(edge.classes, ""))
      if (over == "") casings.append(edgeCasing(path, "none", endType, style?.line ?: ""))
      edgesOut.append(
        "<g class=\"pele-edge pele-edge-$kind$classes\" data-id=\"${escText(edge.id)}\"${if (!over.isNullOrEmpty()) " stroke=\"$over\"" else ""}${style?.line ?: ""}>" +
          "<path d=\"${path.d}\"${if (edge.thickness == "dotted") " stroke-dasharray=\"3 4\"" else ""}/>" +
          marker(endType, path.ex, path.ey, path.edx, path.edy, color) +
          "</g>"
      )
      if (label.width > 0.0) {
        labelsOut.append(edgeLabelSvg(edge.id, label, x, y, style?.text ?: "", icons))
      }
    }

    val loopSeen = HashMap<Int, Int>()
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val endType = edge.arrowTypeEnd
      val path = if (ce.src == ce.dst) {
        val view = views[ce.src]
        val k = loopSeen[ce.src] ?: 0
        loopSeen[ce.src] = k + 1
        loopPath(cnodes[ce.src], view.w, view.h, k, flowsSideways(ce.src), LOOP, markerTrim(endType), ce)
      } else {
        val route = ce.route.toMutableList()
        insetRoute(route, 0, views[ce.src], cnodes[ce.src])
        insetRoute(route, route.size - 3, views[ce.dst], cnodes[ce.dst])
        routePath(route, edge.curve, 0.0, markerTrim(endType))
      }
      put(edge, label, path, ce.labelX, ce.labelY)
    }
    held.forEachIndexed { idx, h ->
      put(h.edge, h.label, heldPaths[idx], heldLabels[2 * idx], heldLabels[2 * idx + 1])
    }

    val clustersStr = clusters.toString()
    val edgesStr = edgesOut.toString()
    val labelsStr = labelsOut.toString()
    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (clustersStr.isNotEmpty()) "<g class=\"pele-clusters\">$clustersStr</g>" else "") +
        casingsSvg(casings.toString()) +
        (if (edgesStr.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edgesStr</g>" else "") +
        (if (labelsStr.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$edgeSizeStr\">$labelsStr</g>" else "") +
        "<g class=\"pele-nodes\">$nodesOut</g>"

    val svg = svgDocument(
      "agentflow",
      width,
      height,
      size,
      options,
      Accessible(db.accTitle, db.accDescr),
      content,
    )
    return Rendered(svg, width, height, links)
  }
}
