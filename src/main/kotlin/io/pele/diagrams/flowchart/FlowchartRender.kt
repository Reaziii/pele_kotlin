package io.pele.diagrams.flowchart

import io.pele.diagrams.common.FitWidth.runsAcross
import io.pele.diagrams.common.FitWidth.tighten
import io.pele.diagrams.common.FitWidth.titleRoom
import io.pele.diagrams.common.FitWidth.turnToFit
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout.compoundLayout
import io.pele.layout.CompoundLayout.inheritCrossedDirections
import io.pele.layout.CompoundLayout.shiftLayout
import io.pele.layout.CompoundResult
import io.pele.layout.Dir
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.ClusterSvg.clusterTitleX
import io.pele.svg.ClusterSvg.markCrossings
import io.pele.svg.ClusterSvg.struckTitle
import io.pele.svg.ClusterSvg.titleCrossed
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
import io.pele.svg.Edges.sideReach
import io.pele.svg.FillRegion
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root.svgDocument
import io.pele.svg.ShapeView
import io.pele.svg.Shapes.drawShape
import io.pele.svg.Shapes.endSide
import io.pele.svg.Shapes.insetRoute
import io.pele.svg.Shapes.shapeFilled
import io.pele.svg.Shapes.shapeHasLabel
import io.pele.svg.Shapes.shapeSize
import io.pele.svg.Shapes.shapeSpan
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.Theme.setsFill
import io.pele.svg.TitleSvg.titleLabel
import io.pele.text.Entities.decodeEntities
import io.pele.text.Label
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.IconResolver
import io.pele.types.LinkInfo
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers.jsRound
import io.pele.util.UrlSanitizer.imageUrl
import io.pele.util.UrlSanitizer.internalLink
import io.pele.util.UrlSanitizer.linked
import io.pele.util.UrlSanitizer.relAttr
import io.pele.util.UrlSanitizer.safeUrl
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal interface FlowVariant {
  val type: String
  fun prepare(graph: FlowGraph)
  fun layout(nodes: MutableList<CNode>, edges: MutableList<CEdge>, dir: Dir, opt: LayeredOptions, tight: Boolean): CompoundResult
  fun drawGroup(c: CNode, label: Label, style: ResolvedStyle, classes: String, id: String, dir: Dir, icons: IconResolver?): String? = null
  fun filledBox(c: CNode, dir: Dir): DoubleArray? = null
}

internal object FlowchartRender {
  private const val NODE_SEP = 40.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 48.0
  private const val GROUP_PAD = 20.0
  private const val LOOP = 26.0
  private const val SHAPE_ATTRS = " fill=\"var(--_s)\" stroke=\"var(--_b)\""
  private const val LINE_ATTRS = " stroke=\"var(--_b)\""

  private val RE_DEFAULT_PREFIX = Pattern.compile("^default\\s?")
  private val RE_DEFAULT_EDGE_CLASSES = Pattern.compile("edge-thickness-normal|edge-pattern-solid|flowchart-link")
  private val RE_INTERNAL_LINK = Pattern.compile(" internal-link(?: |\$)")

  private fun numberOption(section: Config, key: String, fallback: Double): Double {
    val value = section[key]
    if (value is Number) {
      val d = value.toDouble()
      if (d > 0.0) return min(d, 2000.0)
    }
    return fallback
  }

  private fun assetSize(value: Double?, fallback: Double): Double =
    if (value != null && value > 0.0 && value <= 4000.0) value else fallback

  private class NodeView(
    val node: GraphNode,
    val style: ResolvedStyle,
    val label: Label,
    shape: String,
    w: Double,
    h: Double,
    val dy: Double,
    var loops: Int = 0,
  ) : ShapeView(shape, w, h)

  fun renderFlowchart(db: FlowDb, config: Config, options: RenderOptions, variant: FlowVariant? = null): Rendered {
    val fitted = { down: Boolean -> tighten(options) { tight -> draw(db, config, options, variant, down, tight) } }
    return if (runsAcross(db.direction)) turnToFit(options, fitted) else fitted(false)
  }

