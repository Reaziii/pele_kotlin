package io.pele.diagrams.state

import io.pele.diagrams.common.FitWidth.runsAcross
import io.pele.diagrams.common.FitWidth.turnToFit
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout.compoundLayout
import io.pele.layout.Dir
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.EdgePath
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeCasing
import io.pele.svg.Edges.edgeLabelSvg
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
import io.pele.svg.Shapes.endSide
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.setsFill
import io.pele.svg.TitleSvg.withTitle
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
import io.pele.util.UrlSanitizer.linked
import io.pele.util.UrlSanitizer.safeUrl
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal object StateRender {
  private const val NODE_SEP = 40.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 44.0
  private const val GROUP_PAD = 16.0
  private const val REGION_PAD = 10.0
  private const val PAD_X = 16.0
  private const val PAD_Y = 10.0
  private const val LOOP = 26.0
  private const val FOLD = 8.0
  private const val NOTE_WRAP = 320.0
  private const val CORNER = 10.0
  private const val BAR = 8.0
  private const val SURFACE = " fill=\"var(--_s)\" stroke=\"var(--_b)\""
  private const val RULE = " fill=\"none\" stroke=\"var(--_b)\""
  private val RE_MERMAID_CLASSES = Pattern.compile("(?:^| )statediagram-(?:state|cluster-alt|cluster|note)(?= |\$)")

  private object K {
    const val State = 0
    const val Described = 1
    const val Start = 2
    const val End = 3
    const val Choice = 4
    const val Fork = 5
    const val Join = 6
    const val Note = 7
    const val Composite = 8
    const val Region = 9
    const val Hidden = 10
  }

  private val KINDS = mapOf(
    "rectWithTitle" to K.Described,
    "stateStart" to K.Start,
    "stateEnd" to K.End,
    "choice" to K.Choice,
    "fork" to K.Fork,
    "join" to K.Join,
    "note" to K.Note,
    "divider" to K.Hidden,
  )

  private val CLASSES = arrayOf(
    "pele-node pele-state",
    "pele-node pele-state",
    "pele-node pele-state-start",
    "pele-node pele-state-end",
    "pele-node pele-state-choice",
    "pele-node pele-state-fork",
    "pele-node pele-state-join",
    "pele-note",
    "pele-cluster pele-state-composite",
  )

  private class View(
    val node: StateNode?,
    val kind: Int,
    var style: ResolvedStyle?,
    var label: Label,
    val lines: MutableList<Label> = ArrayList(),
    var w: Double = 0.0,
    var h: Double = 0.0,
    var titleH: Double = 0.0,
  )

  private fun vertical(dir: Dir?): Boolean = dir == Dir.TB || dir == Dir.BT

  private fun numberOption(config: Config, key: String, fallback: Double): Double {
    val stateCfg = config["state"] as? Map<*, *>
    val value = stateCfg?.get(key)
    if (value is Number) {
      val d = value.toDouble()
      if (d > 0.0) return min(d, 2000.0)
    }
    return fallback
  }

  private fun unquote(text: String): String {
    var from = 0
    var to = text.length
    while (from < to && text[from] == '"') from++
    while (to > from && text[to - 1] == '"') to--
    return text.substring(from, to)
  }

  private fun clamp(value: Double, minVal: Double, maxVal: Double): Double =
    if (value < minVal) minVal else if (value > maxVal) maxVal else value

  private fun rectSvg(x: Double, y: Double, w: Double, h: Double, rest: String): String =
    "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(h)}\"$rest/>"

  private fun groupNode(dir: Dir, padX: Double, padTop: Double, padBottom: Double): CNode {
    val c = cnode(0.0, 0.0)
    c.isGroup = true
    c.dir = dir
    c.padX = padX
    c.padTop = padTop
    c.padBottom = padBottom
    return c
  }

  fun renderState(db: StateDb, config: Config, options: RenderOptions): Rendered {
    if (!runsAcross(db.direction)) return draw(db, config, options, false)
    return turnToFit(options) { down -> draw(db, config, options, down) }
  }

  private fun draw(db: StateDb, config: Config, options: RenderOptions, turned: Boolean): Rendered {
    val graph = db.graph
    val flowCfg = config["flowchart"] as? Map<*, *>
    val curve = flowCfg?.get("curve") as? String
    val size = options.fontSize ?: 16.0
    val small = jsRound(size * 0.875)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val wrapWidth = numberOption(config, "wrappingWidth", 200.0)
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val rootDir = if (turned) Dir.TB else direction(db.direction)
    val noLabel = layoutLabel(null, false, measurer, size, 0.0)
    fun text(raw: String?, fontSize: Double, wrap: Double, style: Int = 0): Label =
      layoutLabel(raw, true, measurer, fontSize, wrap, style)

    val index = HashMap<String, Int>()
    val views = ArrayList<View>()
    val cnodes = ArrayList<CNode>()
    val appear = ArrayList<Double>()

    fun add(node: StateNode?, kind: Int, c: CNode?): Int {
      views.add(View(node, kind, null, noLabel))
      if (c != null) cnodes.add(c)
      return views.size - 1
    }

    for (node in graph.nodes) {
      if (node.shape == "noteGroup") continue
      val kind = if (node.isGroup) {
        if (node.shape == "divider") K.Region else K.Composite
      } else {
        KINDS[node.shape] ?: K.State
      }
      index[node.id] = add(node, kind, null)
    }
    val states = views.size

    val logical = IntArray(states) { i ->
      val parentId = views[i].node!!.parentId
      val parent = if (parentId == null) null else index[parentId]
      if (parent != null && parent != i && views[parent].node!!.isGroup) parent else -1
    }
    run {
      val kids = Array(states) { ArrayList<Int>() }
      val queue = ArrayList<Int>(states)
      val placed = BooleanArray(states)
      for (i in 0 until states) {
        if (logical[i] == -1) {
          placed[i] = true
          queue.add(i)
        } else {
          kids[logical[i]].add(i)
        }
      }
      var done = 0
      fun settle() {
        while (done < queue.size) {
          for (kid in kids[queue[done++]]) {
            if (placed[kid]) continue
            placed[kid] = true
            queue.add(kid)
          }
        }
      }
      settle()
      val seen = IntArray(states) { -1 }
      for (i in 0 until states) {
        if (placed[i]) continue
        var ring = i
        while (seen[ring] != i) {
          seen[ring] = i
          ring = logical[ring]
        }
        logical[ring] = -1
        placed[ring] = true
        queue.add(ring)
        settle()
      }
    }

    val owners = IntArray(states) { -1 }
    for (i in 0 until states) {
      val noteFor = views[i].node!!.noteFor ?: continue
      val owner = index[noteFor] ?: continue
      owners[i] = owner
      logical[i] = logical[owner]
    }

    fun innerDir(composite: Int): Dir = direction(views[composite].node!!.dir)
    fun across(i: Int): Boolean = vertical(if (logical[i] == -1) rootDir else innerDir(logical[i]))

    val degree = IntArray(states)
    val noted = BooleanArray(states)
    repeat(states) { appear.add(Double.POSITIVE_INFINITY) }
    var appeared = 0.0
    val counts = IntArray(2 * states)
    for (edge in graph.edges) {
      val src = index[edge.start] ?: continue
      val dst = index[edge.end] ?: continue
      if (edge.pattern == "dashed") {
        noted[if (views[src].kind == K.Note) dst else src] = true
        continue
      }
      degree[src] = max(degree[src], ++counts[2 * src])
      degree[dst] = max(degree[dst], ++counts[2 * dst + 1])
      if (appear[src] == Double.POSITIVE_INFINITY) appear[src] = appeared++
      if (appear[dst] == Double.POSITIVE_INFINITY) appear[dst] = appeared++
    }

    for (i in 0 until states) {
      val view = views[i]
      val node = view.node!!
      val styleDecls = if (node.cssStyles.isNotEmpty()) node.cssCompiledStyles + node.cssStyles else node.cssCompiledStyles
      val style = resolveStyle(styleDecls)
      val textStyle = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val fontSize = style.fontSize ?: size
      view.style = style
      var c: CNode? = null
      when (view.kind) {
        K.Composite -> {
          view.label = text(node.label, fontSize, 4000.0, textStyle)
          view.titleH = if (view.label.height > 0.0) view.label.height + 12.0 else 0.0
          c = groupNode(innerDir(i), GROUP_PAD, view.titleH + GROUP_PAD, GROUP_PAD)
          c.minW = view.label.width + 2.0 * GROUP_PAD
        }
        K.Region -> c = groupNode(innerDir(i), REGION_PAD, REGION_PAD, REGION_PAD)
        K.Start -> {
          view.w = 14.0
          view.h = 14.0
        }
        K.End -> {
          view.w = 18.0
          view.h = 18.0
        }
        K.Choice -> {
          view.w = 30.0
          view.h = 30.0
        }
        K.Fork, K.Join -> {
          val length = clamp(40.0 * degree[i] + 16.0, 72.0, 320.0)
          view.w = if (across(i)) length else BAR
          view.h = if (across(i)) BAR else length
        }
        K.Hidden -> Unit
        K.Note -> {
          view.label = text(node.label, small, max(wrapWidth, NOTE_WRAP))
          view.w = view.label.width + 24.0
          view.h = view.label.height + 16.0
        }
        else -> {
          view.label = text(node.label, fontSize, wrapWidth, textStyle)
          var w = view.label.width
          var h = view.label.height + 2.0 * PAD_Y
          if (view.kind == K.Described) {
            h += 14.0
            for (line in node.description) {
              val label = text(if (line.isEmpty()) " " else line, small, wrapWidth, textStyle)
              view.lines.add(label)
              if (label.width > w) w = label.width
              h += label.height
            }
          }
          view.w = max(w + 2.0 * PAD_X, 56.0)
          view.h = h
        }
      }
      val resolved = c ?: cnode(view.w, view.h)
      if (view.kind == K.State || view.kind == K.Described) {
        resolved.span = (if (across(i)) view.w else view.h) - 24.0
      }
      cnodes.add(resolved)
    }

    val cedges = ArrayList<CEdge>()
    val edgeLabels = ArrayList<Label>()
    val drawn = ArrayList<StateEdge>()
    val loopCount = IntArray(states)
    val loopWidth = DoubleArray(states)
    val loopHeight = DoubleArray(states)
    val anchors = HashMap<Int, Int>()

    fun encloses(composite: Int, item: Int): Boolean {
      if (!cnodes[composite].isGroup) return false
      var p = logical[item]
      while (p != -1) {
        if (p == composite) return true
        p = logical[p]
      }
      return false
    }

    fun anchor(composite: Int, first: Boolean): Int {
      anchors[cedges.size] = composite
      appear.add(if (first) -1.0 else Double.POSITIVE_INFINITY)
      return add(null, K.Hidden, cnode(0.0, 0.0, composite))
    }

    for (edge in graph.edges) {
      var src = index[edge.start] ?: continue
      var dst = index[edge.end] ?: continue
      val label = text(edge.label, small, wrapWidth)
      val labelW = if (label.width > 0.0) label.width + 12.0 else 0.0
      if (src == dst) {
        loopCount[src]++
        loopWidth[src] = max(loopWidth[src], labelW)
        loopHeight[src] += label.height
      } else if (encloses(src, dst)) {
        src = anchor(src, true)
      } else if (encloses(dst, src)) {
        dst = anchor(dst, false)
      }
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(CEdge(src = src, dst = dst, minlen = 1, labelW = labelW, labelH = if (label.height > 0.0) label.height + 4.0 else 0.0))
    }

    for (i in 0 until states) {
      if (owners[i] != -1) continue
      val item = cnodes[i]
      var room = 0.0
      if (loopCount[i] > 0) {
        val reach = LOOP + (loopCount[i] - 1) * 8.0
        room = if (across(i)) reach + loopWidth[i] else reach * 0.75 + 4.0 + loopHeight[i]
        if (!item.isGroup) {
          if (across(i)) {
            item.w += 2.0 * room
            item.h = max(item.h, loopHeight[i])
          } else {
            item.h += 2.0 * room
            item.w = max(item.w, loopWidth[i])
          }
          room = 0.0
        }
      }
      if (!noted[i] && room == 0.0) {
        item.parent = logical[i]
        continue
      }
      val c = if (across(i)) groupNode(Dir.LR, room, 0.0, 0.0) else groupNode(Dir.TB, 0.0, room, room)
      c.parent = logical[i]
      appear.add(appear[i])
      cnodes[i].parent = add(null, K.Hidden, c)
    }
    for (i in 0 until states) if (owners[i] != -1) cnodes[i].parent = cnodes[owners[i]].parent

    run {
      val members = Array(cnodes.size) { ArrayList<Int>() }
      val top = ArrayList<Int>()
      for (i in cnodes.indices) {
        val p = cnodes[i].parent
        if (p >= 0) members[p].add(i) else top.add(i)
      }
      fun initial(i: Int): Int = if (views[i].kind == K.Start) 0 else 1
      val byFlow = Comparator<Int> { a, b ->
        var cmp = initial(a) - initial(b)
        if (cmp != 0) return@Comparator cmp
        cmp = if (appear[a] == appear[b]) 0 else if (appear[a] < appear[b]) -1 else 1
        if (cmp != 0) cmp else a - b
      }
      var seq = 0
      top.sortWith(byFlow)
      val pending = ArrayList<Int>(top.size)
      for (k in top.size - 1 downTo 0) pending.add(top[k])
      while (pending.isNotEmpty()) {
        val i = pending.removeAt(pending.size - 1)
        cnodes[i].seq = (seq++).toDouble()
        val inside = members[i]
        inside.sortWith(byFlow)
        for (k in inside.size - 1 downTo 0) pending.add(inside[k])
      }
    }

    val layout = compoundLayout(
      cnodes,
      cedges,
      rootDir,
      LayeredOptions(
        nodeSep = numberOption(config, "nodeSpacing", NODE_SEP),
        edgeSep = EDGE_SEP,
        rankSep = numberOption(config, "rankSpacing", RANK_SEP),
        portSep = 20.0,
        tracks = curve == "step" || curve == "stepBefore" || curve == "stepAfter",
        straight = curve == "linear",
        headRoom = markerTrim("arrow_point"),
      ),
    )

    val width = ceil(layout.width + 2.0 * pad)
    val height = ceil(layout.height + 2.0 * pad)
    val links = ArrayList<LinkInfo>()

    val crossings = HashMap<Long, MutableList<Double>>()
    for (e in cedges) {
      val route = e.route
      var k = 3
      while (k < route.size - 3) {
        val key = jsRound(route[k + 1]).toLong()
        crossings.getOrPut(key) { ArrayList() }.add(route[k])
        k += 3
      }
    }

    val children = Array(cnodes.size) { ArrayList<Int>() }
    val order = ArrayList<Int>(cnodes.size)
    for (i in cnodes.indices) {
      val p = cnodes[i].parent
      if (p >= 0) children[p].add(i) else order.add(i)
    }
    val roots = order.toList()
    var qIdx = 0
    while (qIdx < order.size) {
      for (child in children[order[qIdx++]]) order.add(child)
    }

    val clusters = StringBuilder()
    val fills = ArrayList<FillRegion>()
    val dividers = StringBuilder()
    val nodesOut = StringBuilder()
    val notesOut = StringBuilder()

    fun divide(items: List<Int>, left: Double, top: Double, right: Double, bottom: Double) {
      val regions = items.filter { views[it].kind == K.Region }
      if (regions.size < 2) return
      fun lo(i: Int, x: Boolean): Double = if (x) cnodes[i].x - cnodes[i].w / 2.0 else cnodes[i].y - cnodes[i].h / 2.0
      fun hi(i: Int, x: Boolean): Double = if (x) cnodes[i].x + cnodes[i].w / 2.0 else cnodes[i].y + cnodes[i].h / 2.0
      for (x in booleanArrayOf(true, false)) {
        val sorted = regions.sortedWith { a, b ->
          val cmp = lo(a, x).compareTo(lo(b, x))
          if (cmp != 0) cmp else a - b
        }
        var apart = true
        for (k in 1 until sorted.size) {
          if (hi(sorted[k - 1], x) > lo(sorted[k], x) + 0.5) {
            apart = false
            break
          }
        }
        if (!apart) continue
        for (k in 1 until sorted.size) {
          val at = num((hi(sorted[k - 1], x) + lo(sorted[k], x)) / 2.0 + pad)
          dividers.append("<path class=\"pele-divider\" d=\"M")
          if (x) dividers.append(at).append(',').append(num(top)).append('V').append(num(bottom))
          else dividers.append(num(left)).append(',').append(at).append('H').append(num(right))
          dividers.append("\"/>")
        }
        return
      }
      for (i in regions) {
        val c = cnodes[i]
        dividers.append(rectSvg(c.x - c.w / 2.0 + pad, c.y - c.h / 2.0 + pad, c.w, c.h, " class=\"pele-divider\" rx=\"${CORNER.toInt()}\""))
      }
    }
    divide(roots, pad / 2.0, pad / 2.0, width - pad / 2.0, height - pad / 2.0)

    for (i in order) {
      val view = views[i]
      val node = view.node ?: continue
      val style = view.style ?: continue
      if (view.kind >= K.Region) continue
      val c = cnodes[i]
      val x = c.x + pad
      val y = c.y + pad
      val w = view.w
      val h = view.h
      val ink = inkFill(style)
      val labelAttrs = " class=\"pele-label\"$ink${style.text}"
      var body: String

      when (view.kind) {
        K.Composite -> {
          val left = x - c.w / 2.0
          val top = y - c.h / 2.0
          if (paints(style.shape)) fills.add(FillRegion(doubleArrayOf(left, top, left + c.w, top + c.h), style.shape))
          val sb = StringBuilder()
          sb.append(
            rectSvg(
              left,
              top,
              c.w,
              c.h,
              " rx=\"${CORNER.toInt()}\" fill=\"var(--_a)\"${if (setsFill(style.shape)) "" else " fill-opacity=\"0.5\""} stroke=\"var(--_b)\"${style.shape}",
            ),
          )
          if (view.titleH > 0.0) {
            sb.append("<path d=\"M").append(num(left)).append(',').append(num(top + view.titleH)).append('H').append(num(left + c.w)).append('"')
              .append(RULE).append(style.line).append("/>")
              .append(
                labelSvg(
                  view.label,
                  titleX(c, view.label.width, crossings) + pad,
                  top + view.titleH / 2.0,
                  " class=\"pele-cluster-label\"$ink${style.text}",
                  icons,
                ),
              )
          }
          body = sb.toString()
          divide(children[i], left, top + view.titleH, left + c.w, top + c.h)
        }
        K.Start -> body = "<circle r=\"7\" fill=\"var(--_l)\"${style.shape}/>"
        K.End -> body = "<circle r=\"8.5\" fill=\"var(--_bg)\" stroke=\"var(--_l)\"${style.line}/><circle r=\"5\" fill=\"var(--_l)\"${style.shape}/>"
        K.Choice -> body = "<polygon points=\"0,${num(-h / 2.0)} ${num(w / 2.0)},0 0,${num(h / 2.0)} ${num(-w / 2.0)},0\"$SURFACE${style.shape}/>"
        K.Fork, K.Join -> body = rectSvg(-w / 2.0, -h / 2.0, w, h, " rx=\"2\" fill=\"var(--_l)\"${style.shape}")
        K.Note -> {
          val r = num(w / 2.0)
          val b = num(h / 2.0)
          val fold = num(w / 2.0 - FOLD)
          val corner = num(FOLD - h / 2.0)
          body =
            "<path d=\"M-$r,-${b}H${fold}L$r,${corner}V${b}H-${r}Z\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"/>" +
            "<path d=\"M$fold,-${b}V${corner}H$r\"$RULE/>" +
            labelSvg(view.label, 0.0, 0.0, " class=\"pele-label\" font-size=\"${num(small)}\" fill=\"var(--_m)\"", icons)
        }
        else -> {
          val sb = StringBuilder()
          sb.append(rectSvg(-w / 2.0, -h / 2.0, w, h, " rx=\"${num(min(CORNER, h / 2.0))}\"$SURFACE${style.shape}"))
          if (view.kind == K.State) {
            sb.append(labelSvg(view.label, 0.0, 0.0, labelAttrs, icons))
          } else {
            var at = PAD_Y - h / 2.0 + view.label.height
            sb.append("<path d=\"M").append(num(-w / 2.0)).append(',').append(num(at + 6.0)).append('H').append(num(w / 2.0)).append('"')
              .append(RULE).append(style.line).append("/>")
              .append(labelSvg(view.label, 0.0, at - view.label.height / 2.0, labelAttrs, icons))
            at += 14.0
            for (line in view.lines) {
              sb.append(labelSvg(line, 0.0, at + line.height / 2.0, " class=\"pele-state-description\" font-size=\"${num(small)}\"$ink${style.text}", icons))
              at += line.height
            }
          }
          body = sb.toString()
        }
      }

      val link = db.links[node.id]
      if (link != null) {
        val tooltip = decodeEntities(unquote(link.tooltip))
        if (tooltip.isNotEmpty()) body = "<title>${esc(tooltip)}</title>$body"
        body = linked(body, safeUrl(unquote(link.url)), node.id, links, options, " target=\"_blank\"")
      }
      val open = "<g class=\"${CLASSES[view.kind]}${classNames(RE_MERMAID_CLASSES.matcher(node.cssClasses).replaceAll(""))}\" data-id=\"${escText(node.id)}\""
      when (view.kind) {
        K.Composite -> clusters.append(open).append('>').append(body).append("</g>")
        K.Note -> notesOut.append(open).append(" transform=\"translate(").append(num(x)).append(',').append(num(y)).append(")\">").append(body).append("</g>")
        else -> nodesOut.append(open).append(" transform=\"translate(").append(num(x)).append(',').append(num(y)).append(")\">").append(body).append("</g>")
      }
    }

    fun attach(route: MutableList<Double>, at: Int, i: Int) {
      val c = cnodes[i]
      if (c.isGroup) return
      val view = views[i]
      val bar = view.kind == K.Fork || view.kind == K.Join
      val other = if (at == 0) 3 else at - 3
      for (axis in intArrayOf(1, 0)) {
        val extent = if (axis == 1) c.h else c.w
        val drawnExtent = if (axis == 1) view.h else view.w
        val breadth = if (axis == 1) view.w else view.h
        val center = (if (axis == 1) c.y else c.x) + pad
        val cross = (if (axis == 1) c.x else c.y) + pad
        val delta = route[at + axis] - center
        if (abs(abs(delta) - extent / 2.0) >= 0.5) continue
        route[at + axis] -= (sign(delta) * (extent - drawnExtent)) / 2.0
        if (bar && breadth > drawnExtent) {
          route[at + 1 - axis] = clamp(route[other + 1 - axis], cross - breadth / 2.0 + 6.0, cross + breadth / 2.0 - 6.0)
        }
        return
      }
    }

    val reach = sideReach()
    for (i in cedges.indices) {
      val ce = cedges[i]
      if (ce.src == ce.dst || ce.route.size < 6 || drawn[i].pattern == "dashed") continue
      reach.add(ce.dst, endSide(ce.route, ce.route.size - 3, cnodes[ce.dst]), "arrow_point")
    }

    val casings = StringBuilder()
    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    val loopSeen = IntArray(states)
    val loopText = DoubleArray(states)

    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val note = edge.pattern == "dashed"
      val endType = if (note) "none" else "arrow_point"
      val path: EdgePath
      if (ce.src == ce.dst) {
        val a = cnodes[ce.src]
        val view = views[ce.src]
        val k = loopSeen[ce.src]++
        val side = across(ce.src)
        val w = if (a.isGroup) a.w else view.w
        val h = if (a.isGroup) a.h else view.h
        val out = (if (side) w else h) / 2.0
        val spread = max(min((if (side) h else w) / 2.0 - 4.0, 8.0 + k * 6.0), 2.0)
        val reachDist = LOOP + k * 8.0
        val hyp = hypot(reachDist, spread)
        val trim = markerTrim(endType) / (if (hyp == 0.0 || hyp.isNaN()) 1.0 else hyp)
        fun px(dx: Double, dy: Double): Double = a.x + pad + (if (side) out + dx else -dy)
        fun py(dx: Double, dy: Double): Double = a.y + pad + (if (side) dy else out + dx)
        fun at(dx: Double, dy: Double): String = "${num(px(dx, dy))},${num(py(dx, dy))}"
        val rawEdx = px(-reachDist, -spread) - px(0.0, 0.0)
        val rawEdy = py(-reachDist, -spread) - py(0.0, 0.0)
        val rawLen = hypot(rawEdx, rawEdy)
        val len = if (rawLen == 0.0 || rawLen.isNaN()) 1.0 else rawLen
        path = EdgePath(
          d = "M${at(0.0, -spread)}C${at(reachDist, -2.0 * spread)} ${at(reachDist, 2.0 * spread)} ${at(reachDist * trim, spread + spread * trim)}",
          sx = 0.0,
          sy = 0.0,
          sdx = 0.0,
          sdy = 0.0,
          ex = px(0.0, spread),
          ey = py(0.0, spread),
          edx = rawEdx / len,
          edy = rawEdy / len,
        )
        val furthest = LOOP + (loopCount[ce.src] - 1) * 8.0
        val below = loopText[ce.src] + label.height / 2.0
        loopText[ce.src] += label.height
        ce.labelX = if (side) a.x + out + furthest + 4.0 + ce.labelW / 2.0 else a.x
        ce.labelY = if (side) a.y - loopHeight[ce.src] / 2.0 + below else a.y + out + furthest * 0.75 + 4.0 + below
      } else {
        var route = ce.route.toMutableList()
        val leaves = reach.of(ce.src, endSide(route, 0, cnodes[ce.src]))
        val arrives = reach.of(ce.dst, endSide(route, route.size - 3, cnodes[ce.dst]))
        var k = 0
        while (k < route.size) {
          route[k] += pad
          route[k + 1] += pad
          k += 3
        }
        attach(route, 0, ce.src)
        attach(route, route.size - 3, ce.dst)
        val composite = anchors[i]
        if (composite != null && route.size >= 6) {
          val g = cnodes[composite]
          val inward = views[ce.src].kind == K.Hidden
          val at = if (inward) 0 else route.size - 3
          val near = (g.dir == Dir.TB || g.dir == Dir.LR) == inward
          val point = if (vertical(g.dir)) {
            listOf(route[at], g.y + pad + (if (near) views[composite].titleH - g.h / 2.0 else g.h / 2.0), 0.0)
          } else {
            listOf(g.x + pad + (if (near) -g.w / 2.0 else g.w / 2.0), route[at + 1], 1.0)
          }
          if (inward) {
            val next = ArrayList<Double>(point.size + route.size)
            next.addAll(point)
            next.addAll(route)
            route = next
          } else {
            route.addAll(point)
          }
        }
        path = routePath(route, curve, 0.0, markerTrim(endType), leaves, arrives)
      }
      val over = overFills(path.d, doubleArrayOf(path.ex, path.ey), fills, "", path.tokens)
      if (over == "") casings.append(edgeCasing(path, "none", endType))
      val overStr = if (!over.isNullOrEmpty()) over else null
      val kind = when {
        note -> "pele-note-edge\" stroke=\"${overStr ?: "var(--_b)"}\" stroke-dasharray=\"3 4"
        overStr != null -> "pele-transition\" stroke=\"$overStr"
        else -> "pele-transition"
      }
      edgesOut.append("<g class=\"pele-edge ").append(kind).append("\" data-id=\"").append(escText(edge.id)).append("\">")
        .append("<path d=\"").append(path.d).append("\"/>")
        .append(marker(endType, path.ex, path.ey, path.edx, path.edy, overStr ?: "var(--_l)"))
        .append("</g>")
      if (label.width > 0.0) {
        labelsOut.append(edgeLabelSvg(edge.id, label, ce.labelX + pad, ce.labelY + pad, "", icons))
      }
    }

    val content = StringBuilder()
    if (clusters.isNotEmpty()) content.append("<g class=\"pele-clusters\">").append(clusters).append("</g>")
    if (dividers.isNotEmpty()) content.append("<g class=\"pele-dividers\" stroke-dasharray=\"4 4\"$RULE>").append(dividers).append("</g>")
    content.append(casingsSvg(casings.toString()))
    if (edgesOut.isNotEmpty()) content.append("<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">").append(edgesOut).append("</g>")
    if (labelsOut.isNotEmpty()) content.append("<g class=\"pele-edge-labels\" font-size=\"").append(num(small)).append("\">").append(labelsOut).append("</g>")
    content.append("<g class=\"pele-nodes\">").append(nodesOut).append(notesOut).append("</g>")

    val titled = withTitle(db.title, measurer, size, pad, width, height, content.toString())
    val outW = titled.width.toInt()
    val outH = titled.height.toInt()
    val svg = svgDocument("state", outW, outH, size, options, Accessible(db.accTitle, db.accDescr), titled.content)
    return Rendered(svg, outW, outH, links)
  }

  private fun titleX(c: CNode, width: Double, crossings: Map<Long, List<Double>>): Double {
    val xs = crossings[jsRound(c.y - c.h / 2.0).toLong()]
    if (xs == null || width == 0.0) return c.x
    val left = c.x - c.w / 2.0
    val half = width / 2.0
    var best = c.x
    var bestGap = -1.0
    for (x in doubleArrayOf(c.x, left + GROUP_PAD + half, left + c.w - GROUP_PAD - half)) {
      var gap = Double.POSITIVE_INFINITY
      for (cx in xs) {
        if (cx > left && cx < left + c.w) gap = min(gap, abs(cx - x) - half)
      }
      if (gap >= 6.0) return x
      if (gap > bestGap + 0.5) {
        bestGap = gap
        best = x
      }
    }
    return best
  }
}