  private fun draw(
    db: FlowDb,
    config: Config,
    options: RenderOptions,
    variant: FlowVariant?,
    turned: Boolean,
    tight: Boolean,
  ): Rendered {
    val groupPad = if (tight) 12.0 else GROUP_PAD
    val own = if (variant != null) config[variant.type] else null
    @Suppress("UNCHECKED_CAST")
    val flow: Config = when {
      own is Map<*, *> -> own as Config
      config["flowchart"] is Map<*, *> -> config["flowchart"] as Config
      else -> emptyMap()
    }
    val curveDefault = flow["curve"] as? String
    val graph = FlowchartGraphBuilder.buildFlowGraph(db, curveDefault)
    variant?.prepare(graph)

    val size = options.fontSize ?: 16.0
    val edgeSize = jsRound(size * 0.875)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val wrapWidth = min(numberOption(flow, "wrappingWidth", 200.0), if (variant != null && tight) 100.0 else Double.POSITIVE_INFINITY)
    val pad = options.padding ?: 8.0
    val icons = options.icons

    val index = HashMap<String, Int>(graph.nodes.size * 2)
    val views = ArrayList<NodeView>(graph.nodes.size)
    val cnodes = ArrayList<CNode>(graph.nodes.size)
    graph.nodes.forEachIndexed { idx, node -> index[node.id] = idx }

    for (node in graph.nodes) {
      val styleDecls = if (node.cssStyles.isNotEmpty()) node.cssCompiledStyles + node.cssStyles else node.cssCompiledStyles
      val style = resolveStyle(styleDecls)
      val textStyle = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val markdown = node.labelType == LabelType.MARKDOWN
      val fontSize = style.fontSize ?: size
      val view: NodeView
      val c: CNode
      if (node.isGroup) {
        val label = layoutLabel(
          node.label,
          markdown,
          measurer,
          fontSize,
          if (variant != null && tight) max(80.0, titleRoom(options) / 2.0) else 4000.0,
          textStyle,
        )
        view = NodeView(node, style, label, "group", 0.0, 0.0, 0.0)
        c = cnode(0.0, 0.0)
        c.isGroup = true
        c.dir = if (node.dir != null) direction(node.dir) else null
        c.padX = groupPad
        c.padTop = if (label.height > 0.0) label.height + 16.0 else GROUP_PAD
        c.padBottom = groupPad
        c.minW = label.width + 2.0 * groupPad - 12.0
      } else {
        val shape = FlowShapes.canonicalShape(node.shape)
        val text = if (!node.img.isNullOrEmpty() || !node.icon.isNullOrEmpty() || shapeHasLabel(shape)) node.label else null
        val label = layoutLabel(text, markdown, measurer, fontSize, wrapWidth, textStyle)
        val w: Double
        val h: Double
        var dy: Double
        if (!node.img.isNullOrEmpty() || !node.icon.isNullOrEmpty()) {
          val box = if (!node.img.isNullOrEmpty()) 80.0 else 48.0
          val aw = assetSize(node.assetWidth, box)
          val ah = assetSize(node.assetHeight, box)
          w = max(aw, label.width + 8.0)
          h = ah + (if (label.height > 0.0) label.height + 6.0 else 0.0)
          dy = if (node.pos == "t") -ah / 2.0 else ah / 2.0
          if (label.height == 0.0) dy = 0.0
        } else {
          val s = shapeSize(shape, label.width, label.height)
          w = s.w
          h = s.h
          dy = s.dy
        }
        view = NodeView(node, style, label, shape, w, h, dy)
        c = cnode(w, h)
      }
      c.seq = views.size.toDouble()
      views.add(view)
      cnodes.add(c)
    }

    graph.nodes.forEachIndexed { idx, node ->
      cnodes[idx].parent = if (node.parentId != null) (index[node.parentId] ?: -1) else -1
    }
    inheritCrossedDirections(cnodes, graph.edges.map { (index[it.start] ?: -1) to (index[it.end] ?: -1) })

    val rootDir = if (turned) Dir.TB else direction(db.direction)
    fun flowsSideways(i: Int): Boolean {
      var dir: Dir? = null
      var p = cnodes[i].parent
      var hops = 0
      while (p >= 0 && dir == null && hops < 10000) {
        dir = cnodes[p].dir
        p = cnodes[p].parent
        hops++
      }
      val resolved = dir ?: rootDir
      return resolved == Dir.LR || resolved == Dir.RL
    }

    views.forEachIndexed { i, view ->
      if (view.node.isGroup) cnodes[i].span = Double.POSITIVE_INFINITY
      else if (view.node.img.isNullOrEmpty() && view.node.icon.isNullOrEmpty()) {
        cnodes[i].span = shapeSpan(view.shape, view.w, view.h, flowsSideways(i))
      }
    }

    val cedges = ArrayList<CEdge>(graph.edges.size)
    val edgeLabels = ArrayList<Label>(graph.edges.size)
    val drawn = ArrayList<GraphEdge>(graph.edges.size)
    for (edge in graph.edges) {
      val src = index[edge.start] ?: continue
      val dst = index[edge.end] ?: continue
      val label = layoutLabel(edge.label, edge.labelType == LabelType.MARKDOWN, measurer, edgeSize, wrapWidth)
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
        ),
      )
    }

    val layoutOptions = LayeredOptions(
      nodeSep = numberOption(flow, "nodeSpacing", NODE_SEP) * (if (tight) 0.5 else 1.0),
      edgeSep = EDGE_SEP,
      rankSep = numberOption(flow, "rankSpacing", RANK_SEP) * (if (tight) 0.75 else 1.0),
      portSep = 20.0,
      tracks = curveDefault != null && curveDefault.startsWith("step"),
      straight = curveDefault == "linear",
      headRoom = markerTrim("arrow_point"),
    )
    val layout = if (variant != null) {
      variant.layout(cnodes, cedges, rootDir, layoutOptions, tight)
    } else {
      compoundLayout(cnodes, cedges, rootDir, layoutOptions)
    }

    val title = titleLabel(db.title, measurer, size, if (tight) titleRoom(options) else 4000.0)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val innerW = max(layout.width, title.width)
    val ox = pad + (innerW - layout.width) / 2.0
    val oy = pad + titleHeight
    shiftLayout(cnodes, cedges, ox, oy)
    val width = ceil(innerW + 2.0 * pad).toInt()
    val height = ceil(layout.height + titleHeight + 2.0 * pad).toInt()
    val links = ArrayList<LinkInfo>()

    val crossings: Crossings = HashMap()
    if (cnodes.any { it.isGroup }) {
      for (e in cedges) markCrossings(crossings, e.route)
    }

    val clusters = StringBuilder()
    val struckTitles = StringBuilder()
    val nodesOut = StringBuilder()
    val fills = ArrayList<FillRegion>()

    for (i in views.indices) {
      val view = views[i]
      val c = cnodes[i]
      val node = view.node
      val x = c.x
      val y = c.y
      val classes = classNames(RE_DEFAULT_PREFIX.matcher(node.cssClasses).replaceFirst(""))
      val id = escText(node.id)
      if (c.isGroup && variant != null && c.parent < 0) {
        val customGroup = variant.drawGroup(c, view.label, view.style, classes, id, rootDir, icons)
        if (customGroup != null) {
          if (paints(view.style.shape)) {
            variant.filledBox(c, rootDir)?.let { fills.add(FillRegion(it, view.style.shape)) }
          }
          clusters.append(customGroup)
          continue
        }
      }
      if (c.isGroup) {
        if (paints(view.style.shape)) {
          fills.add(FillRegion(doubleArrayOf(x - c.w / 2.0, y - c.h / 2.0, x + c.w / 2.0, y + c.h / 2.0), view.style.shape))
        }
        val titleX = clusterTitleX(c, view.label.width, crossings, groupPad)
        val titleY = y - c.h / 2.0 + 8.0 + view.label.height / 2.0
        val struck = titleCrossed(c, view.label.width, titleX, crossings)
        val titleAttrs = " class=\"pele-cluster-label\"${if (struck) " fill=\"var(--_m)\"" else inkFill(view.style, "var(--_m)")}${view.style.text}"
        if (struck) struckTitles.append(struckTitle(view.label, titleX, titleY, titleAttrs, id, cnodes, i, icons))
        clusters.append("<g class=\"pele-cluster").append(classes).append("\" data-id=\"").append(id).append("\">")
          .append("<rect x=\"").append(num(x - c.w / 2.0))
          .append("\" y=\"").append(num(y - c.h / 2.0))
          .append("\" width=\"").append(num(c.w))
          .append("\" height=\"").append(num(c.h))
          .append("\" fill=\"var(--_a)\"")
          .append(if (setsFill(view.style.shape)) "" else " fill-opacity=\"0.5\"")
          .append(" stroke=\"var(--_b)\"").append(rounded(view.style.shape)).append("/>")
          .append(if (struck) "" else labelSvg(view.label, titleX, titleY, titleAttrs, icons))
          .append("</g>")
        continue
      }

      val w = view.w
      val h = view.h
      val innerContent: String
      var ink = ""
      if (!node.img.isNullOrEmpty()) {
        val aw = assetSize(node.assetWidth, 80.0)
        val ah = assetSize(node.assetHeight, 80.0)
        val top = if (view.label.height > 0.0) (if (node.pos == "t") h / 2.0 - ah else -h / 2.0) else -ah / 2.0
        val src = imageUrl(safeUrl(node.img), options)
        innerContent = if (src == null) {
          ""
        } else {
          "<image href=\"${esc(src)}\" x=\"${num(-aw / 2.0)}\" y=\"${num(top)}\" width=\"${num(aw)}\" height=\"${num(ah)}\" preserveAspectRatio=\"${if (node.constraint == "on") "xMidYMid meet" else "none"}\"/>"
        }
      } else if (!node.icon.isNullOrEmpty()) {
        val box = assetSize(node.assetHeight, 48.0)
        val top = if (view.label.height > 0.0) (if (node.pos == "t") h / 2.0 - box else -h / 2.0) else -box / 2.0
        val frame = when (node.shape) {
          "icon" -> ""
          "iconCircle" -> "<circle cy=\"${num(top + box / 2.0)}\" r=\"${num(box / 2.0)}\"$SHAPE_ATTRS${view.style.shape}/>"
          else -> "<rect x=\"${num(-box / 2.0)}\" y=\"${num(top)}\" width=\"${num(box)}\" height=\"${num(box)}\" rx=\"${if (node.shape == "iconRounded") 8 else 0}\"$SHAPE_ATTRS${view.style.shape}/>"
        }
        val glyph = box * 0.6
        innerContent = frame +
          "<svg class=\"pele-icon\" data-icon=\"${escText(node.icon)}\" x=\"${num(-glyph / 2.0)}\" y=\"${num(top + (box - glyph) / 2.0)}\" width=\"${num(glyph)}\" height=\"${num(glyph)}\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">${icons?.resolve(node.icon) ?: ""}</svg>"
      } else {
        innerContent = drawShape(view.shape, w, h, SHAPE_ATTRS + view.style.shape, LINE_ATTRS + view.style.line)
        if (shapeFilled(view.shape)) ink = inkFill(view.style)
      }

      var text = labelSvg(view.label, 0.0, view.dy, " class=\"pele-label\"$ink${view.style.text}", icons)
      val internal = RE_INTERNAL_LINK.matcher("$classes ").find()
      if (internal && !node.label.isNullOrEmpty() && options.links != false) {
        val name = decodeEntities(node.label)
        val safe = internalLink(name, options)
        val target = esc(name)
        text = "<a class=\"internal-link\"${if (safe) " href=\"$target\"${relAttr(options)}" else ""} data-href=\"$target\">$text</a>"
        links.add(LinkInfo(node.id, name, internal = true))
      }
      var body = innerContent + text
      if (!node.tooltip.isNullOrEmpty()) body = "<title>${escText(node.tooltip)}</title>$body"
      if (!node.link.isNullOrEmpty()) {
        val targetAttr = if (!node.linkTarget.isNullOrEmpty()) " target=\"${esc(node.linkTarget)}\"" else ""
        body = linked(body, node.link, node.id, links, options, targetAttr)
      }
      nodesOut.append("<g class=\"pele-node pele-shape-").append(view.shape).append(classes)
        .append("\" data-id=\"").append(id)
        .append("\" transform=\"translate(").append(num(x)).append(',').append(num(y)).append(")\">")
        .append(body).append("</g>")
    }

    val reach = sideReach()
    for (i in cedges.indices) {
      val ce = cedges[i]
      if (ce.src == ce.dst || drawn[i].thickness == "invisible" || ce.route.size < 6) continue
      reach.add(ce.src, endSide(ce.route, 0, cnodes[ce.src]), drawn[i].arrowTypeStart)
      reach.add(ce.dst, endSide(ce.route, ce.route.size - 3, cnodes[ce.dst]), drawn[i].arrowTypeEnd)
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
      if (edge.thickness != "invisible") {
        val startType = edge.arrowTypeStart
        val endType = edge.arrowTypeEnd
        val path: EdgePath = if (ce.src == ce.dst) {
          val view = views[ce.src]
          val k = loopSeen[ce.src] ?: 0
          loopSeen[ce.src] = k + 1
          loopPath(cnodes[ce.src], view.w, view.h, k, flowsSideways(ce.src), LOOP, markerTrim(endType), ce)
        } else {
          val route = ce.route.toMutableList()
          val leaves = reach.of(ce.src, endSide(route, 0, cnodes[ce.src]))
          val arrives = reach.of(ce.dst, endSide(route, route.size - 3, cnodes[ce.dst]))
          insetRoute(route, 0, views[ce.src], cnodes[ce.src])
          insetRoute(route, route.size - 3, views[ce.dst], cnodes[ce.dst])
          routePath(route, edge.curve, markerTrim(startType), markerTrim(endType), leaves, arrives)
        }
        val over = overFills(path.d, doubleArrayOf(path.sx, path.sy, path.ex, path.ey), fills, style?.line ?: "", path.tokens)
        val color = if (!over.isNullOrEmpty()) over else if (style?.stroke != null && edge.thickness != "invisible") esc(style.stroke) else "var(--_l)"
        var attrs = ""
        if (edge.thickness == "thick") attrs += " stroke-width=\"2.5\""
        else if (edge.thickness == "dotted") attrs += " stroke-dasharray=\"3 4\""
        val classes = classNames(RE_DEFAULT_EDGE_CLASSES.matcher(edge.classes).replaceAll(""))
        if (over == "") casings.append(edgeCasing(path, startType, endType, style?.line ?: "", edge.thickness == "thick"))
        edgesOut.append("<g class=\"pele-edge").append(classes).append("\" data-id=\"").append(escText(edge.id)).append('"')
        if (!over.isNullOrEmpty()) edgesOut.append(" stroke=\"").append(over).append('"')
        if (style != null) edgesOut.append(style.line)
        edgesOut.append("><path d=\"").append(path.d).append('"').append(attrs).append("/>")
          .append(marker(startType, path.sx, path.sy, path.sdx, path.sdy, color))
          .append(marker(endType, path.ex, path.ey, path.edx, path.edy, color))
          .append("</g>")
      }
      if (label.width > 0.0) {
        labelsOut.append(edgeLabelSvg(edge.id, label, ce.labelX, ce.labelY, style?.text ?: "", icons))
      }
    }

    val content = StringBuilder()
    content.append(labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\""))
    if (clusters.isNotEmpty()) content.append("<g class=\"pele-clusters\">").append(clusters).append("</g>")
    content.append(casingsSvg(casings.toString()))
    if (edgesOut.isNotEmpty()) content.append("<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">").append(edgesOut).append("</g>")
    if (struckTitles.isNotEmpty()) content.append("<g class=\"pele-cluster-titles\">").append(struckTitles).append("</g>")
    if (labelsOut.isNotEmpty()) content.append("<g class=\"pele-edge-labels\" font-size=\"").append(num(edgeSize)).append("\">").append(labelsOut).append("</g>")
    content.append("<g class=\"pele-nodes\">").append(nodesOut).append("</g>")

    val svg = svgDocument(variant?.type ?: "flowchart", width, height, size, options, Accessible(db.accTitle, db.accDescr), content.toString())
    return Rendered(svg, width, height, links)
  }
}
